package dev.scholarchain.rag.runtime.community

import dev.scholarchain.rag.runtime.fixture.CollaborationFixture
import dev.scholarchain.rag.runtime.plan.QueryPlannerAgent

/** Focused tests for community and bridge analysis.
  *
  * The suite proves the analyst distinguishes collaboration popularity (weighted degree) from
  * structural bridge importance (bridge score / participation coefficient), and quotes stored
  * community facts rather than recomputing them.
  */
class CommunityAnalystSpec extends munit.FunSuite {

  private val store = CollaborationFixture.communityStore
  private val agent = new CommunityAnalystAgent(store, CollaborationFixture.metricStore)
  private val planner = new QueryPlannerAgent()

  private def planFor(question: String) = {
    val plan = planner.plan(question)
    assert(plan.isExecutable, question + " -> " + plan.rejected.mkString("; "))
    plan
  }

  test("a researcher's membership and community size are read from the store") {
    val evidence = agent.analyse(
      planFor("Which community does Ada Lovelace belong to?"),
      Vector(CollaborationFixture.AdaId)
    )
    assertEquals(evidence.memberships.size, 1)
    assertEquals(evidence.memberships.head.communityId, "community-compiler")
    assertEquals(evidence.communities.size, 1)
    assertEquals(evidence.communities.head.memberCount, 3L)
    assertEquals(evidence.communities.head.crossCommunityEdgeCount, 1L)
  }

  test("cross-community structure is reported as its own stored figure") {
    val evidence = agent.analyse(
      planFor("Which community does Ada Lovelace belong to?"),
      Vector(CollaborationFixture.AdaId)
    )
    val community = evidence.communities.head
    assertEquals(community.internalEdgeCount, 3L)
    assertEquals(community.crossCommunityEdgeCount, 1L)
  }

  test("popularity and bridge importance are reported as separate facts") {
    val evidence = agent.analyse(
      planFor("Rank researchers by structural bridge importance"),
      Vector(CollaborationFixture.GraceId, CollaborationFixture.AdaId)
    )
    val grace = evidence.bridgeFor(CollaborationFixture.GraceId).getOrElse(fail("no Grace bridge"))
    val ada = evidence.bridgeFor(CollaborationFixture.AdaId).getOrElse(fail("no Ada bridge"))

    // Grace has the higher weighted degree but the lower bridge score: the two measures disagree.
    assert(
      grace.weightedDegree > ada.weightedDegree,
      grace.weightedDegree.toString + " vs " + ada.weightedDegree.toString
    )
    assert(
      ada.bridgeScore > grace.bridgeScore,
      ada.bridgeScore.toString + " vs " + grace.bridgeScore.toString
    )
  }

  test("a boundary node is flagged, an interior node is not") {
    val evidence = agent.analyse(
      planFor("Rank researchers by structural bridge importance"),
      Vector(CollaborationFixture.AdaId, CollaborationFixture.GraceId)
    )
    assert(evidence.bridgeFor(CollaborationFixture.AdaId).exists(_.isCommunityBoundaryNode))
    assert(!evidence.bridgeFor(CollaborationFixture.GraceId).exists(_.isCommunityBoundaryNode))
  }

  test("a community question without a researcher lists the stored largest communities") {
    val evidence = agent.analyse(planFor("Describe the communities in this dataset"), Vector.empty)
    assert(evidence.communities.nonEmpty)
    assert(evidence.communities.forall(_.memberCount > 0))
  }

  test("a missing membership is reported, never turned into a zero") {
    val evidence = agent.analyse(
      planFor("Which community does Ada Lovelace belong to?"),
      Vector(CollaborationFixture.SmithOneId)
    )
    assertEquals(evidence.memberships, Vector.empty)
    assert(evidence.missing.exists(_.contains("no membership")), evidence.missing.mkString("; "))
  }

  test("bridge metric records carry the run id and metric version") {
    val read = agent.bridgeMetricRecords(
      planFor("Rank researchers by structural bridge importance"),
      Vector(CollaborationFixture.AdaId)
    )
    val records = read.records
    assert(records.nonEmpty)
    assertEquals(read.omissions, Vector.empty)
    records.foreach { record =>
      assertEquals(record.runId, CollaborationFixture.RunId)
      assertEquals(record.metricVersion, CollaborationFixture.MetricVersion)
    }
    assert(records.exists(_.name.wireName == "bridge-score"))
    assert(records.exists(_.name.wireName == "weighted-degree"))
  }

