package dev.scholarchain.spark.paths

/** Everything one identity scope's bounded path-query build counted, with the identities it must
  * satisfy.
  *
  * **Every counter is measured.** No counter is the subtraction of two others: each outcome class
  * is counted by its own predicate over the result rows, the query count is counted on the
  * submitted pair set, and the search facts are read from the plan itself. A mis-classified row
  * breaks one of [[identities]] instead of being absorbed into a report — for the identities that
  * carry a measurement on the scope; see that method for exactly which identity is complementary,
  * which is cross-frame, and what none of them can catch.
  *
  * The counters are per **query pair**, not per researcher; a path count is not a person count, and
  * no figure here may be read as a collaboration or a researcher-level connection.
  *
  * @param scope
  *   `resolved-only` or `including-provisional`
  * @param queriesSubmitted
  *   distinct query keys presented to the build
  * @param queriesAnswered
  *   result rows written; must equal [[queriesSubmitted]], because no pair is dropped
  * @param foundCount
  *   rows with `outcome = FOUND`
  * @param selfCount
  *   rows with `outcome = SELF`
  * @param unreachableCount
  *   rows with `outcome = UNREACHABLE`, including the ones cut off by the depth bound
  * @param unknownEndpointCount
  *   rows with `outcome = UNKNOWN_ENDPOINT`
  * @param ambiguousEndpointCount
  *   rows with `outcome = AMBIGUOUS_ENDPOINT`
  * @param depthLimitReachedCount
  *   rows with `depthLimitReached = true`. These are `UNREACHABLE` rows that state a cut-off, not a
  *   proof of disconnection; in a scope whose component diameters exceed the bound this counter is
  *   non-zero and the report must say so
  * @param provisionalPathCount
  *   `FOUND` rows whose path visits at least one provisional node. Every one of them is a path
  *   through disputed mentions and is never a verified researcher-level connection. In
  *   `resolved-only` this is structurally `0`
  * @param pathLengthSum
  *   sum of `pathLength` over `FOUND` rows; `SELF` rows contribute `0` by definition
  * @param pathLengthMax
  *   the largest `pathLength` among `FOUND` rows, `0` when there is none
  * @param searchedQueries
  *   query pairs that entered the distributed search: both endpoints present, unambiguous and
  *   distinct
  * @param searchDepthsExecuted
  *   how many BFS depth levels the plan executed; at most [[maxSearchDepth]]
  * @param maxSearchDepth
  *   the configured hop bound
  * @param partitionCount
  *   the configured output partition count
  * @param outputPartitionCount
  *   partitions of the result table, measured on the frame
  * @param diameterSampleSize
  *   the configured per-component sample size; `0` means the estimate is disabled
  * @param diameterSeed
  *   the configured sample seed
  * @param diameterComponentsEstimated
  *   component rows in the diameter estimate table
  * @param diameterExhaustiveComponents
  *   diameter rows whose sample covered every member, so the value is exact for that component
  * @param diameterEstimatedComponents
  *   diameter rows whose sample was smaller than the component, so the value is an estimate
  * @param diameterMaxEstimate
  *   the largest per-component estimate, `0` when nothing was estimated
  * @param diameterDepthLimitReached
  *   diameter rows whose search hit the depth bound, so their eccentricity is a lower bound only
  * @param nodesInScope
  *   rows in the scope's node population (per **distinct** id)
  * @param adjacencyRows
  *   directed adjacency rows of the scope
  * @param windowStartYear
  *   inclusive lower bound actually used
  * @param windowEndYear
  *   inclusive upper bound actually used
  * @param policyVersion
  *   the path policy that produced the rows
  * @param outcomeRule
  *   the classification rule, copied from [[PathOutcomes.Rule]]
  * @param tieBreakRule
  *   the deterministic-path rule, copied from [[BoundedPathSearch.TieBreakRule]]
  */
