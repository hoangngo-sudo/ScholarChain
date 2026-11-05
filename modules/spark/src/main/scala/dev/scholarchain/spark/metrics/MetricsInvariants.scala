package dev.scholarchain.spark.metrics

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.abs
import org.apache.spark.sql.functions.array_distinct
import org.apache.spark.sql.functions.array_sort
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.explode
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.size
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.LongType

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus

/** Integrity checks over the researcher-metrics table.
  *
  * Every metric job must emit counts and assert integrity, so the metrics the builder returns are
  * checked here rather than trusted. The checks fall into four groups:
  *
  *   1. **Population** — one row per row of `CanonicalTables.researcherNodes`, no duplicated row,
  *      no row for a node the table does not have, and the row's `identityStatus` is the node
  *      table's status. This is the check that makes condition C1 enforceable rather than a
  *      promise: a build that read the resolved-only slice would miss rows here.
  *   1. **Per-row algebra** — `C_r <= T_r`, `M_r <= T_r`, `M_r <= C_r`, `W_r >= C_r`, `T_r = W_r`,
  *      `A_r = T_r / P_r` within the stated rounding rule, `P_r = 0` forces every relationship
  *      metric to zero, the `M_r` work-id list is sorted, distinct, inside the cap and consistent
  *      with its truncation flag, and the resolved-only columns are null exactly for provisional
  *      rows.
  *   1. **Cross-frame** — `P_r` equals the number of in-window `(node, work)` facts, `C_r` and
  *      `W_r` equal the values implied by the S2 edge table, and every work id behind `M_r` is an
  *      in-window work of that node whose scope coauthor count is exactly `M_r`. These compare two
  *      independently computed frames, so a divergence is evidence, not arithmetic.
  *   1. **Reconciliation** — the counters' seven identities and the S1/S2 counter cross-checks.
  *
  * **Theorems versus empirical checks.** `C_r <= T_r`, `M_r <= C_r`, `W_r >= C_r` and `T_r = W_r`
  * are theorems *given the definitions* (each distinct coauthor contributes at least one
  * occurrence; the maximum is taken over per-work subsets of the distinct coauthors; each coauthor
  * contributes at least one edge weight; `T_r` and `W_r` both count `(coauthor, work)` pairs). They
  * are still evaluated, because they catch a column built from the wrong frame. The cross-frame
  * checks and the counter identities are empirical: they compare values that were measured
  * separately, and they can fail.
  *
  * Every check is one distributed count or one aggregated pass; the only driver read is `take(1)`
  * over a one-row aggregate. No metric row set is collected.
  */
object MetricsInvariants {

  /** The checks, in the order they are reported. */
  val CheckNames: Vector[String] = Vector(
    "metric-row-count-mismatch",
    "metric-row-missing",
    "metric-row-unknown-node",
    "metric-row-duplicated",
    "metric-identity-status-invalid",
    "metric-identity-status-node-mismatch",
    "metric-resolved-only-applicability-mismatch",
    "metric-resolved-only-null-for-resolved",
    "metric-resolved-only-present-for-provisional",
    "metric-window-mismatch",
    "metric-policy-version-mismatch",
    "metric-negative-count",
    "metric-zero-publication-nonzero-relationship",
    "metric-distinct-coauthors-exceed-occurrences",
    "metric-max-coauthors-exceed-occurrences",
    "metric-max-coauthors-exceed-distinct-coauthors",
    "metric-occurrences-without-distinct-coauthors",
    "metric-weighted-degree-below-distinct-coauthors",
    "metric-occurrences-differ-from-weighted-degree",
    "metric-mean-mismatch",
    "metric-publication-count-scope-mismatch",
    "metric-max-work-ids-inconsistent",
    "metric-publication-count-below-one",
    "metric-publication-count-disagrees-with-facts",
    "metric-distinct-coauthors-differ-from-edge-table",
    "metric-weighted-degree-differs-from-edge-table",
    "metric-max-work-id-not-an-in-window-work",
    "metric-max-work-id-count-mismatch",
    "metric-authored-facts-with-unknown-node",
    "metric-s1-node-count-mismatch",
    "metric-s2-edge-count-mismatch",
    "metric-counter-reconciliation-failure"
  )

  /** The tolerance of the stated average rule: half a unit in the sixth decimal place, plus a
    * margin far below the precision of a `Double` at these magnitudes.
    */
  val MeanTolerance: Double = 5.000001e-7

