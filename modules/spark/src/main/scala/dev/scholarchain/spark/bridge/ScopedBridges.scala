package dev.scholarchain.spark.bridge

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.community.CommunityScope
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** The bridge output of **one** identity scope, with its counters.
  *
  * A scope is scored from its own membership and its own edge set; it is never derived from the
  * other scope's result. Two scopes have different populations and therefore different degrees,
  * different coefficients and different community pairs.
  *
  * @param window
  *   the inclusive window every row carries
  * @param scope
  *   `resolved-only` or `including-provisional` ([[IdentityScope]])
  * @param bridge
  *   one row per node of the scope, ordered by `researcherId`
  * @param participation
  *   one row per community of the scope, ordered by `communityId`
  * @param communityPairs
  *   one row per distinct pair of communities joined by a bridging edge, ordered by
  *   `(communityLow, communityHigh)`
  * @param scopeEdges
  *   the in-scope edge table the coefficient was scored from, produced by [[CommunityScopeEdges]] —
  *   S6's own scope predicate. Carried so the invariant pass can reconstruct node facts from the
  *   *input* rather than from the scored output, which is what makes those checks falsifiable
  *   (review round 2, MJ-1).
  * @param counters
  *   the measured counts and the identities they must satisfy
  */
final case class ScopedBridges(
    window: GraphWindow,
    scope: String,
    bridge: DataFrame,
    participation: DataFrame,
    communityPairs: DataFrame,
    scopeEdges: DataFrame,
    counters: BridgeCounters
) {

  /** The window- and scope-qualified bridge table name. */
  def bridgeTableName: String =
    ScopedBridges.tableName(ScopedBridges.BridgePrefix, window.label, scope)

  /** The window- and scope-qualified participation table name. */
  def participationTableName: String =
    ScopedBridges.tableName(ScopedBridges.ParticipationPrefix, window.label, scope)

  /** The window- and scope-qualified community-pair table name. */
  def communityPairsTableName: String =
    ScopedBridges.tableName(ScopedBridges.PairPrefix, window.label, scope)
}

object ScopedBridges {

  /** The relation name used in the bridge table name. */
  val BridgePrefix: String = "bridge-scores"

  /** The relation name used in the participation table name. */
  val ParticipationPrefix: String = "bridge-participation"

  /** The relation name used in the community-pair table name. */
  val PairPrefix: String = "bridge-community-pairs"

  /** `<prefix>-<window>-<scope>`, so a table name cannot be read as belonging to another scope. */
  def tableName(prefix: String, windowLabel: String, scope: String): String =
    prefix + "-" + windowLabel + "-" + CommunityScope.require(scope)
}

/** Both identity scopes' bridge output for one window, and the coverage block that qualifies it.
  *
  * @param coverage
  *   exactly one row: the per-scope node and defined-score counts, the threshold, and the measure's
  *   name and stated limitation
  */
final case class BridgeDetection(
    window: GraphWindow,
    resolvedOnly: ScopedBridges,
    includingProvisional: ScopedBridges,
    coverage: DataFrame
) {

  /** Both scopes in [[IdentityScope.values]] order, so a report iterates deterministically. */
  def scopes: Vector[ScopedBridges] = Vector(resolvedOnly, includingProvisional)

  /** One scope by name.
    *
    * @throws IllegalArgumentException
    *   when the name is not a member of [[IdentityScope.values]], because guessing which scope was
    *   meant would silently mix two claims
    */
  def scope(name: String): ScopedBridges =
    scopes.find(entry => entry.scope == name) match {
      case Some(entry) => entry
      case None =>
        throw new IllegalArgumentException(
          "unknown identity scope '" + name + "'; expected one of " +
            IdentityScope.values.mkString(", ")
        )
    }

  /** The one-row coverage table name. */
  def coverageTableName: String =
    BridgeDetection.CoveragePrefix + "_" + window.label

  /** Both scopes' counters in one name-ordered vector, scope-prefixed, for a byte-stable manifest.
    */
  def counterLines: Vector[(String, Long)] =
    scopes
      .flatMap(entry => entry.counters.asMap.map(pair => (entry.scope + ":" + pair._1) -> pair._2))
      .sortBy(entry => entry._1)

  /** Both scopes' counters as sorted `name=value` pairs, for evidence files. */
  def renderCounters: String =
    counterLines.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")

  /** Release every cached table of both scopes, and the coverage block.
    *
    * `BridgeScores` caches four frames per scope — bridge, participation, community pairs and the
    * scope's edge table — **eight across both scopes** — because each is read repeatedly while
    * counters and invariants are measured. Nothing releases them when the build returns, so a
    * caller that holds a `BridgeDetection` also holds those materialisations pinned on the
    * executors, plus the lineage they were derived from.
    *
    * At fixture scale this is irrelevant. At S11/S12, where the export reads these tables and then
    * moves on to the next build, it is not. The correct pattern is to call this **after** the last
    * read and before starting another build. This is a documented S11/S12 obligation and appears in
    * the carried-forward set as part of C2.
    *
    * Non-blocking: `unpersist(false)` marks the blocks collectable and returns immediately, which
    * is what a caller finishing with a build wants.
    */
  def release(): Unit = {
    scopes.foreach { entry =>
      entry.bridge.unpersist(blocking = false)
      entry.participation.unpersist(blocking = false)
      entry.communityPairs.unpersist(blocking = false)
      entry.scopeEdges.unpersist(blocking = false)
    }
    coverage.unpersist(blocking = false)
    ()
  }
}

object BridgeDetection {

  /** The relation name used in the coverage table name. */
  val CoveragePrefix: String = "bridge-coverage"
}
