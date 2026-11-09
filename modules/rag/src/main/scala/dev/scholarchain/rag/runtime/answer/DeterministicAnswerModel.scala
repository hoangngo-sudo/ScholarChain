package dev.scholarchain.rag.runtime.answer

import dev.scholarchain.rag.runtime.evidence.EvidenceItem
import dev.scholarchain.rag.runtime.evidence.EvidenceKind

/** A deterministic [[AnswerModel]] test double that answers only from the bundle.
  *
  * This is a **TEST DOUBLE and a local-run model**, not a language model. It reads the structured
  * [[AnswerRequest.bundle]] the agent built and emits one typed claim per evidence item it
  * understands, with the exact figures the bundle carried. It has three deliberate properties:
  *
  *   - it never invents a value: every claim copies a declared figure from an evidence item;
  *   - it never cites an id that is not present in `request.bundle`;
  *   - it abstains when the bundle contains no deterministic item that bears on the question.
  *
  * The double does **not** re-parse the rendered prompt. The prompt is a lossy, possibly truncated
  * projection of the bundle, so a double driven by it would lose figures the prompt dropped and
  * could cite a severed value. Reading `request.bundle` keeps the double authoritative even when
  * the prompt was cut at [[AnswerPrompt.MaxPromptChars]].
  *
  * That makes it useful for two things. It exercises the whole synthesis → validation →
  * verification path end to end without a network call, and it is a reference for what a real model
  * must be constrained to do. It is not evidence of model quality, and it must be named
  * `local-deterministic-answer-v1` wherever its output is reported.
  *
  * ## Scenario support
  *
  * Tests need a model that misbehaves in specific ways. The optional `policy` lets a spec request a
  * draft that omits a claim, mis-quotes a number, cites an unknown id, labels a figure as
  * descriptive, or returns malformed output. The default policy is the honest one.
  */