  /** The outcome of a validation pass: one violation count per check, in [[CheckNames]] order. */
  final case class Result(violations: Vector[(String, Long)]) {

    /** True when every check counted zero violations. */
    def ok: Boolean = violations.forall(entry => entry._2 == 0L)

    /** The violation count of one check. */
    def violation(name: String): Option[Long] =
      violations.find(entry => entry._1 == name).map(entry => entry._2)

    /** A deterministic, one-line summary. */
    def render: String =
      violations.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
  }

  /** Check one metrics table against the canonical tables and the graph it was built from. */
  def check(
      metrics: ResearcherMetrics,
      tables: CanonicalTables,
      graph: CoauthorshipGraph
  ): Result = {
    val rows = metrics.rows
    val window = metrics.window
    val limit = metrics.counters.maxWorkIdLimit.toLong

    val derived = NodeWorkFacts.derive(rows.sparkSession, tables, window)

    val computed: Map[String, Long] =
      rowChecks(rows, window, limit) ++
        populationChecks(rows, tables) ++
        factChecks(rows, derived.facts, derived.authoredFactsWithUnknownNode) ++
        edgeChecks(rows, graph) ++
        maxWorkChecks(rows, derived.facts) ++
        counterChecks(metrics, tables, graph)

    val unnamed = computed.keySet.diff(CheckNames.toSet)
    if (unnamed.nonEmpty) {
      throw new IllegalStateException(
        "metric checks without a declared name: " + unnamed.toVector.sorted.mkString(", ")
      )
    }
    val uncomputed = CheckNames.toSet.diff(computed.keySet)
    if (uncomputed.nonEmpty) {
      throw new IllegalStateException(
        "declared metric checks that are never computed: " + uncomputed.toVector.sorted.mkString(
          ", "
        )
      )
    }

    Result(CheckNames.map(name => name -> computed.getOrElse(name, 0L)))
  }

