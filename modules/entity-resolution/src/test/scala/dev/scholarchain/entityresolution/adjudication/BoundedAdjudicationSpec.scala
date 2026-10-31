package dev.scholarchain.entityresolution.adjudication

import java.time.Instant

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.validation.Validators
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.ReasonCodes
import dev.scholarchain.entityresolution.policy.Rules
import dev.scholarchain.entityresolution.policy.RunContext

/** Behavioural specification for [[BoundedAdjudication]] and [[AdjudicationCache]].
  *
  * The pairs are real engine decisions: each one is produced by `DecisionEngine.decideAuthor` and
  * only its score is then set, so eligibility is exercised against records the validator accepts.
  * The port is a scripted stand-in - no test reaches a network, a model or a clock.
  */
class BoundedAdjudicationSpec extends munit.FunSuite {

  private val ModelVersion: String = "deepseek-flash"

  private val Context: RunContext = RunContext(
    decidedAtUtc = Instant.parse("2026-10-27T00:00:00Z"),
    pipelineRunId = "phase05-local-001",
    snapshotId = "samples-2026-10-24",
    snapshotDate = "2026-10-24",
    transformVersion = "er-transform-1",
    runId = StableIdentifiers.runId("phase05-adjudication-fixture") match {
      case Right(value) => value
      case Left(error) => throw new IllegalStateException(error.message)
    }
  )

  private val Enabled: MatchPolicy = MatchPolicy.V1.copy(adjudicationEnabled = true)

  private def author(id: String, name: String): AuthorProfile =
    AuthorProfile.of(
      memberId = id,
      displayName = name,
      position = None,
      coauthorContext = Vector.empty[String],
      affiliationIds = Vector.empty[String],
      affiliationText = None,
      year = None,
      venue = None,
      orcid = None,
      openalexAuthorId = None,
      dblpAuthorId = None,
      source = SourceType.Crossref
    )

  /** An UNRESOLVED decision for `leftId|rightId` carrying `score`.
    *
    * The names share a prefix, so `name-similarity` is `0.5`: above the `0.35` name floor and below
    * the `0.95` deterministic threshold. The pair is therefore unresolved *by score*, which is the
    * only state an adjudication may act on; a name-floor pair is hard-rule bound and ineligible.
    */
  private def unresolved(leftId: String, rightId: String, score: Double): EngineDecision = {
    val decided = DecisionEngine.decideAuthor(
      author(leftId, "John Robert Smith"),
      author(rightId, "John Robert Smyth"),
      0,
      MatchPolicy.V1,
      Context
    ) match {
      case Right(value) => value
      case Left(errors) =>
        fail("fixture pair was rejected: " + errors.map(_.message).mkString("; "))
    }
    assertEquals(decided.decision.decision, MatchOutcome.Unresolved)
    decided.copy(score = score)
  }

  private def payload(
      request: AdjudicationRequest,
      outcome: AdjudicationOutcome,
      confidence: Double = 0.9,
      modelVersion: String = ModelVersion,
      policyVersion: String = "er-policy-1",
      citedFields: Vector[String] = Vector("name-similarity"),
      reasonCodes: Vector[String] = Vector("FIXTURE_REASON"),
      extraField: Option[(String, String)] = None
  ): String = {
    val base = AdjudicationSchema.encode(
      AdjudicationResponse(
        AdjudicationSchema.SchemaVersion,
        if (request == null) "" else request.candidateAId,
        if (request == null) "" else request.candidateBId,
        outcome,
        confidence,
        reasonCodes,
        citedFields,
        policyVersion,
        AdjudicationPrompt.Version,
        modelVersion
      )
    )
    extraField match {
      case None => base
      case Some(entry) => base.replaceFirst("\\{", "{\"" + entry._1 + "\":\"" + entry._2 + "\",")
    }
  }

  private final class ScriptedAdjudicator(
      answer: AdjudicationRequest => Either[AdjudicationError, String]
  ) extends Adjudicator {

    private val seen = scala.collection.mutable.ArrayBuffer.empty[AdjudicationRequest]

    def requests: Vector[AdjudicationRequest] = seen.toVector

    def adjudicate(request: AdjudicationRequest): Either[AdjudicationError, String] = {
      val _ = seen += request
      answer(request)
    }
  }

