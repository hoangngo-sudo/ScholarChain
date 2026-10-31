package dev.scholarchain.entityresolution.adjudication

import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers

/** What an adjudication may conclude.
  *
  * `Abstain` exists so the model can decline without being forced into a false binary: an abstain
  * never changes a decision, it leaves the pair UNRESOLVED and records why. The codes are stable
  * wire values.
  */
sealed abstract class AdjudicationOutcome(val code: String)

object AdjudicationOutcome {

  /** The adjudicator asserts the pair is the same entity. */
  case object Accept extends AdjudicationOutcome("accept")

  /** The adjudicator asserts the pair is not the same entity. */
  case object Reject extends AdjudicationOutcome("reject")

  /** The adjudicator declines to decide. */
  case object Abstain extends AdjudicationOutcome("abstain")

  /** Every outcome, in the fixed order used by reports. */
  val values: Vector[AdjudicationOutcome] = Vector(Accept, Reject, Abstain)

  /** The outcome with `code`, case-sensitively, or `None`. */
  def fromCode(code: String): Option[AdjudicationOutcome] =
    if (code == null) None else values.find(outcome => outcome.code == code)
}

/** A decoded, schema-valid adjudication response.
  *
  * The record is deliberately unable to carry a *new* identifier, a rewritten source record or a
  * feature value: those fields do not exist here, and the closed schema rejects a payload that
  * tries to add them. The two candidate ids it does carry are echoes of ids the request already
  * contained, checked for equality against the request before the answer can revise anything, so
  * they bind the opinion to the pair rather than supplying evidence. An adjudication is an opinion
  * about an existing evidence vector, never new evidence.
  *
  * @param schemaVersion
  *   the response contract version; only [[AdjudicationSchema.SchemaVersion]] is accepted
  * @param candidateAId
  *   the lower candidate id the answer is about; must equal the request's
  * @param candidateBId
  *   the higher candidate id the answer is about; must equal the request's
  * @param outcome
  *   accept, reject or abstain
  * @param confidence
  *   the adjudicator's confidence, in `[0.0, 1.0]`, rounded to six decimals
  * @param reasonCodes
  *   the adjudicator's own reason codes, in the order given and de-duplicated
  * @param citedFields
  *   the names of the features the answer rests on; every name must be a feature the pair carries,
  *   and an accept or reject must cite at least one **observed** field. An abstention may cite any
  *   carried field, observed or not: declining to decide makes no claim about the evidence
  * @param policyVersion
  *   the policy the adjudicator was asked about; must equal the request's
  * @param promptVersion
  *   the prompt the adjudicator was asked with; must equal the request's
  * @param modelVersion
  *   the model that answered; must equal the version pinned in the request
  */
final case class AdjudicationResponse(
    schemaVersion: String,
    candidateAId: String,
    candidateBId: String,
    outcome: AdjudicationOutcome,
    confidence: Double,
    reasonCodes: Vector[String],
    citedFields: Vector[String],
    policyVersion: String,
    promptVersion: String,
    modelVersion: String
)

/** The strict, closed response contract for an adjudication.
  *
  * The schema has exactly ten fields. A payload carrying an eleventh is rejected rather than
  * trimmed, because an unknown field is how a caller could try to inject an identifier, a
  * replacement record or a rewritten feature. The decoder never falls back to a default: every
  * field is required, every enum is closed, and every numeric value is range checked.
  *
  * Two of the ten fields exist because the assignment's entity linkage policy requires the
  * adjudication output itself to carry "the candidate IDs" and "cited input fields" (`README.md`
  * line 526). Echoing the candidate ids is what binds an answer to the pair it was asked about: a
  * response whose ids differ from the request's is refused before it can revise anything, which is
  * a stronger guarantee than refusing every field that is not on a list. A cited field must name a
  * feature the request actually supplied, so an answer cannot rest on evidence the model invented.
  *
  * The decoder is total: any input, including `null`, an empty string, a truncated document and a
  * duplicate key, returns [[AdjudicationError.InvalidResponse]] instead of raising.
  */
object AdjudicationSchema {

  /** The only accepted response schema version.
    *
    * `2.0.0` because the field set changed incompatibly in Phase 5: `1.0.0` carried seven fields
    * and refused everything else, so a `1.0.0` reader cannot read a `2.0.0` payload and a `2.0.0`
    * reader cannot read a `1.0.0` one. No `1.0.0` response was ever produced or persisted, because
    * adjudication has never been enabled (decision E17), so the bump invalidates no stored
    * evidence: there is none.
    */
  val SchemaVersion: String = "2.0.0"