  test("R5: a filtered plan withholds the bridge record the filter excludes") {
    // Ada's stored topic is "compilers"; a plan filtered to "distributed-systems" excludes her. The
    // bridge table still holds her fact, so pre-fix the workflow folded it in and described a
    // population the plan had excluded. Now her bridge value is absent and the omission is stated.
    val filtered = planFor(
      "Rank researchers by structural bridge importance, topic: distributed-systems"
    )
    assertEquals(filtered.topic, Some("distributed-systems"), "the planner must carry the filter")
    val read = agent.bridgeMetricRecords(filtered, Vector(CollaborationFixture.AdaId))
    assertEquals(
      read.records,
      Vector.empty,
      "no bridge record may survive a filter that excludes it"
    )
    assertEquals(read.omissions.size, 1)
    assert(
      read.omissions.head.contains("topic=distributed-systems"),
      read.omissions.mkString("; ")
    )
    assert(read.omissions.head.contains("omitted"), read.omissions.mkString("; "))
  }

  test("R5: a filtered plan keeps the bridge record the filter admits") {
    // The same filter machinery, but Ada's own topic, so the filtered population contains her and
    // her bridge value is quoted: the fix removes excluded records, not all filtered records.
    val filtered = planFor(
      "Rank researchers by structural bridge importance, topic: compilers"
    )
    assertEquals(filtered.topic, Some("compilers"))
    val read = agent.bridgeMetricRecords(filtered, Vector(CollaborationFixture.AdaId))
    assert(read.records.nonEmpty, "a filter that admits the researcher must keep her bridge value")
    assertEquals(read.omissions, Vector.empty)
    assert(read.records.forall(_.researcherId == CollaborationFixture.AdaId))
  }

  test("R5: an unfiltered plan still yields bridge records") {
    val unfiltered = planFor("Rank researchers by structural bridge importance")
    assertEquals(unfiltered.topic, None)
    assertEquals(unfiltered.venue, None)
    assertEquals(unfiltered.institution, None)
    assertEquals(unfiltered.yearWindow, None)
    val read = agent.bridgeMetricRecords(unfiltered, Vector(CollaborationFixture.AdaId))
    assert(read.records.nonEmpty, "an unfiltered plan must keep its bridge evidence")
    assertEquals(read.omissions, Vector.empty)
  }

  test("R5: a year window is a filter too, and is applied to the bridge population") {
    // Ada's stored window is 2015-2024, so a plan window of 2015-2016 overlaps it. What matters is
    // that the year reaches the same filter the metric query uses: a window wholly after her row
    // must exclude her, and a window inside it must keep her.
    val inside = planFor("Rank researchers by structural bridge importance from 2015 to 2016")
    assertEquals(inside.yearWindow.isDefined, true, inside.render)
    val insideRead = agent.bridgeMetricRecords(inside, Vector(CollaborationFixture.AdaId))
    assert(insideRead.records.nonEmpty, "a window overlapping her row must keep her bridge value")

    val after = planFor("Rank researchers by structural bridge importance from 2030 to 2031")
    assertEquals(after.yearWindow.isDefined, true, after.render)
    val afterRead = agent.bridgeMetricRecords(after, Vector(CollaborationFixture.AdaId))
    assertEquals(afterRead.records, Vector.empty, "a window after her row must exclude her")
    assert(afterRead.omissions.head.contains("years=2030-2031"), afterRead.omissions.mkString("; "))
  }

  test("the scope caveat is stated for every community answer") {
    assert(CommunityAnalystAgent.ScopeCaveat.contains("resolved"))
    assert(CommunityAnalystAgent.ScopeCaveat.contains("provisional"))
  }

  test("popularity-without-bridging identifies high-degree, low-bridge researchers") {
    val evidence = agent.analyse(
      planFor("Describe the communities in this dataset"),
      Vector.empty
    )
    val all = new CommunityAnalystAgent(store, CollaborationFixture.metricStore).analyse(
      planFor("Which community does Ada Lovelace belong to?"),
      Vector(CollaborationFixture.GraceId, CollaborationFixture.AdaId)
    )
    val mismatched = all.popularityWithoutBridging(0.0, 1.0)
    assert(
      mismatched.exists(_.researcherId == CollaborationFixture.GraceId),
      mismatched.mkString(", ")
    )
  }
}