  /** Every per-row predicate, evaluated in one aggregated pass. */
  private def rowChecks(
      rows: DataFrame,
      window: GraphWindow,
      limit: Long
  ): Map[String, Long] = {
    val isResolved: Column = col("identityStatus") === lit(IdentityStatus.Resolved)

    val publicationAll = col("publicationCountIncludingProvisional")
    val publicationResolved = col("publicationCountResolvedOnly")
    val distinctAll = col("distinctCoauthorCountIncludingProvisional")
    val distinctResolved = col("distinctCoauthorCountResolvedOnly")
    val occurrencesAll = col("totalCoauthorOccurrencesIncludingProvisional")
    val occurrencesResolved = col("totalCoauthorOccurrencesResolvedOnly")
    val meanAll = col("averageCoauthorsPerWorkIncludingProvisional")
    val meanResolved = col("averageCoauthorsPerWorkResolvedOnly")
    val maxAll = col("maxCoauthorsOnOneWorkIncludingProvisional")
    val maxResolved = col("maxCoauthorsOnOneWorkResolvedOnly")
    val idsAll = col("maxCoauthorsWorkIdsIncludingProvisional")
    val idsResolved = col("maxCoauthorsWorkIdsResolvedOnly")
    val truncatedAll = col("maxCoauthorsWorkIdsTruncatedIncludingProvisional")
    val truncatedResolved = col("maxCoauthorsWorkIdsTruncatedResolvedOnly")
    val weightedAll = col("weightedDegreeIncludingProvisional")
    val weightedResolved = col("weightedDegreeResolvedOnly")

    val predicates: Vector[(String, Column)] =
      Vector(
        "metric-identity-status-invalid" ->
          !col("identityStatus").isin(IdentityStatus.values: _*),
        "metric-resolved-only-applicability-mismatch" ->
          (col("resolvedOnlyApplicable") =!= isResolved),
        "metric-window-mismatch" ->
          (col("windowStartYear") =!= lit(window.startYear) ||
            col("windowEndYear") =!= lit(window.endYear)),
        "metric-policy-version-mismatch" ->
          (col("policyVersion") =!= lit(ResearcherMetricsBuilder.PolicyVersion)),
        "metric-resolved-only-null-for-resolved" ->
          (isResolved &&
            (publicationResolved.isNull || distinctResolved.isNull || occurrencesResolved.isNull ||
              meanResolved.isNull || maxResolved.isNull || idsResolved.isNull ||
              truncatedResolved.isNull || weightedResolved.isNull)),
        "metric-resolved-only-present-for-provisional" ->
          (!isResolved &&
            (publicationResolved.isNotNull || distinctResolved.isNotNull ||
              occurrencesResolved.isNotNull || meanResolved.isNotNull || maxResolved.isNotNull ||
              idsResolved.isNotNull || truncatedResolved.isNotNull || weightedResolved.isNotNull)),
        "metric-negative-count" ->
          (publicationAll < lit(0L) || publicationResolved < lit(0L) ||
            distinctAll < lit(0L) || distinctResolved < lit(0L) ||
            occurrencesAll < lit(0L) || occurrencesResolved < lit(0L) ||
            maxAll < lit(0L) || maxResolved < lit(0L) ||
            weightedAll < lit(0L) || weightedResolved < lit(0L)),
        "metric-zero-publication-nonzero-relationship" ->
          ((publicationAll === lit(0L) &&
            (distinctAll =!= lit(0L) || occurrencesAll =!= lit(0L) || maxAll =!= lit(0L) ||
              weightedAll =!= lit(0L) || size(idsAll) =!= lit(0))) ||
            (isResolved && publicationResolved === lit(0L) &&
              (distinctResolved =!= lit(0L) || occurrencesResolved =!= lit(0L) ||
                maxResolved =!= lit(0L) || weightedResolved =!= lit(0L) ||
                size(idsResolved) =!= lit(0)))),
        "metric-distinct-coauthors-exceed-occurrences" ->
          (distinctAll > occurrencesAll || (isResolved && distinctResolved > occurrencesResolved)),
        "metric-max-coauthors-exceed-occurrences" ->
          (maxAll > occurrencesAll || (isResolved && maxResolved > occurrencesResolved)),
        "metric-max-coauthors-exceed-distinct-coauthors" ->
          (maxAll > distinctAll || (isResolved && maxResolved > distinctResolved)),
        "metric-occurrences-without-distinct-coauthors" ->
          ((occurrencesAll > lit(0L) && distinctAll === lit(0L)) ||
            (isResolved && occurrencesResolved > lit(0L) && distinctResolved === lit(0L))),
        "metric-weighted-degree-below-distinct-coauthors" ->
          (weightedAll < distinctAll || (isResolved && weightedResolved < distinctResolved)),
        "metric-occurrences-differ-from-weighted-degree" ->
          (occurrencesAll =!= weightedAll ||
            (isResolved && occurrencesResolved =!= weightedResolved)),
        "metric-mean-mismatch" ->
          (meanMismatch(meanAll, occurrencesAll, publicationAll) ||
            (isResolved && meanMismatch(meanResolved, occurrencesResolved, publicationResolved))),
        "metric-publication-count-scope-mismatch" ->
          (isResolved && publicationResolved =!= publicationAll),
        "metric-max-work-ids-inconsistent" ->
          (maxWorkIdInconsistency(maxAll, idsAll, truncatedAll, limit) ||
            (isResolved &&
              maxWorkIdInconsistency(maxResolved, idsResolved, truncatedResolved, limit)))
      )

    evaluate(rows, predicates)
  }

  /** `A_r` must be `T_r / P_r` up to the stated rounding rule; `P_r = 0` must give `0.0`. */
  private def meanMismatch(mean: Column, total: Column, count: Column): Column =
    (count > lit(0L) &&
      abs(mean - total.cast(DoubleType) / count.cast(DoubleType)) > lit(MeanTolerance)) ||
      (count === lit(0L) && mean =!= lit(0.0))

  /** The `M_r` work-id list must be sorted, distinct, inside the cap, non-empty exactly when
    * `M_r > 0`, and truncated exactly when it is full.
    */
  private def maxWorkIdInconsistency(
      max: Column,
      ids: Column,
      truncated: Column,
      limit: Long
  ): Column = {
    val idCount = size(ids)
    idCount > lit(limit) ||
    (max === lit(0L) && idCount > lit(0)) ||
    (max > lit(0L) && idCount === lit(0)) ||
    (truncated && idCount =!= lit(limit)) ||
    ids =!= array_sort(ids) ||
    size(array_distinct(ids)) =!= idCount
  }