  /** The closed field set, in canonical output order. */
  val FieldNames: Vector[String] =
    Vector(
      "schemaVersion",
      "candidateAId",
      "candidateBId",
      "outcome",
      "confidence",
      "reasonCodes",
      "citedFields",
      "policyVersion",
      "promptVersion",
      "modelVersion"
    )

  /** Decode one response payload. */
  def decode(text: String): Either[AdjudicationError, AdjudicationResponse] =
    StrictJson.parse(text) match {
      case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
      case Right(value) => decodeValue(value)
    }

  /** Decode an already parsed payload. */
  def decodeValue(value: JsonValue): Either[AdjudicationError, AdjudicationResponse] =
    StrictJson.Shape.asObject(value, "$") match {
      case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
      case Right(fields) =>
        StrictJson.Shape.rejectUnknownKeys(fields, FieldNames, "$") match {
          case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
          case Right(_) =>
            for {
              schemaVersion <- requiredString(fields, "schemaVersion")
              _ <- requireSchemaVersion(schemaVersion)
              candidateAId <- requiredString(fields, "candidateAId")
              candidateBId <- requiredString(fields, "candidateBId")
              outcomeCode <- requiredString(fields, "outcome")
              outcome <- decodeOutcome(outcomeCode)
              confidence <- requiredConfidence(fields)
              reasonCodes <- requiredReasonCodes(fields)
              citedFields <- requiredCitedFields(fields)
              policyVersion <- requiredString(fields, "policyVersion")
              promptVersion <- requiredString(fields, "promptVersion")
              modelVersion <- requiredString(fields, "modelVersion")
            } yield AdjudicationResponse(
              schemaVersion = schemaVersion,
              candidateAId = candidateAId,
              candidateBId = candidateBId,
              outcome = outcome,
              confidence = confidence,
              reasonCodes = reasonCodes,
              citedFields = citedFields,
              policyVersion = policyVersion,
              promptVersion = promptVersion,
              modelVersion = modelVersion
            )
        }
    }

  /** Render `response` as canonical JSON: no whitespace, the published field order, six decimals.
    */
  def encode(response: AdjudicationResponse): String =
    if (response == null) "null"
    else {
      val fields = Vector[(String, JsonValue)](
        ("schemaVersion", JsonValue.JString(response.schemaVersion)),
        ("candidateAId", JsonValue.JString(response.candidateAId)),
        ("candidateBId", JsonValue.JString(response.candidateBId)),
        ("outcome", JsonValue.JString(if (response.outcome == null) "" else response.outcome.code)),
        ("confidence", number(response.confidence)),
        (
          "reasonCodes",
          JsonValue.JArray(response.reasonCodes.map(code => JsonValue.JString(code)))
        ),
        (
          "citedFields",
          JsonValue.JArray(response.citedFields.map(name => JsonValue.JString(name)))
        ),
        ("policyVersion", JsonValue.JString(response.policyVersion)),
        ("promptVersion", JsonValue.JString(response.promptVersion)),
        ("modelVersion", JsonValue.JString(response.modelVersion))
      )
      StrictJson.Render.render(JsonValue.JObject(fields))
    }

  /** The canonical JSON payload of a pure abstention, used by the no-network adjudicator.
    *
    * An abstention cites no field: declining to decide is not an evidence claim, so `citedFields`
    * is empty in practice. Every other outcome must cite at least one observed feature.
    */
  def abstainPayload(
      candidateAId: String,
      candidateBId: String,
      policyVersion: String,
      promptVersion: String,
      modelVersion: String
  ): String =
    encode(
      AdjudicationResponse(
        SchemaVersion,
        candidateAId,
        candidateBId,
        AdjudicationOutcome.Abstain,
        0.0,
        Vector(AdjudicationReasonCodes.ABSTAIN_BY_CONFIGURATION),
        Vector.empty[String],
        policyVersion,
        promptVersion,
        modelVersion
      )
    )

  /** A JSON number literal with exactly six decimal places, `HALF_UP`. */
  def number(value: Double): JsonValue =
    JsonValue.JNumber(NormalizationNumbers.decimal6(value), value)

  private def requireSchemaVersion(found: String): Either[AdjudicationError, Unit] =
    if (found == SchemaVersion) Right(())
    else Left(AdjudicationError.InvalidResponse("$.schemaVersion: unsupported version " + found))

