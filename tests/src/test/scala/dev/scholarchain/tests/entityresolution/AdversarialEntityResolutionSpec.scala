package dev.scholarchain.tests.entityresolution

import java.time.Instant

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.validation.Validators
import dev.scholarchain.entityresolution.adjudication.AbstainingAdjudicator
import dev.scholarchain.entityresolution.adjudication.AdjudicationCache
import dev.scholarchain.entityresolution.adjudication.AdjudicationOutcome
import dev.scholarchain.entityresolution.adjudication.AdjudicationPrompt
import dev.scholarchain.entityresolution.adjudication.AdjudicationRequest
import dev.scholarchain.entityresolution.adjudication.AdjudicationResponse
import dev.scholarchain.entityresolution.adjudication.AdjudicationSchema
import dev.scholarchain.entityresolution.adjudication.Adjudicator
import dev.scholarchain.entityresolution.adjudication.BoundedAdjudication
import dev.scholarchain.entityresolution.cluster.IdentityClusterer
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.features.WorkProfile
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.ReasonCodes
import dev.scholarchain.entityresolution.policy.RunContext

// Adversarial entity resolution.
//
// Each case is a way a plausible matcher goes wrong: it merges coauthors, it lets a shared work
// identifier stand in for an author identifier, it sends a contradiction to a model for a second
// opinion, or it lets an adjudication add evidence. The suite asserts the refusal, not the score.
class AdversarialEntityResolutionSpec extends munit.FunSuite {

  private val OrcidOne = "0000-0002-1825-0097"
  private val OrcidTwo = "0000-0002-1694-233X"

  private val Context: RunContext = RunContext(
    decidedAtUtc = Instant.parse("2026-10-27T00:00:00Z"),
    pipelineRunId = "phase05-adversarial-001",
    snapshotId = "samples-2026-10-24",
    snapshotDate = "2026-10-24",
    transformVersion = "er-transform-1",
    runId = StableIdentifiers.runId("phase05-adversarial-fixture") match {
      case Right(value) => value
      case Left(error) => throw new IllegalStateException(error.message)
    }
  )

  private def author(
      id: String,
      name: String,
      coauthors: Vector[String] = Vector.empty[String],
      year: Option[Int] = None,
      venue: Option[String] = None,
      orcid: Option[String] = None,
      position: Option[Int] = None,
      source: SourceType = SourceType.Crossref
  ): AuthorProfile =
    AuthorProfile.of(
      memberId = id,
      displayName = name,
      position = position,
      coauthorContext = coauthors,
      affiliationIds = Vector.empty[String],
      affiliationText = None,
      year = year,
      venue = venue,
      orcid = orcid,
      openalexAuthorId = None,
      dblpAuthorId = None,
      source = source
    )

  private def decide(
      left: AuthorProfile,
      right: AuthorProfile,
      commonNameCount: Int = 0,
      policy: MatchPolicy = MatchPolicy.V1
  ): EngineDecision =
    DecisionEngine.decideAuthor(left, right, commonNameCount, policy, Context) match {
      case Right(value) => value
      case Left(errors) => fail(errors.map(_.message).mkString("; "))
    }

