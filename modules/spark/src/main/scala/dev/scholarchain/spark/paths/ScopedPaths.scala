package dev.scholarchain.spark.paths

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** The bounded shortest-path output of **one** identity scope, with its measured counters.
  *
  * A scope is answered from its own node population and its own edge set by
  * [[PathQueryBuilder.build]]; there is deliberately no merged result table, no combined path count
  * and no scope default. A path in `resolved-only` is a chain of Phase 5 identity claims. A path in
  * `including-provisional` may pass through a **provisional** node, which is a disputed mention and
  * never a verified distinct researcher: such a path is **never** a verified researcher-level
  * connection, and the rows that contain one say so (`pathProvisionallyConnected`).
  *
  * @param window
  *   the inclusive window every row carries
  * @param scope
  *   `resolved-only` or `including-provisional`
  * @param results
  *   one row per submitted pair, range-partitioned by `queryKey` and sorted inside each partition,
  *   so the partitions concatenate into one globally `queryKey`-ordered stream
  * @param diameters
  *   one row per non-empty component, the **estimate** of [[ComponentDiameterEstimate]]; empty when
  *   the configured sample size is zero, which the counters state
  * @param coverage
  *   exactly one row: the coverage source, both scopes' node counts, the measured path counters and
  *   the caveat sentence
  * @param counters
  *   the measured counters and the identities they must satisfy
  */
final case class ScopedPaths(
    window: GraphWindow,
    scope: String,
    results: DataFrame,
    diameters: DataFrame,
    coverage: DataFrame,
    counters: PathCounters
) {

  /** The window- and scope-qualified result table name, for example
    * `shortest-paths_w2000-2026_resolved-only`.
    */
  def resultsTableName: String = ScopedPaths.ResultPrefix + "_" + window.label + "_" + scope

  /** The window- and scope-qualified diameter table name. */
  def diameterTableName: String = ScopedPaths.DiameterPrefix + "_" + window.label + "_" + scope
}

object ScopedPaths {

  /** The relation name used in the result table name. */
  val ResultPrefix: String = "shortest-paths"

  /** The relation name used in the diameter table name. */
  val DiameterPrefix: String = "component-diameter"

  /** The one scope name of a path result, asserted at construction so a table and its rows cannot
    * disagree.
    */
  def requireScope(scope: String): String = {
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException(
        "unknown identity scope '" + scope + "'; expected one of " +
          IdentityScope.values.mkString(", ")
      )
    }
    scope
  }
}

/** The bounded shortest-path output of the job: one [[ScopedPaths]] per requested scope.
  *
  * The job is called once per scope, so this value normally holds exactly one entry. It exists so a
  * caller that prepares a run report for both scopes has one object to iterate, and so that the
  * counter rendering can be scope-prefixed. It does **not** hold a cross-scope path: every row of
  * every result table carries one `identityScope` and was produced from that scope's own graph.
  *
  * @param window
  *   the inclusive window every row carries
  * @param scoped
  *   the computed scopes, in the order they were built (normally one)
  */
final case class PathQueryResult(window: GraphWindow, scoped: Vector[ScopedPaths]) {

  /** One scope by name.
    *
    * @throws IllegalArgumentException
    *   when the scope was not computed, because returning another scope's answer would silently mix
    *   two claims
    */
  def scope(name: String): ScopedPaths =
    scoped.find(entry => entry.scope == name) match {
      case Some(entry) => entry
      case None =>
        throw new IllegalArgumentException(
          "scope '" + name + "' was not computed by this path-query build; computed: " +
            scoped.map(_.scope).mkString(", ")
        )
    }

  /** Every scope's counters, scope-prefixed and name-sorted, for a byte-stable manifest. */
  def counterLines: Vector[(String, Long)] =
    scoped
      .flatMap(entry => entry.counters.asMap.map(pair => (entry.scope + ":" + pair._1) -> pair._2))
      .sortBy(entry => entry._1)

  /** Every scope's counters as sorted `name=value` pairs, for evidence files. */
  def renderCounters: String =
    counterLines.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
}
