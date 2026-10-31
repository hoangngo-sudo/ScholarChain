package dev.scholarchain.entityresolution.adjudication

import dev.scholarchain.entityresolution.features.FeatureVector
import dev.scholarchain.entityresolution.policy.MatchEntityKind

/** A failure to obtain a usable adjudication.
  *
  * The codes are stable wire values: a report groups failures by code, so adding a case is a
  * contract addition, not a refactor. Nothing here probes an exception message.
  */
sealed abstract class AdjudicationError(val code: String) extends Product with Serializable {

  /** The human-readable explanation, in one sentence. */
  def detail: String

  /** `code: detail`, the form used by reports and by the CLI's error lines. */
  def message: String = code + ": " + detail
}

object AdjudicationError {

  /** The payload was not a valid [[AdjudicationResponse]]: not JSON, not an object, an unknown
    * field, a missing field, a wrong type, an out-of-range value or an unsupported version.
    */
  final case class InvalidResponse(detail: String) extends AdjudicationError("INVALID_RESPONSE")

  /** The adjudicator itself failed: a transport error, a timeout or an unavailable model. */
  final case class PortFailure(detail: String) extends AdjudicationError("PORT_FAILURE")

  /** A response answered about a different policy, prompt or model than the one asked. */
  final case class VersionMismatch(field: String, expected: String, found: String)
      extends AdjudicationError("VERSION_MISMATCH") {

    def detail: String =
      field + " mismatch: asked for '" + expected + "', answered '" + found + "'"
  }

  /** A response that is well formed but not about this question.
    *
    * Four cases reach here: the answer names a different candidate pair, it cites a feature the
    * pair does not carry at all, it decides while citing only fields that were never observed, or
    * it uses a reason code the engine reserves for itself. Each is refused rather than repaired, so
    * an answer can only ever revise the pair it was asked about, on evidence that was actually
    * supplied, using a code vocabulary it cannot forge.
    */
  final case class BindingMismatch(detail: String) extends AdjudicationError("BINDING_MISMATCH")
}

/** One question put to the adjudicator.
  *
  * The request carries the pair, the measured evidence and the four versions that pin the question.
  * It carries no identifier, no source record and no ability to change a feature, so an adjudicator
  * cannot be asked to invent evidence. [[entityKind]] selects the published fixed feature order, so
  * the cache key never depends on map iteration order.
  *
  * @param candidateAId
  *   the lower pair id
  * @param candidateBId
  *   the higher pair id
  * @param entityKind
  *   whether the pair is an author pair or a work pair
  * @param features
  *   the measured feature vector the decision engine produced
  * @param policyVersion
  *   the version of the policy that produced the vector
  * @param promptVersion
  *   the version of the adjudication prompt
  * @param modelVersion
  *   the model identity the answer must be attributed to
  */
final case class AdjudicationRequest(
    candidateAId: String,
    candidateBId: String,
    entityKind: MatchEntityKind,
    features: FeatureVector,
    policyVersion: String,
    promptVersion: String,
    modelVersion: String
)

/** The published adjudication prompt version.
  *
  * A prompt is part of the evidence: changing its wording changes the answers, so the cache key
  * includes this value and a new prompt invalidates every cached response.
  */
object AdjudicationPrompt {

  /** The only prompt version this build publishes. */
  val Version: String = "er-adjudication-prompt-1"
}

/** The port through which an unresolved pair may be put to a language model.
  *
  * The port returns the **raw payload text**, not a decoded record, and deliberately so: decoding
  * happens once, in [[BoundedAdjudication]], with the closed [[AdjudicationSchema]]. A port that
  * decoded its own answer would let an adapter widen the schema, and the strictness would then be a
  * property of the adapter rather than of the contract.
  *
  * No implementation in this phase performs a network call. A Bedrock adapter is later-phase work.
  */
trait Adjudicator {

  /** Ask the adjudicator about `request`; return the response payload text. */
  def adjudicate(request: AdjudicationRequest): Either[AdjudicationError, String]
}

/** The only production adjudicator: it always abstains, without any network access.
  *
  * Abstention is the honest default. With adjudication disabled nothing is asked; with it enabled
  * but no model wired, every eligible pair stays UNRESOLVED. The payload itself carries
  * `ABSTAIN_BY_CONFIGURATION`; the decision record the band writes carries `LLM_ABSTAIN`, because
  * only the band's own vocabulary reaches `MatchDecision.reasonCodes`.
  */
final class AbstainingAdjudicator extends Adjudicator {

  def adjudicate(request: AdjudicationRequest): Either[AdjudicationError, String] =
    if (request == null) {
      Left(AdjudicationError.PortFailure("request is null"))
    } else {
      Right(
        AdjudicationSchema.abstainPayload(
          request.candidateAId,
          request.candidateBId,
          request.policyVersion,
          request.promptVersion,
          request.modelVersion
        )
      )
    }
}
