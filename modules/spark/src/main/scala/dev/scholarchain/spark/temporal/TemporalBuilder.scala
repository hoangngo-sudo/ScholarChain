package dev.scholarchain.spark.temporal

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType
import org.apache.spark.storage.StorageLevel

import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** Recomputes selected graph metrics **per window** and measures the deltas between adjacent
  * windows.
  *
  * ## Why each window is rebuilt, not sliced
  *
  * A metric computed on the full-range graph and then filtered to a sub-range is not the metric of
  * that sub-range: mean degree over `[2000, 2026]` restricted to `[2000, 2010]` counts edges that
  * belong to later years in the denominator's population but not in its numerator. Every window
  * here is therefore obtained by filtering the **edge table by the window's own inclusion predicate
  * and recomputing** the aggregates. The predicate is [[TemporalBuilder.inclusionFilter]], defined
  * once and used by both the build and the invariants.
  *
  * ## Inclusion
  *
  * An edge is in a window when the edge's observed collaboration span intersects the window, i.e.
  * `firstCollaborationYear <= windowEnd && lastCollaborationYear >= windowStart`. That is stated as
  * [[TemporalConfig.InclusionRule]]. A pair whose observations straddle a boundary appears in both
  * adjacent windows; the analysis reports that as an inclusion fact, not as a duplicate.
  *
  * ## Comparability
  *
  * The windows are **separate populations**. A metric can rise because researchers joined, not
  * because existing researchers collaborated more, so every delta row carries both populations and
  * `populationComparable` states whether they are equal. `relativeDeltaMeanDegree` is null when the
  * earlier mean is not a positive number, because a ratio from zero has no meaning. These are
  * [[TemporalConfig.ComparabilityRule]] and [[TemporalConfig.DeltaRule]].
  *
  * ## Distribution
  *
  * Every step is a `DataFrame` transformation or aggregation. The per-window aggregates are
  * collected only as the small number of rows equal to the number of windows, and the delta table
  * is produced from those rows on the driver because it is at most `windows.size - 1` rows by
  * construction. No node or edge set is collected.
  */
object TemporalBuilder {

  /** The result of a windowed analysis. */
  final case class TemporalResult(
      config: TemporalConfig,
      windowMetrics: DataFrame,
      windowDeltas: DataFrame,
      coverage: DataFrame
  ) {

    /** Release the cached frames. */
    def release(): Unit = {
      windowMetrics.unpersist(blocking = false)
      windowDeltas.unpersist(blocking = false)
      coverage.unpersist(blocking = false)
      ()
    }
  }

  /** The relation name used in the window-metrics table name. */
  val WindowMetricsPrefix: String = "temporal-window-metrics"

  /** The relation name used in the window-delta table name. */
  val WindowDeltaPrefix: String = "temporal-window-deltas"

  /** The per-window metrics relation name. */
  val CoveragePrefix: String = "temporal-coverage"

  /** The window-metrics table name for a window. */
  def windowMetricsTableName(window: GraphWindow): String =
    WindowMetricsPrefix + "-" + window.label

  /** The window-delta table name for a window pair. */
  def windowDeltaTableName(earlier: GraphWindow, later: GraphWindow): String =
    WindowDeltaPrefix + "-" + earlier.label + "-" + later.label

  /** The inclusion predicate of a window, stated once.
    *
    * An edge is included when its observed span intersects the window. Both bounds are read from
    * the edge row, so no literal year appears at a call site.
    */
  def inclusionFilter(window: GraphWindow): org.apache.spark.sql.Column =
    col("firstCollaborationYear") <= lit(window.endYear) &&
      col("lastCollaborationYear") >= lit(window.startYear)

