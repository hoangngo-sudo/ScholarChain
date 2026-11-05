package dev.scholarchain.spark.temporal

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

/** The named integrity checks of a windowed temporal analysis.
  *
  * As in S7 and S8, the classes are stated per check. Review round S14 (MJ-2) found two checks
  * reported as **independent** that are not, so the classification now travels with the check name
  * in [[CheckClasses]] and a report can be checked against it.
  *
  *   - **independent** — recomputed from the graph's edge table with the window's own inclusion
  *     predicate, so a build that sliced a wider result instead of rebuilding fails;
  *   - **(b) definition** — follows from the published definition of a delta, and is labelled so
  *     nobody reads it as corroboration.
  */
object TemporalInvariants {

  /** The names of every check, in report order. */
  val CheckNames: Vector[String] = Vector(
    "temporal-one-row-per-window",
    "temporal-window-bounds-match-config",
    "temporal-node-count-matches-edges",
    "temporal-edge-count-matches-inclusion",
    "temporal-mean-degree-matches-edges",
    "temporal-max-degree-matches-edges",
    "temporal-delta-row-per-adjacent-pair",
    "temporal-delta-arithmetic",
    "temporal-relative-delta-defined-only-from-positive-base",
    "temporal-population-flag-matches-counts",
    "temporal-coverage-states-rules"
  )

  /** The class of every check, so the label cannot drift from the code.
    *
    * `independent` means a different measurement from the one the builder made. The class letters
    * match the phase's conventions: (a) compares a derivation with itself, (b) follows from a
    * definition. **No check here is class (c).**
    *
    * Review round S14 (MJ-2) corrected two entries:
    *
    *   - `temporal-delta-arithmetic` is **(a), a tautology**. Both sides read the same in-memory
    *     `windowRows` vector: the delta is built by zipping adjacent windows and the check re-reads
    *     the same tuples. It can only fail if the `zip`/`drop(1)` corrupts, which the
    *     `delta-row-per-adjacent-pair` count already catches.
    *   - `temporal-population-flag-matches-counts` is **(b)**. It recomputes
    *     `earlierNodeCount == laterNodeCount`, the same equality the builder used to set the flag.
    */
  val CheckClasses: Vector[(String, String)] = Vector(
    "temporal-one-row-per-window" -> "b",
    "temporal-window-bounds-match-config" -> "b",
    "temporal-node-count-matches-edges" -> "independent",
    "temporal-edge-count-matches-inclusion" -> "independent",
    "temporal-mean-degree-matches-edges" -> "independent",
    "temporal-max-degree-matches-edges" -> "independent",
    "temporal-delta-row-per-adjacent-pair" -> "b",
    "temporal-delta-arithmetic" -> "a",
    "temporal-relative-delta-defined-only-from-positive-base" -> "b",
    "temporal-population-flag-matches-counts" -> "b",
    "temporal-coverage-states-rules" -> "b"
  )

  /** One check's outcome. */
  final case class Violation(name: String, count: Long) {
    def ok: Boolean = count == 0L
  }

  /** The result of a full pass. */
  final case class Result(violations: Vector[Violation]) {
    def ok: Boolean = violations.forall(_.ok)
    def violation(name: String): Option[Long] =
      violations.find(_.name == name).map(_.count)
    def render: String = {
      val bad = violations.filterNot(_.ok)
      val shown = if (bad.isEmpty) violations else bad
      shown.map(entry => entry.name + "=" + entry.count.toString).mkString(" ")
    }
  }

