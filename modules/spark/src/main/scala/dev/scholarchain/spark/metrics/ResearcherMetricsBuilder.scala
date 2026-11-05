package dev.scholarchain.spark.metrics

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.array
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.collect_set
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.size
import org.apache.spark.sql.functions.slice
import org.apache.spark.sql.functions.sort_array
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.ArrayType
import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.storage.StorageLevel

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.model.IdentityStatus

/** Computes the six visible researcher metrics of one window, in both identity scopes.
  *
  * **Population.** The build reads [[CanonicalTables.researcherNodes]] — every resolved **and**
  * provisional node — and never [[CanonicalTables.researchers]], the resolved-only slice that
  * condition C1 exists to keep out of production reads. One row is written per node; a node with no
  * in-window work still gets a row with `P_r = 0` and zeroed relationship metrics, so an absent
  * publication can never be mistaken for an absent node.
  *
  * **Metrics.** For every node `r` and the configured window:
  *
  *   - `P_r` — publication count: distinct in-window work records `r` authored. Scope-invariant,
  *     because the scope restricts the *relationship* population, not `r`'s own works; the two
  *     columns are still both written, and the equality is checked.
  *   - `C_r` — distinct coauthor count.
  *   - `T_r` — total coauthor occurrences: one per `(coauthor, work)` pair. Equal to the weighted
  *     degree by definition, and the equality is enforced.
  *   - `A_r` — average coauthors per work, `T_r / P_r` rounded half-up to six decimal places, `0.0`
  *     when `P_r = 0`.
  *   - `M_r` — maximum coauthors on one work, plus the sorted distinct work ids that achieve it.
  *     The list is capped at [[MetricsConfig.maxWorkIdLimit]] and carries an explicit truncation
  *     flag, exactly as the coauthorship evidence lists do.
  *   - `W_r` — weighted degree: the sum of `jointPublicationCount` over the node's edges.
  *
  * Every metric is written twice, once per [[IdentityScope]], and there is no unsuffixed column and
  * no combined score: a reader must name a scope to name a metric ([[MetricColumns]]).
  *
  * **Where each value comes from.** `C_r` and `W_r` are read from the S2 coauthorship edge table.
  * `P_r`, `T_r`, `A_r`, `M_r` and the work ids behind `M_r` are computed from the node/work fact
  * frame built by [[NodeWorkFacts]], because a single-author work has no edge. The two derivations
  * are cross-checked by `T_r = W_r` and by the per-node comparison with the edge table, so a
  * divergence fails the build instead of producing a plausible number.
  *
  * **Distribution.** Every shuffle is a Spark aggregation; the returned frame is range-partitioned
  * by `researcherId` into the configured number of partitions and sorted inside each partition, so
  * the partitions concatenate into one globally ordered stream. No node, edge or metric set is
  * collected: the only driver reads are `count()` and `take(1)` over single-row aggregates, each
  * stated where it happens. No wall clock is read anywhere.
  */
object ResearcherMetricsBuilder {

  /** The metrics policy this phase implements.
    *
    * It is written into every row, so a change to a definition produces rows that say so instead of
    * silently reinterpreting the previous ones.
    */
  val PolicyVersion: String = "phase-06-s3-researcher-metrics-1"

  /** The stated average rule, written into the counters and the report. */
  val MeanRoundingRule: String =
    "A_r = T_r / P_r rounded half-up to 6 decimal places; A_r = 0.0 when P_r = 0; the invariant " +
      "accepts |A_r - T_r/P_r| <= 5.000001e-7"

