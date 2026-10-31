package dev.scholarchain.entityresolution.policy

import java.time.Instant

import dev.scholarchain.core.domain.MatchDecision
import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.validation.ValidationError
import dev.scholarchain.core.validation.Validators
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.entityresolution.features.AuthorFeatures
import dev.scholarchain.entityresolution.features.AuthorProfile
import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.features.FeatureVector
import dev.scholarchain.entityresolution.features.WorkFeatures
import dev.scholarchain.entityresolution.features.WorkProfile
import dev.scholarchain.entityresolution.identifiers.IdentifierComparison
import dev.scholarchain.entityresolution.identifiers.IdentifierRules
import dev.scholarchain.entityresolution.identifiers.IdentifierSchemeCodes
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.normalize.PersonNameNormalizer
import dev.scholarchain.entityresolution.normalize.TextNormalizer

/** The route by which a decision was reached.
  *
  * The path is evaluation data: precision and recall are reported per path, because an exact
  * identifier agreement and a probabilistic score are different kinds of claim even when both end
  * in ACCEPTED. [[LlmAdjudicated]] exists so the adjudication order can label its own decisions;
  * nothing in this file produces it.
  */
sealed abstract class MatchPath(val code: String)

object MatchPath {

  /** A shared authoritative identifier decided the pair. */
  case object ExactId extends MatchPath("exact-id")

  /** A deterministic bibliographic rule decided the pair without a score threshold. */
  case object DeterministicBibliographic extends MatchPath("deterministic-bibliographic")

  /** The score band decided the pair. */
  case object Probabilistic extends MatchPath("probabilistic")

  /** A bounded adjudication call decided the pair; produced by the adjudication order only. */
  case object LlmAdjudicated extends MatchPath("llm-adjudicated")

  /** Every path, in the fixed order used by metrics. */
  val values: Vector[MatchPath] =
    Vector(ExactId, DeterministicBibliographic, Probabilistic, LlmAdjudicated)

  /** The path with `code`, or `None` when the code is unknown or `null`. */
  def fromCode(code: String): Option[MatchPath] =
    if (code == null) None else values.find(path => path.code == code)
}

/** Stable reason codes recorded on a [[dev.scholarchain.core.domain.MatchDecision]].
  *
  * A reason code states *why* an outcome was chosen and is the only human-readable explanation a
  * decision carries. The strings are upper snake case and are wire values: renaming one changes the
  * audit contract.
  */
object ReasonCodes {

  /** A non-empty ORCID, OpenAlex author id or DBLP key is equal on both sides. */
  val EXACT_IDENTIFIER_AGREEMENT: String = "EXACT_IDENTIFIER_AGREEMENT"

  /** The same authoritative scheme carries two different present values. */
  val AUTHORITATIVE_ID_CONFLICT: String = "AUTHORITATIVE_ID_CONFLICT"

  /** The deterministic bibliographic author or work rule decided the pair. */
  val DETERMINISTIC_BIBLIOGRAPHIC: String = "DETERMINISTIC_BIBLIOGRAPHIC"

  /** The score reached the accept threshold. */
  val SCORE_ACCEPTED: String = "SCORE_ACCEPTED"

  /** The score fell below the reject threshold. */
  val SCORE_REJECTED: String = "SCORE_REJECTED"

  /** The score fell inside the unresolved band. */
  val UNRESOLVED_BAND: String = "UNRESOLVED_BAND"

  /** The name floor blocked acceptance. */
  val NAME_FLOOR: String = "NAME_FLOOR"

  /** No weighted feature was measured, so there was nothing to score. */
  val NO_EVIDENCE: String = "NO_EVIDENCE"

  /** The common-name guard disabled the deterministic author path.
    *
    * The engine records the guard on `EngineDecision.commonNameGuardActive` rather than inside
    * `reasonCodes`, because the decision rule for a guarded pair is still "the score decided it".
    * The code is reserved for the review queue and the evaluation report, which are the layers that
    * persist the guard alongside the pair.
    */
  val COMMON_NAME_GUARD: String = "COMMON_NAME_GUARD"

  /** A bounded adjudication accepted an unresolved pair. */
  val LLM_ACCEPT: String = "LLM_ACCEPT"

  /** A bounded adjudication rejected an unresolved pair. */
  val LLM_REJECT: String = "LLM_REJECT"

  /** The adjudicator abstained, so the pair stays UNRESOLVED. */
  val LLM_ABSTAIN: String = "LLM_ABSTAIN"

