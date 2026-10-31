package dev.scholarchain.entityresolution.policy

import java.time.Instant

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.validation.Validators
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.features.WorkProfile
import dev.scholarchain.entityresolution.identifiers.IdentifierSchemeCodes

/** Behavioural specification for [[DecisionEngine]], [[ConflictDetection]] and [[RunContext]].
  *
  * Every case is hand-checkable: the feature values are either `1.0`, `0.0` or one documented
  * ratio, and the weights are the published [[MatchPolicy.V1]] weights. Every decision the engine
  * returns is also required to pass `Validators.matchDecision`, because a decision that cannot be
  * validated is not a decision.
  */
class DecisionEngineSpec extends munit.FunSuite {

  /** A real ORCID accepted by the ISO 7064 MOD 11-2 check. */
  private val OrcidOne: String = "0000-0002-1825-0097"

  /** A second real-shaped ORCID that differs from [[OrcidOne]] at the check character. */
  private val OrcidTwo: String = "0000-0002-1694-233X"

  private val DecisionInstant: Instant = Instant.parse("2026-10-24T00:00:00Z")

  private val Context: RunContext = RunContext(
    decidedAtUtc = DecisionInstant,
    pipelineRunId = "phase05-local-001",
    snapshotId = "samples-2026-10-24",
    snapshotDate = "2026-10-24",
    transformVersion = "er-transform-1",
    runId = stableRunId("phase05-policy-fixture")
  )

  /** A run id computed with the production formula; throwing here is confined to the test helper.
    */
  private def stableRunId(manifestText: String): String =
    StableIdentifiers.runId(manifestText) match {
      case Right(value) => value
      case Left(error) =>
        throw new IllegalStateException("test fixture run id is invalid: " + error.message)
    }

  private def author(
      id: String,
      name: String,
      position: Option[Int] = None,
      coauthors: Vector[String] = Vector.empty[String],
      affiliationIds: Vector[String] = Vector.empty[String],
      year: Option[Int] = None,
      venue: Option[String] = None,
      orcid: Option[String] = None,
      openalex: Option[String] = None,
      dblp: Option[String] = None,
      source: SourceType = SourceType.Crossref
  ): AuthorProfile =
    AuthorProfile.of(
      memberId = id,
      displayName = name,
      position = position,
      coauthorContext = coauthors,
      affiliationIds = affiliationIds,
      affiliationText = None,
      year = year,
      venue = venue,
      orcid = orcid,
      openalexAuthorId = openalex,
      dblpAuthorId = dblp,
      source = source
    )

  private def work(
      id: String,
      title: String,
      year: Option[Int] = None,
      venue: Option[String] = None,
      doi: Option[String] = None,
      arxiv: Option[String] = None,
      openalex: Option[String] = None,
      authors: Vector[String] = Vector.empty[String],
      source: SourceType = SourceType.Crossref
  ): WorkProfile =
    WorkProfile.of(
      workId = id,
      title = title,
      year = year,
      venue = venue,
      doi = doi,
      arxivId = arxiv,
      openalexWorkId = openalex,
      authorNames = authors,
      source = source
    )

  private def authorDecision(
      left: AuthorProfile,
      right: AuthorProfile,
      commonNameCount: Int = 0,
      policy: MatchPolicy = MatchPolicy.V1,
      context: RunContext = Context
  ): EngineDecision =
    DecisionEngine.decideAuthor(left, right, commonNameCount, policy, context) match {
      case Right(value) =>
        assert(
          Validators.matchDecision(value.decision).isRight,
          "engine produced a decision the core validator rejects"
        )
        value
      case Left(errors) =>
        fail("engine rejected a valid input: " + errors.map(error => error.message).mkString("; "))
    }