  /** Build the windowed analysis over one scope of the graph.
    *
    * @param session
    *   the Spark session
    * @param graph
    *   the coauthorship graph. Its window is **not** required to equal any analysis window: the
    *   analysis windows are sub-ranges of the graph's own window, and a window not contained in it
    *   is rejected below
    * @param config
    *   the windows, partition count and coverage block
    * @param scope
    *   the identity scope to analyse; only [[IdentityScope.ResolvedOnly]] and
    *   [[IdentityScope.IncludingProvisional]] are accepted
    */
  def build(
      session: SparkSession,
      graph: CoauthorshipGraph,
      config: TemporalConfig,
      scope: String
  ): TemporalResult = {
    config.requireValid()
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException(
        "unknown identity scope '" + scope + "'; expected one of " + IdentityScope.values.mkString(
          ", "
        )
      )
    }
    // A window outside the graph's window would silently analyse a subset of the years it claims,
    // because the graph contains no edges outside its own bounds.
    config.windows.foreach { window =>
      if (window.startYear < graph.window.startYear || window.endYear > graph.window.endYear) {
        throw new IllegalArgumentException(
          "temporal window " + window.label + " is not contained in the graph window " +
            graph.window.label + "; the graph has no edges outside its own bounds, so the window " +
            "would silently analyse fewer years than it names"
        )
      }
    }

    val scopeEdges = graph.edges
      .filter(dev.scholarchain.spark.components.ConnectedComponentsBuilder.inScopeEdgeFilter(scope))
      .persist(StorageLevel.MEMORY_AND_DISK)

    // One row per window, measured from that window's own edge subset.
    val windowRows
        : Vector[(Int, Int, String, Long, Long, java.lang.Double, Long, java.lang.Double)] =
      config.windows.map { window =>
        val inWindow =
          scopeEdges.filter(inclusionFilter(window)).persist(StorageLevel.MEMORY_AND_DISK)
        val edgeCount = inWindow.count()

        // The node population of the window: distinct endpoints of in-window edges.
        val endpoints = inWindow
          .select(col("researcherA").as("nodeId"))
          .union(inWindow.select(col("researcherB").as("nodeId")))
        val degreeFrame = endpoints
          .groupBy(col("nodeId"))
          .agg(count(lit(1L)).as("degree"))

        val nodeCount = degreeFrame.count()
        val degreeAgg = degreeFrame
          .agg(
            max(col("degree")).as("maxDegree"),
            sum(col("degree")).as("degreeSum")
          )
          .take(1)
          .head
        val maxDegree = degreeAgg.getAs[java.lang.Long](0) match {
          case null => 0L
          case value => value.longValue()
        }
        val degreeSum = degreeAgg.getAs[java.lang.Long](1) match {
          case null => 0L
          case value => value.longValue()
        }
        val meanDegree: java.lang.Double =
          if (nodeCount == 0L) null
          else java.lang.Double.valueOf(degreeSum.toDouble / nodeCount.toDouble)

        // The mean observed collaboration span of the window's edges, in years inclusive.
        val spanAgg = inWindow
          .select(
            col("firstCollaborationYear").as("f"),
            col("lastCollaborationYear").as("l")
          )
          .agg(sum(col("l") - col("f") + lit(1L)).as("spanSum"))
          .take(1)
          .head
        val spanSum = spanAgg.getAs[java.lang.Long](0) match {
          case null => 0L
          case value => value.longValue()
        }
        val meanSpan: java.lang.Double =
          if (edgeCount == 0L) null
          else java.lang.Double.valueOf(spanSum.toDouble / edgeCount.toDouble)

        inWindow.unpersist(blocking = false)
        (
          window.startYear,
          window.endYear,
          window.label,
          nodeCount,
          edgeCount,
          meanDegree,
          maxDegree,
          meanSpan
        )
      }

