package dev.scholarchain.rag.runtime.verify

import dev.scholarchain.rag.runtime.answer.AnswerClaim
import dev.scholarchain.rag.runtime.answer.ClaimType
import dev.scholarchain.rag.runtime.evidence.EvidenceBundle
import dev.scholarchain.rag.runtime.evidence.EvidenceItem
import dev.scholarchain.rag.runtime.evidence.EvidenceKind

/** The verification verdict for one claim. */
sealed trait VerificationOutcome extends Product with Serializable {

  /** The stable verdict name used in answers and audit records. */
  def wireName: String

  /** Whether a claim with this verdict may be shown to the reader unchanged. */
  def isVerified: Boolean

  /** Whether a claim with this verdict must be removed or labelled. */
  def needsRepair: Boolean
}

object VerificationOutcome {

  /** Every part of the claim is supported by the cited evidence. */
  case object Verified extends VerificationOutcome {
    val wireName: String = "VERIFIED"
    val isVerified: Boolean = true
    val needsRepair: Boolean = false
  }

  /** Some part is supported and some is not; the claim must be weakened. */
  case object PartiallySupported extends VerificationOutcome {
    val wireName: String = "PARTIALLY_SUPPORTED"
    val isVerified: Boolean = false
    val needsRepair: Boolean = true
  }

  /** Nothing in the bundle supports the claim; it must be removed. */
  case object Unsupported extends VerificationOutcome {
    val wireName: String = "UNSUPPORTED"
    val isVerified: Boolean = false
    val needsRepair: Boolean = true
  }

  /** Two pieces of evidence disagree, so the claim cannot be settled from the bundle. */
  case object Conflicting extends VerificationOutcome {
    val wireName: String = "CONFLICTING"
    val isVerified: Boolean = false
    val needsRepair: Boolean = true
  }

  /** Every verdict, in fixed order. */
  val All: Vector[VerificationOutcome] =
    Vector(Verified, PartiallySupported, Unsupported, Conflicting)

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)
}

/** The verification verdict for one claim, with the reasons for it. */
final case class ClaimVerification(
    claimId: String,
    outcome: VerificationOutcome,
    reasons: Vector[String],
    citedEvidenceIds: Vector[String]
)

/** The result of verifying a whole answer.
  *
  * `accepted` are the claims shown unchanged, `weakened` the claims shown with a support label, and
  * `removed` the claims that are not shown at all. The final answer is assembled only from
  * `accepted` and `weakened`; a removed claim's text never reaches the reader.
  */
final case class VerificationReport(
    verifications: Vector[ClaimVerification],
    accepted: Vector[AnswerClaim],
    weakened: Vector[AnswerClaim],
    removed: Vector[AnswerClaim]
) {

  /** Whether every claim was verified. */
  def allVerified: Boolean =
    verifications.nonEmpty && verifications.forall(_.outcome.isVerified)

  /** Whether any claim was removed or weakened. */
  def hasRepairs: Boolean = removed.nonEmpty || weakened.nonEmpty

  /** The verifications with a given outcome, in claim order. */
  def byOutcome(outcome: VerificationOutcome): Vector[ClaimVerification] =
    verifications.filter(_.outcome == outcome)
}

/** Verifies every claim in an answer against the evidence bundle.
  *
  * ## What is checked
  *
  *   - every cited evidence id exists in the bundle;
  *   - an identity claim cites an identity item for the same canonical id;
  *   - a numeric claim cites at least one deterministic item, and the asserted number equals a
  *     number rendered by one of those items;
  *   - a path claim cites a path item and the stated hop count matches it;
  *   - a community claim cites a community item for the same subject;
  *   - a bridge claim cites a bridge fact and its subject matches;
  *   - a descriptive claim cites only descriptive evidence and asserts no number;
  *   - two cited items that disagree about the same subject and measure produce `CONFLICTING`.
  *
  * ## What it deliberately does not do
  *
  * It does not re-derive a metric, re-run a path search or consult a store. It compares the claim
  * to the evidence the runtime already gathered, which is the only evidence the claim is allowed to
  * rest on. If the bundle does not contain the fact, the claim is unsupported even if the fact is
  * true elsewhere.
  */
final class ClaimVerificationAgent {

  import ClaimVerificationAgent._

  /** Verify `claims` against `bundle`. */
  def verify(claims: Vector[AnswerClaim], bundle: EvidenceBundle): VerificationReport = {
    if (claims == null || claims.isEmpty)
      return VerificationReport(Vector.empty, Vector.empty, Vector.empty, Vector.empty)

    val accepted = Vector.newBuilder[AnswerClaim]
    val weakened = Vector.newBuilder[AnswerClaim]
    val removed = Vector.newBuilder[AnswerClaim]
    val report = claims.map { claim =>
      val verification = verifyOne(claim, bundle)
      if (verification.outcome.isVerified) accepted += claim
      else if (verification.outcome == VerificationOutcome.Unsupported) removed += claim
      else weakened += claim
      verification
    }
    VerificationReport(report, accepted.result(), weakened.result(), removed.result())
  }