  private def failure(message: String): Adjudicator =
    new ScriptedAdjudicator(_ => Left(AdjudicationError.PortFailure(message)))

  test("a disabled policy asks nothing and returns the decisions unchanged") {
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Accept)))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      MatchPolicy.V1,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(port.requests.length, 0)
    assertEquals(run.stats.eligiblePairs, 0)
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
  }

  test("only pairs inside the unresolved band are eligible") {
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Abstain)))
    val run = BoundedAdjudication.apply(
      Vector(
        unresolved("sch1:a", "sch1:b", 0.2),
        unresolved("sch1:c", "sch1:d", 0.6),
        unresolved("sch1:e", "sch1:f", 0.9)
      ),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.eligiblePairs, 1)
    assertEquals(port.requests.length, 1)
    assertEquals(port.requests.head.candidateAId, "sch1:c")
  }

  test("the cap selects the lowest pair keys, so the selection is reproducible") {
    val pairs = Vector(
      unresolved("sch1:e", "sch1:f", 0.6),
      unresolved("sch1:c", "sch1:d", 0.6),
      unresolved("sch1:a", "sch1:b", 0.6),
      unresolved("sch1:i", "sch1:j", 0.6),
      unresolved("sch1:g", "sch1:h", 0.6)
    )
    val capped = Enabled.copy(maxAdjudicationsPerRun = 2)
    val forward =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Abstain)))
    val first = BoundedAdjudication.apply(
      pairs,
      capped,
      forward,
      AdjudicationCache.Empty,
      ModelVersion
    )
    val reverse =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Abstain)))
    val second = BoundedAdjudication.apply(
      pairs.reverse,
      capped,
      reverse,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(first.stats.skippedOverCap, 3)
    assertEquals(first.stats.eligiblePairs, 5)
    assertEquals(first.decisions.map(_.decision.decision).distinct, Vector(MatchOutcome.Unresolved))
    assertEquals(forward.requests.length, 2)
    assertEquals(forward.requests.map(_.candidateAId), Vector("sch1:a", "sch1:c"))
    assertEquals(reverse.requests.map(_.candidateAId), Vector("sch1:a", "sch1:c"))
  }

  test("an accept becomes an ACCEPTED llm-adjudicated decision that still validates") {
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Accept, 0.83)))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    val decision = run.decisions.head
    assertEquals(decision.decision.decision, MatchOutcome.Accepted)
    assertEquals(decision.path, Some(MatchPath.LlmAdjudicated))
    assertEquals(decision.decision.confidence, 0.83)
    assertEquals(decision.decision.modelVersion, Some(ModelVersion))
    assert(decision.decision.reasonCodes.contains(ReasonCodes.LLM_ACCEPT))
    assert(decision.decision.reasonCodes.contains("FIXTURE_REASON"))
    assert(decision.decision.rulesFired.contains(Rules.LlmAdjudication))
    assertEquals(Validators.matchDecision(decision.decision).isRight, true)
    assertEquals(decision.score, 0.6)
    assertEquals(run.stats.accepted, 1)
  }

  test("a reject becomes a REJECTED llm-adjudicated decision") {
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Reject, 0.7)))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    val decision = run.decisions.head
    assertEquals(decision.decision.decision, MatchOutcome.Rejected)
    assertEquals(decision.path, Some(MatchPath.LlmAdjudicated))
    assert(decision.decision.reasonCodes.contains(ReasonCodes.LLM_REJECT))
    assertEquals(run.stats.rejected, 1)
  }

  test("an abstain leaves the pair UNRESOLVED and records why") {
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Abstain, 0.0)))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    val decision = run.decisions.head
    assertEquals(decision.decision.decision, MatchOutcome.Unresolved)
    // An abstention changes nothing but the recorded reason: the score band's route still stands.
    assertEquals(decision.path, Some(MatchPath.Probabilistic))
    assert(decision.decision.reasonCodes.contains(ReasonCodes.LLM_ABSTAIN))
    assertEquals(run.stats.abstained, 1)
    assertEquals(run.stats.invalidResponses, 0)
  }

  test("a name-floor pair is never eligible, so no opinion can accept it") {
    val floor = DecisionEngine.decideAuthor(
      author("sch1:a", "Jane Smith"),
      author("sch1:b", "Zeta Quinn"),
      0,
      MatchPolicy.V1,
      Context
    ) match {
      case Right(value) => value
      case Left(errors) => fail(errors.map(_.message).mkString("; "))
    }
    assert(floor.decision.reasonCodes.contains(ReasonCodes.NAME_FLOOR))
    val inBand = floor.copy(score = 0.6)
    val port =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Accept)))
    val run = BoundedAdjudication.apply(
      Vector(inBand),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.eligiblePairs, 0)
    assertEquals(port.requests.length, 0)
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
  }

  test("a payload with an extra field is rejected and the pair stays UNRESOLVED") {
    val port = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Accept,
          extraField = Some(("orcid", "0000-0002-1825-0097"))
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    val decision = run.decisions.head
    assertEquals(decision.decision.decision, MatchOutcome.Unresolved)
    assert(decision.decision.reasonCodes.contains(ReasonCodes.LLM_INVALID_RESPONSE))
    assertEquals(run.stats.invalidResponses, 1)
    assertEquals(run.stats.accepted, 0)
    assert(run.stats.errors.head.startsWith("sch1:a|sch1:b"))
    assert(run.stats.errors.head.contains("unknown field 'orcid'"))
  }

  test("an answer about a different pair is refused") {
    val port = new ScriptedAdjudicator(request =>
      Right(
        AdjudicationSchema.encode(
          AdjudicationResponse(
            AdjudicationSchema.SchemaVersion,
            "sch1:other",
            request.candidateBId,
            AdjudicationOutcome.Accept,
            0.9,
            Vector("FIXTURE_REASON"),
            Vector("name-similarity"),
            request.policyVersion,
            request.promptVersion,
            request.modelVersion
          )
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.accepted, 0)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("BINDING_MISMATCH"))
    assert(run.stats.errors.head.contains("sch1:other|sch1:b"))
  }

  test("an answer that cites only unobserved fields cannot decide, but may abstain") {
    val citingUnobserved = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Accept,
          citedFields = Vector("affiliation-compatibility")
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      citingUnobserved,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("BINDING_MISMATCH"))
    assert(run.stats.errors.head.contains("must cite at least one observed field"))

    // The same citation is legitimate in an abstention: "I decline because this was never observed".
    val abstainingOnUnobserved = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Abstain,
          0.0,
          citedFields = Vector("affiliation-compatibility")
        )
      )
    )
    val abstained = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      abstainingOnUnobserved,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(abstained.stats.invalidResponses, 0)
    assertEquals(abstained.stats.abstained, 1)
  }

  test("an answer that cites a field the pair does not carry at all is refused") {
    val port = new ScriptedAdjudicator(request =>
      Right(
        payload(request, AdjudicationOutcome.Accept, citedFields = Vector("title-similarity"))
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("does not carry"))
    assert(run.stats.errors.head.contains("title-similarity"))
  }

  test("an answer may not use a reason code the engine reserves for itself") {
    val impersonating = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Accept,
          reasonCodes = Vector("FIXTURE_REASON", ReasonCodes.NAME_FLOOR)
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      impersonating,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.accepted, 0)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("reserves"))
    assert(run.stats.errors.head.contains(ReasonCodes.NAME_FLOOR))
  }

  test("a reject may not use a reserved reason code either") {
    val impersonating = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Reject,
          0.8,
          reasonCodes = Vector(ReasonCodes.SCORE_REJECTED)
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      impersonating,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.rejected, 0)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains(ReasonCodes.SCORE_REJECTED))
  }

  test("an accept may not claim the production abstention code") {
    val impersonating = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Accept,
          0.9,
          reasonCodes = Vector(
            AdjudicationSchema.AdjudicationReasonCodes.ABSTAIN_BY_CONFIGURATION
          )
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      impersonating,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.accepted, 0)
    assertEquals(run.stats.invalidResponses, 1)
    assert(
      run.stats.errors.head.contains(
        AdjudicationSchema.AdjudicationReasonCodes.ABSTAIN_BY_CONFIGURATION
      )
    )
  }

  test("an abstention may cite an observed field as well as an unobserved one") {
    val abstaining = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Abstain,
          0.0,
          citedFields = Vector("name-similarity", "affiliation-compatibility")
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      abstaining,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.invalidResponses, 0)
    assertEquals(run.stats.abstained, 1)
  }

  test("an answer about the wrong second candidate is refused") {
    val port = new ScriptedAdjudicator(request =>
      Right(
        AdjudicationSchema.encode(
          AdjudicationResponse(
            AdjudicationSchema.SchemaVersion,
            request.candidateAId,
            "sch1:other",
            AdjudicationOutcome.Accept,
            0.9,
            Vector("FIXTURE_REASON"),
            Vector("name-similarity"),
            request.policyVersion,
            request.promptVersion,
            request.modelVersion
          )
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("BINDING_MISMATCH"))
    assert(run.stats.errors.head.contains("sch1:a|sch1:other"))
  }

  test("a refused answer is not cached") {
    val port = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Accept,
          citedFields = Vector("affiliation-compatibility")
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.invalidResponses, 1)
    assertEquals(run.cache.size, 0)
  }

  test("a decision that cites no observed field is refused, while an abstention may cite none") {
    val silentDecision = new ScriptedAdjudicator(request =>
      Right(
        payload(request, AdjudicationOutcome.Accept, citedFields = Vector.empty[String])
      )
    )
    val refused = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      silentDecision,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(refused.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(refused.stats.invalidResponses, 1)
    assert(refused.stats.errors.head.contains("must cite at least one observed field"))

    val silentAbstention = new ScriptedAdjudicator(request =>
      Right(
        payload(request, AdjudicationOutcome.Abstain, 0.0, citedFields = Vector.empty[String])
      )
    )
    val allowed = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      silentAbstention,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(allowed.stats.invalidResponses, 0)
    assertEquals(allowed.stats.abstained, 1)
  }

  test("an abstention may carry a reserved reason code, because its codes are never persisted") {
    val abstainingWithReservedCode = new ScriptedAdjudicator(request =>
      Right(
        payload(
          request,
          AdjudicationOutcome.Abstain,
          0.0,
          reasonCodes = Vector("FIXTURE_REASON", ReasonCodes.SCORE_ACCEPTED)
        )
      )
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      abstainingWithReservedCode,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.stats.invalidResponses, 0)
    assertEquals(run.stats.abstained, 1)
    // The abstention's own codes are discarded rather than merged: only the band's code is recorded.
    assert(!run.decisions.head.decision.reasonCodes.contains(ReasonCodes.SCORE_ACCEPTED))
    assert(!run.decisions.head.decision.reasonCodes.contains("FIXTURE_REASON"))
    assert(run.decisions.head.decision.reasonCodes.contains(ReasonCodes.LLM_ABSTAIN))
  }

  test("an adapter that throws is counted rather than aborting the pass") {
    val throwing =
      new ScriptedAdjudicator(_ => throw new IllegalStateException("bedrock endpoint unreachable"))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      throwing,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("PORT_FAILURE"))
    assert(run.stats.errors.head.contains("bedrock endpoint unreachable"))
  }

  test("an adapter that returns no answer at all is counted rather than raising") {
    val silent = new ScriptedAdjudicator(_ => null)
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      silent,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("PORT_FAILURE"))
    assert(run.stats.errors.head.contains("adapter returned no answer"))
  }

  test("an adapter that returns a failure holding null is counted rather than raising") {
    val broken = new ScriptedAdjudicator(_ => Left(null))
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      broken,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("PORT_FAILURE"))
    assert(run.stats.errors.head.contains("adapter returned a null failure"))
  }

  test("a port failure is counted, not raised") {
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      failure("model unavailable"),
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("model unavailable"))
  }

  test("an answer about a different model is refused") {
    val port = new ScriptedAdjudicator(request =>
      Right(payload(request, AdjudicationOutcome.Accept, modelVersion = "some-other-model"))
    )
    val run = BoundedAdjudication.apply(
      Vector(unresolved("sch1:a", "sch1:b", 0.6)),
      Enabled,
      port,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(run.decisions.head.decision.decision, MatchOutcome.Unresolved)
    assertEquals(run.stats.invalidResponses, 1)
    assert(run.stats.errors.head.contains("VERSION_MISMATCH"))
  }

  test("a cached answer is reused without asking the port again") {
    val first =
      new ScriptedAdjudicator(request => Right(payload(request, AdjudicationOutcome.Accept)))
    val decisions = Vector(unresolved("sch1:a", "sch1:b", 0.6))
    val warmed = BoundedAdjudication.apply(
      decisions,
      Enabled,
      first,
      AdjudicationCache.Empty,
      ModelVersion
    )
    assertEquals(first.requests.length, 1)
    assertEquals(warmed.cache.size, 1)
    val second =
      new ScriptedAdjudicator(_ => Left(AdjudicationError.PortFailure("must not be asked")))
    val replay = BoundedAdjudication.apply(decisions, Enabled, second, warmed.cache, ModelVersion)
    assertEquals(second.requests.length, 0)
    assertEquals(replay.stats.cacheHits, 1)
    assertEquals(replay.stats.attempted, 0)
    assertEquals(replay.decisions.head.decision.decision, MatchOutcome.Accepted)
  }

  test("the cache key is stable, order-independent and sensitive to every version") {
    val pair = unresolved("sch1:a", "sch1:b", 0.6)
    val base = AdjudicationRequest(
      pair.decision.sourceId,
      pair.decision.targetId,
      dev.scholarchain.entityresolution.policy.MatchEntityKind.Author,
      pair.vector,
      "er-policy-1",
      AdjudicationPrompt.Version,
      ModelVersion
    )
    val reversed = base.copy(
      features = dev.scholarchain.entityresolution.features.FeatureVector(
        pair.vector.values.reverse
      )
    )
    assertEquals(AdjudicationCache.keyOf(base), AdjudicationCache.keyOf(base))
    assertEquals(AdjudicationCache.keyOf(base).length, 64)
    assertEquals(AdjudicationCache.keyOf(base), AdjudicationCache.keyOf(base).toLowerCase)
    assertEquals(AdjudicationCache.canonicalText(base), AdjudicationCache.canonicalText(reversed))
    assertNotEquals(
      AdjudicationCache.keyOf(base),
      AdjudicationCache.keyOf(base.copy(policyVersion = "er-policy-2"))
    )
    assertNotEquals(
      AdjudicationCache.keyOf(base),
      AdjudicationCache.keyOf(base.copy(promptVersion = "p2"))
    )
    assertNotEquals(
      AdjudicationCache.keyOf(base),
      AdjudicationCache.keyOf(base.copy(modelVersion = "m2"))
    )
    assert(AdjudicationCache.canonicalText(base).startsWith("{\"candidateAId\""))
    assert(AdjudicationCache.canonicalText(base).contains("\"value\":"))
  }

  test("an unavailable feature renders as zero and every value keeps six decimals") {
    val vector = dev.scholarchain.entityresolution.features.FeatureVector(
      Vector(
        dev.scholarchain.entityresolution.features.FeatureValue.absent("name-similarity"),
        dev.scholarchain.entityresolution.features.FeatureValue
          .measured("year-proximity", 0.5)
      )
    )
    val request = AdjudicationRequest(
      "sch1:a",
      "sch1:b",
      dev.scholarchain.entityresolution.policy.MatchEntityKind.Author,
      vector,
      "er-policy-1",
      AdjudicationPrompt.Version,
      ModelVersion
    )
    val text = AdjudicationCache.canonicalText(request)
    assert(text.contains("{\"name\":\"name-similarity\",\"value\":0.000000}"))
    assert(text.contains("{\"name\":\"year-proximity\",\"value\":0.500000}"))
  }

  test("the cache is a value: putting does not mutate the original") {
    val response = AdjudicationResponse(
      AdjudicationSchema.SchemaVersion,
      "sch1:a",
      "sch1:b",
      AdjudicationOutcome.Abstain,
      0.0,
      Vector("X"),
      Vector.empty[String],
      "er-policy-1",
      AdjudicationPrompt.Version,
      ModelVersion
    )
    val filled = AdjudicationCache.Empty.put("key", response)
    assertEquals(AdjudicationCache.Empty.size, 0)
    assertEquals(filled.size, 1)
    assertEquals(filled.get("key"), Some(response))
    assertEquals(filled.get("missing"), None)
  }
}
