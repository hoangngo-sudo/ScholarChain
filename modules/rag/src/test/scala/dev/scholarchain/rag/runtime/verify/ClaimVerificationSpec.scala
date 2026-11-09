package dev.scholarchain.rag.runtime.verify

import dev.scholarchain.rag.runtime.answer.AnswerClaim
import dev.scholarchain.rag.runtime.answer.ClaimType
import dev.scholarchain.rag.runtime.community.CommunityAnalystAgent
import dev.scholarchain.rag.runtime.evidence.DeclaredValue
import dev.scholarchain.rag.runtime.evidence.EvidenceBuilderAgent
import dev.scholarchain.rag.runtime.evidence.EvidenceBundle
import dev.scholarchain.rag.runtime.evidence.EvidenceItem
import dev.scholarchain.rag.runtime.evidence.EvidenceKind
import dev.scholarchain.rag.runtime.evidence.EvidenceSources
import dev.scholarchain.rag.runtime.fixture.CollaborationFixture
import dev.scholarchain.rag.runtime.graph.PathFinderAgent
import dev.scholarchain.rag.runtime.identity.ResearcherResolverAgent
import dev.scholarchain.rag.runtime.metrics.CollaborationMetricsAgent
import dev.scholarchain.rag.runtime.plan.QueryPlannerAgent

/** Focused tests for claim verification.
  *
  * This is the suite that proves the gate line "unsupported claims are removed, weakened, or
  * explicitly labeled", and it carries the regression tests for review round 01 (B1 and B4): a
  * figure must be checked against the measure the claim names, not against any number that happens
  * to appear in the cited item.
  */
class ClaimVerificationSpec extends munit.FunSuite {

  import CollaborationFixture._

  private val planner = new QueryPlannerAgent()
  private val verifier = new ClaimVerificationAgent()

  private def bundleFor(): EvidenceBundle = {
    val plan = planner.plan("How many publications does Ada Lovelace have?")
    val resolutions = new ResearcherResolverAgent(directory).resolveAll(plan.researcherNames)
    val metrics = new CollaborationMetricsAgent(metricStore)
      .gather(plan, Vector(AdaId))
      .getOrElse(fail("metrics"))
    new EvidenceBuilderAgent().build(
      plan,
      EvidenceSources(resolutions, Some(metrics), None, None, None, Some(Catalogue))
    )
  }

  /** A community + bridge bundle, for the measure-binding regressions. */
  private def communityBundle(): EvidenceBundle = {
    val plan = planner.plan("Which community does Ada Lovelace belong to?")
    val resolutions = new ResearcherResolverAgent(directory).resolveAll(plan.researcherNames)
    val communityEvidence =
      new CommunityAnalystAgent(communityStore, metricStore).analyse(plan, Vector(AdaId))
    new EvidenceBuilderAgent().build(
      plan,
      EvidenceSources(resolutions, None, None, Some(communityEvidence), None, Some(Catalogue))
    )
  }

  private def item(bundle: EvidenceBundle, predicate: EvidenceItem => Boolean): EvidenceItem =
    bundle.deterministic.find(predicate).getOrElse(fail("no matching evidence"))

  private def publicationItem(bundle: EvidenceBundle): EvidenceItem =
    item(bundle, _.label.contains("publication-count"))

  // ---------------------------------------------------------------- verified