    val metricsSchema = StructType(
      Seq(
        StructField("windowStartYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("windowEndYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("windowLabel", StringType, nullable = false),
        StructField("nodeCount", LongType, nullable = false),
        StructField("edgeCount", LongType, nullable = false),
        StructField("meanDegree", DoubleType, nullable = true),
        StructField("maxDegree", LongType, nullable = false),
        StructField("meanCollaborationSpan", DoubleType, nullable = true),
        StructField("policyVersion", StringType, nullable = false)
      )
    )

    val metricRows = windowRows.map { case (s, e, label, nodes, edges, meanDeg, maxDeg, meanSpan) =>
      Row(s, e, label, nodes, edges, meanDeg, maxDeg, meanSpan, TemporalConfig.PolicyVersion)
    }

    val windowMetrics = session
      .createDataFrame(session.sparkContext.parallelize(metricRows, 1), metricsSchema)
      .repartition(config.partitionCount)
      .orderBy(asc("windowStartYear"))
      .cache()

    // The delta rows, from the same driver-side vector. At most `windows.size - 1` rows.
    val deltaRows = windowRows.zip(windowRows.drop(1)).map { case (earlier, later) =>
      val (eStart, eEnd, _, eNodes, eEdges, eMeanDeg, _, _) = earlier
      val (lStart, lEnd, _, lNodes, lEdges, lMeanDeg, _, _) = later
      val deltaMean: java.lang.Double =
        if (eMeanDeg == null || lMeanDeg == null) null
        else java.lang.Double.valueOf(lMeanDeg.doubleValue() - eMeanDeg.doubleValue())
      val relativeDelta: java.lang.Double =
        if (eMeanDeg == null || lMeanDeg == null || eMeanDeg.doubleValue() <= 0.0) null
        else
          java.lang.Double.valueOf(
            (lMeanDeg.doubleValue() - eMeanDeg.doubleValue()) / eMeanDeg.doubleValue()
          )
      Row(
        eStart,
        eEnd,
        lStart,
        lEnd,
        eNodes,
        lNodes,
        lNodes - eNodes,
        eEdges,
        lEdges,
        lEdges - eEdges,
        deltaMean,
        relativeDelta,
        java.lang.Boolean.valueOf(eNodes == lNodes),
        TemporalConfig.PolicyVersion
      )
    }

    val deltaSchema = StructType(
      Seq(
        StructField("earlierStartYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("earlierEndYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("laterStartYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("laterEndYear", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("earlierNodeCount", LongType, nullable = false),
        StructField("laterNodeCount", LongType, nullable = false),
        StructField("deltaNodeCount", LongType, nullable = false),
        StructField("earlierEdgeCount", LongType, nullable = false),
        StructField("laterEdgeCount", LongType, nullable = false),
        StructField("deltaEdgeCount", LongType, nullable = false),
        StructField("deltaMeanDegree", DoubleType, nullable = true),
        StructField("relativeDeltaMeanDegree", DoubleType, nullable = true),
        StructField(
          "populationComparable",
          org.apache.spark.sql.types.BooleanType,
          nullable = false
        ),
        StructField("policyVersion", StringType, nullable = false)
      )
    )

    val windowDeltas = session
      .createDataFrame(session.sparkContext.parallelize(deltaRows, 1), deltaSchema)
      .repartition(config.partitionCount)
      .orderBy(asc("earlierStartYear"))
      .cache()

    val coverageRow = Row(
      Integer.valueOf(config.windows.size),
      TemporalConfig.ComparabilityRule,
      TemporalConfig.InclusionRule,
      TemporalConfig.DeltaRule,
      TemporalConfig.PolicyVersion
    )
    val coverageSchema = StructType(
      Seq(
        StructField("windowCount", org.apache.spark.sql.types.IntegerType, nullable = false),
        StructField("comparabilityRule", StringType, nullable = false),
        StructField("inclusionRule", StringType, nullable = false),
        StructField("deltaRule", StringType, nullable = false),
        StructField("policyVersion", StringType, nullable = false)
      )
    )
    val coverage = session
      .createDataFrame(session.sparkContext.parallelize(Vector(coverageRow), 1), coverageSchema)
      .cache()

    scopeEdges.unpersist(blocking = false)

    TemporalResult(
      config = config,
      windowMetrics = windowMetrics,
      windowDeltas = windowDeltas,
      coverage = coverage
    )
  }
}