  /** The adjudicator returned a payload the closed response schema rejected. */
  val LLM_INVALID_RESPONSE: String = "LLM_INVALID_RESPONSE"

  /** Every code a decision record may legitimately carry, in the order above.
    *
    * `COMMON_NAME_GUARD` is included even though the engine records the guard on
    * `EngineDecision.commonNameGuardActive` rather than inside `reasonCodes`: the code is reserved
    * for the review queue and the report, and no adjudication may claim it either.
    *
    * An adjudication may contribute codes of its own, but never one of these: a model-supplied code
    * that collided with `NAME_FLOOR` or `AUTHORITATIVE_ID_CONFLICT` would place an engine assertion
    * it never earned into the persisted audit record. [[BoundedAdjudication]] refuses such an
    * answer rather than merging it, and it refuses `ABSTAIN_BY_CONFIGURATION` for the same reason.
    */
  val reserved: Vector[String] =
    Vector(
      EXACT_IDENTIFIER_AGREEMENT,
      AUTHORITATIVE_ID_CONFLICT,
      DETERMINISTIC_BIBLIOGRAPHIC,
      SCORE_ACCEPTED,
      SCORE_REJECTED,
      UNRESOLVED_BAND,
      NAME_FLOOR,
      NO_EVIDENCE,
      COMMON_NAME_GUARD,
      LLM_ACCEPT,
      LLM_REJECT,
      LLM_ABSTAIN,
      LLM_INVALID_RESPONSE
    )
}

/** Stable rule identifiers recorded in `MatchDecision.rulesFired`.
  *
  * The values are lowercase kebab-case, matching the rule names published in the Phase 5 work
  * order, and are wire values like the reason codes.
  */
object Rules {

  /** A shared authoritative identifier decided the pair. */
  val ExactIdentifierAgreement: String = "exact-identifier-agreement"

  /** The same authoritative scheme disagrees, so the pair can never be merged. */
  val AuthoritativeIdConflict: String = "authoritative-id-conflict"

  /** The deterministic bibliographic rule decided the pair. */
  val DeterministicBibliographic: String = "deterministic-bibliographic"

  /** The score band accepted the pair. */
  val ScoreAccepted: String = "score-accepted"

  /** The score band rejected the pair. */
  val ScoreRejected: String = "score-rejected"

  /** The score band left the pair unresolved. */
  val UnresolvedBand: String = "unresolved-band"

  /** The name floor blocked acceptance. */
  val NameFloor: String = "name-floor"

  /** No weighted evidence was measured. */
  val NoEvidence: String = "no-evidence"

  /** The common-name guard disabled the deterministic author path.
    *
    * Reserved for the layers that persist `EngineDecision.commonNameGuardActive`; the engine does
    * not add it to `rulesFired`, because the rule that fired for a guarded pair is still the score
    * band.
    */
  val CommonNameGuard: String = "common-name-guard"

  /** A bounded adjudication decided the pair. */
  val LlmAdjudication: String = "llm-adjudication"
}

/** The immutable run facts a decision is stamped with.
  *
  * No wall-clock value may enter a record, so `decidedAtUtc` is supplied by the caller from the run
  * manifest rather than read inside the engine. `runId` is the content address of that manifest
  * (see `StableIdentifiers.runId`), and `transformVersion` pins the code that produced the
  * features.
  *
  * @param decidedAtUtc
  *   decision instant, taken from the run manifest
  * @param pipelineRunId
  *   the pipeline run the decision belongs to
  * @param snapshotId
  *   the immutable input snapshot id
  * @param snapshotDate
  *   the snapshot date as an ISO-8601 `YYYY-MM-DD` string
  * @param transformVersion
  *   the transformation version that produced the features
  * @param runId
  *   the `sch1:` content address of the run manifest
  */