  private def workDecision(
      left: WorkProfile,
      right: WorkProfile,
      policy: MatchPolicy = MatchPolicy.V1,
      context: RunContext = Context
  ): EngineDecision =
    DecisionEngine.decideWork(left, right, policy, context) match {
      case Right(value) =>
        assert(
          Validators.matchDecision(value.decision).isRight,
          "engine produced a decision the core validator rejects"
        )
        value
      case Left(errors) =>
        fail("engine rejected a valid input: " + errors.map(error => error.message).mkString("; "))
    }

  // ---------------------------------------------------------------------------
  // Author rules
  // ---------------------------------------------------------------------------

  test("the work rule uses the first author the source listed, not the alphabetically first") {
    // Both works begin with "Zoe Alpha" and both second authors sort before her, so a rule that
    // read the sorted author set would compare "beta" with "gamma" and refuse the merge.
    val left = work(
      id = "member:w1",
      title = "A study of tests",
      year = Some(2001),
      authors = Vector("Zoe Alpha", "Aaron Beta")
    )
    val right = work(
      id = "member:w2",
      title = "A study of tests",
      year = Some(2001),
      authors = Vector("Zoe Alpha", "Carl Gamma")
    )

    val decided = workDecision(left, right)

    assertEquals(left.firstAuthorName, Some("Zoe Alpha"))
    assertEquals(left.authorNames, Vector("aaron beta", "zoe alpha"))
    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.DeterministicBibliographic): Option[MatchPath])
  }

  test("a hard-rule-bound decision can never be revised into an acceptance") {
    val floor = authorDecision(
      author("member:a", "Jane Smith"),
      author("member:b", "Zeta Quinn")
    )
    assert(floor.decision.reasonCodes.contains(ReasonCodes.NAME_FLOOR))
    val refused = DecisionEngine.revise(
      floor,
      MatchOutcome.Accepted,
      1.0,
      Vector(ReasonCodes.LLM_ACCEPT),
      Rules.LlmAdjudication,
      Some("deepseek-flash")
    )
    assertEquals(refused.isLeft, true)
    val rejected = DecisionEngine.revise(
      floor,
      MatchOutcome.Rejected,
      0.9,
      Vector(ReasonCodes.LLM_REJECT),
      Rules.LlmAdjudication,
      Some("deepseek-flash")
    )
    assertEquals(rejected.map(_.decision.decision), Right(MatchOutcome.Rejected))
  }

  test("exact identifier agreement is accepted despite a dissimilar name") {
    val left = author("member:a", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))
    val right = author("member:b", "Zoe Quill", year = Some(1990), orcid = Some(OrcidOne))

    val decided = authorDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.ExactId): Option[MatchPath])
    assertEquals(decided.decision.confidence, 1.0)
    assertEquals(decided.decision.rulesFired, Vector(Rules.ExactIdentifierAgreement))
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.EXACT_IDENTIFIER_AGREEMENT))
    assertEquals(decided.decision.policyVersion, "er-policy-1")
    assertEquals(decided.decision.modelVersion, None: Option[String])
  }

  test("two different ORCIDs are a conflict and are never accepted") {
    val left = author(
      "member:a",
      "Eve Jensen",
      position = Some(0),
      coauthors = Vector("Alice Smith"),
      affiliationIds = Vector("inst:mit"),
      year = Some(2020),
      venue = Some("Journal of Tests"),
      orcid = Some(OrcidOne)
    )
    val right = author(
      "member:b",
      "Eve Jensen",
      position = Some(0),
      coauthors = Vector("Alice Smith"),
      affiliationIds = Vector("inst:mit"),
      year = Some(2020),
      venue = Some("Journal of Tests"),
      orcid = Some(OrcidTwo)
    )

    val decided = authorDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Conflict: MatchOutcome)
    assertEquals(decided.path, None: Option[MatchPath])
    assertEquals(decided.decision.confidence, 1.0)
    assertEquals(decided.decision.rulesFired, Vector(Rules.AuthoritativeIdConflict))
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT))
    assertEquals(decided.band, ScoreBand.Unresolved: ScoreBand)
    assertEquals(decided.score, 0.661236)
  }

  test("conflicting schemes are reported in authority order") {
    val left = author(
      "member:a",
      "Eve Jensen",
      orcid = Some(OrcidOne),
      openalex = Some("A123"),
      dblp = Some("home/k/alpha:1")
    )
    val right = author(
      "member:b",
      "Eve Jensen",
      orcid = Some(OrcidTwo),
      openalex = Some("A456"),
      dblp = Some("home/k/beta:1")
    )

    val conflict = ConflictDetection.author(left, right)

    assert(conflict.conflict)
    assertEquals(
      conflict.conflictingSchemes,
      Vector(
        IdentifierSchemeCodes.Orcid,
        IdentifierSchemeCodes.OpenAlex,
        IdentifierSchemeCodes.Dblp
      )
    )
  }

  test("identifiers on different schemes are not a conflict") {
    val left = author("member:a", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))
    val right = author("member:b", "Eve Jensen", year = Some(2020), dblp = Some("home/k/knuth:1"))

    val conflict = ConflictDetection.author(left, right)

    assert(!conflict.conflict)
    assertEquals(conflict.conflictingSchemes, Vector.empty[String])
    assert(
      !authorDecision(left, right).decision.decision.equals(MatchOutcome.Conflict),
      "cross-scheme identifiers must not produce a conflict"
    )
  }

  test("no weighted evidence is unresolved with no route") {
    val nameOnly = MatchPolicy.V1.copy(authorWeights = Map(FeatureNames.NameSimilarity -> 1.0))
    val left = author("member:a", "")
    val right = author("member:b", "")

    val decided = authorDecision(left, right, policy = nameOnly)

    assertEquals(decided.decision.decision, MatchOutcome.Unresolved: MatchOutcome)
    assertEquals(decided.path, None: Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.0)
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.NO_EVIDENCE))
    assertEquals(decided.usedWeight, 0.0)
  }

  test("the name floor turns an otherwise rejected pair into an unresolved one") {
    val left = author("member:a", "Eve Jensen")
    val right = author("member:b", "Zoe Quill")

    val decided = authorDecision(left, right)

    assertEquals(decided.band, ScoreBand.Rejected: ScoreBand)
    assertEquals(decided.decision.decision, MatchOutcome.Unresolved: MatchOutcome)
    assertEquals(decided.path, None: Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.032692)
    assertEquals(decided.decision.rulesFired, Vector(Rules.NameFloor))
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.NAME_FLOOR))
  }

  test("the deterministic author path accepts a corroborated pair") {
    val left =
      author("member:a", "Eve Jensen", year = Some(2020), affiliationIds = Vector("inst:mit"))
    val right =
      author("member:b", "Eve Jensen", year = Some(2020), affiliationIds = Vector("inst:mit"))

    val decided = authorDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.DeterministicBibliographic): Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.996154)
    assertEquals(decided.decision.rulesFired, Vector(Rules.DeterministicBibliographic))
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.DETERMINISTIC_BIBLIOGRAPHIC))
    assert(!decided.commonNameGuardActive)
  }

  test("a common name disables the deterministic author path but not the score") {
    val left =
      author("member:a", "Eve Jensen", year = Some(2020), affiliationIds = Vector("inst:mit"))
    val right =
      author("member:b", "Eve Jensen", year = Some(2020), affiliationIds = Vector("inst:mit"))

    val decided = authorDecision(left, right, commonNameCount = 5)

    assert(decided.commonNameGuardActive)
    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.Probabilistic): Option[MatchPath])
    assertEquals(decided.decision.rulesFired, Vector(Rules.ScoreAccepted))
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.SCORE_ACCEPTED))
  }

  test("the common-name guard needs both a zero identifier feature and the frequency floor") {
    val left = author(
      "member:a",
      "Eve Jensen",
      year = Some(2020),
      affiliationIds = Vector("inst:mit"),
      orcid = Some(OrcidOne)
    )
    val right = author(
      "member:b",
      "Eve Jensen",
      year = Some(2020),
      affiliationIds = Vector("inst:mit"),
      orcid = Some(OrcidOne)
    )

    val decided = authorDecision(left, right, commonNameCount = 50)

    assert(!decided.commonNameGuardActive)
    assertEquals(decided.path, Some(MatchPath.ExactId): Option[MatchPath])
  }

  test("a mid-band score is unresolved through the probabilistic path") {
    val left = author(
      "member:a",
      "Eve Jensen",
      position = Some(0),
      coauthors = Vector("Alice Smith"),
      affiliationIds = Vector("inst:mit"),
      year = Some(2020),
      venue = Some("Journal of Tests")
    )
    val right = author(
      "member:b",
      "Eve Jensen",
      position = Some(3),
      coauthors = Vector("Bob Jones"),
      affiliationIds = Vector("inst:stanford"),
      year = Some(2020),
      venue = Some("Journal of Testing")
    )

    val decided = authorDecision(left, right)

    assertEquals(decided.band, ScoreBand.Unresolved: ScoreBand)
    assertEquals(decided.decision.decision, MatchOutcome.Unresolved: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.Probabilistic): Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.531356)
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.UNRESOLVED_BAND))
  }

  test("a low score is rejected through the probabilistic path") {
    val left = author(
      "member:a",
      "Eve Jensen",
      coauthors = Vector("Alice Smith"),
      affiliationIds = Vector("inst:mit"),
      year = Some(2020),
      venue = Some("Journal of Tests"),
      orcid = Some(OrcidOne)
    )
    val right = author(
      "member:b",
      "Eve Jensen",
      coauthors = Vector("Bob Jones"),
      affiliationIds = Vector("inst:stanford"),
      year = Some(2000),
      venue = Some("Journal of Testing")
    )

    val decided = authorDecision(left, right)

    assertEquals(decided.band, ScoreBand.Rejected: ScoreBand)
    assertEquals(decided.decision.decision, MatchOutcome.Rejected: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.Probabilistic): Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.299863)
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.SCORE_REJECTED))
  }

  // ---------------------------------------------------------------------------
  // Work rules
  // ---------------------------------------------------------------------------

  test("two different DOIs are a work conflict") {
    val left = work("work:a", "A Study of Entity Resolution", doi = Some("10.1000/one"))
    val right = work("work:b", "A Study of Entity Resolution", doi = Some("10.1000/two"))

    val decided = workDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Conflict: MatchOutcome)
    assertEquals(decided.path, None: Option[MatchPath])
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT))
  }

  test("an equal DOI in two spellings is an exact work match") {
    val left =
      work("work:a", "A Study of Entity Resolution", doi = Some("https://doi.org/10.1000/ABC"))
    val right = work("work:b", "A Different Title Entirely", doi = Some("10.1000/abc"))

    val decided = workDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.ExactId): Option[MatchPath])
    assertEquals(decided.decision.confidence, 1.0)
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.EXACT_IDENTIFIER_AGREEMENT))
  }

  test("the deterministic work path accepts equal titles, year and first author") {
    val left = work(
      "work:a",
      "A Study of Entity Resolution",
      year = Some(2020),
      authors = Vector("Alice Smith", "Bob Jones")
    )
    val right = work(
      "work:b",
      "A Study of Entity Resolution",
      year = Some(2020),
      authors = Vector("Alice Smith", "Carol Diaz")
    )

    val decided = workDecision(left, right)

    assertEquals(decided.decision.decision, MatchOutcome.Accepted: MatchOutcome)
    assertEquals(decided.path, Some(MatchPath.DeterministicBibliographic): Option[MatchPath])
    assertEquals(decided.decision.confidence, 0.875362)
    assertEquals(decided.decision.rulesFired, Vector(Rules.DeterministicBibliographic))
  }

  test("a year difference blocks the deterministic work path") {
    val left = work(
      "work:a",
      "A Study of Entity Resolution",
      year = Some(2020),
      authors = Vector("Alice Smith")
    )
    val right = work(
      "work:b",
      "A Study of Entity Resolution",
      year = Some(2021),
      authors = Vector("Alice Smith")
    )

    val decided = workDecision(left, right)

    assertEquals(decided.path, Some(MatchPath.Probabilistic): Option[MatchPath])
    assertEquals(decided.decision.reasonCodes, Vector(ReasonCodes.SCORE_ACCEPTED))
  }

  // ---------------------------------------------------------------------------
  // Record construction and determinism
  // ---------------------------------------------------------------------------

  test("the record carries a ScholarChain provenance and the run context instant") {
    val left = author("member:a", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))
    val right = author("member:b", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))

    val decided = authorDecision(left, right)

    assertEquals(decided.decision.sourceId, "member:a")
    assertEquals(decided.decision.targetId, "member:b")
    assertEquals(decided.decision.provenance.sourceName, "SCHOLARCHAIN")
    assertEquals(decided.decision.provenance.sourceRecordId, "member:a|member:b")
    assertEquals(decided.decision.provenance.snapshotId, Context.snapshotId)
    assertEquals(decided.decision.provenance.snapshotDate, Context.snapshotDate)
    assertEquals(decided.decision.provenance.pipelineRunId, Context.pipelineRunId)
    assertEquals(decided.decision.provenance.transformVersion, Context.transformVersion)
    assertEquals(decided.decision.provenance.checksum, None: Option[String])
    assertEquals(decided.decision.decidedAtUtc, DecisionInstant)
    assertEquals(decided.decision.runId, Context.runId)
  }

  test("argument order does not change the recorded decision") {
    val left = author("member:a", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))
    val right = author("member:b", "Eve Jensen", year = Some(2020), orcid = Some(OrcidOne))

    assertEquals(authorDecision(left, right).decision, authorDecision(right, left).decision)
  }

  test("the same inputs produce the same decision twice") {
    val left = author("member:a", "Eve Jensen", year = Some(2020))
    val right = author("member:b", "Eve Jensen", year = Some(2021))

    assertEquals(authorDecision(left, right), authorDecision(left, right))
  }

  test("the decision instant comes from the run context") {
    val left = author("member:a", "Eve Jensen", year = Some(2020))
    val right = author("member:b", "Eve Jensen", year = Some(2021))
    val later = Context.copy(decidedAtUtc = Instant.parse("2026-10-25T00:00:00Z"))

    val first = authorDecision(left, right)
    val second = authorDecision(left, right, context = later)

    assertEquals(first.decision.decidedAtUtc, DecisionInstant)
    assertEquals(second.decision.decidedAtUtc, Instant.parse("2026-10-25T00:00:00Z"))
    assertNotEquals(first.decision, second.decision)
    assertEquals(first.vector, second.vector)
  }

  test("missing arguments are returned as validation errors instead of raising") {
    assert(DecisionEngine.decideAuthor(null, null, 0, null, Context).isLeft)
    assert(DecisionEngine.decideAuthor(null, null, 0, MatchPolicy.V1, Context).isLeft)
    assert(DecisionEngine.decideWork(null, null, MatchPolicy.V1, null).isLeft)
    assert(DecisionEngine.decideWork(null, null, MatchPolicy.V1, Context).isLeft)
  }

  // ---------------------------------------------------------------------------
  // Run context
  // ---------------------------------------------------------------------------

  test("a complete run context validates") {
    assertEquals(Context.validate, Right(()): Either[String, Unit])
  }

  test("a run context with a blank field or a malformed run id is rejected") {
    assert(Context.copy(pipelineRunId = "  ").validate.isLeft)
    assert(Context.copy(snapshotId = "").validate.isLeft)
    assert(Context.copy(snapshotDate = null).validate.isLeft)
    assert(Context.copy(transformVersion = "").validate.isLeft)
    assert(Context.copy(decidedAtUtc = null).validate.isLeft)
    Context.copy(runId = "not-a-stable-id").validate match {
      case Right(_) => fail("a malformed run id must be rejected")
      case Left(message) => assert(message.contains("sch1:"), message)
    }
  }
}