  test("a correct numeric claim is VERIFIED") {
    val bundle = bundleFor()
    val evidence = publicationItem(bundle)
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector(evidence.evidenceId),
      Some("publication-count")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Verified)
  }

  test("a correct identity claim is VERIFIED") {
    val bundle = bundleFor()
    val identity = item(bundle, _.kind == EvidenceKind.Identity)
    val claim = AnswerClaim(
      "C1",
      ClaimType.Identity,
      "Ada Lovelace",
      None,
      Some(AdaId),
      Vector(identity.evidenceId)
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Verified)
  }

  test("an abstention statement needs no evidence") {
    val bundle = bundleFor()
    val claim =
      AnswerClaim("C1", ClaimType.Abstention, "I cannot answer.", None, None, Vector.empty)
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Verified)
  }

  // ---------------------------------------------------------------- unsupported

  test("a wrong number is UNSUPPORTED and removed") {
    val bundle = bundleFor()
    val evidence = publicationItem(bundle)
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 999",
      Some("999"),
      Some(AdaId),
      Vector(evidence.evidenceId),
      Some("publication-count")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Unsupported)

    val report = verifier.verify(Vector(claim), bundle)
    assertEquals(report.accepted, Vector.empty)
    assert(report.removed.exists(_.claimId == "C1"))
  }

  test("a claim citing an id that does not exist is UNSUPPORTED") {
    val bundle = bundleFor()
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector("EV-does-not-exist-9"),
      Some("publication-count")
    )
    val result = verifier.verifyOne(claim, bundle)
    assertEquals(result.outcome, VerificationOutcome.Unsupported)
    assert(result.reasons.exists(_.contains("do not exist")), result.reasons.mkString("; "))
  }

  test("a claim citing no evidence is UNSUPPORTED") {
    val bundle = bundleFor()
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector.empty,
      Some("publication-count")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Unsupported)
  }

  test("a numeric claim resting only on semantic context is UNSUPPORTED") {
    val bundle = bundleFor()
    val descriptive = EvidenceItem(
      "EV-semantic-context-1",
      EvidenceKind.SemanticContext,
      AdaId,
      "descriptive",
      "descriptive: distance=0.1",
      "vector"
    )
    val withDescriptive = bundle.copy(items = bundle.items :+ descriptive)
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector("EV-semantic-context-1"),
      Some("publication-count")
    )
    assertEquals(
      verifier.verifyOne(claim, withDescriptive).outcome,
      VerificationOutcome.Unsupported
    )
  }

  // ---------------------------------------------------------------- B1 regressions

  test("B1: a year from the item's window does not satisfy a community claim") {
    val bundle = communityBundle()
    val communityItem = item(bundle, _.label.startsWith("community "))
    // The provenance carries window=2015-2024. A claim of 2015 members must not verify.
    val claim = AnswerClaim(
      "C1",
      ClaimType.Community,
      "community has 2015 members",
      Some("2015"),
      Some(communityItem.subjectId),
      Vector(communityItem.evidenceId),
      Some("members")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Unsupported)
  }

  test("B1: a community's real member count still verifies") {
    val bundle = communityBundle()
    val communityItem = item(bundle, _.label.startsWith("community "))
    val claim = AnswerClaim(
      "C1",
      ClaimType.Community,
      "community has 3 members",
      Some("3"),
      Some(communityItem.subjectId),
      Vector(communityItem.evidenceId),
      Some("members")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Verified)
  }

  test("B1: an item's degree cannot satisfy a weighted-degree claim") {
    val bundle = communityBundle()
    val bridgeItem = item(bundle, _.label.startsWith("bridge fact"))
    // Ada declares degree=3 and weighted-degree=15; claiming weighted degree 3 must fail.
    val claim = AnswerClaim(
      "C1",
      ClaimType.Bridge,
      "weighted degree is 3",
      Some("3"),
      Some(AdaId),
      Vector(bridgeItem.evidenceId),
      Some("weighted-degree")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Unsupported)
  }

  test("B1: an item's weighted degree satisfies a weighted-degree claim") {
    val bundle = communityBundle()
    val bridgeItem = item(bundle, _.label.startsWith("bridge fact"))
    val claim = AnswerClaim(
      "C1",
      ClaimType.Bridge,
      "weighted degree is 15",
      Some("15"),
      Some(AdaId),
      Vector(bridgeItem.evidenceId),
      Some("weighted-degree")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Verified)
  }

  test("B1: a path's edge weight cannot satisfy a hop-count claim") {
    // Alan -> Frances is a 3-hop path whose edge weights (4, 6, 4) all differ from the hop count 3,
    // so a claim of "4 hops" must fail even though 4 appears in the cited item.
    val plan = planner.plan("What is the shortest path between Alan Turing and Frances Allen?")
    val resolutions = new ResearcherResolverAgent(directory).resolveAll(plan.researcherNames)
    val paths = new PathFinderAgent(graph).find(plan, resolutions.resolved).getOrElse(fail("graph"))
    val bundle = new EvidenceBuilderAgent().build(
      plan,
      EvidenceSources(resolutions, None, Some(paths), None, None, Some(Catalogue))
    )
    val pathItem = item(bundle, _.kind == EvidenceKind.Path)
    val path = paths.paths.head
    val weight = path.hops
      .map(_.weight)
      .find(_ != path.depth)
      .getOrElse(fail("the fixture needs an edge weight different from the hop count"))
    val claim = AnswerClaim(
      "C1",
      ClaimType.Path,
      "path of " + weight + " hops",
      Some(weight.toString),
      Some(pathItem.subjectId),
      Vector(pathItem.evidenceId),
      Some("hops")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Unsupported)
  }

  test("B1: a numeric claim that names no measure is not VERIFIED") {
    val bundle = bundleFor()
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector(publicationItem(bundle).evidenceId)
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.PartiallySupported)
  }

  // ---------------------------------------------------------------- conflicting

  test("an identity claim about a different researcher is CONFLICTING") {
    val bundle = bundleFor()
    val identity = item(bundle, _.kind == EvidenceKind.Identity)
    val claim = AnswerClaim(
      "C1",
      ClaimType.Identity,
      "wrong person",
      None,
      Some(GraceId),
      Vector(identity.evidenceId)
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.Conflicting)
  }

  test("two cited items that declare different values for one measure are CONFLICTING") {
    val bundle = bundleFor()
    val evidenceA = EvidenceItem(
      "EV-metric-1",
      EvidenceKind.Metric,
      AdaId,
      "metric publication-count for " + AdaId,
      "24",
      "run=1",
      declaredValues = Vector(DeclaredValue("publication-count", "24"))
    )
    val evidenceB = EvidenceItem(
      "EV-metric-2",
      EvidenceKind.Metric,
      AdaId,
      "metric publication-count for " + AdaId,
      "25",
      "run=2",
      declaredValues = Vector(DeclaredValue("publication-count", "25"))
    )
    val withBoth = bundle.copy(items = bundle.items ++ Vector(evidenceA, evidenceB))
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector("EV-metric-1", "EV-metric-2"),
      Some("publication-count")
    )
    assertEquals(verifier.verifyOne(claim, withBoth).outcome, VerificationOutcome.Conflicting)
  }

  test("a conflicting claim is weakened, not silently accepted") {
    val bundle = bundleFor()
    val evidenceA = EvidenceItem(
      "EV-metric-1",
      EvidenceKind.Metric,
      AdaId,
      "metric publication-count for " + AdaId,
      "24",
      "run=1",
      declaredValues = Vector(DeclaredValue("publication-count", "24"))
    )
    val evidenceB = EvidenceItem(
      "EV-metric-2",
      EvidenceKind.Metric,
      AdaId,
      "metric publication-count for " + AdaId,
      "25",
      "run=2",
      declaredValues = Vector(DeclaredValue("publication-count", "25"))
    )
    val withBoth = bundle.copy(items = bundle.items ++ Vector(evidenceA, evidenceB))
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "publications is 24",
      Some("24"),
      Some(AdaId),
      Vector("EV-metric-1", "EV-metric-2"),
      Some("publication-count")
    )
    val report = verifier.verify(Vector(claim), withBoth)
    assertEquals(report.accepted, Vector.empty)
    assert(report.weakened.exists(_.claimId == "C1"))
  }

  // ---------------------------------------------------------------- descriptive

  test("a numeric claim with no asserted value is PARTIALLY_SUPPORTED") {
    val bundle = bundleFor()
    val claim = AnswerClaim(
      "C1",
      ClaimType.Metric,
      "some publications",
      None,
      Some(AdaId),
      Vector(publicationItem(bundle).evidenceId),
      Some("publication-count")
    )
    assertEquals(verifier.verifyOne(claim, bundle).outcome, VerificationOutcome.PartiallySupported)
  }

  test("a descriptive claim asserting a number in VALUE is UNSUPPORTED") {
    val bundle = bundleFor()
    val descriptive = EvidenceItem(
      "EV-semantic-context-1",
      EvidenceKind.SemanticContext,
      AdaId,
      "descriptive",
      "descriptive: distance=0.1",
      "vector"
    )
    val withDescriptive = bundle.copy(items = bundle.items :+ descriptive)
    val claim = AnswerClaim(
      "C1",
      ClaimType.SemanticDescription,
      "has many coauthors",
      Some("24"),
      Some(AdaId),
      Vector("EV-semantic-context-1")
    )
    assertEquals(
      verifier.verifyOne(claim, withDescriptive).outcome,
      VerificationOutcome.Unsupported
    )
  }

  test("B4: a descriptive claim asserting a number in TEXT is UNSUPPORTED") {
    val bundle = bundleFor()
    val descriptive = EvidenceItem(
      "EV-semantic-context-1",
      EvidenceKind.SemanticContext,
      AdaId,
      "descriptive",
      "descriptive: distance=0.1",
      "vector"
    )
    val withDescriptive = bundle.copy(items = bundle.items :+ descriptive)
    val claim = AnswerClaim(
      "C1",
      ClaimType.SemanticDescription,
      "Grace has 31 publications",
      None,
      Some(AdaId),
      Vector("EV-semantic-context-1")
    )
    assertEquals(
      verifier.verifyOne(claim, withDescriptive).outcome,
      VerificationOutcome.Unsupported
    )
  }

  test("B4: a descriptive claim asserting a number in VALUE is UNSUPPORTED") {
    // Companion case, NOT the discriminating one. The pre-fix `verifyDescription` already read
    // `value`, so this claim was rejected before the repair as well; it guards against a future
    // change that drops the `value` half when adding a field. The discriminating regression for B4
    // is the test above, which puts the digit in `text` only — that one passed pre-fix and fails now.
    val bundle = bundleFor()
    val descriptive = EvidenceItem(
      "EV-semantic-context-1",
      EvidenceKind.SemanticContext,
      AdaId,
      "descriptive",
      "descriptive: distance=0.1",
      "vector"
    )
    val withDescriptive = bundle.copy(items = bundle.items :+ descriptive)
    val claim = AnswerClaim(
      "C1",
      ClaimType.SemanticDescription,
      "Grace has authored a large number of publications",
      Some("31"),
      Some(AdaId),
      Vector("EV-semantic-context-1")
    )
    assertEquals(
      verifier.verifyOne(claim, withDescriptive).outcome,
      VerificationOutcome.Unsupported,
      "a descriptive claim may not assert a figure in value against descriptive evidence"
    )
  }

  test("a purely descriptive claim without a number verifies") {
    val bundle = bundleFor()
    val descriptive = EvidenceItem(
      "EV-semantic-context-1",
      EvidenceKind.SemanticContext,
      AdaId,
      "descriptive",
      "descriptive: distance=0.1",
      "vector"
    )
    val withDescriptive = bundle.copy(items = bundle.items :+ descriptive)
    val claim = AnswerClaim(
      "C1",
      ClaimType.SemanticDescription,
      "The profile describes compiler work.",
      None,
      Some(AdaId),
      Vector("EV-semantic-context-1")
    )
    assertEquals(verifier.verifyOne(claim, withDescriptive).outcome, VerificationOutcome.Verified)
  }

  // ---------------------------------------------------------------- report shape

  test("the report partitions every claim exactly once") {
    val bundle = bundleFor()
    val verified = AnswerClaim(
      "C1",
      ClaimType.Identity,
      "Ada",
      None,
      Some(AdaId),
      Vector(item(bundle, _.kind == EvidenceKind.Identity).evidenceId)
    )
    val unsupported = AnswerClaim(
      "C2",
      ClaimType.Metric,
      "x is 999",
      Some("999"),
      Some(AdaId),
      Vector(publicationItem(bundle).evidenceId),
      Some("publication-count")
    )
    val weakened = AnswerClaim(
      "C3",
      ClaimType.Metric,
      "some number",
      None,
      Some(AdaId),
      Vector(publicationItem(bundle).evidenceId),
      Some("publication-count")
    )

    val report = verifier.verify(Vector(verified, unsupported, weakened), bundle)
    assertEquals(report.accepted.map(_.claimId), Vector("C1"))
    assertEquals(report.removed.map(_.claimId), Vector("C2"))
    assertEquals(report.weakened.map(_.claimId), Vector("C3"))
    assertEquals(report.verifications.size, 3)
  }

  test("an empty claim list produces an empty report") {
    val report = verifier.verify(Vector.empty, bundleFor())
    assertEquals(report.verifications, Vector.empty)
    assert(!report.allVerified)
  }

  test("every verdict has a stable wire name") {
    assertEquals(
      VerificationOutcome.wireNames,
      Vector("VERIFIED", "PARTIALLY_SUPPORTED", "UNSUPPORTED", "CONFLICTING")
    )
  }

  test("a path claim is checked against the declared hop count") {
    val plan = planner.plan("What is the shortest path between Grace Hopper and Barbara Liskov?")
    val resolutions = new ResearcherResolverAgent(directory).resolveAll(plan.researcherNames)
    val paths = new PathFinderAgent(graph).find(plan, resolutions.resolved).getOrElse(fail("graph"))
    val bundle = new EvidenceBuilderAgent().build(
      plan,
      EvidenceSources(resolutions, None, Some(paths), None, None, Some(Catalogue))
    )
    val pathItem = item(bundle, _.kind == EvidenceKind.Path)
    val depth = paths.paths.head.depth.toString

    val correct = AnswerClaim(
      "C1",
      ClaimType.Path,
      "path of " + depth + " hops",
      Some(depth),
      Some(pathItem.subjectId),
      Vector(pathItem.evidenceId),
      Some("hops")
    )
    assertEquals(verifier.verifyOne(correct, bundle).outcome, VerificationOutcome.Verified)

    val wrong = AnswerClaim(
      "C2",
      ClaimType.Path,
      "path of 9 hops",
      Some("9"),
      Some(pathItem.subjectId),
      Vector(pathItem.evidenceId),
      Some("hops")
    )
    assertEquals(verifier.verifyOne(wrong, bundle).outcome, VerificationOutcome.Unsupported)
  }
}