  /** Run every check.
    *
    * @param result
    *   the build under test
    * @param scopeEdges
    *   the scope's edge table, the independent side of every count comparison. It is passed in
    *   rather than read from the result because the result contains only aggregates.
    */
  def check(
      result: TemporalBuilder.TemporalResult,
      scopeEdges: org.apache.spark.sql.DataFrame
  ): Result = {
    val config = result.config
    val metrics = result.windowMetrics.take(256)
    val deltas = result.windowDeltas.take(256)

    val oneRowPerWindow =
      if (metrics.length.toLong == config.windows.size.toLong) 0L
      else math.abs(metrics.length.toLong - config.windows.size.toLong)

    // The window bounds must be the configured ones, in the configured order.
    val expectedBounds = config.windows.map(window => (window.startYear, window.endYear))
    val actualBounds = metrics.toVector.map { row =>
      (row.getInt(row.fieldIndex("windowStartYear")), row.getInt(row.fieldIndex("windowEndYear")))
    }
    val boundsMismatch =
      if (expectedBounds == actualBounds) 0L
      else math.max(1L, math.abs(expectedBounds.length.toLong - actualBounds.length.toLong))

    // Per-window counts, recomputed from the edge table with the same inclusion predicate.
    var nodeMismatch = 0L
    var edgeMismatch = 0L
    var meanMismatch = 0L
    var maxMismatch = 0L

    metrics.foreach { row =>
      val window = dev.scholarchain.spark.model.GraphWindow(
        row.getInt(row.fieldIndex("windowStartYear")),
        row.getInt(row.fieldIndex("windowEndYear"))
      )
      val inWindow = scopeEdges.filter(TemporalBuilder.inclusionFilter(window))
      val recomputedEdges = inWindow.count()
      val endpoints = inWindow
        .select(col("researcherA").as("nodeId"))
        .union(inWindow.select(col("researcherB").as("nodeId")))
      val degrees = endpoints
        .groupBy(col("nodeId"))
        .agg(
          org.apache.spark.sql.functions.count(lit(1L)).as("degree")
        )
      val recomputedNodes = degrees.count()
      val agg = degrees
        .agg(
          org.apache.spark.sql.functions.max(col("degree")).as("maxDegree"),
          org.apache.spark.sql.functions.sum(col("degree")).as("sumDegree")
        )
        .take(1)
        .head
      val maxDegree = agg.getAs[java.lang.Long](0) match {
        case null => 0L
        case value => value.longValue()
      }
      val sumDegree = agg.getAs[java.lang.Long](1) match {
        case null => 0L
        case value => value.longValue()
      }
      val recomputedMean =
        if (recomputedNodes == 0L) 0.0 else sumDegree.toDouble / recomputedNodes.toDouble

      if (row.getLong(row.fieldIndex("nodeCount")) != recomputedNodes) nodeMismatch += 1L
      if (row.getLong(row.fieldIndex("edgeCount")) != recomputedEdges) edgeMismatch += 1L
      if (row.getLong(row.fieldIndex("maxDegree")) != maxDegree) maxMismatch += 1L

      val reportedMean = row.getAs[java.lang.Double](row.fieldIndex("meanDegree"))
      val meanAgrees =
        if (recomputedNodes == 0L) reportedMean == null
        else reportedMean != null && math.abs(reportedMean.doubleValue() - recomputedMean) <= 1e-9
      if (!meanAgrees) meanMismatch += 1L
    }

    val expectedDeltaRows = math.max(0, config.windows.size - 1).toLong
    val deltaRowMismatch =
      if (deltas.length.toLong == expectedDeltaRows) 0L
      else math.abs(deltas.length.toLong - expectedDeltaRows)

    // Delta arithmetic, read from the metrics rows the delta rows claim to describe.
    val metricsByStart = metrics.map { row =>
      (row.getInt(row.fieldIndex("windowStartYear")), row)
    }.toMap

    var deltaArithmetic = 0L
    var relativeDelta = 0L
    var populationFlag = 0L

    deltas.foreach { row =>
      val earlierStart = row.getInt(row.fieldIndex("earlierStartYear"))
      val laterStart = row.getInt(row.fieldIndex("laterStartYear"))
      val earlier = metricsByStart.get(earlierStart)
      val later = metricsByStart.get(laterStart)

      val edgesAgree =
        earlier.exists(e =>
          later.exists(l =>
            row.getLong(row.fieldIndex("earlierEdgeCount")) ==
              e.getLong(e.fieldIndex("edgeCount")) &&
              row.getLong(row.fieldIndex("laterEdgeCount")) ==
              l.getLong(l.fieldIndex("edgeCount"))
          )
        )
      if (!edgesAgree) deltaArithmetic += 1L

      val nodesAgree =
        earlier.exists(e =>
          later.exists(l =>
            row.getLong(row.fieldIndex("earlierNodeCount")) ==
              e.getLong(e.fieldIndex("nodeCount")) &&
              row.getLong(row.fieldIndex("laterNodeCount")) ==
              l.getLong(l.fieldIndex("nodeCount"))
          )
        )
      val flagAgrees = earlier.exists(e =>
        later.exists(l =>
          row.getBoolean(row.fieldIndex("populationComparable")) ==
            (e.getLong(e.fieldIndex("nodeCount")) == l.getLong(l.fieldIndex("nodeCount")))
        )
      )
      if (!nodesAgree) deltaArithmetic += 1L
      if (!flagAgrees) populationFlag += 1L

      // A relative delta must exist exactly when the earlier mean is a positive number.
      val earlierMean =
        earlier.flatMap(e => Option(e.getAs[java.lang.Double](e.fieldIndex("meanDegree"))))
      val laterMean =
        later.flatMap(l => Option(l.getAs[java.lang.Double](l.fieldIndex("meanDegree"))))
      val expected: Boolean = earlierMean.exists(_.doubleValue() > 0.0) && laterMean.isDefined
      val reported = row.getAs[java.lang.Double](row.fieldIndex("relativeDeltaMeanDegree"))
      val agrees = if (expected) reported != null else reported == null
      if (!agrees) relativeDelta += 1L
    }
    // The coverage block must state all three rules verbatim.
    val coverageRow = result.coverage.take(1)
    val coverageOk = coverageRow.nonEmpty && {
      val row = coverageRow.head
      row.getAs[String]("comparabilityRule") == TemporalConfig.ComparabilityRule &&
      row.getAs[String]("inclusionRule") == TemporalConfig.InclusionRule &&
      row.getAs[String]("deltaRule") == TemporalConfig.DeltaRule &&
      row.getAs[Int]("windowCount") == config.windows.size
    }
    val coverageMismatch = if (coverageOk) 0L else 1L

    Result(
      Vector(
        Violation("temporal-one-row-per-window", oneRowPerWindow),
        Violation("temporal-window-bounds-match-config", boundsMismatch),
        Violation("temporal-node-count-matches-edges", nodeMismatch),
        Violation("temporal-edge-count-matches-inclusion", edgeMismatch),
        Violation("temporal-mean-degree-matches-edges", meanMismatch),
        Violation("temporal-max-degree-matches-edges", maxMismatch),
        Violation("temporal-delta-row-per-adjacent-pair", deltaRowMismatch),
        Violation("temporal-delta-arithmetic", deltaArithmetic),
        Violation("temporal-relative-delta-defined-only-from-positive-base", relativeDelta),
        Violation("temporal-population-flag-matches-counts", populationFlag),
        Violation("temporal-coverage-states-rules", coverageMismatch)
      )
    )
  }

  /** True when [[CheckClasses]] labels every entry of [[CheckNames]] exactly once.
    *
    * This is the guard review round S14 (MJ-2) asked for. A check added without a class used to be
    * invisible: the label simply did not exist, and a report could call it anything. Now an
    * unlabelled check fails the suite rather than the reader.
    */
  def classesAreComplete: Boolean =
    CheckClasses.map(_._1).sorted == CheckNames.sorted &&
      CheckClasses.size == CheckClasses.map(_._1).distinct.size &&
      CheckClasses.forall(entry => Vector("independent", "a", "b").contains(entry._2))
}
