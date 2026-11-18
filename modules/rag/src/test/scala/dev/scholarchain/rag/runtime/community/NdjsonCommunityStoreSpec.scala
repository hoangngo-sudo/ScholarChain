package dev.scholarchain.rag.runtime.community

import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue
import dev.scholarchain.rag.runtime.source.NdjsonFixture
import dev.scholarchain.rag.runtime.source.RelationError

/** Tests for the NDJSON-backed community store over the exported Phase 6 relations. */
class NdjsonCommunityStoreSpec extends munit.FunSuite {

  private val Membership = "community-membership-resolved-only"
  private val MembershipProvisional = "community-membership-including-provisional"
  private val Bridges = "bridge-scores-resolved-only"
  private val Participation = "bridge-participation-resolved-only"

  private val catalogue = DatasetCatalogue(
    runId = "run-1",
    metricVersion = "metrics-1",
    policyVersion = "policy-1",
    windowStartYear = 2015,
    windowEndYear = 2024,
    resolvedResearcherCount = 5L,
    provisionalResearcherCount = 0L,
    researcherNodeCount = 5L,
    workCount = 10L,
    coauthorshipEdgeCount = 7L,
    communityCount = 2L,
    componentCount = 1L,
    caveat = "recorded by the run"
  )

  private def membership(
      researcherId: String,
      communityId: String,
      size: Long,
      internalEdges: Long,
      crossEdges: Long
  ): String =
    "{\"researcherId\":\"" + researcherId + "\",\"identityScope\":\"resolved-only\"," +
      "\"identityStatus\":\"resolved\",\"communityId\":\"" + communityId + "\"," +
      "\"communitySize\":" + size + ",\"communityResolvedMemberCount\":" + size + "," +
      "\"communityProvisionalMemberCount\":0,\"communityEdgeCount\":" + internalEdges + "," +
      "\"communityCrossEdgeCount\":" + crossEdges + ",\"communityIsSingleton\":false," +
      "\"nodeDegree\":2,\"crossCommunityDegrees\":1,\"policyVersion\":\"community-1\"," +
      "\"seed\":7,\"windowStartYear\":2015,\"windowEndYear\":2024}"

  private def bridge(researcherId: String, score: String): String =
    "{\"researcherId\":\"" + researcherId + "\",\"identityScope\":\"resolved-only\"," +
      "\"identityStatus\":\"resolved\",\"communityId\":\"c1\",\"degree\":3," +
      "\"distinctNeighbourCommunities\":2,\"communityNeighbourShareSquaredSum\":0.38," +
      "\"bridgeScore\":" + score + ",\"bridgeDefined\":true,\"crossCommunityDegree\":1," +
      "\"isCommunityBoundaryNode\":true,\"policyVersion\":\"bridge-1\"," +
      "\"windowStartYear\":2015,\"windowEndYear\":2024}"

  private def store(fixture: NdjsonFixture): NdjsonCommunityStore =
    new NdjsonCommunityStore(fixture.location, catalogue)