final case class RunContext(
    decidedAtUtc: Instant,
    pipelineRunId: String,
    snapshotId: String,
    snapshotDate: String,
    transformVersion: String,
    runId: String
) {

  /** Check that the context can stamp a valid record.
    *
    * Requires a non-null instant, non-blank `pipelineRunId`, `snapshotId`, `snapshotDate` and
    * `transformVersion`, and a `sch1:` `runId`. The ISO-8601 shape of `snapshotDate` is checked by
    * `Validators.provenance` when the decision is validated, so this method only rejects the
    * obviously missing values. All problems are collected into one message.
    */
  def validate: Either[String, Unit] = {
    val problems = Vector.newBuilder[String]
    if (decidedAtUtc == null) {
      val _ = problems += "decidedAtUtc must not be null"
    }
    if (DecisionSupport.isBlank(pipelineRunId)) {
      val _ = problems += "pipelineRunId must not be blank"
    }
    if (DecisionSupport.isBlank(snapshotId)) {
      val _ = problems += "snapshotId must not be blank"
    }
    if (DecisionSupport.isBlank(snapshotDate)) {
      val _ = problems += "snapshotDate must not be blank"
    }
    if (DecisionSupport.isBlank(transformVersion)) {
      val _ = problems += "transformVersion must not be blank"
    }
    if (!StableId.isValid(runId)) {
      val _ = problems += "runId must be a sch1: stable id"
    }
    val found = problems.result()
    if (found.isEmpty) Right(()) else Left(found.mkString("; "))
  }
}

/** A decision plus the evidence and route that produced it.
  *
  * [[decision]] is the auditable record; the remaining fields are the engine's working state. The
  * score band is *not* the outcome: the band summarises the evidence, while the outcome states the
  * decision, and a hard rule outranks any band. The route is what the metrics report per path.
  *
  * @param decision
  *   the validated core record
  * @param path
  *   the route that decided the pair, or `None` when no route accepted or rejected it
  * @param band
  *   the score band under the policy, kept for calibration and error analysis
  * @param vector
  *   the feature vector the score was computed from
  * @param score
  *   the score, in `[0, 1]`
  * @param usedWeight
  *   the total weight of the measured features; `0.0` means no evidence
  * @param commonNameGuardActive
  *   whether the common-name guard disabled the deterministic author path for this pair
  */
final case class EngineDecision(
    decision: MatchDecision,
    path: Option[MatchPath],
    band: ScoreBand,
    vector: FeatureVector,
    score: Double,
    usedWeight: Double,
    commonNameGuardActive: Boolean
)

/** Whether one authoritative scheme disagrees across a candidate pair.
  *
  * @param conflict
  *   true when at least one scheme carries two different present values
  * @param conflictingSchemes
  *   the disagreeing scheme codes, in authority order, highest authority first
  */
final case class ConflictResult(conflict: Boolean, conflictingSchemes: Vector[String])

/** Detection of authoritative identifier conflicts.
  *
  * A conflict exists only when the *same* scheme holds two different present values. An ORCID on
  * one side and a DBLP key on the other are answers to different questions, so comparing them would
  * manufacture disagreement; missing, blank and malformed values are evidence absence, which
  * [[IdentifierRules.compare]] already reports as `absent`.
  *
  * A conflict is never a score question: the decision engine refuses to merge a conflicting pair
  * regardless of how strong the remaining evidence is, and never sends it to adjudication.
  */
object ConflictDetection {

  /** Conflict over the author schemes ORCID, OpenAlex and DBLP, in that authority order. */
  def author(left: AuthorProfile, right: AuthorProfile): ConflictResult =
    if (left == null || right == null) ConflictResult(conflict = false, Vector.empty[String])
    else {
      val authority = IdentifierSchemeCodes.authorAuthority
      val found = Vector.newBuilder[String]
      var index = 0
      while (index < authority.length) {
        val scheme = authority(index)
        val leftValue =
          if (scheme == IdentifierSchemeCodes.Orcid) left.orcid
          else if (scheme == IdentifierSchemeCodes.OpenAlex) left.openalexAuthorId
          else left.dblpAuthorId
        val rightValue =
          if (scheme == IdentifierSchemeCodes.Orcid) right.orcid
          else if (scheme == IdentifierSchemeCodes.OpenAlex) right.openalexAuthorId
          else right.dblpAuthorId
        if (
          IdentifierRules.compare(scheme, leftValue, rightValue) == IdentifierComparison.Disagree
        ) {
          val _ = found += scheme
        }
        index += 1
      }
      val schemes = found.result()
      ConflictResult(schemes.nonEmpty, schemes)
    }

