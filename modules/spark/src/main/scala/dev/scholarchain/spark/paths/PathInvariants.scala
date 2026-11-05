package dev.scholarchain.spark.paths

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.element_at
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.size

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** Integrity checks over one scope's bounded-path output.
  *
  * A path is a stronger claim than a count, so these checks are about **internal consistency of
  * each row** as well as of the table. The prose groups the seventeen [[CheckNames]] entries into
  * six families; the entry count, not this list, is authoritative:
  *
  *   - **Coverage of the query set** (`path-row-count-mismatch`, `path-query-row-duplicated`,
  *     `path-query-row-missing`) — one row per submitted pair, no pair answered twice, no submitted
  *     pair missing. This is what makes "a pair is never silently dropped" a tested fact rather
  *     than a promise.
  *   - **Outcome validity** (`path-outcome-invalid`) — every row's `outcome` is a member of the
  *     closed [[PathOutcome]] set. A sixth value cannot be written and, if one were, the job fails
  *     here.
  *   - **Reachability coherence** (`path-found-without-path`, `path-refusal-with-path`,
  *     `path-self-shape-mismatch`, `path-found-endpoint-mismatch`,
  *     `path-length-disagrees-with-array`) — `FOUND`/`SELF` carry a path and a distance; every
  *     other outcome carries `null` for both; `SELF` is exactly `pathLength = 0` with
  *     `path = [sourceId]`, and its endpoints are equal; `FOUND` has distinct endpoints and
  *     `pathLength = size(path) - 1` with the path starting at the source and ending at the target.
  *   - **Tentative paths are labelled** (`path-provisional-flag-mismatch`,
  *     `path-resolved-only-provisional-node`) — a `FOUND` path with `pathProvisionalNodeCount > 0`
  *     is flagged `pathProvisionallyConnected`, and in `resolved-only` no row may carry a
  *     provisional path node at all (that scope's population has none).
  *   - **Stamps, scope purity and the search bound** (`path-scope-mismatch`,
  *     `path-window-mismatch`, `path-policy-version-mismatch`, `path-search-depth-exceeds-bound`) —
  *     every row carries this scope, this window and this policy. `searchDepth` is a **plan-level**
  *     stamp repeated on every row, so the bound check below states exactly what it can catch (a
  *     plan that ran deeper than configured, or a stamp disagreeing with the plan's own counters)
  *     and cannot catch anything per-query: a wrong per-query distance is caught by
  *     `path-length-disagrees-with-array`, and a cut-off is stated by `depthLimitReached`, not by
  *     this column.
  *   - **Counter reconciliation and the diameter table** (`diameter-outcome-invalid`,
  *     `path-counter-reconciliation-failure`) — the counters' own identities, enforced by the job,
  *     and the diameter rows' stamps, exhaustiveness flag and impossibility bounds.
  *
  * Every check is one distributed count or one comparison of two measured values. The only driver
  * reads are `take(1)` over single-row aggregates. No path set is collected.
  */
object PathInvariants {

  /** The checks, in the order they are reported. */
  val CheckNames: Vector[String] = Vector(
    "path-row-count-mismatch",
    "path-query-row-duplicated",
    "path-query-row-missing",
    "path-outcome-invalid",
    "path-found-without-path",
    "path-refusal-with-path",
    "path-self-shape-mismatch",
    "path-found-endpoint-mismatch",
    "path-length-disagrees-with-array",
    "path-provisional-flag-mismatch",
    "path-resolved-only-provisional-node",
    "path-scope-mismatch",
    "path-window-mismatch",
    "path-policy-version-mismatch",
    "path-search-depth-exceeds-bound",
    "diameter-outcome-invalid",
    "path-counter-reconciliation-failure"
  )

  /** The outcome of a validation pass: one violation count per check, in report order. */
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

  /** Check one scope's output against the tables it was built from.
    *
    * @param scoped
    *   the scope's result, diameter and coverage frames with its counters
    * @param tables
    *   the canonical tables, for the submitted pair set and the provisional node population
    * @param graph
    *   the coauthorship graph, for the scope's edge count
    * @param queries
    *   the submitted pairs, so a missing answer is visible
    */
  def check(
      scoped: ScopedPaths,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      queries: DataFrame
  ): Result = {
    val results = scoped.results
    val scope = scoped.scope
    val resolvedOnlyScope = scope == IdentityScope.ResolvedOnly

    val submittedDistinct = queries.select(col("queryKey")).distinct().count()
    val answeredKeys = results.select(col("queryKey"))
    val rowCount = results.count()
    val distinctAnswered = answeredKeys.distinct().count()
    val duplicated =
      answeredKeys
        .groupBy(col("queryKey"))
        .agg(count(lit(1L)).as("n"))
        .filter(col("n") > lit(1L))
        .count()
    val missing = queries
      .select(col("queryKey"))
      .distinct()
      .join(answeredKeys.distinct(), Seq("queryKey"), "left_anti")
      .count()

    val invalidOutcome =
      results.filter(!col("outcome").isin(PathOutcomes.values: _*)).count()

    val reachability = PathOutcomes.reachabilityValues
    val foundWithoutPath = results
      .filter(
        col("outcome").isin(reachability: _*) &&
          (col("path").isNull || col("pathLength").isNull)
      )
      .count()
    val refusalWithPath = results
      .filter(
        !col("outcome").isin(reachability: _*) &&
          (col("path").isNotNull || col("pathLength").isNotNull)
      )
      .count()

    val selfShape = results
      .filter(col("outcome") === lit(PathOutcome.Self))
      .filter(
        col("sourceId") =!= col("targetId") ||
          col("pathLength") =!= lit(0) ||
          size(col("path")) =!= lit(1) ||
          col("path").getItem(0) =!= col("sourceId")
      )
      .count()

    val foundEndpointMismatch = results
      .filter(col("outcome") === lit(PathOutcome.Found))
      .filter(
        col("sourceId") === col("targetId") ||
          col("path").getItem(0) =!= col("sourceId") ||
          // `element_at` accepts a column index, which `getItem` does not; Spark's array index is
          // 0-based, so the last element of a path of length L + 1 is at index L.
          element_at(col("path"), size(col("path"))) =!= col("targetId")
      )
      .count()

    val lengthDisagrees = results
      .filter(col("path").isNotNull)
      .filter(col("pathLength") =!= size(col("path")) - lit(1))
      .count()

    val provisionalFlagMismatch = results
      .filter(
        col("pathProvisionallyConnected") =!= (col("pathProvisionalNodeCount") > lit(0L))
      )
      .count()

    val resolvedOnlyProvisionalNode =
      if (resolvedOnlyScope) {
        val provisionalIds = tables.researcherNodes
          .filter(col("identityStatus") === lit(IdentityStatus.Provisional))
          .select(col("identityId").as("provisionalId"))
        results
          .filter(col("path").isNotNull)
          .select(
            org.apache.spark.sql.functions.explode(col("path")).as("pathNode")
          )
          .join(provisionalIds, col("pathNode") === col("provisionalId"))
          .count()
      } else 0L

    val scopeMismatch = results.filter(col("identityScope") =!= lit(scope)).count()
    val windowMismatch = results
      .filter(
        col("windowStartYear") =!= lit(scoped.window.startYear) ||
          col("windowEndYear") =!= lit(scoped.window.endYear)
      )
      .count()
    val policyMismatch =
      results.filter(col("policyVersion") =!= lit(PathQueryBuilder.PolicyVersion)).count()
    // `searchDepth` is a plan-level stamp repeated on every row, so its meaningful checks are
    // plan-level facts (the plan's counter must not exceed the bound) plus a row-level stamp
    // disagreement (a row whose stamp differs from the plan's own counter, which a corrupt build
    // could produce). It is not, and cannot be, a per-query distance check.
    val planDepths = scoped.counters.searchDepthsExecuted
    val depthExceeded =
      (if (planDepths > scoped.counters.maxSearchDepth) 1L else 0L) +
        results.filter(col("searchDepth") =!= lit(planDepths)).count()

    val diameterOutcomeInvalid = diameterChecks(scoped)
    val reconciliation = if (scoped.counters.reconciles) 0L else 1L

    assemble(
      CheckNames,
      Vector(
        "path-row-count-mismatch" ->
          (if (rowCount == scoped.counters.queriesAnswered) 0L else 1L),
        "path-query-row-duplicated" -> duplicated,
        "path-query-row-missing" -> missing,
        "path-outcome-invalid" -> invalidOutcome,
        "path-found-without-path" -> foundWithoutPath,
        "path-refusal-with-path" -> refusalWithPath,
        "path-self-shape-mismatch" -> selfShape,
        "path-found-endpoint-mismatch" -> foundEndpointMismatch,
        "path-length-disagrees-with-array" -> lengthDisagrees,
        "path-provisional-flag-mismatch" -> provisionalFlagMismatch,
        "path-resolved-only-provisional-node" -> resolvedOnlyProvisionalNode,
        "path-scope-mismatch" -> scopeMismatch,
        "path-window-mismatch" -> windowMismatch,
        "path-policy-version-mismatch" -> policyMismatch,
        "path-search-depth-exceeds-bound" -> depthExceeded,
        "diameter-outcome-invalid" -> diameterOutcomeInvalid,
        "path-counter-reconciliation-failure" -> reconciliation
      )
    )
  }

  /** A diameter row is invalid when its scope, window or policy stamp is wrong, its estimate
    * exceeds its own sample size, or its exhaustiveness flag disagrees with the sample it used. The
    * estimate can never exceed `componentSize - 1` (a path visits each member at most once) either.
    */
  private def diameterChecks(scoped: ScopedPaths): Long = {
    val diameters = scoped.diameters
    if (diameters.columns.isEmpty || !diameters.columns.contains("componentId")) 0L
    else {
      val stampMismatch = diameters
        .filter(
          col("identityScope") =!= lit(scoped.scope) ||
            col("windowStartYear") =!= lit(scoped.window.startYear) ||
            col("windowEndYear") =!= lit(scoped.window.endYear) ||
            col("policyVersion") =!= lit(PathQueryBuilder.PolicyVersion)
        )
        .count()
      val flagMismatch = diameters
        .filter(col("exhaustive") =!= (col("sampleSizeUsed") >= col("componentSize")))
        .count()
      val impossible = diameters
        .filter(
          col("diameterEstimate") < lit(0) ||
            col("diameterEstimate") > (col("componentSize") - lit(1L)) ||
            col("sampleSizeUsed") > col("componentSize")
        )
        .count()
      stampMismatch + flagMismatch + impossible
    }
  }

  /** Build a result and refuse to return one whose check set is not the declared closed set. */
  private def assemble(names: Vector[String], computed: Vector[(String, Long)]): Result = {
    val byName = computed.toMap
    val unnamed = byName.keySet.diff(names.toSet)
    if (unnamed.nonEmpty) {
      throw new IllegalStateException(
        "path checks without a declared name: " + unnamed.toVector.sorted.mkString(", ")
      )
    }
    val uncomputed = names.toSet.diff(byName.keySet)
    if (uncomputed.nonEmpty) {
      throw new IllegalStateException(
        "declared path checks that are never computed: " + uncomputed.toVector.sorted.mkString(", ")
      )
    }
    Result(names.map(name => name -> byName.getOrElse(name, 0L)))
  }
}