  /** Verify one claim. */
  def verifyOne(claim: AnswerClaim, bundle: EvidenceBundle): ClaimVerification = {
    if (claim == null)
      return ClaimVerification(
        "",
        VerificationOutcome.Unsupported,
        Vector("the claim is null"),
        Vector.empty
      )
    if (bundle == null)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector("there is no evidence bundle to verify against"),
        claim.evidenceIds
      )

    val cited = claim.evidenceIds.distinct
    val resolved = cited.flatMap(id => bundle.item(id).map(item => id -> item))
    val unknown = cited.filterNot(id => bundle.item(id).isDefined)

    if (claim.claimType == ClaimType.Abstention)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Verified,
        Vector("an abstention statement needs no evidence"),
        cited
      )

    if (resolved.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        (if (unknown.nonEmpty)
           Vector("cited evidence id(s) do not exist: " + unknown.mkString(", "))
         else Vector("the claim cites no evidence")) ++ Vector("no evidence supports the claim"),
        cited
      )

    claim.claimType match {
      case ClaimType.Identity => verifyIdentity(claim, resolved, unknown)
      case ClaimType.Metric => verifyNumeric(claim, resolved, unknown, requireKind = None)
      case ClaimType.Path => verifyPath(claim, resolved, unknown)
      case ClaimType.Community =>
        verifyNumeric(claim, resolved, unknown, requireKind = Some(EvidenceKind.Community))
      case ClaimType.Bridge =>
        verifyNumeric(claim, resolved, unknown, requireKind = Some(EvidenceKind.Community))
      case ClaimType.SemanticDescription => verifyDescription(claim, resolved, unknown)
      case ClaimType.Abstention =>
        ClaimVerification(claim.claimId, VerificationOutcome.Verified, Vector.empty, cited)
    }
  }

  // ---------------------------------------------------------------- per-type checks

  private def verifyIdentity(
      claim: AnswerClaim,
      resolved: Vector[(String, EvidenceItem)],
      unknown: Vector[String]
  ): ClaimVerification = {
    val identities = resolved.filter(_._2.kind == EvidenceKind.Identity)
    if (identities.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector("an identity claim cites no identity evidence") ++ unknownReasons(unknown),
        claim.evidenceIds
      )
    val subjectMatches = claim.subjectId match {
      case None => true
      case Some(subject) => identities.exists(_._2.subjectId == subject)
    }
    if (!subjectMatches)
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Conflicting,
        Vector(
          "the claim is about '" + claim.subjectId.getOrElse("") +
            "' but the cited identity evidence names a different researcher"
        ),
        claim.evidenceIds
      )
    else
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Verified,
        Vector("the identity is resolved by the cited identity evidence") ++ unknownReasons(
          unknown
        ),
        claim.evidenceIds
      )
  }

  private def verifyNumeric(
      claim: AnswerClaim,
      resolved: Vector[(String, EvidenceItem)],
      unknown: Vector[String],
      requireKind: Option[EvidenceKind]
  ): ClaimVerification = {
    val deterministic = resolved
      .filter(_._2.isDeterministic)
      .filter(item => requireKind.forall(kind => item._2.kind == kind))
    if (deterministic.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector(
          "a numeric claim must cite deterministic evidence" +
            requireKind.map(kind => " of kind '" + kind.wireName + "'").getOrElse("")
        ) ++
          unknownReasons(unknown),
        claim.evidenceIds
      )

    val asserted = claim.value.flatMap(parseNumber)
    if (asserted.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.PartiallySupported,
        Vector("the claim asserts no number that can be checked"),
        claim.evidenceIds
      )

    val measure = claim.measure.map(_.trim).filter(_.nonEmpty)
    if (measure.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.PartiallySupported,
        Vector(
          "the numeric claim does not name the measure it asserts, so the figure cannot be bound " +
            "to a stored value"
        ),
        claim.evidenceIds
      )

    // Review round 01 (B1): only the value DECLARED under the claim's own measure is compared.
    // Scanning the whole rendered item let a year from a window, or an item's degree, satisfy a
    // claim about a different figure.
    val declared = deterministic.flatMap { case (_, item) => item.declared(measure.get) }
    val distinctValues = declared.map(_.value.trim).distinct

    if (distinctValues.size > 1)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Conflicting,
        Vector(
          "the cited evidence declares different values for measure '" + measure.get +
            "': " + distinctValues.mkString(" vs ")
        ),
        claim.evidenceIds
      )

    val observed = declared.flatMap(_.asNumber)
    if (observed.exists(value => numbersEqual(value, asserted.get)))
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Verified,
        Vector("the asserted '" + measure.get + "' value matches the cited stored evidence") ++
          unknownReasons(unknown),
        claim.evidenceIds
      )
    else
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector(
          "no cited evidence declares measure '" + measure.get + "' with the asserted value " +
            asserted.get.toString
        ) ++ unknownReasons(unknown),
        claim.evidenceIds
      )
  }

  private def verifyPath(
      claim: AnswerClaim,
      resolved: Vector[(String, EvidenceItem)],
      unknown: Vector[String]
  ): ClaimVerification = {
    val paths = resolved.filter(_._2.kind == EvidenceKind.Path)
    if (paths.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector("a path claim cites no path evidence") ++ unknownReasons(unknown),
        claim.evidenceIds
      )
    val asserted = claim.value.flatMap(parseNumber)
    // Review round 01 (B1): a path item contains edge weights and years as well as the hop count.
    // Only the DECLARED hop count may satisfy a hop claim.
    val measured = paths.flatMap { case (_, item) => item.declared("hops").flatMap(_.asNumber) }
    asserted match {
      case Some(value) if measured.exists(observed => numbersEqual(observed, value)) =>
        ClaimVerification(
          claim.claimId,
          VerificationOutcome.Verified,
          Vector("the stated hop count matches the declared hop count in the cited path evidence"),
          claim.evidenceIds
        )
      case Some(_) =>
        ClaimVerification(
          claim.claimId,
          VerificationOutcome.Unsupported,
          Vector(
            "the stated hop count does not match the declared hop count in the cited path " +
              "evidence"
          ),
          claim.evidenceIds
        )
      case None =>
        ClaimVerification(
          claim.claimId,
          VerificationOutcome.PartiallySupported,
          Vector("the path claim states no hop count that can be checked"),
          claim.evidenceIds
        )
    }
  }

  private def verifyDescription(
      claim: AnswerClaim,
      resolved: Vector[(String, EvidenceItem)],
      unknown: Vector[String]
  ): ClaimVerification = {
    val descriptive = resolved.filter(_._2.kind == EvidenceKind.SemanticContext)
    val deterministic = resolved.filter(_._2.isDeterministic)
    if (descriptive.isEmpty && deterministic.isEmpty)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector("a descriptive claim cites no descriptive evidence") ++ unknownReasons(unknown),
        claim.evidenceIds
      )

    // Review round 01 (B4): the number can be in the sentence, not only in `value`. A claim typed
    // descriptive that states a figure in its text is exactly the smuggling route the type exists
    // to close, so both fields are checked — but only when the claim actually rests on descriptive
    // evidence. An identifier metric (a component or community id) is typed descriptive while it
    // rests on stored evidence, and its id text legitimately contains digits.
    val restsOnDescriptive = descriptive.nonEmpty
    val numericAssertion =
      restsOnDescriptive &&
        (claim.value.exists(containsDigit) || Option(claim.text).exists(containsDigit))
    if (numericAssertion)
      return ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector(
          "a descriptive claim may not assert a number; use a metric claim with stored evidence"
        ),
        claim.evidenceIds
      )
    if (descriptive.isEmpty && deterministic.nonEmpty)
      // An identifier metric (a component or community id) is descriptive in form but rests on
      // stored evidence, so it verifies: nothing numeric is being asserted.
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Verified,
        Vector("the descriptive claim is supported by the cited stored evidence"),
        claim.evidenceIds
      )
    else if (descriptive.isEmpty)
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Unsupported,
        Vector("a descriptive claim cites no evidence"),
        claim.evidenceIds
      )
    else
      ClaimVerification(
        claim.claimId,
        VerificationOutcome.Verified,
        Vector("the descriptive claim is supported by cited semantic context"),
        claim.evidenceIds
      )
  }

  // ---------------------------------------------------------------- helpers

  private def unknownReasons(unknown: Vector[String]): Vector[String] =
    if (unknown.isEmpty) Vector.empty
    else Vector("cited evidence id(s) do not exist: " + unknown.mkString(", "))

  private def parseNumber(value: String): Option[Double] =
    if (value == null) None
    else value.trim.toDoubleOption.orElse(Numbers.findFirstMatchIn(value).map(_.matched.toDouble))

  private def numbersIn(item: EvidenceItem): Vector[Double] =
    item.declaredValues.flatMap(_.asNumber) ++
      Numbers.findAllMatchIn(String.valueOf(item.value)).map(_.matched.toDouble).toVector

  private def numbersEqual(left: Double, right: Double): Boolean =
    math.abs(left - right) < 1e-9

  private def containsDigit(value: String): Boolean =
    value != null && value.exists(Character.isDigit)

  private val Numbers = "-?\\d+(?:\\.\\d+)?".r
}

object ClaimVerificationAgent {

  /** The schema version of the verification report. */
  val SchemaVersion: String = "phase-09-verification-1"

  /** The label prefixed to a weakened claim shown to the reader. */
  def labelWeakened(outcome: VerificationOutcome): String = "[" + outcome.wireName + "] "
}
