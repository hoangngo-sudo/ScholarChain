package dev.scholarchain.spark.paths

/** The **closed set** of outcomes a bounded shortest-path query row may carry.
  *
  * A query is a pair of researcher ids. Every pair the caller submits produces exactly one result
  * row, and that row's `outcome` is one of the values below. A pair is therefore never silently
  * dropped: an unknown id, a self-pair, a path that exists and a pair in two different components
  * are four distinguishable answers, not one "no result".
  *
  * The set is closed in the [[PathOutcomes.isDefined]] sense: a reader that sees a value outside it
  * reports the value, it never guesses which outcome was meant.
  *
  * | value                | meaning                                                                                                                                      |
  * |:---------------------|:---------------------------------------------------------------------------------------------------------------------------------------------|
  * | `FOUND`              | a shortest path exists inside the query's [[PathScope]]; `pathLength` and `path` are set                                                     |
  * | `SELF`               | the two endpoints are the **same** id; `pathLength = 0` and `path = [id]`                                                                    |
  * | `UNREACHABLE`        | both endpoints are in the scope's node population, but no path connects them (different components, or one of them is an isolated singleton) |
  * | `UNKNOWN_ENDPOINT`   | at least one endpoint is not in the scope's node population                                                                                  |
  * | `AMBIGUOUS_ENDPOINT` | an endpoint id is **doubly** assigned in the node population (two nodes with one id), so "the node with that id" is not defined              |
  *
  * **A `FOUND` path is a path in the named scope, and nothing more.**
  *
  *   - In `resolved-only` every node on the path is a Phase 5 identity claim: the path states
  *     connectivity between claims the Phase 5 record made, in this window's coauthorship graph.
  *   - In `including-provisional` a `FOUND` path may pass through a `provisional` node. A
  *     provisional node is **a disputed mention**, never a verified distinct researcher. A path
  *     through one is a path through a disputed mention, and it is **never** a verified
  *     researcher-level connection. The row therefore carries `pathProvisionallyConnected` and
  *     `pathProvisionalNodeCount` so a consumer cannot present such a path without saying so.
  *
  * These are plain `val`s in an `object`, not a Scala 3 `enum`, because `sparkAnalytics` is Scala
  * 2.12.21 only. The ordering of [[PathOutcomes.values]] is fixed because it is written into
  * counters and reports.
  */
object PathOutcome {

  /** A shortest path was found inside the scope's graph. */
  val Found: String = "FOUND"

  /** The two endpoints are one and the same id. */
  val Self: String = "SELF"

  /** Both endpoints exist in the scope, but no path connects them. */
  val Unreachable: String = "UNREACHABLE"

  /** At least one endpoint is absent from the scope's node population. */
  val UnknownEndpoint: String = "UNKNOWN_ENDPOINT"

  /** An endpoint id names more than one node of the population, so the query is undefined. */
  val AmbiguousEndpoint: String = "AMBIGUOUS_ENDPOINT"
}

/** The closed set of outcome values, with the classification rule applied in one place.
  *
  * [[classify]] is **the** definition of the outcome of a query against a resolved pair of scope
  * nodes and a distance: `PathOutcomes.Rule`, the offline tests and the coverage text obtain the
  * value from it (review-finding MINOR-2 of the S2 round, applied here).
  *
  * **The builder and the invariants do not call [[classify]].** [[PathQueryBuilder]] assigns each
  * row's `outcome` with a Spark `when` chain over its own columns (it must: classification there is
  * a column expression over a distributed frame, not a per-row Scala call), and [[PathInvariants]]
  * checks membership in [[values]] rather than re-deriving the value. That `when` chain is
  * therefore an **independently maintained restatement** of the precedence
  * `AMBIGUOUS > UNKNOWN > SELF > FOUND > UNREACHABLE`, and it calls `classify` for nothing; the two
  * agree today, and the suite's precedence tests (`AMBIGUOUS_ENDPOINT` winning over
  * `UNKNOWN_ENDPOINT` and `SELF`) exercise the builder's chain against the rule. A change to one
  * branch without the other is a defect this file cannot prevent, only document — which is why
  * [[Rule]] is written once and the tests assert the builder's behaviour, not the string.
  */
object PathOutcomes {

  /** Every outcome, in a fixed order, so counters and reports are deterministic. */
  val values: Vector[String] =
    Vector(
      PathOutcome.Found,
      PathOutcome.Self,
      PathOutcome.Unreachable,
      PathOutcome.UnknownEndpoint,
      PathOutcome.AmbiguousEndpoint
    )

  /** The outcomes that assert a reachability fact inside the scope; every other value is a refusal
    * or a non-answer and must carry a `null` distance.
    */
  val reachabilityValues: Vector[String] =
    Vector(PathOutcome.Found, PathOutcome.Self)

  /** True when `value` is one of [[values]]; a caller that sees `false` reports, it never guesses.
    */
  def isDefined(value: String): Boolean = value != null && values.contains(value)

  /** True when an outcome asserts reachability, and therefore must carry a distance. */
  def isReachability(value: String): Boolean = reachabilityValues.contains(value)

  /** **The** outcome rule, in the order it is applied.
    *
    * @param sourcePresent
    *   the source id occurs in the scope's node population
    * @param targetPresent
    *   the target id occurs in the scope's node population
    * @param ambiguous
    *   the source or the target id occurs **more than once** in the population
    * @param identical
    *   the source and target ids are the same string
    * @param reachable
    *   the bounded search found the target from the source. Only consulted when both endpoints are
    *   present, unambiguous and distinct
    * @return
    *   one of [[values]]: `AMBIGUOUS_ENDPOINT`, `UNKNOWN_ENDPOINT`, `SELF`, `FOUND` or
    *   `UNREACHABLE`, in that precedence
    */
  def classify(
      sourcePresent: Boolean,
      targetPresent: Boolean,
      ambiguous: Boolean,
      identical: Boolean,
      reachable: Boolean
  ): String =
    if (ambiguous) PathOutcome.AmbiguousEndpoint
    else if (!sourcePresent || !targetPresent) PathOutcome.UnknownEndpoint
    else if (identical) PathOutcome.Self
    else if (reachable) PathOutcome.Found
    else PathOutcome.Unreachable

  /** The classification rule as one sentence, written into counters and reports so it is never
    * restated differently.
    */
  val Rule: String =
    "outcome = AMBIGUOUS_ENDPOINT if either endpoint id names more than one scope node; else " +
      "UNKNOWN_ENDPOINT if either endpoint id is absent from the scope's node population; else " +
      "SELF if the endpoints are the same id (pathLength 0, path [id]); else FOUND if the " +
      "bounded search connected them (pathLength, path); else UNREACHABLE. The precedence is " +
      "AMBIGUOUS_ENDPOINT > UNKNOWN_ENDPOINT > SELF > FOUND > UNREACHABLE."
}