  test("two different ORCIDs never merge, however strong the rest of the evidence is") {
    val left = author(
      "sch1:a",
      "Jane Q Smith",
      coauthors = Vector("John Doe", "Ann Lee"),
      year = Some(2001),
      venue = Some("Nature"),
      orcid = Some(OrcidOne),
      position = Some(0)
    )
    val right = author(
      "sch1:b",
      "Jane Q Smith",
      coauthors = Vector("John Doe", "Ann Lee"),
      year = Some(2001),
      venue = Some("Nature"),
      orcid = Some(OrcidTwo),
      position = Some(0)
    )
    val decision = decide(left, right)
    assertEquals(decision.decision.decision, MatchOutcome.Conflict)
    assertEquals(decision.decision.reasonCodes, Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT))
    assertEquals(decision.path, None)
    assertEquals(Validators.matchDecision(decision.decision).isRight, true)
  }

  test("an authoritative conflict is never sent to adjudication, even when the band allows it") {
    val conflict = decide(
      author("sch1:a", "Jane Smith", orcid = Some(OrcidOne)),
      author("sch1:b", "Jane Smith", orcid = Some(OrcidTwo))
    )
    val inBand = conflict.copy(score = 0.6)
    val run = BoundedAdjudication.apply(
      Vector(inBand),
      MatchPolicy.V1.copy(adjudicationEnabled = true),
      new AbstainingAdjudicator(),
      AdjudicationCache.Empty,
      "no-model"
    )
    assertEquals(run.stats.eligiblePairs, 0)
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Conflict)
  }

  test("a shared work DOI and title are not author-identity evidence") {
    // Two coauthors of one work: Phase 4 copies the work's DOI and title onto both members, so a
    // matcher that read them would merge every coauthor list into one person. The profiles here
    // deliberately cannot carry those fields; the test pins the resulting outcome.
    val left = author("sch1:a", "Oliver H Lowry", coauthors = Vector("Niraj Rosebrough"))
    val right = author("sch1:b", "Niraj Rosebrough", coauthors = Vector("Oliver H Lowry"))
    val decision = decide(left, right)
    assertEquals(decision.decision.decision, MatchOutcome.Unresolved)
    assertEquals(decision.vector.toMap.contains("title-similarity"), false)
    assertEquals(decision.vector("identifier-agreement"), 0.0)
  }

  test("an exact ORCID decides the pair with confidence 1.0 and path exact-id") {
    val decision = decide(
      author("sch1:a", "J. Smith", orcid = Some(OrcidOne)),
      author("sch1:b", "Jane Smith", orcid = Some(OrcidOne))
    )
    assertEquals(decision.decision.decision, MatchOutcome.Accepted)
    assertEquals(decision.decision.confidence, 1.0)
    assert(decision.path.exists(path => path.code == "exact-id"))
  }

  test("a common name without identifiers cannot take the deterministic author path") {
    val left = author(
      "sch1:a",
      "John Smith",
      coauthors = Vector("Ann Lee"),
      year = Some(2000),
      venue = Some("J. Tests"),
      position = Some(0)
    )
    val right = author(
      "sch1:b",
      "John Smith",
      coauthors = Vector("Ann Lee"),
      year = Some(2000),
      venue = Some("J. Tests"),
      position = Some(0)
    )
    val guarded = decide(left, right, commonNameCount = 5)
    val unguarded = decide(left, right, commonNameCount = 1)
    assertEquals(guarded.commonNameGuardActive, true)
    assertEquals(unguarded.commonNameGuardActive, false)
    // The guard does not forbid acceptance; it forbids the *bibliographic shortcut*. A common name
    // may still be accepted by the score band, but it may never be accepted because two records
    // happen to agree on name, initials, year, venue and a single coauthor.
    assertEquals(unguarded.path.map(path => path.code), Some("deterministic-bibliographic"))
    assertNotEquals(guarded.path.map(path => path.code), Some("deterministic-bibliographic"))
  }

  test("a work pair with different DOIs conflicts and never merges") {
    val left = WorkProfile.of(
      "sch1:w1",
      "A study of tests",
      Some(2001),
      None,
      Some("10.1000/one"),
      None,
      None,
      Vector("alpha one"),
      SourceType.Crossref
    )
    val right = WorkProfile.of(
      "sch1:w2",
      "A study of tests",
      Some(2001),
      None,
      Some("10.1000/two"),
      None,
      None,
      Vector("alpha one"),
      SourceType.Crossref
    )
    DecisionEngine.decideWork(left, right, MatchPolicy.V1, Context) match {
      case Right(value) =>
        assertEquals(value.decision.decision, MatchOutcome.Conflict)
        assertEquals(value.decision.reasonCodes, Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT))
      case Left(errors) => fail(errors.map(_.message).mkString("; "))
    }
  }

  private final class FixedAdjudicator(payload: String) extends Adjudicator {
    def adjudicate(request: AdjudicationRequest): Either[
      dev.scholarchain.entityresolution.adjudication.AdjudicationError,
      String
    ] = Right(payload)
  }

  private def payload(outcome: AdjudicationOutcome, extra: String = ""): String = {
    val base = AdjudicationSchema.encode(
      AdjudicationResponse(
        AdjudicationSchema.SchemaVersion,
        "sch1:a",
        "sch1:b",
        outcome,
        0.9,
        Vector("FIXTURE"),
        Vector("name-similarity"),
        "er-policy-1",
        AdjudicationPrompt.Version,
        "no-model"
      )
    )
    if (extra.isEmpty) base else base.replaceFirst("\\{", "{" + extra + ",")
  }

  test("an adjudication cannot inject an identifier, a record or a feature") {
    val unresolved = decide(
      author("sch1:a", "John Robert Smith", year = Some(2000)),
      author("sch1:b", "John Robert Smyth", year = Some(2001))
    ).copy(score = 0.6)
    val injections = Vector(
      "\"orcid\":\"0000-0002-1825-0097\"",
      "\"features\":{\"name-similarity\":1.0}",
      "\"sourceRecordId\":\"omid:ra/1\"",
      "\"decision\":\"ACCEPTED\""
    )
    var index = 0
    while (index < injections.length) {
      val run = BoundedAdjudication.apply(
        Vector(unresolved),
        MatchPolicy.V1.copy(adjudicationEnabled = true),
        new FixedAdjudicator(payload(AdjudicationOutcome.Accept, injections(index))),
        AdjudicationCache.Empty,
        "no-model"
      )
      assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
      assert(run.decisions.head.decision.reasonCodes.contains(ReasonCodes.LLM_INVALID_RESPONSE))
      index = index + 1
    }
  }

  test("an adjudication may abstain and may never decide a pair it was not asked about") {
    val unresolved = decide(
      author("sch1:a", "John Robert Smith", year = Some(2000)),
      author("sch1:b", "John Robert Smyth", year = Some(2001))
    ).copy(score = 0.6)
    val abstained = BoundedAdjudication.apply(
      Vector(unresolved),
      MatchPolicy.V1.copy(adjudicationEnabled = true),
      new FixedAdjudicator(payload(AdjudicationOutcome.Abstain)),
      AdjudicationCache.Empty,
      "no-model"
    )
    assertEquals(abstained.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assert(abstained.decisions.head.decision.reasonCodes.contains(ReasonCodes.LLM_ABSTAIN))
    val accepted = BoundedAdjudication.apply(
      Vector(unresolved),
      MatchPolicy.V1.copy(adjudicationEnabled = true),
      new FixedAdjudicator(payload(AdjudicationOutcome.Accept)),
      AdjudicationCache.Empty,
      "no-model"
    )
    assertEquals(accepted.decisions.head.decision.sourceId, unresolved.decision.sourceId)
    assertEquals(accepted.decisions.head.decision.targetId, unresolved.decision.targetId)
    assertEquals(accepted.decisions.head.score, unresolved.score)
    assertEquals(
      accepted.decisions.head.decision.features,
      unresolved.decision.features
    )
  }

  test("a contradiction inside a cluster is surfaced instead of merged away") {
    val first = decide(
      author("sch1:a", "Jane Smith", orcid = Some(OrcidOne)),
      author("sch1:b", "J. Smith", orcid = Some(OrcidOne))
    )
    val second = decide(
      author("sch1:b", "J. Smith", orcid = Some(OrcidOne)),
      author("sch1:c", "Jane Smith", orcid = Some(OrcidOne))
    )
    val contradiction = decide(
      author("sch1:a", "Jane Smith", orcid = Some(OrcidOne)),
      author("sch1:c", "Jane Smith", orcid = Some(OrcidTwo))
    )
    val clusters = IdentityClusterer.cluster(
      Vector(first, second, contradiction),
      MatchPolicy.V1,
      Context
    )
    assertEquals(clusters.length, 1)
    assertEquals(clusters.head.conflicted, true)
    assertEquals(clusters.head.identityId, None)
    assertEquals(clusters.head.conflictingPairs, Vector("sch1:a|sch1:c"))
  }

  test("argument order cannot change a decision or a cluster") {
    val left = author("sch1:a", "Jane Q Smith", year = Some(2000), venue = Some("Nature"))
    val right = author("sch1:b", "Jane Q Smith", year = Some(2000), venue = Some("Nature"))
    val forward = decide(left, right)
    val reverse = decide(right, left)
    assertEquals(forward.decision, reverse.decision)
    val clusterForward = IdentityClusterer.cluster(Vector(forward), MatchPolicy.V1, Context)
    val clusterReverse = IdentityClusterer.cluster(Vector(reverse), MatchPolicy.V1, Context)
    assertEquals(clusterForward, clusterReverse)
  }
}
