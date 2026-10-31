package dev.scholarchain.entityresolution.eval

import java.time.Instant

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.entityresolution.evidence.MemberView
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.features.WorkProfile
import dev.scholarchain.entityresolution.policy.DecisionEngine
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.RunContext

/** Deterministic fixtures for the evaluation and review-queue suites.
  *
  * Every decision is a real engine record whose outcome, score and path are then set to the case a
  * test needs, so the harness sees records with the correct ids, features, provenance and run id.
  * The labels used by the evaluation suite are synthetic test data: they are never written to the
  * phase gold-set directory, which is human-owned.
  */
object PairReportFixture {

  val Context: RunContext = RunContext(
    decidedAtUtc = Instant.parse("2026-10-27T00:00:00Z"),
    pipelineRunId = "phase05-test-001",
    snapshotId = "samples-2026-10-24",
    snapshotDate = "2026-10-24",
    transformVersion = "er-transform-1",
    runId = StableIdentifiers.runId("phase05-eval-fixture") match {
      case Right(value) => value
      case Left(error) => throw new IllegalStateException(error.message)
    }
  )

  /** An engine decision for `leftId|rightId` with the requested score, outcome and path. */
  def decision(
      kind: MatchEntityKind,
      leftId: String,
      rightId: String,
      score: Double,
      outcome: MatchOutcome,
      path: Option[MatchPath]
  ): EngineDecision = {
    val base =
      if (kind == MatchEntityKind.Work) {
        DecisionEngine.decideWork(work(leftId), work(rightId), MatchPolicy.V1, Context)
      } else {
        DecisionEngine.decideAuthor(author(leftId), author(rightId), 0, MatchPolicy.V1, Context)
      }
    base match {
      case Right(value) =>
        value.copy(
          score = score,
          path = path,
          decision = value.decision.copy(decision = outcome, confidence = score)
        )
      case Left(errors) => throw new IllegalStateException(errors.map(_.message).mkString("; "))
    }
  }

  /** A pair report for the `index`-th synthetic pair of `kind`. */
  def report(
      kind: MatchEntityKind,
      index: Int,
      score: Double,
      outcome: MatchOutcome,
      path: Option[MatchPath]
  ): PairReport = {
    val suffix = if (kind == MatchEntityKind.Work) "w" else ""
    val leftId = "sch1:" + pad(index) + suffix + "a"
    val rightId = "sch1:" + pad(index) + suffix + "b"
    PairReport(
      entityKind = kind,
      memberA = view(leftId, "Smith, Jane", 1950 + (index % 40)),
      memberB = view(rightId, "Smith, Janet", 1955 + (index % 40)),
      blockKeys = Vector("name:test:" + pad(index)),
      decision = decision(kind, leftId, rightId, score, outcome, path)
    )
  }

  private def view(id: String, name: String, year: Int): MemberView =
    MemberView(
      memberId = id,
      displayName = name,
      normalizedName = name.toLowerCase.replace(",", ""),
      initials = "sj",
      orcid = None,
      openalexAuthorId = None,
      dblpAuthorId = None,
      workTitle = "A study of " + year.toString,
      year = Some(year),
      venue = Some("journal of tests"),
      coauthorContext = Vector("doe john"),
      affiliation = None,
      sourceRecordId = "rec-" + id
    )

  private def author(id: String): AuthorProfile =
    AuthorProfile.of(
      memberId = id,
      displayName = "Alpha, One",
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

  private def work(id: String): WorkProfile =
    WorkProfile.of(
      workId = id,
      title = "A study",
      year = Some(1950),
      venue = None,
      doi = None,
      arxivId = None,
      openalexWorkId = None,
      authorNames = Vector("alpha one"),
      source = SourceType.Crossref
    )

  private def pad(index: Int): String = {
    val digits = index.toString
    val missing = 4 - digits.length
    val out = new StringBuilder
    var position = 0
    while (position < missing) {
      out.append('0')
      position = position + 1
    }
    out.append(digits).toString
  }
}
