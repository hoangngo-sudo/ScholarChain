package dev.scholarchain.rag.runtime.community

import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue

/** An in-memory [[CommunityStore]] over fixed community, bridge and membership fixtures.
  *
  * Reads are deterministic and bounded: `largestCommunities` sorts by member count descending then
  * community id and cuts to `limit`; `bridges` returns ascending by researcher id. Nothing is
  * recomputed from another fact.
  */
final class InMemoryCommunityStore(
    datasetCatalogue: DatasetCatalogue,
    communities: Vector[CommunityFact],
    bridgeFacts: Vector[BridgeFact],
    membershipRows: Vector[CommunityMembership]
) extends CommunityStore {

  require(datasetCatalogue != null, "a dataset catalogue is required")

  def catalogue: DatasetCatalogue = datasetCatalogue

  def community(communityId: String, identityScope: String): Option[CommunityFact] =
    communities.find(fact =>
      fact.communityId == communityId &&
        (identityScope == null || identityScope.isEmpty || fact.identityScope == identityScope)
    )

  def largestCommunities(identityScope: String, limit: Int): Vector[CommunityFact] = {
    val bound = math.max(1, limit)
    communities
      .filter(fact =>
        identityScope == null || identityScope.isEmpty || fact.identityScope == identityScope
      )
      .sortBy(fact => (-fact.memberCount, fact.communityId))
      .take(bound)
  }

  def bridges(researcherIds: Vector[String], identityScope: String): Vector[BridgeFact] =
    bridgeFacts
      .filter(fact => researcherIds.contains(fact.researcherId))
      .filter(fact =>
        identityScope == null || identityScope.isEmpty || fact.identityScope == identityScope
      )
      .sortBy(fact => fact.researcherId)

  def memberships(
      researcherIds: Vector[String],
      identityScope: String
  ): Vector[CommunityMembership] =
    membershipRows
      .filter(row => researcherIds.contains(row.researcherId))
      .filter(row =>
        identityScope == null || identityScope.isEmpty || row.identityScope == identityScope
      )
      .sortBy(row => row.researcherId)
}

object InMemoryCommunityStore {

  /** Build a store from explicit parts. */
  def apply(
      catalogue: DatasetCatalogue,
      communities: Vector[CommunityFact],
      bridges: Vector[BridgeFact],
      memberships: Vector[CommunityMembership]
  ): InMemoryCommunityStore =
    new InMemoryCommunityStore(catalogue, communities, bridges, memberships)
}