  /** Conflict over the work schemes DOI, arXiv and OpenAlex, in that authority order. */
  def work(left: WorkProfile, right: WorkProfile): ConflictResult =
    if (left == null || right == null) ConflictResult(conflict = false, Vector.empty[String])
    else {
      val authority = IdentifierSchemeCodes.workAuthority
      val found = Vector.newBuilder[String]
      var index = 0
      while (index < authority.length) {
        val scheme = authority(index)
        val leftValue =
          if (scheme == IdentifierSchemeCodes.Doi) left.doi
          else if (scheme == IdentifierSchemeCodes.Arxiv) left.arxivId
          else left.openalexWorkId
        val rightValue =
          if (scheme == IdentifierSchemeCodes.Doi) right.doi
          else if (scheme == IdentifierSchemeCodes.Arxiv) right.arxivId
          else right.openalexWorkId
        if (
          IdentifierRules.compare(scheme, leftValue, rightValue) == IdentifierComparison.Disagree
        ) {
          val _ = found += scheme
        }
        index += 1
      }
      val schemes = found.result()
      ConflictResult(schemes.nonEmpty, schemes)
    }
}

/** The deterministic decision engine for author and work identity.
  *
  * Rules are evaluated in a published order, and the first rule that applies decides the pair. Hard
  * rules come before the score because a score is a summary and a conflict is a fact: a pair with
  * two different ORCIDs is not "probably the same person with a low score".
  *
  * Every produced record is validated with `Validators.matchDecision` before it is returned, and
  * the methods return `Either[Vector[ValidationError], EngineDecision]` rather than throwing. The
  * alternative - throwing on an invalid record - would let an unvalidated decision reach a caller
  * in a `catch` block; returning the typed errors lets the CLI surface them and lets a test assert
  * on them without exception-based control flow. Nothing in this object reads a clock, a random
  * source, the environment, or mutable state.
  */
object DecisionEngine {

  /** Decide whether two author profiles are the same researcher.
    *
    * Rule order:
    *
    *   1. authoritative identifier conflict, settled independently of the score
    *   2. exact identifier agreement
    *   3. no evidence at all
    *   4. the name floor
    *   5. the deterministic bibliographic author path, unless the common-name guard is active
    *   6. the score band
    *
    * The two profiles are put into canonical `memberId` order before any evidence is computed, so
    * argument order cannot change the record; a caller that already orders its input is unaffected.
    *
    * @param left
    *   one author profile; `null` is treated as a fully absent side
    * @param right
    *   the other author profile; `null` is treated as a fully absent side
    * @param commonNameCount
    *   how often the pair's normalised name occurs in the run's member index; a negative count is
    *   read as zero
    * @param policy
    *   the versioned policy; `null` is rejected with a typed error
    * @param context
    *   the run facts the record is stamped with; `null` is rejected with a typed error
    */
  def decideAuthor(
      left: AuthorProfile,
      right: AuthorProfile,
      commonNameCount: Int,
      policy: MatchPolicy,
      context: RunContext
  ): Either[Vector[ValidationError], EngineDecision] =
    if (policy == null) Left(DecisionSupport.missing("policy"))
    else if (context == null) Left(DecisionSupport.missing("context"))
    else {
      val ordered = DecisionSupport.order(
        DecisionSupport.authorId(left),
        left,
        DecisionSupport.authorId(right),
        right
      )
      val first = ordered._1
      val second = ordered._2
      val vector = AuthorFeatures.features(first, second)
      val scored = Scoring.score(vector, MatchPolicy.weightsFor(policy, MatchEntityKind.Author))
      val band = Scoring.bandOf(policy, scored.score)
      val conflict = ConflictDetection.author(first, second)
      val guard = DecisionSupport.commonNameGuardActive(vector, commonNameCount, policy)
      val outcome =
        authorOutcome(policy, vector, scored, band, conflict, guard)
      val decision = DecisionSupport.build(
        sourceId = DecisionSupport.authorId(first),
        targetId = DecisionSupport.authorId(second),
        features = vector.toMap,
        outcome = outcome.outcome,
        confidence = outcome.confidence,
        reasonCodes = outcome.reasons,
        rulesFired = outcome.rules,
        policy = policy,
        context = context
      )
      DecisionSupport.validated(
        EngineDecision(decision, outcome.path, band, vector, scored.score, scored.usedWeight, guard)
      )
    }