final case class PathCounters(
    scope: String,
    queriesSubmitted: Long,
    queriesAnswered: Long,
    foundCount: Long,
    selfCount: Long,
    unreachableCount: Long,
    unknownEndpointCount: Long,
    ambiguousEndpointCount: Long,
    depthLimitReachedCount: Long,
    provisionalPathCount: Long,
    pathLengthSum: Long,
    pathLengthMax: Long,
    searchedQueries: Long,
    searchDepthsExecuted: Int,
    maxSearchDepth: Int,
    partitionCount: Int,
    outputPartitionCount: Int,
    diameterSampleSize: Int,
    diameterSeed: Long,
    diameterComponentsEstimated: Long,
    diameterExhaustiveComponents: Long,
    diameterEstimatedComponents: Long,
    diameterMaxEstimate: Int,
    diameterDepthLimitReached: Long,
    nodesInScope: Long,
    adjacencyRows: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    policyVersion: String,
    outcomeRule: String,
    tieBreakRule: String
) {

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "adjacency-rows" -> adjacencyRows,
      "ambiguous-endpoint" -> ambiguousEndpointCount,
      "depth-limit-reached" -> depthLimitReachedCount,
      "diameter-components-estimated" -> diameterComponentsEstimated,
      "diameter-depth-limit-reached" -> diameterDepthLimitReached,
      "diameter-estimated-components" -> diameterEstimatedComponents,
      "diameter-exhaustive-components" -> diameterExhaustiveComponents,
      "diameter-max-estimate" -> diameterMaxEstimate.toLong,
      "diameter-sample-seed" -> diameterSeed,
      "diameter-sample-size" -> diameterSampleSize.toLong,
      "found" -> foundCount,
      "max-search-depth" -> maxSearchDepth.toLong,
      "nodes-in-scope" -> nodesInScope,
      "output-partitions" -> outputPartitionCount.toLong,
      "path-length-max" -> pathLengthMax,
      "path-length-sum" -> pathLengthSum,
      "provisional-path" -> provisionalPathCount,
      "queries-answered" -> queriesAnswered,
      "queries-submitted" -> queriesSubmitted,
      "requested-partitions" -> partitionCount.toLong,
      "search-depths-executed" -> searchDepthsExecuted.toLong,
      "searched-queries" -> searchedQueries,
      "self" -> selfCount,
      "unknown-endpoint" -> unknownEndpointCount,
      "unreachable" -> unreachableCount,
      "window-end-year" -> windowEndYear.toLong,
      "window-start-year" -> windowStartYear.toLong
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs plus the scope, rules and policy, for evidence
    * files.
    */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ") +
      " scope=\"" + scope + "\" outcome-rule=\"" + outcomeRule + "\" tie-break=\"" +
      tieBreakRule + "\" path-policy-version=\"" + policyVersion + "\""

  /** The identities, each as `(name, left, right)`.
    *
    * As with the component and metrics counters, none of these is a second independent measurement:
    * each is one of
    *
    *   - **(a) complementary partition of one frame** — `queries-answered = found + self +
    *     unreachable + unknown-endpoint + ambiguous-endpoint` (every result row carries exactly one
    *     outcome of the closed set, counted by its own predicate on the result frame),
    *     `diameter-components-estimated = exhaustive + estimated` (every diameter row's sample is
    *     either the whole component or a strict subset, counted by its own predicate), and
    *     `searched-queries = found + unreachable`. The last one is **not** a theorem-derived
    *     cross-frame measurement: its left side is `searchable.count()`, where `searchable` is
    *     `classified.filter(needsSearch)` — by construction the complement of `SELF ∪ UNKNOWN ∪
    *     AMBIGUOUS ∪ {anything ambiguous or identical}` on the submitted frame. It therefore
    *     restates [[PathOutcomes.classify]] rather than measuring the BFS independently.
    *   - **(b) theorem-derived but cross-frame** — `queries-submitted = queries-answered` (one
    *     result per submitted pair; the two sides are counted on two different frames).
    *   - **(c)-style scope-conditional invariant, not an identity between two measurements** —
    *     `provisional-path-in-resolved-only = 0` is only meaningful in `resolved-only`, where the
    *     population contains no provisional node by construction. In `including-provisional` its
    *     left side is forced to `0L`, so it is the vacuous `0 = 0`: it is labelled and skipped
    *     rather than counted as a passing measurement.
    *
    * There is no **(c) genuinely independent** identity. What the identities **can** catch is a
    * plan that queried a different number of pairs than the result rows report, a row whose outcome
    * is outside the closed set, a pair answered twice, a pair not answered at all, a `FOUND` row
    * without a path, a `SELF` row whose path is not the single id, and a `provisional-path` count
    * above zero in `resolved-only`. What they **cannot** catch is a wrong BFS that is wrong
    * consistently in the builder and the checker, nor a **mis-classified outcome** or a **wrong
    * per-query `pathLength`**: `searched-queries = found + unreachable` reconciles as soon as the
    * builder's own classification is self-consistent, even if that classification is wrong (this is
    * how the identity fired at `s5-local-001/s5-spec-run-12.txt` — it caught a builder
    * misclassification, not a BFS defect). A wrong per-query distance is caught by
    * `path-length-disagrees-with-array`, and exact distances are asserted on hand-checkable graphs
    * in the suite.
    */
  def identities: Vector[(String, Long, Long)] =
    Vector(
      (
        "queries-answered = found + self + unreachable + unknown-endpoint + ambiguous-endpoint",
        queriesAnswered,
        foundCount + selfCount + unreachableCount + unknownEndpointCount + ambiguousEndpointCount
      ),
      (
        "queries-submitted = queries-answered",
        queriesSubmitted,
        queriesAnswered
      ),
      (
        "searched-queries = found + unreachable",
        searchedQueries,
        foundCount + unreachableCount
      ),
      (
        // Only evaluated in `resolved-only`, where a provisional path would be a real defect. In
        // `including-provisional` the identity is vacuous by construction (`0 = 0`); it is kept in
        // the list so both scopes render the same shape, but it is excluded from reconciliation
        // there rather than reported as a passing measurement.
        "provisional-path-in-resolved-only = 0",
        if (scope == dev.scholarchain.spark.metrics.IdentityScope.ResolvedOnly)
          provisionalPathCount
        else 0L,
        0L
      ),
      (
        "diameter-components-estimated = exhaustive + estimated",
        diameterComponentsEstimated,
        diameterExhaustiveComponents + diameterEstimatedComponents
      )
    )

  /** The identities that carry a measurement on **this** scope. In `including-provisional` the
    * provisional-path identity is the vacuous `0 = 0` and is excluded, so it is never cited as
    * evidence that a scope was checked.
    */
  private def applicableIdentities: Vector[(String, Long, Long)] =
    if (scope == dev.scholarchain.spark.metrics.IdentityScope.ResolvedOnly) identities
    else identities.filterNot(entry => entry._1.startsWith("provisional-path-in-resolved-only"))

  /** One line per identity that does not hold. Empty when every identity holds. */
  def reconciliationFailures: Vector[String] =
    applicableIdentities.collect {
      case (name, left, right) if left != right =>
        name + ": " + left.toString + " != " + right.toString
    }

  /** True when every identity holds on the measured values. */
  def reconciles: Boolean = reconciliationFailures.isEmpty

  /** Fail loudly when an identity does not hold.
    *
    * [[PathQueryBuilder.build]] calls this before it returns, so a broken classification can never
    * be returned as a successful build and absorbed by a later report.
    */
  def requireReconciled(): Unit =
    if (!reconciles) {
      throw new IllegalStateException(
        "path-query counters do not reconcile for scope " + scope + ": " +
          reconciliationFailures.mkString("; ") + " [" + asMap.mkString(" ") + "]"
      )
    }
}