  /** One row per row of the node table, no duplicate, no stranger, and the same status. */
  private def populationChecks(rows: DataFrame, tables: CanonicalTables): Map[String, Long] = {
    val nodeTable: DataFrame = tables.researcherNodes
      .select(
        col("identityId").as("nodeId"),
        col("identityStatus").as("nodeStatus")
      )
    val nodeCount = nodeTable.count()
    val rowCount = rows.count()
    val missing = nodeTable
      .select(col("nodeId"))
      .join(
        rows.select(col("researcherId").as("rowId")),
        col("nodeId") === col("rowId"),
        "left_anti"
      )
      .count()
    val unknown = rows
      .select(col("researcherId"))
      .join(nodeTable, col("researcherId") === col("nodeId"), "left_anti")
      .count()
    val duplicated = rows
      .groupBy(col("researcherId"))
      .count()
      .filter(col("count") > lit(1L))
      .count()
    val statusMismatch = rows
      .join(nodeTable, col("researcherId") === col("nodeId"), "inner")
      .filter(col("identityStatus") =!= col("nodeStatus"))
      .count()

    Map(
      "metric-row-count-mismatch" -> (if (rowCount == nodeCount) 0L else 1L),
      "metric-row-missing" -> missing,
      "metric-row-unknown-node" -> unknown,
      "metric-row-duplicated" -> duplicated,
      "metric-identity-status-node-mismatch" -> statusMismatch
    )
  }

  /** `P_r` equals the node's in-window work count, measured on the work-fact frame. */
  private def factChecks(
      rows: DataFrame,
      facts: DataFrame,
      authoredFactsWithUnknownNode: Long
  ): Map[String, Long] = {
    val factCounts: DataFrame = facts
      .groupBy(col("researcherId"))
      .agg(
        count(lit(1L)).as("factsAll"),
        sum(
          when(col("identityStatus") === lit(IdentityStatus.Resolved), lit(1L)).otherwise(lit(0L))
        ).as("factsResolved")
      )
    val joined = rows.join(factCounts, Seq("researcherId"), "left")
    val isResolved: Column = col("identityStatus") === lit(IdentityStatus.Resolved)

    val disagree = joined
      .filter(
        col("publicationCountIncludingProvisional") =!= coalesce(col("factsAll"), lit(0L)) ||
          (isResolved &&
            col("publicationCountResolvedOnly") =!= coalesce(col("factsResolved"), lit(0L)))
      )
      .count()
    val belowOne = joined
      .filter(
        coalesce(col("factsAll"), lit(0L)) > lit(0L) &&
          col("publicationCountIncludingProvisional") < lit(1L)
      )
      .count()

    Map(
      "metric-publication-count-disagrees-with-facts" -> disagree,
      "metric-publication-count-below-one" -> belowOne,
      "metric-authored-facts-with-unknown-node" -> authoredFactsWithUnknownNode
    )
  }

  /** `C_r` and `W_r` as the edge table implies them, compared per node. */
  private def edgeChecks(rows: DataFrame, graph: CoauthorshipGraph): Map[String, Long] = {
    val edges: DataFrame = graph.edges.select(
      col("researcherA"),
      col("researcherB"),
      col("identityProvenance"),
      col("jointPublicationCount")
    )
    val perNode: DataFrame = edges
      .select(
        col("researcherA").as("researcherId"),
        col("researcherB").as("coauthorId"),
        col("identityProvenance"),
        col("jointPublicationCount")
      )
      .union(
        edges.select(
          col("researcherB").as("researcherId"),
          col("researcherA").as("coauthorId"),
          col("identityProvenance"),
          col("jointPublicationCount")
        )
      )
    val edgeAgg: DataFrame = perNode
      .groupBy(col("researcherId"))
      .agg(
        countDistinct(col("coauthorId")).as("edgeDistinctAll"),
        sum(col("jointPublicationCount")).as("edgeWeightAll"),
        countDistinct(
          when(
            col("identityProvenance") === lit(IdentityProvenance.Resolved),
            col("coauthorId")
          )
        ).as("edgeDistinctResolved"),
        sum(
          when(
            col("identityProvenance") === lit(IdentityProvenance.Resolved),
            col("jointPublicationCount")
          ).otherwise(lit(0L))
        ).as("edgeWeightResolved")
      )
    val joined = rows.join(edgeAgg, Seq("researcherId"), "left")
    val isResolved: Column = col("identityStatus") === lit(IdentityStatus.Resolved)

    val coauthorMismatch = joined
      .filter(
        col("distinctCoauthorCountIncludingProvisional") =!=
          coalesce(col("edgeDistinctAll"), lit(0L)) ||
          (isResolved &&
            col("distinctCoauthorCountResolvedOnly") =!=
            coalesce(col("edgeDistinctResolved"), lit(0L)))
      )
      .count()
    val weightMismatch = joined
      .filter(
        col("weightedDegreeIncludingProvisional") =!= coalesce(col("edgeWeightAll"), lit(0L)) ||
          (isResolved &&
            col("weightedDegreeResolvedOnly") =!= coalesce(col("edgeWeightResolved"), lit(0L)))
      )
      .count()

    Map(
      "metric-distinct-coauthors-differ-from-edge-table" -> coauthorMismatch,
      "metric-weighted-degree-differs-from-edge-table" -> weightMismatch
    )
  }