  /** Decide whether two work profiles are the same publication.
    *
    * Rule order:
    *
    *   1. authoritative identifier conflict
    *   2. exact work identifier agreement
    *   3. no evidence at all
    *   4. the deterministic work path (equal non-empty titles, the same stated year, and the same
    *      first-author family key)
    *   5. the score band
    *
    * @param left
    *   one work profile; `null` is treated as a fully absent side
    * @param right
    *   the other work profile; `null` is treated as a fully absent side
    * @param policy
    *   the versioned policy; `null` is rejected with a typed error
    * @param context
    *   the run facts the record is stamped with; `null` is rejected with a typed error
    */
  def decideWork(
      left: WorkProfile,
      right: WorkProfile,
      policy: MatchPolicy,
      context: RunContext
  ): Either[Vector[ValidationError], EngineDecision] =
    if (policy == null) Left(DecisionSupport.missing("policy"))
    else if (context == null) Left(DecisionSupport.missing("context"))
    else {
      val ordered = DecisionSupport.order(
        DecisionSupport.workId(left),
        left,
        DecisionSupport.workId(right),
        right
      )
      val first = ordered._1
      val second = ordered._2
      val vector = WorkFeatures.features(first, second)
      val scored = Scoring.score(vector, MatchPolicy.weightsFor(policy, MatchEntityKind.Work))
      val band = Scoring.bandOf(policy, scored.score)
      val conflict = ConflictDetection.work(first, second)
      val outcome = workOutcome(vector, scored, band, conflict, first, second)
      val decision = DecisionSupport.build(
        sourceId = DecisionSupport.workId(first),
        targetId = DecisionSupport.workId(second),
        features = vector.toMap,
        outcome = outcome.outcome,
        confidence = outcome.confidence,
        reasonCodes = outcome.reasons,
        rulesFired = outcome.rules,
        policy = policy,
        context = context
      )
      DecisionSupport.validated(
        EngineDecision(decision, outcome.path, band, vector, scored.score, scored.usedWeight, false)
      )
    }

  /** Re-stamp `original` with an outcome reached outside the rule chain.
    *
    * The only caller is the bounded adjudication layer. Three properties are enforced here rather
    * than trusted to that caller: a conflicting pair is never revisable (a conflict is a fact, not
    * an opinion), an `Accept` or `Reject` revision is labelled with [[MatchPath.LlmAdjudicated]],
    * and the resulting record is re-validated with `Validators.matchDecision`, so an adjudicated
    * decision carries exactly the same schema guarantees as a rule-decided one.
    *
    * The feature vector, the score, the band, the pair ids, the policy version, the run id and the
    * provenance are preserved: an adjudication may change the outcome, never the evidence.
    *
    * @param original
    *   the engine decision being revised; `null` is rejected
    * @param outcome
    *   the new outcome; `null`, `Conflict` and a re-stated `Unresolved` are refused
    * @param confidence
    *   the new confidence, clamped into `[0.0, 1.0]` and rounded to six decimals
    * @param reasonCodes
    *   the reason codes of the revision, replacing the original ones
    * @param rule
    *   the rule identifier appended to `rulesFired`
    * @param modelVersion
    *   the model the revision must be attributed to; `None` for a non-model revision
    */
  def revise(
      original: EngineDecision,
      outcome: MatchOutcome,
      confidence: Double,
      reasonCodes: Vector[String],
      rule: String,
      modelVersion: Option[String]
  ): Either[Vector[ValidationError], EngineDecision] =
    if (original == null) Left(DecisionSupport.missing("original"))
    else if (original.decision == null) Left(DecisionSupport.missing("original.decision"))
    else if (outcome == null) Left(DecisionSupport.missing("outcome"))
    else if (outcome == MatchOutcome.Conflict) {
      Left(
        Vector(
          ValidationError.InconsistentValue(
            "outcome",
            MatchOutcome.Accepted.code + " or " + MatchOutcome.Rejected.code,
            outcome.code
          )
        )
      )
    } else if (outcome == MatchOutcome.Unresolved) {
      Left(
        Vector(
          ValidationError.InconsistentValue(
            "outcome",
            MatchOutcome.Accepted.code + " or " + MatchOutcome.Rejected.code,
            outcome.code
          )
        )
      )
    } else if (outcome == MatchOutcome.Accepted && blockedByHardRule(original)) {
      Left(
        Vector(
          ValidationError.InconsistentValue(
            "outcome",
            "REJECTED or UNRESOLVED, because a hard rule already forbade acceptance",
            outcome.code
          )
        )
      )
    } else {
      val record = original.decision
      val revised = record.copy(
        decision = outcome,
        confidence = NormalizationNumbers.round6(NormalizationNumbers.clamp01(confidence)),
        reasonCodes = if (reasonCodes == null) Vector.empty[String] else reasonCodes,
        rulesFired = if (record.rulesFired == null) Vector(rule) else record.rulesFired :+ rule,
        modelVersion = modelVersion
      )
      Validators.matchDecision(revised) match {
        case Left(errors) => Left(errors)
        case Right(_) =>
          Right(original.copy(decision = revised, path = Some(MatchPath.LlmAdjudicated)))
      }
    }