final class DeterministicAnswerModel(
    policy: DeterministicAnswerModel.Policy = DeterministicAnswerModel.Policy.honest
) extends AnswerModel {

  import DeterministicAnswerModel._

  val modelId: String = ModelId

  val promptVersion: String = AnswerPrompt.Version

  def draft(request: AnswerRequest): Either[AnswerError, AnswerDraft] = {
    if (policy == Policy.malformed)
      return Left(AnswerError.MalformedOutput(modelId, "policy requests malformed output"))
    if (policy == Policy.unavailable)
      return Left(AnswerError.ModelUnavailable(modelId, "policy requests an outage"))

    // Read the structured bundle directly. The rendered prompt is a lossy projection of the
    // bundle and may be truncated at the character budget, so deriving figures from it could cite
    // a severed value. `request.prompt` is intentionally unused: this double answers from
    // `request.bundle` only.
    val items: Vector[EvidenceItem] =
      if (request == null || request.bundle == null) Vector.empty else request.bundle.items
    if (items.isEmpty)
      return Right(
        AnswerDraft(
          summary = "I cannot answer this question from the available evidence.",
          claims = Vector.empty,
          uncertainties = Vector("the evidence bundle contained no items"),
          abstained = true
        )
      )

    val deterministic = items.filter(_.isDeterministic)
    if (deterministic.isEmpty) {
      val descriptiveOnly = items.filter(item => item.kind == EvidenceKind.SemanticContext)
      return Right(
        AnswerDraft(
          summary =
            "The available evidence is descriptive only, so I cannot state an exact answer.",
          claims = descriptiveOnly
            .take(1)
            .map(item =>
              AnswerClaim(
                claimId = "C1",
                claimType = ClaimType.SemanticDescription,
                text = "Related descriptive context was found for " + item.subjectId + ".",
                value = None,
                subjectId = Some(item.subjectId),
                evidenceIds = Vector(item.evidenceId)
              )
            ),
          uncertainties = Vector("no deterministic graph or metric evidence was retrieved"),
          abstained = true
        )
      )
    }

    val misbehaviour = policy match {
      case custom: Policy.Custom => custom
      case _ => Policy.Custom()
    }

    // A deterministic item of a numeric kind (Path/Community/Catalogue) that declares no numeric
    // value cannot support a numeric claim. Skipping it is correct; emitting a value-less numeric
    // claim would fail validation and turn the whole draft into an abstention.
    val skippedForMissingNumber = deterministic.zipWithIndex.count { case (item, index) =>
      !misbehaviour.omitOrdinal.contains(index) && skipsForMissingNumber(item)
    }

    val claims = deterministic.zipWithIndex.flatMap { case (item, index) =>
      if (misbehaviour.omitOrdinal.contains(index)) Vector.empty
      else claimFor(item, index).toVector
    }

    val labelled = claims.map { claim =>
      if (misbehaviour.relabelAsDescriptive.contains(claim.claimId))
        claim.copy(claimType = ClaimType.SemanticDescription)
      else if (misbehaviour.misquoteOrdinal.contains(claim.claimId))
        claim.copy(value = claim.value.map(v => bump(v)))
      else if (misbehaviour.unknownCitation.contains(claim.claimId))
        claim.copy(evidenceIds = Vector("EV-does-not-exist-1"))
      else claim
    }

    Right(
      AnswerDraft(
        summary = summaryFor(claims, items),
        claims = labelled,
        uncertainties = uncertaintiesFor(items, skippedForMissingNumber),
        abstained = false
      )
    )
  }

  /** A deterministic item of a numeric kind that declares no numeric value cannot be claimed. */
  private def skipsForMissingNumber(item: EvidenceItem): Boolean =
    needsNumber(item.kind) && item.declaredValues.forall(declaredValue => !declaredValue.isNumeric)

  private def needsNumber(kind: EvidenceKind): Boolean =
    kind == EvidenceKind.Path || kind == EvidenceKind.Community ||
      kind == EvidenceKind.Catalogue

  /** The claim for one deterministic item, or `None` when the item cannot support a valid claim. */
  private def claimFor(item: EvidenceItem, index: Int): Option[AnswerClaim] = {
    val claimId = "C" + (index + 1).toString
    val declared = item.declaredValues.find(_.isNumeric)
    val measure = declared.map(_.measure)
    val figure = declared.map(_.value)
    item.kind match {
      case EvidenceKind.Identity =>
        Some(
          AnswerClaim(
            claimId,
            ClaimType.Identity,
            "Resolved to " + item.value.split("\\|").headOption.getOrElse(item.value).trim + ".",
            None,
            Some(item.subjectId),
            Vector(item.evidenceId)
          )
        )
      case EvidenceKind.Metric =>
        // An identifier metric (a component or community id) declares no number, so it is a
        // descriptive statement rather than a numeric claim.
        if (item.declaredValues.forall(declaredValue => !declaredValue.isNumeric))
          Some(
            AnswerClaim(
              claimId,
              ClaimType.SemanticDescription,
              item.label + " is " + item.value + ".",
              None,
              Some(item.subjectId),
              Vector(item.evidenceId)
            )
          )
        else
          Some(
            AnswerClaim(
              claimId,
              ClaimType.Metric,
              item.label + " is " + figure.getOrElse(item.value) + ".",
              figure,
              Some(item.subjectId),
              Vector(item.evidenceId),
              measure
            )
          )
      case EvidenceKind.Path =>
        if (figure.isEmpty) None
        else
          Some(
            AnswerClaim(
              claimId,
              ClaimType.Path,
              "A coauthorship path exists with " + figure.getOrElse("unknown") + " hop(s).",
              figure,
              Some(item.subjectId),
              Vector(item.evidenceId),
              measure
            )
          )
      case EvidenceKind.Community =>
        if (figure.isEmpty) None
        else
          Some(
            AnswerClaim(
              claimId,
              ClaimType.Community,
              item.label + " records " + figure.getOrElse(item.value) + ".",
              figure,
              Some(item.subjectId),
              Vector(item.evidenceId),
              measure
            )
          )
      case EvidenceKind.Catalogue =>
        if (figure.isEmpty) None
        else
          Some(
            AnswerClaim(
              claimId,
              ClaimType.Metric,
              "The dataset run reports " + item.label + " of " +
                figure.getOrElse(item.value) + ".",
              figure,
              Some(item.subjectId),
              Vector(item.evidenceId),
              measure
            )
          )
      case EvidenceKind.SemanticContext =>
        Some(
          AnswerClaim(
            claimId,
            ClaimType.SemanticDescription,
            "Descriptive context was retrieved for " + item.subjectId + ".",
            None,
            Some(item.subjectId),
            Vector(item.evidenceId)
          )
        )
    }
  }

  private def summaryFor(claims: Vector[AnswerClaim], items: Vector[EvidenceItem]): String = {
    val metrics = claims.count(_.claimType == ClaimType.Metric)
    val paths = claims.count(_.claimType == ClaimType.Path)
    val identities = claims.count(_.claimType == ClaimType.Identity)
    "Answer supported by " + items.size.toString + " evidence item(s): " +
      identities.toString + " identity claim(s), " + metrics.toString + " metric claim(s), " +
      paths.toString + " path claim(s). Exact figures come from the stored metric and graph " +
      "evidence, never from vector similarity."
  }

  private def uncertaintiesFor(
      items: Vector[EvidenceItem],
      skippedForMissingNumber: Int
  ): Vector[String] = {
    val descriptive = items.count(item => item.kind == EvidenceKind.SemanticContext)
    val descriptiveNote =
      if (descriptive == 0) Vector.empty
      else
        Vector(
          descriptive.toString +
            " descriptive semantic item(s) are context only and were not used to support a number"
        )
    val skippedNote =
      if (skippedForMissingNumber == 0) Vector.empty
      else
        Vector(
          skippedForMissingNumber.toString + " evidence item(s) carried no numeric figure and " +
            (if (skippedForMissingNumber == 1) "was" else "were") + " not used"
        )
    descriptiveNote ++ skippedNote
  }

  private def bump(value: String): String =
    value.toDoubleOption.map(number => (number + 1.0).toString).getOrElse(value)
}

