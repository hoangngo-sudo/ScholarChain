package dev.scholarchain.rag.runtime

import dev.scholarchain.rag.runtime.answer.AnswerClaim
import dev.scholarchain.rag.runtime.verify.ClaimVerificationAgent
import dev.scholarchain.rag.runtime.verify.VerificationOutcome
import dev.scholarchain.rag.runtime.verify.VerificationReport

/** One shown claim and its verdict. */
final case class VerifiedClaim(claim: AnswerClaim, outcome: VerificationOutcome)

/** The final, user-facing answer after verification.
  *
  * Only verified claims and clearly-labelled partially-supported or conflicting claims contribute a
  * line. A removed claim contributes nothing to `text` and is not in `claims`; it is kept in
  * `removedClaims` so the audit record and a reader who asks can see what was discarded. That split
  * is the whole guarantee: an unsupported sentence is never part of the answer the user reads.
  *
  * @param text
  *   the answer as the user reads it
  * @param claims
  *   the claims shown, each with its verification verdict
  * @param removedClaims
  *   claims dropped because no evidence supported them
  * @param uncertainties
  *   what the answer could not establish
  * @param abstained
  *   whether the workflow declined to answer
  */
final case class FinalAnswer(
    text: String,
    claims: Vector[VerifiedClaim],
    removedClaims: Vector[AnswerClaim],
    uncertainties: Vector[String],
    abstained: Boolean
) {

  /** The claim ids the answer shows. */
  def shownClaimIds: Vector[String] = claims.map(_.claim.claimId)

  /** Whether every shown claim is fully verified. */
  def allVerified: Boolean = claims.nonEmpty && claims.forall(_.outcome.isVerified)
}

object FinalAnswer {

  /** Assemble the answer from the verification report.
    *
    * The order is: summary, one line per shown claim, then the uncertainty block. A weakened
    * claim's line is prefixed with its verdict name and lists the evidence it rests on, so the
    * reader can see exactly how strong the support is.
    */
  def render(
      summary: String,
      report: VerificationReport,
      uncertainties: Vector[String],
      abstained: Boolean
  ): FinalAnswer = {
    val outcomeById: Map[String, VerificationOutcome] =
      report.verifications.map(verification => verification.claimId -> verification.outcome).toMap

    val shown = report.accepted.map(claim => claim -> VerificationOutcome.Verified) ++
      report.weakened.map(claim =>
        claim -> outcomeById.getOrElse(claim.claimId, VerificationOutcome.PartiallySupported)
      )

    val lines = Vector.newBuilder[String]
    lines += (if (summary == null || summary.trim.isEmpty) "No answer was produced."
              else summary.trim)
    shown.foreach { case (claim, outcome) =>
      val line =
        if (outcome == VerificationOutcome.Verified) claim.text
        else ClaimVerificationAgent.labelWeakened(outcome) + claim.text + " " + renderSupport(claim)
      lines += ("- " + line)
    }
    if (uncertainties.nonEmpty) {
      lines += "Uncertainty and missing evidence:"
      uncertainties.distinct.foreach(reason => lines += ("- " + reason))
    }

    FinalAnswer(
      text = lines.result().mkString("\n") + "\n",
      claims = shown.map { case (claim, outcome) => VerifiedClaim(claim, outcome) },
      removedClaims = report.removed,
      uncertainties = uncertainties.distinct,
      abstained = abstained
    )
  }

  /** An abstaining answer that names what could not be established. */
  def abstain(summary: String, reasons: Vector[String]): FinalAnswer = {
    val empty = VerificationReport(Vector.empty, Vector.empty, Vector.empty, Vector.empty)
    render(summary, empty, reasons, abstained = true)
  }

  private def renderSupport(claim: AnswerClaim): String =
    if (claim.evidenceIds.isEmpty) "(no supporting evidence)"
    else "(support: " + claim.evidenceIds.mkString(", ") + ")"
}
