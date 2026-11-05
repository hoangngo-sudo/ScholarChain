package dev.scholarchain.spark.community

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** The label-propagation communities of **one** identity scope, with its measured counters.
  *
  * A scope is computed from its own node population and its own edge set by
  * [[LabelPropagationBuilder]]; it is never derived from the other scope's result. The partition is
  * not unique in either scope — label propagation has no canonical partition — so this value
  * carries the rounds that actually ran and the recorded tie-break and relabelling rules, which are
  * what make two runs comparable.
  *
  * @param window
  *   the inclusive window every row carries
  * @param scope
  *   `resolved-only` or `including-provisional` ([[IdentityScope]])
  * @param membership
  *   one row per node of the scope, range-partitioned and sorted by `researcherId`
  * @param communities
  *   one row per community, range-partitioned and sorted by `communityId`
  * @param crossEdges
  *   one row per distinct bridging edge, range-partitioned and sorted by
  *   `(communityLow, communityHigh, researcherA, researcherB)`
  * @param counters
  *   the measured counters and the identities they must satisfy
  * @param iterations
  *   the number of rounds the loop executed **including** the final confirming round that changed
  *   no label, read back from the propagation plan. It is always `<= maxIterations`; a value equal
  *   to the bound with a non-zero final change is an error, not a result
  */
final case class ScopedCommunities(
    window: GraphWindow,
    scope: String,
    membership: DataFrame,
    communities: DataFrame,
    crossEdges: DataFrame,
    counters: CommunityCounters,
    iterations: Int
) {

  /** The window- and scope-qualified membership table name. */
  def membershipTableName: String =
    CommunityScope.tableName(ScopedCommunities.MembershipPrefix, window.label, scope)

  /** The window- and scope-qualified community table name. */
  def communitiesTableName: String =
    CommunityScope.tableName(ScopedCommunities.CommunityPrefix, window.label, scope)

  /** The window- and scope-qualified cross-edge table name. */
  def crossEdgesTableName: String =
    CommunityScope.tableName(ScopedCommunities.CrossEdgePrefix, window.label, scope)
}

object ScopedCommunities {

  /** The relation name used in the membership table name. */
  val MembershipPrefix: String = "community-membership"

  /** The relation name used in the community table name. */
  val CommunityPrefix: String = "communities"

  /** The relation name used in the cross-edge table name. */
  val CrossEdgePrefix: String = "community-cross-edges"

  /** The scope name of a community result, asserted at construction. */
  def requireScope(scope: String): String = CommunityScope.require(scope)
}

/** The label-propagation communities of the coauthorship graph in **both** identity scopes.
  *
  * The two scopes are separate values, each with its own tables, counters and reporting. There is
  * deliberately no merged community table and no combined community count: a provisional node is a
  * disputed mention, so a community that contains one is joined through disputed mentions, which is
  * a different claim from a community of Phase 5 identity claims.
  *
  * @param window
  *   the inclusive window every row and the coverage block carry
  * @param resolvedOnly
  *   communities over resolved nodes and `resolved` edges only
  * @param includingProvisional
  *   communities over every node and every edge
  * @param coverage
  *   exactly one row: the recorded identity-coverage figures, the community counts measured in each
  *   scope, the rounds each scope ran, the configured bound and seed, and the caveat text
  * @param checkpointDirectory
  *   the configured lineage-truncation directory, recorded so a report can state where the
  *   iterative build checkpointed
  */
final case class CommunityDetection(
    window: GraphWindow,
    resolvedOnly: ScopedCommunities,
    includingProvisional: ScopedCommunities,
    coverage: DataFrame,
    checkpointDirectory: String
) {

  /** Both scopes in [[IdentityScope.values]] order, so a report iterates deterministically. */
  def scopes: Vector[ScopedCommunities] = Vector(resolvedOnly, includingProvisional)

  /** One scope by name.
    *
    * @throws IllegalArgumentException
    *   when the name is not a member of [[IdentityScope.values]], because guessing which scope was
    *   meant would silently mix two claims
    */
  def scope(name: String): ScopedCommunities =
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
    CommunityDetection.CoveragePrefix + "_" + window.label

  /** Both scopes' counters in one name-ordered vector, scope-prefixed, for a byte-stable manifest.
    */
  def counterLines: Vector[(String, Long)] =
    scopes
      .flatMap(entry => entry.counters.asMap.map(pair => (entry.scope + ":" + pair._1) -> pair._2))
      .sortBy(entry => entry._1)

  /** Both scopes' counters as sorted `name=value` pairs, for evidence files. */
  def renderCounters: String =
    counterLines.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
}

object CommunityDetection {

  /** The relation name used in the coverage table name. */
  val CoveragePrefix: String = "communities-coverage"
}