  /** Every work id behind `M_r` is an in-window work of that node whose scope coauthor count is
    * exactly `M_r`.
    */
  private def maxWorkChecks(rows: DataFrame, facts: DataFrame): Map[String, Long] = {
    val perNodeWork: DataFrame = NodeWorkFacts
      .perNodeWork(facts)
      .select(
        col("researcherId"),
        col("workId"),
        col("coauthorsAll"),
        col("coauthorsResolvedOnly")
      )

    val allExploded: DataFrame = rows
      .select(
        col("researcherId"),
        explode(col("maxCoauthorsWorkIdsIncludingProvisional")).as("workId"),
        col("maxCoauthorsOnOneWorkIncludingProvisional").as("claimedMax")
      )
    val allJoined =
      allExploded.join(perNodeWork, Seq("researcherId", "workId"), "left")
    val allMissing = allJoined.filter(col("coauthorsAll").isNull).count()
    val allMismatch = allJoined
      .filter(col("coauthorsAll").isNotNull && col("coauthorsAll") =!= col("claimedMax"))
      .count()

    val resolvedExploded: DataFrame = rows
      .select(
        col("researcherId"),
        explode(col("maxCoauthorsWorkIdsResolvedOnly")).as("workId"),
        col("maxCoauthorsOnOneWorkResolvedOnly").as("claimedMax")
      )
    val resolvedJoined =
      resolvedExploded.join(perNodeWork, Seq("researcherId", "workId"), "left")
    val resolvedMissing = resolvedJoined.filter(col("coauthorsResolvedOnly").isNull).count()
    val resolvedMismatch = resolvedJoined
      .filter(
        col("coauthorsResolvedOnly").isNotNull &&
          col("coauthorsResolvedOnly") =!= col("claimedMax")
      )
      .count()

    Map(
      "metric-max-work-id-not-an-in-window-work" -> (allMissing + resolvedMissing),
      "metric-max-work-id-count-mismatch" -> (allMismatch + resolvedMismatch)
    )
  }

  /** The counters' identities and the S1/S2 counter cross-checks. */
  private def counterChecks(
      metrics: ResearcherMetrics,
      tables: CanonicalTables,
      graph: CoauthorshipGraph
  ): Map[String, Long] = {
    val counters = metrics.counters
    val s1Mismatch = Vector(
      counters.resolvedResearcherNodes -> tables.counters.resolvedResearcherNodes,
      counters.provisionalResearcherNodes -> tables.counters.provisionalNodesCreated,
      counters.researcherNodes -> tables.counters.researcherNodes
    ).count(entry => entry._1 != entry._2)
    val s2Mismatch = Vector(
      counters.edgesConsidered -> graph.counters.pairsEmitted,
      counters.edgesResolvedOnly -> graph.counters.pairsEmittedResolvedOnly,
      counters.edgesWithProvisional ->
        (graph.counters.pairsEmittedProvisionalOnly + graph.counters.pairsEmittedMixed)
    ).count(entry => entry._1 != entry._2)

    Map(
      "metric-s1-node-count-mismatch" -> s1Mismatch.toLong,
      "metric-s2-edge-count-mismatch" -> s2Mismatch.toLong,
      "metric-counter-reconciliation-failure" -> (if (counters.reconciles) 0L else 1L)
    )
  }

  /** Evaluate every predicate in one aggregated pass and read the counts with `take(1)`. */
  private def evaluate(
      rows: DataFrame,
      predicates: Vector[(String, Column)]
  ): Map[String, Long] = {
    require(predicates.nonEmpty, "evaluate needs at least one predicate")
    val aliased = predicates.zipWithIndex.map { case (entry, index) =>
      sum(when(entry._2, lit(1L)).otherwise(lit(0L))).as("v" + index.toString)
    }
    val result = rows.agg(aliased.head, aliased.tail: _*).take(1)
    if (result.isEmpty) predicates.map(entry => entry._1 -> 0L).toMap
    else {
      predicates.zipWithIndex.map { case (entry, index) =>
        val value = result.head.get(index)
        val count = value match {
          case null => 0L
          case number: java.lang.Number => number.longValue()
          case other =>
            throw new IllegalStateException(
              "metric check " + entry._1 + " is not numeric: " + other.getClass.getName
            )
        }
        entry._1 -> count
      }.toMap
    }
  }
}
