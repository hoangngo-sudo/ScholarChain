package dev.scholarchain.rag.runtime.answer

import dev.scholarchain.rag.runtime.evidence.EvidenceBundle

/** The closed set of claim types an answer may make.
  *
  * The type decides what evidence can verify the claim. A [[ClaimType.Metric]] claim must cite a
  * deterministic metric item; a [[ClaimType.Identity]] claim must cite a resolved identity; a
  * [[ClaimType.SemanticDescription]] claim is the only one allowed to rest on vector similarity,
  * and it may not contain a number. Keeping this closed stops a model describing a count as "a
  * general observation" and slipping past verification.
  */
sealed trait ClaimType extends Product with Serializable {

  /** The stable type name used in claims, prompts and audit records. */
  def wireName: String

  /** Whether the claim asserts a number that must be checked against a stored value. */
  def assertsNumber: Boolean
}

object ClaimType {

  /** A researcher's canonical identity. */
  case object Identity extends ClaimType {
    val wireName: String = "identity"
    val assertsNumber: Boolean = false
  }

  /** A collaboration metric with an exact value. */
  case object Metric extends ClaimType {
    val wireName: String = "metric"
    val assertsNumber: Boolean = true
  }

  /** A coauthorship path between two researchers. */
  case object Path extends ClaimType {
    val wireName: String = "path"
    val assertsNumber: Boolean = true
  }

  /** A community membership or size. */
  case object Community extends ClaimType {
    val wireName: String = "community"
    val assertsNumber: Boolean = true
  }

  /** A structural bridge claim (popularity versus bridge importance). */
  case object Bridge extends ClaimType {
    val wireName: String = "bridge"
    val assertsNumber: Boolean = true
  }

  /** A descriptive, non-numeric observation. */
  case object SemanticDescription extends ClaimType {
    val wireName: String = "semantic-description"
    val assertsNumber: Boolean = false
  }

  /** A statement of missing evidence or abstention. Needs no supporting evidence. */
  case object Abstention extends ClaimType {
    val wireName: String = "abstention"
    val assertsNumber: Boolean = false
  }

  /** Every type, in a fixed order. */
  val All: Vector[ClaimType] =
    Vector(Identity, Metric, Path, Community, Bridge, SemanticDescription, Abstention)

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)

  /** Resolve a stable type name, or `None`. */
  def fromWireName(name: String): Option[ClaimType] =
    if (name == null) None else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))
}

/** One material claim in an answer, linked to the evidence that supports it.
  *
  * `value` carries the asserted value or figure when the claim is numeric; `text` is the sentence
  * the user reads. `measure` names **which** figure the claim asserts (`publication-count`,
  * `members`, `hops`, `bridge-score`, …). Verification compares `value` against the cited item's
  * declared value for that same measure, so a claim that cites a real item but asserts a different
  * number in it — a year from the item's window, or the item's degree instead of its weighted
  * degree — is `UNSUPPORTED` rather than silently `VERIFIED`.
  *
  * `subjectId` is the researcher or community the claim is about, so an identity claim cannot be
  * silently attached to the wrong person.
  *
  * @param claimId
  *   stable claim id within the answer, `C1`, `C2`, …
  * @param claimType
  *   the closed claim type
  * @param text
  *   the sentence shown to the reader
  * @param value
  *   the asserted figure, if any
  * @param subjectId
  *   the researcher/community id the claim is about
  * @param evidenceIds
  *   the bundle ids this claim cites; a material claim cites at least one
  * @param measure
  *   the declared measure the figure belongs to; required for a numeric claim
  */
final case class AnswerClaim(
    claimId: String,
    claimType: ClaimType,
    text: String,
    value: Option[String],
    subjectId: Option[String],
    evidenceIds: Vector[String],
    measure: Option[String] = None
) {

  /** Whether the claim cites evidence. */
  def hasEvidence: Boolean = evidenceIds.nonEmpty
}

/** The structured answer draft a model returns, before verification.
  *
  * The draft is untrusted model output. It is validated by [[AnswerSynthesisAgent.validate]], not
  * trusted: unknown evidence ids, untyped claims and a numeric claim without a value are all
  * repaired into a rejected draft rather than passed on.
  */
final case class AnswerDraft(
    summary: String,
    claims: Vector[AnswerClaim],
    uncertainties: Vector[String],
    abstained: Boolean
)

/** What the synthesis agent hands the model: the rendered prompt **and** the bundle it renders.
  *
  * The prompt alone is a lossy projection of the bundle — it is truncated to a character budget
  * ([[AnswerPrompt.MaxPromptChars]]), so a figure near the budget can be severed. A model that
  * re-parses the prompt therefore sees a different bundle from the one the agent built. Passing the
  * structured bundle alongside the prompt lets a model read declared values, subject ids, kinds and
  * evidence ids from the source of truth, and use `prompt` only for prose such as the question
  * text.
  *
  * @param prompt
  *   the rendered prompt, possibly truncated at the character budget
  * @param bundle
  *   the complete evidence bundle the prompt was rendered from
  */
final case class AnswerRequest(prompt: String, bundle: EvidenceBundle)

/** The synthesis model port.
  *
  * A model returns a structured draft. The port has no free-text side channel: everything the
  * answer claims must appear as an [[AnswerClaim]] with evidence ids, so verification sees the
  * whole answer.
  *
  * The model receives an [[AnswerRequest]], which carries the structured bundle as well as the
  * rendered prompt. Reading figures from `request.bundle` rather than re-parsing `request.prompt`
  * keeps a claim's value authoritative even when the prompt was truncated.
  *
  * `modelId` and `promptVersion` are recorded on the audit record. A disabled live model returns a
  * typed error instead of calling the network.
  */
trait AnswerModel {

  /** The stable model identity recorded in the audit record. */
  def modelId: String

  /** The prompt version the model expects. */
  def promptVersion: String

  /** Produce a structured draft for `request`, which carries the bundle and its rendered prompt. */
  def draft(request: AnswerRequest): Either[AnswerError, AnswerDraft]
}

/** The synthesis failure surface. */
sealed trait AnswerError extends Product with Serializable {

  /** A human-readable description. Not a programmatic contract. */
  def message: String
}

object AnswerError {

  /** The model is declared for identification only and must not be invoked. */
  final case class ModelInvocationDisabled(modelId: String) extends AnswerError {
    def message: String =
      "answer model '" + modelId + "' is declared but invocation is disabled"
  }

  /** The model was transiently unavailable; retryable within the bounded policy. */
  final case class ModelUnavailable(modelId: String, reason: String) extends AnswerError {
    def message: String = "answer model '" + modelId + "' unavailable: " + reason
  }

  /** The model returned output that violates the contract. */
  final case class MalformedOutput(modelId: String, reason: String) extends AnswerError {
    def message: String = "answer model '" + modelId + "' produced malformed output: " + reason
  }
}