  /** True when a hard rule on `decision` forbids acceptance. */
  private def blockedByHardRule(decision: EngineDecision): Boolean = {
    val reasons = decision.decision.reasonCodes
    reasons != null &&
    (reasons.contains(ReasonCodes.NAME_FLOOR) || reasons.contains(ReasonCodes.NO_EVIDENCE))
  }

  /** Record an extra reason code on `original` without changing its outcome.
    *
    * The bounded adjudication layer uses this for an abstention or an invalid response: the pair
    * stays UNRESOLVED, but the record must say that an adjudication was attempted and why it did
    * not settle anything. Nothing else on the record changes, and the result is re-validated.
    *
    * @param original
    *   the engine decision being annotated; `null` is rejected
    * @param reasonCodes
    *   the complete replacement set of reason codes
    */
  def annotate(
      original: EngineDecision,
      reasonCodes: Vector[String]
  ): Either[Vector[ValidationError], EngineDecision] =
    if (original == null) Left(DecisionSupport.missing("original"))
    else if (original.decision == null) Left(DecisionSupport.missing("original.decision"))
    else {
      val revised = original.decision.copy(
        reasonCodes = if (reasonCodes == null) Vector.empty[String] else reasonCodes
      )
      Validators.matchDecision(revised) match {
        case Left(errors) => Left(errors)
        case Right(_) => Right(original.copy(decision = revised))
      }
    }

  private def authorOutcome(
      policy: MatchPolicy,
      vector: FeatureVector,
      scored: ScoreResult,
      band: ScoreBand,
      conflict: ConflictResult,
      commonNameGuardActive: Boolean
  ): RuleOutcome = {
    val identifierAgreement = vector(FeatureNames.IdentifierAgreement)
    val nameSimilarity = vector(FeatureNames.NameSimilarity)
    val initials = vector(FeatureNames.InitialAgreement)
    val yearProximity = vector(FeatureNames.YearProximity)
    val coauthorOverlap = vector(FeatureNames.CoauthorOverlap)
    val affiliation = vector(FeatureNames.AffiliationCompatibility)

    if (conflict.conflict) {
      RuleOutcome(
        MatchOutcome.Conflict,
        None,
        1.0,
        Vector(Rules.AuthoritativeIdConflict),
        Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT)
      )
    } else if (identifierAgreement == 1.0) {
      RuleOutcome(
        MatchOutcome.Accepted,
        Some(MatchPath.ExactId),
        1.0,
        Vector(Rules.ExactIdentifierAgreement),
        Vector(ReasonCodes.EXACT_IDENTIFIER_AGREEMENT)
      )
    } else if (scored.usedWeight == 0.0) {
      RuleOutcome(
        MatchOutcome.Unresolved,
        None,
        0.0,
        Vector(Rules.NoEvidence),
        Vector(ReasonCodes.NO_EVIDENCE)
      )
    } else if (
      vector.isAvailable(FeatureNames.NameSimilarity) &&
      nameSimilarity < policy.nameFloor &&
      identifierAgreement < 1.0
    ) {
      RuleOutcome(
        MatchOutcome.Unresolved,
        None,
        scored.score,
        Vector(Rules.NameFloor),
        Vector(ReasonCodes.NAME_FLOOR)
      )
    } else if (
      !commonNameGuardActive &&
      nameSimilarity >= 0.95 &&
      initials == 1.0 &&
      yearProximity >= 0.5 &&
      (coauthorOverlap >= 0.5 || affiliation >= 0.5)
    ) {
      RuleOutcome(
        MatchOutcome.Accepted,
        Some(MatchPath.DeterministicBibliographic),
        scored.score,
        Vector(Rules.DeterministicBibliographic),
        Vector(ReasonCodes.DETERMINISTIC_BIBLIOGRAPHIC)
      )
    } else {
      bandOutcome(band, scored.score)
    }
  }

  private def workOutcome(
      vector: FeatureVector,
      scored: ScoreResult,
      band: ScoreBand,
      conflict: ConflictResult,
      left: WorkProfile,
      right: WorkProfile
  ): RuleOutcome = {
    val identifierAgreement = vector(FeatureNames.WorkIdentifierAgreement)
    if (conflict.conflict) {
      RuleOutcome(
        MatchOutcome.Conflict,
        None,
        1.0,
        Vector(Rules.AuthoritativeIdConflict),
        Vector(ReasonCodes.AUTHORITATIVE_ID_CONFLICT)
      )
    } else if (identifierAgreement == 1.0) {
      RuleOutcome(
        MatchOutcome.Accepted,
        Some(MatchPath.ExactId),
        1.0,
        Vector(Rules.ExactIdentifierAgreement),
        Vector(ReasonCodes.EXACT_IDENTIFIER_AGREEMENT)
      )
    } else if (scored.usedWeight == 0.0) {
      RuleOutcome(
        MatchOutcome.Unresolved,
        None,
        0.0,
        Vector(Rules.NoEvidence),
        Vector(ReasonCodes.NO_EVIDENCE)
      )
    } else if (DecisionSupport.isDeterministicWork(left, right)) {
      RuleOutcome(
        MatchOutcome.Accepted,
        Some(MatchPath.DeterministicBibliographic),
        scored.score,
        Vector(Rules.DeterministicBibliographic),
        Vector(ReasonCodes.DETERMINISTIC_BIBLIOGRAPHIC)
      )
    } else {
      bandOutcome(band, scored.score)
    }
  }

  private def bandOutcome(band: ScoreBand, score: Double): RuleOutcome =
    if (band == ScoreBand.Accepted) {
      RuleOutcome(
        MatchOutcome.Accepted,
        Some(MatchPath.Probabilistic),
        score,
        Vector(Rules.ScoreAccepted),
        Vector(ReasonCodes.SCORE_ACCEPTED)
      )
    } else if (band == ScoreBand.Rejected) {
      RuleOutcome(
        MatchOutcome.Rejected,
        Some(MatchPath.Probabilistic),
        score,
        Vector(Rules.ScoreRejected),
        Vector(ReasonCodes.SCORE_REJECTED)
      )
    } else {
      RuleOutcome(
        MatchOutcome.Unresolved,
        Some(MatchPath.Probabilistic),
        score,
        Vector(Rules.UnresolvedBand),
        Vector(ReasonCodes.UNRESOLVED_BAND)
      )
    }

  /** What one rule chain concluded: outcome, route, confidence and the audit codes. */
  private final case class RuleOutcome(
      outcome: MatchOutcome,
      path: Option[MatchPath],
      confidence: Double,
      rules: Vector[String],
      reasons: Vector[String]
  )
}