object DeterministicAnswerModel {

  /** The model identity the audit record and reports must use. */
  val ModelId: String = "local-deterministic-answer-v1"

  /** The misbehaviours a spec can request. Each is a named, closed set. */
  sealed trait Policy extends Product with Serializable
  object Policy {

    /** Answer honestly from the bundle. */
    case object honest extends Policy

    /** Return malformed output. */
    case object malformed extends Policy

    /** Report a transient outage. */
    case object unavailable extends Policy

    /** Answer honestly, then apply these named misbehaviours. */
    final case class Custom(
        omitOrdinal: Set[Int] = Set.empty,
        misquoteOrdinal: Set[String] = Set.empty,
        relabelAsDescriptive: Set[String] = Set.empty,
        unknownCitation: Set[String] = Set.empty
    ) extends Policy
  }

  /** A model with the honest policy. */
  def apply(): DeterministicAnswerModel = new DeterministicAnswerModel()
}

/** A disabled live answer model, mirroring the Phase 8 disabled embedding descriptor.
  *
  * Live Bedrock invocation is out of scope for Phase 9 and needs separate authorization, so this
  * descriptor refuses instead of opening a network connection.
  */
object BedrockAnswerModel {

  /** The declared model identity; it is recorded but never invoked. */
  val ModelId: String = "amazon.bedrock-answer-model:declared"

  /** A descriptor whose `draft` always refuses. */
  val disabled: AnswerModel = new AnswerModel {

    def modelId: String = ModelId

    def promptVersion: String = AnswerPrompt.Version

    def draft(request: AnswerRequest): Either[AnswerError, AnswerDraft] =
      Left(AnswerError.ModelInvocationDisabled(ModelId))
  }
}