  private def decodeOutcome(code: String): Either[AdjudicationError, AdjudicationOutcome] =
    AdjudicationOutcome.fromCode(code) match {
      case Some(outcome) => Right(outcome)
      case None => Left(AdjudicationError.InvalidResponse("$.outcome: unknown outcome " + code))
    }

  private def requiredString(
      fields: Vector[(String, JsonValue)],
      name: String
  ): Either[AdjudicationError, String] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(AdjudicationError.InvalidResponse("$." + name + ": missing field"))
      case Some(value) =>
        StrictJson.Shape.asString(value, "$." + name) match {
          case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
          case Right(text) =>
            if (text.trim.isEmpty) {
              Left(AdjudicationError.InvalidResponse("$." + name + ": must not be blank"))
            } else Right(text)
        }
    }

  private def requiredConfidence(
      fields: Vector[(String, JsonValue)]
  ): Either[AdjudicationError, Double] =
    StrictJson.Shape.field(fields, "confidence") match {
      case None => Left(AdjudicationError.InvalidResponse("$.confidence: missing field"))
      case Some(value) =>
        StrictJson.Shape.asNumber(value, "$.confidence") match {
          case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
          case Right(number) =>
            if (number < 0.0 || number > 1.0) {
              Left(
                AdjudicationError.InvalidResponse("$.confidence: must be inside [0.0, 1.0]")
              )
            } else Right(NormalizationNumbers.round6(number))
        }
    }

  private def requiredReasonCodes(
      fields: Vector[(String, JsonValue)]
  ): Either[AdjudicationError, Vector[String]] =
    requiredNameArray(fields, "reasonCodes", "duplicate code")

  private def requiredCitedFields(
      fields: Vector[(String, JsonValue)]
  ): Either[AdjudicationError, Vector[String]] =
    requiredNameArray(fields, "citedFields", "duplicate cited field")

  private def requiredNameArray(
      fields: Vector[(String, JsonValue)],
      name: String,
      duplicateDetail: String
  ): Either[AdjudicationError, Vector[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(AdjudicationError.InvalidResponse("$." + name + ": missing field"))
      case Some(value) =>
        StrictJson.Shape.asArray(value, "$." + name) match {
          case Left(error) => Left(AdjudicationError.InvalidResponse(error.message))
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[AdjudicationError] = None
            while (index < values.length && failure.isEmpty) {
              val path = "$." + name + "[" + index.toString + "]"
              StrictJson.Shape.asString(values(index), path) match {
                case Left(error) => failure = Some(AdjudicationError.InvalidResponse(error.message))
                case Right(code) =>
                  if (code.trim.isEmpty) {
                    failure = Some(AdjudicationError.InvalidResponse(path + ": must not be blank"))
                  } else {
                    val _ = builder += code
                  }
              }
              index += 1
            }
            failure match {
              case Some(error) => Left(error)
              case None =>
                val codes = builder.result()
                if (codes.distinct.length != codes.length) {
                  Left(AdjudicationError.InvalidResponse("$." + name + ": " + duplicateDetail))
                } else Right(codes)
            }
        }
    }

  /** Reason codes this module itself attaches to an adjudicated or failed adjudication. */
  object AdjudicationReasonCodes {

    /** The adjudicator accepted the pair. */
    val LLM_ACCEPT: String = "LLM_ACCEPT"

    /** The adjudicator rejected the pair. */
    val LLM_REJECT: String = "LLM_REJECT"

    /** The adjudicator abstained; the decision stays UNRESOLVED. */
    val LLM_ABSTAIN: String = "LLM_ABSTAIN"

    /** The adjudicator returned a payload the closed schema rejected. */
    val LLM_INVALID_RESPONSE: String = "LLM_INVALID_RESPONSE"

    /** The abstaining adjudicator's own explanation of why it declined. */
    val ABSTAIN_BY_CONFIGURATION: String = "ABSTAIN_BY_CONFIGURATION"

    /** Every reason code this object can emit, in a fixed order. */
    val all: Vector[String] =
      Vector(LLM_ACCEPT, LLM_REJECT, LLM_ABSTAIN, LLM_INVALID_RESPONSE, ABSTAIN_BY_CONFIGURATION)
  }

  /** The author feature order, exposed so a caller does not re-derive it. */
  val AuthorFeatureOrder: Vector[String] = FeatureNames.AuthorFixedOrder

  /** The work feature order, exposed so a caller does not re-derive it. */
  val WorkFeatureOrder: Vector[String] = FeatureNames.WorkFixedOrder
}