/** Null-safe helpers shared by the engine, the context and the conflict detector. */
private[policy] object DecisionSupport {

  /** `null` becomes `""`; every other value is returned unchanged. */
  def stringOrEmpty(value: String): String = if (value == null) "" else value

  /** True when `value` is `null`, empty or whitespace only. */
  def isBlank(value: String): Boolean = value == null || value.trim.isEmpty

  /** The `memberId` of `profile`, or `""` when the profile or its id is absent. */
  def authorId(profile: AuthorProfile): String =
    if (profile == null) "" else stringOrEmpty(profile.memberId)

  /** The `workId` of `profile`, or `""` when the profile or its id is absent. */
  def workId(profile: WorkProfile): String =
    if (profile == null) "" else stringOrEmpty(profile.workId)

  /** Put two values in ascending id order, so argument order can never change a record.
    *
    * The canonical order is the published `sourceId < targetId` order of the pair-key. A `null` id
    * sorts first, as the core feature comparator does.
    */
  def order[A](leftId: String, left: A, rightId: String, right: A): (A, A) =
    if (stringOrEmpty(leftId).compareTo(stringOrEmpty(rightId)) <= 0) (left, right)
    else (right, left)

  /** The common-name guard: no identifier corroboration and a name that occurs too often.
    *
    * The test reads the feature value, so an unavailable `identifier-agreement` counts as `0.0`:
    * absent identifiers are absent corroboration. A negative count is read as zero.
    */
  def commonNameGuardActive(
      vector: FeatureVector,
      commonNameCount: Int,
      policy: MatchPolicy
  ): Boolean =
    vector != null &&
      policy != null &&
      vector(FeatureNames.IdentifierAgreement) == 0.0 &&
      commonNameCount >= policy.commonNameFrequency

  /** The deterministic work rule.
    *
    * Requires equal non-empty normalised titles, the same stated year, and equal non-empty
    * first-author family keys.
    *
    * `WorkProfile.authorNames` is a normalised, de-duplicated, **sorted** set (see
    * `ProfileDerivation.normalisedSet`), so the positional first author is not recoverable from a
    * profile. The rule therefore uses the lexicographically first recorded author name as a stable
    * stand-in. It is symmetric under argument swapping and reproducible, and it is only ever an
    * additional conjunct on an already-equal title and year - never a reason to accept on its own.
    */
  def isDeterministicWork(left: WorkProfile, right: WorkProfile): Boolean = {
    val leftTitle = normalisedTitle(left)
    val rightTitle = normalisedTitle(right)
    val leftKey = firstAuthorFamilyKey(left)
    leftTitle.nonEmpty &&
    leftTitle == rightTitle &&
    sameStatedYear(left, right) &&
    leftKey.nonEmpty &&
    leftKey == firstAuthorFamilyKey(right)
  }

  /** The title folded with the shared title normaliser; `""` when the title is absent.
    *
    * The fold is recomputed from the raw title rather than read from `normalizedTitle`, so a
    * directly constructed profile cannot defeat the rule with a stale normalised field. For a
    * factory-built profile the two agree by construction.
    */
  def normalisedTitle(profile: WorkProfile): String =
    if (profile == null) ""
    else {
      val title = stringOrEmpty(profile.title)
      if (title.trim.isEmpty) "" else TextNormalizer.normaliseTitle(title)
    }

  /** The family key of the first author the source listed, or `""`.
    *
    * `WorkProfile.authorNames` is a normalised, de-duplicated, sorted set, so it cannot answer
    * which author came first. `WorkProfile.firstAuthorName` preserves the observed order; when it
    * is absent - a hand-built profile - the sorted head is the documented fallback, which keeps the
    * rule symmetric and reproducible but is weaker evidence.
    */
  def firstAuthorFamilyKey(profile: WorkProfile): String = {
    if (profile == null) ""
    else {
      val name = profile.firstAuthorName match {
        case Some(value) => value
        case None =>
          val names =
            if (profile.authorNames == null) Vector.empty[String] else profile.authorNames
          if (names.isEmpty) "" else names.head
      }
      if (name == null || name.trim.isEmpty) ""
      else PersonNameNormalizer.familyKey(PersonNameNormalizer.split(name))
    }
  }

  /** True when both profiles state a year and the years are equal. */
  def sameStatedYear(left: WorkProfile, right: WorkProfile): Boolean =
    left != null &&
      right != null &&
      left.year != null &&
      right.year != null &&
      left.year.isDefined &&
      right.year.isDefined &&
      left.year.get == right.year.get

  /** Build the auditable core record.
    *
    * A decision is derived by ScholarChain from two source records, so its provenance is a
    * ScholarChain provenance: the source name is `SCHOLARCHAIN`, the source record id is the stable
    * pair key `"<sourceId>|<targetId>"`, and the snapshot, run and transformation fields are the
    * run's. It is deliberately not one side's source provenance, because neither source record is
    * the thing that was produced.
    */
  def build(
      sourceId: String,
      targetId: String,
      features: Map[String, Double],
      outcome: MatchOutcome,
      confidence: Double,
      reasonCodes: Vector[String],
      rulesFired: Vector[String],
      policy: MatchPolicy,
      context: RunContext
  ): MatchDecision = {
    val provenance = Provenance(
      sourceName = SourceType.ScholarChain.code,
      sourceRecordId = sourceId + "|" + targetId,
      snapshotId = context.snapshotId,
      snapshotDate = context.snapshotDate,
      pipelineRunId = context.pipelineRunId,
      retrievedAtUtc = context.decidedAtUtc,
      transformVersion = context.transformVersion,
      checksum = None
    )
    MatchDecision(
      sourceId = sourceId,
      targetId = targetId,
      features = features,
      decision = outcome,
      confidence = NormalizationNumbers.round6(NormalizationNumbers.clamp01(confidence)),
      reasonCodes = reasonCodes,
      policyVersion = policy.policyVersion,
      runId = context.runId,
      rulesFired = rulesFired,
      modelVersion = None,
      decidedAtUtc = context.decidedAtUtc,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
  }

  /** Validate the produced record, keeping the typed errors instead of raising. */
  def validated(engineDecision: EngineDecision): Either[Vector[ValidationError], EngineDecision] =
    Validators.matchDecision(engineDecision.decision) match {
      case Right(_) => Right(engineDecision)
      case Left(errors) => Left(errors)
    }

  /** A one-element error result for a `null` argument. */
  def missing(field: String): Vector[ValidationError] =
    Vector(ValidationError.MissingField(field))
}