  test("a community is quoted from the membership aggregates") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Membership,
      Vector(
        membership("r1", "c1", 3L, 3L, 1L),
        membership("r2", "c1", 3L, 3L, 1L),
        membership("r3", "c1", 3L, 3L, 1L),
        membership("r4", "c2", 2L, 1L, 0L),
        membership("r5", "c2", 2L, 1L, 0L)
      )
    )
    val community = store(fixture)
      .community("c1", CommunityFact.defaultScope)
      .getOrElse(fail("expected community c1"))
    assertEquals(community.memberCount, 3L)
    assertEquals(community.internalEdgeCount, 3L)
    assertEquals(community.crossCommunityEdgeCount, 1L)
    assertEquals(community.yearStart, 2015)
    assertEquals(community.runId, "run-1")
    assertEquals(community.metricVersion, "community-1")
  }

  test("the largest communities are ordered by member count then id") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Membership,
      Vector(
        membership("r1", "c1", 3L, 3L, 1L),
        membership("r2", "c1", 3L, 3L, 1L),
        membership("r3", "c1", 3L, 3L, 1L),
        membership("r4", "c2", 2L, 1L, 0L),
        membership("r5", "c2", 2L, 1L, 0L)
      )
    )
    assertEquals(
      store(fixture).largestCommunities(CommunityFact.defaultScope, 1).map(_.communityId),
      Vector("c1")
    )
    assertEquals(
      store(fixture).largestCommunities(CommunityFact.defaultScope, 5).map(_.communityId),
      Vector("c1", "c2")
    )
  }

  test("membership of the requested researchers is read, and no name is invented") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    val memberships = store(fixture).memberships(Vector("r1", "r9"), CommunityFact.defaultScope)
    assertEquals(memberships.map(_.researcherId), Vector("r1"))
    assertEquals(memberships.head.communityId, "c1")
    assertEquals(memberships.head.displayName, "")
  }

  test("community fields the relation does not carry are empty, not fabricated") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    val community = store(fixture)
      .community("c1", CommunityFact.defaultScope)
      .getOrElse(fail("expected community c1"))
    assertEquals(community.topMemberIds, Vector.empty)
    assertEquals(community.sharedTopics, Vector.empty)
    assertEquals(community.institutions, Vector.empty)
  }

  test("the including-provisional scope reads its own relation") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    fixture.write(
      MembershipProvisional,
      Vector(
        "{\"researcherId\":\"p1\",\"identityScope\":\"including-provisional\"," +
          "\"identityStatus\":\"provisional\",\"communityId\":\"c9\",\"communitySize\":1," +
          "\"communityResolvedMemberCount\":0,\"communityProvisionalMemberCount\":1," +
          "\"communityEdgeCount\":0,\"communityCrossEdgeCount\":0," +
          "\"communityIsSingleton\":true,\"nodeDegree\":0,\"crossCommunityDegrees\":0," +
          "\"policyVersion\":\"community-1\",\"seed\":7,\"windowStartYear\":2015," +
          "\"windowEndYear\":2024}"
      )
    )
    val community = store(fixture)
      .community("c9", "including-provisional")
      .getOrElse(fail("expected community c9"))
    assertEquals(community.memberCount, 1L)
  }

  test("a missing membership relation is a typed failure and no community is returned") {
    val fixture = NdjsonFixture.create()
    val communityStore = store(fixture)
    communityStore.membershipLoad(CommunityFact.defaultScope) match {
      case Left(RelationError.MissingRelation(relation, _, _)) => assertEquals(relation, Membership)
      case other => fail("expected a missing relation, got " + other.toString)
    }
    assertEquals(communityStore.community("c1", CommunityFact.defaultScope), None)
    assertEquals(communityStore.largestCommunities(CommunityFact.defaultScope, 5), Vector.empty)
    assertEquals(communityStore.memberships(Vector("r1"), CommunityFact.defaultScope), Vector.empty)
  }

  test("a malformed membership line is a typed failure and yields no partial store") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(Membership, "{\"researcherId\":\"r1\"}\nnot-json\n")
    store(fixture).membershipLoad(CommunityFact.defaultScope) match {
      case Left(RelationError.MalformedLine(_, _, 2, _)) => ()
      case other => fail("expected a malformed line, got " + other.toString)
    }
  }

  test("a bridge fact is withheld rather than defaulted, and a null score is never zero") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    fixture.write(Bridges, Vector(bridge("r1", "0.62"), bridge("r2", "null")))
    val communityStore = store(fixture)

    assertEquals(communityStore.bridgeLoad(CommunityFact.defaultScope), Right(2))
    assertEquals(communityStore.withheldBridgeRows(CommunityFact.defaultScope), 2)
    assertEquals(communityStore.bridges(Vector("r1"), CommunityFact.defaultScope), Vector.empty)
    assert(
      communityStore.bridgeGaps.exists(_.startsWith("weightedDegree")),
      communityStore.bridgeGaps.toString
    )
    assert(
      communityStore.bridgeGaps.exists(_.startsWith("participationCoefficient")),
      communityStore.bridgeGaps.toString
    )
  }

  test("bridge participation is read for its row count only") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    fixture.write(
      Participation,
      Vector(
        "{\"communityId\":\"c1\",\"identityScope\":\"resolved-only\",\"memberCount\":3," +
          "\"definedMemberCount\":3,\"meanBridgeScore\":0.5,\"maxBridgeScore\":0.62," +
          "\"highBridgeMemberCount\":1,\"crossEdgeCount\":1,\"policyVersion\":\"bridge-1\"," +
          "\"windowStartYear\":2015,\"windowEndYear\":2024}"
      )
    )
    assertEquals(store(fixture).participationLoad(CommunityFact.defaultScope), Right(1))
  }

  test("the catalogue is the recorded one supplied to the store") {
    val fixture = NdjsonFixture.create()
    fixture.write(Membership, Vector(membership("r1", "c1", 3L, 3L, 1L)))
    val communityStore = store(fixture)
    assertEquals(communityStore.catalogue, catalogue)
    assertEquals(communityStore.catalogue.communityCount, 2L)
  }
}