  /** Build the researcher metrics of one window.
    *
    * @param session
    *   the Spark session the frames are created in
    * @param tables
    *   the canonical tables of S1; read only, never modified
    * @param graph
    *   the coauthorship graph of S2 for the **same** window; its edge table supplies `C_r` and
    *   `W_r` and its counters are cross-checked
    * @param config
    *   the window, the exact output partition count, the `M_r` work-id cap and the coverage block
    * @return
    *   the metrics table plus the coverage block and the counters that produced them
    */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: MetricsConfig
  ): ResearcherMetrics = {
    config.requireValid()
    if (graph.window != config.window) {
      throw new IllegalArgumentException(
        "metrics window " + config.window.label + " must equal the coauthorship graph window " +
          graph.window.label + "; a metric over one window and an edge table from another cannot " +
          "be read together"
      )
    }

    // -----------------------------------------------------------------------
    // 1. The node population: the full node table, never the resolved-only slice.
    // -----------------------------------------------------------------------
    val nodes: DataFrame = tables.researcherNodes
      .select(col("identityId").as("researcherId"), col("identityStatus"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    // -----------------------------------------------------------------------
    // 2. In-window node/work facts (the one derivation, see `NodeWorkFacts`).
    // -----------------------------------------------------------------------
    val derived = NodeWorkFacts.derive(session, tables, config.window)
    val facts: DataFrame = derived.facts.persist(StorageLevel.MEMORY_AND_DISK)
    val perNodeWork: DataFrame = NodeWorkFacts.perNodeWork(facts)

    // -----------------------------------------------------------------------
    // 3. Per-node work aggregates. Both scopes are measured in one pass; the
    //    resolved-only value is null for a provisional node by construction
    //    (it has no resolved-only coauthor count on any work).
    // -----------------------------------------------------------------------
    val workAgg: DataFrame = perNodeWork
      .groupBy(col("researcherId"))
      .agg(
        count(lit(1L)).as("publicationCount"),
        sum(col("coauthorsAll")).as("occurrencesIncludingProvisional"),
        max(col("coauthorsAll")).as("maxCoauthorsIncludingProvisional"),
        sum(col("coauthorsResolvedOnly")).as("occurrencesResolvedOnly"),
        max(col("coauthorsResolvedOnly")).as("maxCoauthorsResolvedOnly")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    // The work ids that achieve the maximum, one scope at a time. Two passes: the maximum per
    // node, then the works that reach it. `sort_array` fixes the element order, so the list is
    // deterministic regardless of `collect_set`'s internal order.
    val maxWorkIdsIncludingProvisional: DataFrame = perNodeWork
      .join(
        workAgg.select(col("researcherId"), col("maxCoauthorsIncludingProvisional")),
        Seq("researcherId")
      )
      .filter(
        col("coauthorsAll") === col("maxCoauthorsIncludingProvisional") &&
          col("maxCoauthorsIncludingProvisional") > lit(0L)
      )
      .groupBy(col("researcherId"))
      .agg(
        sort_array(collect_set(col("workId"))).as("maxWorkIdsIncludingProvisionalAll")
      )

    val maxWorkIdsResolvedOnly: DataFrame = perNodeWork
      .filter(col("coauthorsResolvedOnly").isNotNull)
      .join(
        workAgg.select(col("researcherId"), col("maxCoauthorsResolvedOnly")),
        Seq("researcherId")
      )
      .filter(
        col("coauthorsResolvedOnly") === col("maxCoauthorsResolvedOnly") &&
          col("maxCoauthorsResolvedOnly") > lit(0L)
      )
      .groupBy(col("researcherId"))
      .agg(sort_array(collect_set(col("workId"))).as("maxWorkIdsResolvedOnlyAll"))

    // -----------------------------------------------------------------------
    // 4. Per-node edge aggregates: distinct coauthors and weighted degree, from
    //    S2's edge table. Each edge is counted from both endpoints; the edge
    //    table has no self-loop, so a node is never its own coauthor.
    // -----------------------------------------------------------------------
    val edgeRows: DataFrame = graph.edges.select(
      col("researcherA"),
      col("researcherB"),
      col("identityProvenance"),
      col("jointPublicationCount")
    )
    val perNodeEdge: DataFrame = edgeRows
      .select(
        col("researcherA").as("researcherId"),
        col("researcherB").as("coauthorId"),
        col("identityProvenance"),
        col("jointPublicationCount")
      )
      .union(
        edgeRows.select(
          col("researcherB").as("researcherId"),
          col("researcherA").as("coauthorId"),
          col("identityProvenance"),
          col("jointPublicationCount")
        )
      )

    val edgeAgg: DataFrame = perNodeEdge
      .groupBy(col("researcherId"))
      .agg(
        countDistinct(col("coauthorId")).as("distinctCoauthorCountIncludingProvisional"),
        sum(col("jointPublicationCount")).as("weightedDegreeIncludingProvisional"),
        countDistinct(
          when(
            col("identityProvenance") === lit(IdentityProvenance.Resolved),
            col("coauthorId")
          )
        ).as("distinctCoauthorCountResolvedOnly"),
        sum(
          when(
            col("identityProvenance") === lit(IdentityProvenance.Resolved),
            col("jointPublicationCount")
          ).otherwise(lit(0L))
        ).as("weightedDegreeResolvedOnly")
      )

    // -----------------------------------------------------------------------
    // 5. Shape one row per node. A left join from the node table is what makes
    //    a node with no work and no edge still appear, with zeros.
    // -----------------------------------------------------------------------
    val joined: DataFrame = nodes
      .join(workAgg, Seq("researcherId"), "left")
      .join(maxWorkIdsIncludingProvisional, Seq("researcherId"), "left")
      .join(maxWorkIdsResolvedOnly, Seq("researcherId"), "left")
      .join(edgeAgg, Seq("researcherId"), "left")

    val isResolved: Column = col("identityStatus") === lit(IdentityStatus.Resolved)
    val limit: Int = config.maxWorkIdLimit
    val emptyIds: Column = array().cast(ArrayType(StringType, containsNull = false))
    val nullIds: Column = lit(null).cast(ArrayType(StringType, containsNull = false))

    val publicationCount: Column = coalesce(col("publicationCount"), lit(0L))
    val publicationCountResolvedOnly: Column =
      when(isResolved, publicationCount).otherwise(lit(null).cast(LongType))

    val distinctCoauthorsAll: Column =
      coalesce(col("distinctCoauthorCountIncludingProvisional"), lit(0L))
    val distinctCoauthorsResolvedOnly: Column =
      when(
        isResolved,
        coalesce(col("distinctCoauthorCountResolvedOnly"), lit(0L))
      ).otherwise(lit(null).cast(LongType))

    val occurrencesAll: Column =
      coalesce(col("occurrencesIncludingProvisional"), lit(0L))
    val occurrencesResolvedOnly: Column =
      when(isResolved, coalesce(col("occurrencesResolvedOnly"), lit(0L)))
        .otherwise(lit(null).cast(LongType))

    val maxCoauthorsAll: Column =
      coalesce(col("maxCoauthorsIncludingProvisional"), lit(0L))
    val maxCoauthorsResolvedOnly: Column =
      when(isResolved, coalesce(col("maxCoauthorsResolvedOnly"), lit(0L)))
        .otherwise(lit(null).cast(LongType))

    val weightedDegreeAll: Column =
      coalesce(col("weightedDegreeIncludingProvisional"), lit(0L))
    val weightedDegreeResolvedOnly: Column =
      when(isResolved, coalesce(col("weightedDegreeResolvedOnly"), lit(0L)))
        .otherwise(lit(null).cast(LongType))

    val maxWorkIdsAll: Column =
      coalesce(col("maxWorkIdsIncludingProvisionalAll"), emptyIds)
    val maxWorkIdsResolved: Column =
      when(isResolved, coalesce(col("maxWorkIdsResolvedOnlyAll"), emptyIds)).otherwise(nullIds)

    val shaped: DataFrame = joined
      .withColumn("resolvedOnlyApplicable", isResolved)
      .withColumn("publicationCountIncludingProvisional", publicationCount)
      .withColumn("publicationCountResolvedOnly", publicationCountResolvedOnly)
      .withColumn("distinctCoauthorCountIncludingProvisional", distinctCoauthorsAll)
      .withColumn("distinctCoauthorCountResolvedOnly", distinctCoauthorsResolvedOnly)
      .withColumn("totalCoauthorOccurrencesIncludingProvisional", occurrencesAll)
      .withColumn("totalCoauthorOccurrencesResolvedOnly", occurrencesResolvedOnly)
      .withColumn(
        "averageCoauthorsPerWorkIncludingProvisional",
        meanOf(occurrencesAll, publicationCount)
      )
      .withColumn(
        "averageCoauthorsPerWorkResolvedOnly",
        when(isResolved, meanOf(occurrencesResolvedOnly, publicationCountResolvedOnly))
          .otherwise(lit(null).cast(DoubleType))
      )
      .withColumn("maxCoauthorsOnOneWorkIncludingProvisional", maxCoauthorsAll)
      .withColumn("maxCoauthorsOnOneWorkResolvedOnly", maxCoauthorsResolvedOnly)
      .withColumn("maxCoauthorsWorkIdsIncludingProvisional", slice(maxWorkIdsAll, 1, limit))
      .withColumn("maxCoauthorsWorkIdsResolvedOnly", slice(maxWorkIdsResolved, 1, limit))
      .withColumn(
        "maxCoauthorsWorkIdsTruncatedIncludingProvisional",
        size(maxWorkIdsAll) > lit(limit)
      )
      .withColumn(
        "maxCoauthorsWorkIdsTruncatedResolvedOnly",
        when(isResolved, size(maxWorkIdsResolved) > lit(limit))
          .otherwise(lit(null).cast(BooleanType))
      )
      .withColumn("weightedDegreeIncludingProvisional", weightedDegreeAll)
      .withColumn("weightedDegreeResolvedOnly", weightedDegreeResolvedOnly)
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("windowStartYear", lit(config.window.startYear))
      .withColumn("windowEndYear", lit(config.window.endYear))

    val projected: DataFrame = shaped.select(
      MetricsSchemas.ResearcherMetric.fieldNames.map(name => col(name)): _*
    )

    // -----------------------------------------------------------------------
    // 6. Rows, then the deterministic physical layout: a range partition on the
    //    stable key and a sort inside each partition. No global sort, no
    //    collection.
    // -----------------------------------------------------------------------
    val rowRdd: RDD[Row] = projected.rdd.map(row => Row.fromSeq(row.toSeq))
    val unordered: DataFrame =
      session.createDataFrame(rowRdd, MetricsSchemas.ResearcherMetric)
    val rows: DataFrame = unordered
      .repartitionByRange(config.partitionCount, col("researcherId"))
      .sortWithinPartitions(col("researcherId"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    // -----------------------------------------------------------------------
    // 7. Counters. Each is measured by its own action or aggregate; the frames
    //    it is compared against are the work-fact frame and the edge table.
    // -----------------------------------------------------------------------
    val researcherNodeCount = rows.count()
    val resolvedNodeCount =
      rows.filter(col("identityStatus") === lit(IdentityStatus.Resolved)).count()
    val provisionalNodeCount =
      rows.filter(col("identityStatus") === lit(IdentityStatus.Provisional)).count()
    val nodesWithPublications =
      rows.filter(col("publicationCountIncludingProvisional") > lit(0L)).count()
    val nodesWithoutPublications =
      rows.filter(col("publicationCountIncludingProvisional") === lit(0L)).count()

    val distinctNodesWithFacts = facts.select(col("researcherId")).distinct().count()
    val inWindowNodes = facts.count()
    val inWindowNodesResolved =
      facts.filter(col("identityStatus") === lit(IdentityStatus.Resolved)).count()
    val inWindowWorks = facts.select(col("workId")).distinct().count()
    val worksWithProvisional = facts
      .filter(col("identityStatus") === lit(IdentityStatus.Provisional))
      .select(col("workId"))
      .distinct()
      .count()

    val metricTotals = measure(
      rows,
      Vector(
        "publicationTotalIncludingProvisional" -> sum(col("publicationCountIncludingProvisional")),
        "publicationTotalResolvedOnly" -> sum(
          when(isResolved, col("publicationCountResolvedOnly")).otherwise(lit(0L))
        ),
        "occurrencesTotalIncludingProvisional" -> sum(
          col("totalCoauthorOccurrencesIncludingProvisional")
        ),
        "occurrencesTotalResolvedOnly" -> sum(
          when(isResolved, col("totalCoauthorOccurrencesResolvedOnly")).otherwise(lit(0L))
        ),
        "weightedDegreeTotalIncludingProvisional" -> sum(
          col("weightedDegreeIncludingProvisional")
        ),
        "weightedDegreeTotalResolvedOnly" -> sum(
          when(isResolved, col("weightedDegreeResolvedOnly")).otherwise(lit(0L))
        ),
        "distinctCoauthorPeakIncludingProvisional" -> max(
          col("distinctCoauthorCountIncludingProvisional")
        ),
        "distinctCoauthorPeakResolvedOnly" -> max(
          when(isResolved, col("distinctCoauthorCountResolvedOnly"))
            .otherwise(lit(null).cast(LongType))
        ),
        "maxCoauthorsPeakIncludingProvisional" -> max(
          col("maxCoauthorsOnOneWorkIncludingProvisional")
        ),
        "maxCoauthorsPeakResolvedOnly" -> max(
          when(isResolved, col("maxCoauthorsOnOneWorkResolvedOnly"))
            .otherwise(lit(null).cast(LongType))
        )
      )
    )

    val edgesConsidered = graph.edges.count()
    val edgesResolvedOnly = graph.edges
      .filter(col("identityProvenance") === lit(IdentityProvenance.Resolved))
      .count()
    val edgesWithProvisional = graph.edges
      .filter(col("identityProvenance") =!= lit(IdentityProvenance.Resolved))
      .count()
    val edgeTotals = measure(
      graph.edges,
      Vector(
        "edgeWeightTotal" -> sum(col("jointPublicationCount")),
        "edgeWeightTotalResolvedOnly" -> sum(
          when(
            col("identityProvenance") === lit(IdentityProvenance.Resolved),
            col("jointPublicationCount")
          ).otherwise(lit(0L))
        )
      )
    )

    val counters = ResearcherMetricsCounters(
      researcherNodes = researcherNodeCount,
      resolvedResearcherNodes = resolvedNodeCount,
      provisionalResearcherNodes = provisionalNodeCount,
      nodesWithInWindowPublications = nodesWithPublications,
      nodesWithoutInWindowPublications = nodesWithoutPublications,
      distinctNodesWithInWindowFacts = distinctNodesWithFacts,
      inWindowNodeWorkFacts = inWindowNodes,
      inWindowNodeWorkFactsResolvedOnly = inWindowNodesResolved,
      inWindowWorks = inWindowWorks,
      inWindowWorksWithProvisionalAuthors = worksWithProvisional,
      authoredFactsWithoutEndpointNode = derived.authoredFactsWithoutEndpointNode,
      authoredFactsWithoutWorkNode = derived.authoredFactsWithoutWorkNode,
      authoredFactsWithUnknownNode = derived.authoredFactsWithUnknownNode,
      publicationTotalIncludingProvisional = metricTotals("publicationTotalIncludingProvisional"),
      publicationTotalResolvedOnly = metricTotals("publicationTotalResolvedOnly"),
      occurrencesTotalIncludingProvisional = metricTotals("occurrencesTotalIncludingProvisional"),
      occurrencesTotalResolvedOnly = metricTotals("occurrencesTotalResolvedOnly"),
      weightedDegreeTotalIncludingProvisional =
        metricTotals("weightedDegreeTotalIncludingProvisional"),
      weightedDegreeTotalResolvedOnly = metricTotals("weightedDegreeTotalResolvedOnly"),
      edgeWeightTotal = edgeTotals("edgeWeightTotal"),
      edgeWeightTotalResolvedOnly = edgeTotals("edgeWeightTotalResolvedOnly"),
      edgesConsidered = edgesConsidered,
      edgesResolvedOnly = edgesResolvedOnly,
      edgesWithProvisional = edgesWithProvisional,
      distinctCoauthorPeakIncludingProvisional =
        metricTotals("distinctCoauthorPeakIncludingProvisional"),
      distinctCoauthorPeakResolvedOnly = metricTotals("distinctCoauthorPeakResolvedOnly"),
      maxCoauthorsPeakIncludingProvisional = metricTotals("maxCoauthorsPeakIncludingProvisional"),
      maxCoauthorsPeakResolvedOnly = metricTotals("maxCoauthorsPeakResolvedOnly"),
      windowStartYear = config.window.startYear,
      windowEndYear = config.window.endYear,
      outputPartitionCount = rows.rdd.getNumPartitions,
      shufflePartitions = shufflePartitionsOf(session),
      maxWorkIdLimit = limit,
      policyVersion = PolicyVersion
    )

    // Enforced by the job, not only by a test: a frame whose totals disagree with the facts it was
    // built from fails here instead of being absorbed into a report.
    counters.requireReconciled()

    val coverage = MetricsCoverage.frame(
      session = session,
      window = config.window,
      coverage = config.coverage,
      resolvedNodes = resolvedNodeCount,
      provisionalNodes = provisionalNodeCount,
      totalNodes = researcherNodeCount,
      transitionCount = tables.counters.provisionalNodesSuppressedByResolvedClaim
    )

    val metrics = ResearcherMetrics(
      window = config.window,
      rows = rows,
      coverage = coverage,
      counters = counters
    )

    // Integrity, not only reconciliation: the full invariant pass runs inside the job, so a
    // metrics frame that violates a definition can never be returned as a successful build.
    val report = MetricsInvariants.check(metrics, tables, graph)
    if (!report.ok) {
      throw new IllegalStateException(
        "researcher metrics failed integrity checks: " + report.render + " [" + counters.render +
          "]"
      )
    }

    // The metrics table stays cached for the caller; the intermediate frames are not needed once
    // the rows have been materialised.
    release(facts)
    release(workAgg)
    release(nodes)

    metrics
  }

  /** The average rule as a column: `T / P` rounded half-up to six decimal places, `0.0` when
    * `P = 0`. The invariant checks the result against the exact quotient with the tolerance stated
    * in [[MeanRoundingRule]].
    */
  private def meanOf(total: Column, count: Column): Column =
    when(count === lit(0L), lit(0.0))
      .otherwise(round(total.cast(DoubleType) / count.cast(DoubleType), 6))

  /** Evaluate several single-row aggregates in one action and read the result with a bounded
    * `take(1)`.
    *
    * This is a driver read of **one row**, never of a metric set: the caller passes `sum`/`max`
    * expressions, so the plan reduces before anything reaches the driver. A null aggregate (an
    * empty frame) reads as `0`.
    */
  private def measure(
      frame: DataFrame,
      expressions: Vector[(String, Column)]
  ): Map[String, Long] = {
    require(expressions.nonEmpty, "measure needs at least one expression")
    val aliased = expressions.zipWithIndex.map { case (entry, index) =>
      entry._2.as("m" + index.toString)
    }
    val result = frame.agg(aliased.head, aliased.tail: _*).take(1)
    if (result.isEmpty) expressions.map(entry => entry._1 -> 0L).toMap
    else {
      expressions.zipWithIndex.map { case (entry, index) =>
        val value = result.head.get(index)
        val count = value match {
          case null => 0L
          case number: java.lang.Number => number.longValue()
          case other =>
            throw new IllegalStateException(
              "aggregate " + entry._1 + " is not numeric: " + other.getClass.getName
            )
        }
        entry._1 -> count
      }.toMap
    }
  }

  /** The session's shuffle width, recorded because it decides the width of every intermediate
    * shuffle; it is configuration of the run, never inferred from the output.
    */
  private def shufflePartitionsOf(session: SparkSession): Int =
    session.conf.get("spark.sql.shuffle.partitions", "200").toInt

  /** Drop one intermediate cache. `unpersist` returns the frame it was called on, so the result is
    * bound here rather than discarded in statement position.
    */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }
}
