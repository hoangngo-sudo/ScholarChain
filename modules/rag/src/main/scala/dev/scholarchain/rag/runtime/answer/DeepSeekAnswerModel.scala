package dev.scholarchain.rag.runtime.answer

import dev.scholarchain.rag.remote.HttpRequest
import dev.scholarchain.rag.remote.HttpTransport
import dev.scholarchain.rag.remote.JsonSupport
import dev.scholarchain.rag.remote.SecretRef
import dev.scholarchain.rag.runtime.evidence.EvidenceBundle
import scala.concurrent.duration.FiniteDuration

/** A live answer model over the DeepSeek chat-completions API.
  *
  * The model only **drafts**: it sends the rendered prompt, parses the assistant message into an
  * [[AnswerDraft]], and rejects anything that violates the claim contract. It never verifies a
  * claim; [[dev.scholarchain.rag.runtime.verify.ClaimVerificationAgent]] remains the sole authority
  * on whether a claim is supported, and [[AnswerSynthesisAgent]] re-validates every draft.
  *
  * ## Mandatory validation
  *
  * The assistant message must be a JSON object with a summary, a claims array, an uncertainties
  * array and a boolean `abstained`. A draft is [[AnswerError.MalformedOutput]] when:
  *
  *   - the message content is not JSON;
  *   - a claim has no claimId, claimType or text, or an unknown claimType;
  *   - a numeric claim has no value, or a value that is not a JSON string;
  *   - a claim cites no evidence, or cites an id absent from `request.bundle`;
  *   - the parsed draft fails [[AnswerValidator]] (for example a numeric claim with no measure);
  *   - the transport replied with a non-transient non-2xx status.
  *
  * Nothing is fabricated, repaired or silently dropped: one bad claim rejects the whole draft, so
  * the caller never receives a partially trusted answer. An abstaining draft expresses its gap in
  * `uncertainties` and may carry an empty claims array.
  *
  * ## Status mapping
  *
  * Only 429 and 5xx are transient, and they map to [[AnswerError.ModelUnavailable]] so the bounded
  * retry policy may try again. Every other non-2xx status (400, 401, 403, 404, 422, ...) is a
  * configuration or request-contract failure that a retry would repeat identically, so it maps to
  * [[AnswerError.MalformedOutput]]. A transport timeout, connection failure or interruption is
  * [[AnswerError.ModelUnavailable]]; interruption has no dedicated `AnswerError` case, and the
  * retryable case is the only available mapping.
  *
  * A missing or unresolvable API key is [[AnswerError.ModelInvocationDisabled]] and sends no
  * request. `AnswerError` has no credential case, and neither retryable case fits: the model cannot
  * be invoked without a credential, and retrying would not create one.
  *
  * ## Credentials
  *
  * The key is resolved from [[SecretRef]] at call time and placed only in the `Authorization`
  * header. It is never a field of this class, never part of the request body and never part of an
  * error message.
  *
  * @param transport
  *   the HTTP seam
  * @param apiKey
  *   a credential reference resolved at call time
  * @param modelId
  *   the exact provider model string; required, because `CLAUDE.md` binds the role to
  *   `deepseek-flash` but does not assert the API model string
  * @param endpoint
  *   the chat-completions endpoint
  * @param requestTimeout
  *   the per-request timeout
  */
final class DeepSeekAnswerModel(
    transport: HttpTransport,
    apiKey: SecretRef,
    val modelId: String,
    val endpoint: String = DeepSeekAnswerModel.DefaultEndpoint,
    val requestTimeout: FiniteDuration = DeepSeekAnswerModel.DefaultTimeout
) extends AnswerModel {

  require(transport != null, "an HTTP transport is required")
  require(apiKey != null, "an API-key reference is required")
  require(modelId != null && modelId.trim.nonEmpty, "an explicit DeepSeek model id is required")

  val promptVersion: String = AnswerPrompt.Version

  def draft(request: AnswerRequest): Either[AnswerError, AnswerDraft] =
    if (request == null || request.bundle == null)
      Left(AnswerError.MalformedOutput(modelId, "no evidence bundle was supplied"))
    else
      apiKey.resolve() match {
        case Left(_) =>
          Left(AnswerError.ModelInvocationDisabled(modelId))
        case Right(key) =>
          val sent = HttpRequest(
            method = "POST",
            url = endpoint,
            headers = DeepSeekAnswerModel.headers(key),
            body = requestBody(request.prompt),
            timeout = requestTimeout
          )
          transport.send(sent) match {
            case Left(error) =>
              Left(AnswerError.ModelUnavailable(modelId, error.message))
            case Right(response) =>
              if (response == null)
                Left(AnswerError.MalformedOutput(modelId, "the transport returned no response"))
              else if (response.status == 429 || response.status >= 500)
                Left(
                  AnswerError.ModelUnavailable(modelId, "HTTP status " + response.status.toString)
                )
              else if (response.status < 200 || response.status >= 300)
                Left(
                  AnswerError.MalformedOutput(
                    modelId,
                    "the service rejected the request with HTTP status " +
                      response.status.toString
                  )
                )
              else DeepSeekAnswerModel.parseDraft(modelId, response.body, request.bundle)
          }
      }

  private def requestBody(prompt: String): String =
    ujson
      .Obj(
        "model" -> ujson.Str(modelId),
        "messages" -> ujson.Arr(
          ujson.Obj(
            "role" -> ujson.Str("system"),
            "content" -> ujson.Str(DeepSeekAnswerModel.SystemPrompt)
          ),
          ujson.Obj(
            "role" -> ujson.Str("user"),
            "content" -> ujson.Str(if (prompt == null) "" else prompt)
          )
        ),
        "temperature" -> ujson.Num(0.0),
        "response_format" -> ujson.Obj("type" -> ujson.Str("json_object"))
      )
      .render()
}

object DeepSeekAnswerModel {

  /** The chat-completions endpoint. */
  val DefaultEndpoint: String = "https://api.deepseek.com/chat/completions"

  /** The default per-request timeout. */
  val DefaultTimeout: FiniteDuration =
    FiniteDuration(30L, java.util.concurrent.TimeUnit.SECONDS)

  /** The instruction block that fixes the draft schema. */
  private[answer] val SystemPrompt: String =
    Vector(
      "You are ScholarChain's answer-drafting model.",
      "Return one JSON object only: no prose, no code fences, no commentary.",
      "The object must contain:",
      "- summary: a non-empty string;",
      "- claims: an array of claim objects;",
      "- uncertainties: an array of strings;",
      "- abstained: a boolean.",
      "Each claim object must contain:",
      "- claimId: a non-empty string unique within the answer;",
      "- claimType: one of " + ClaimType.wireNames.mkString(", ") + ";",
      "- text: a non-empty string;",
      "- value: the exact figure as a JSON string when the claim is numeric, otherwise null;",
      "- subjectId: the researcher or community id, or null;",
      "- evidenceIds: a non-empty array of evidence ids that appear in the bundle;",
      "- measure: the declared measure the value belongs to when the claim is numeric, " +
        "otherwise null.",
      "A numeric claim must carry both value and measure, and must cite deterministic evidence.",
      "Never invent an evidence id, a value, an identity or a citation.",
      "If the bundle does not support an answer, set abstained to true and explain the gap in " +
        "uncertainties; do not guess."
    ).mkString("\n")

  private[answer] def headers(key: String): Map[String, String] =
    Map(
      "Authorization" -> ("Bearer " + key),
      "Content-Type" -> "application/json",
      "Accept" -> "application/json"
    )

  private[answer] def parseDraft(
      modelId: String,
      raw: String,
      bundle: EvidenceBundle
  ): Either[AnswerError, AnswerDraft] =
    JsonSupport.parseObject(raw) match {
      case None =>
        Left(
          AnswerError.MalformedOutput(modelId, "the response is not a JSON object")
        )
      case Some(root) =>
        JsonSupport.array(root, "choices").flatMap(_.headOption) match {
          case Some(choice: ujson.Obj) =>
            JsonSupport.field(choice, "message") match {
              case Some(message: ujson.Obj) =>
                JsonSupport.string(message, "content") match {
                  case Some(content) => parseContent(modelId, content, bundle)
                  case None =>
                    Left(
                      AnswerError.MalformedOutput(
                        modelId,
                        "the response has no choices[0].message.content"
                      )
                    )
                }
              case _ =>
                Left(
                  AnswerError.MalformedOutput(
                    modelId,
                    "the response has no choices[0].message object"
                  )
                )
            }
          case _ =>
            Left(AnswerError.MalformedOutput(modelId, "the response has no choices[0]"))
        }
    }

  private def parseContent(
      modelId: String,
      content: String,
      bundle: EvidenceBundle
  ): Either[AnswerError, AnswerDraft] = {
    val trimmed = if (content == null) "" else content.trim
    JsonSupport.parseObject(trimmed) match {
      case None =>
        Left(
          AnswerError.MalformedOutput(
            modelId,
            "the assistant message content is not a JSON object"
          )
        )
      case Some(root) =>
        val summary = JsonSupport.string(root, "summary").map(_.trim).filter(_.nonEmpty)
        val claims = JsonSupport.array(root, "claims")
        val uncertainties = parseUncertainties(root)
        val abstained = parseAbstained(root)
        (summary, claims, uncertainties, abstained) match {
          case (None, _, _, _) =>
            Left(AnswerError.MalformedOutput(modelId, "the draft has no summary"))
          case (_, None, _, _) =>
            Left(AnswerError.MalformedOutput(modelId, "the draft has no claims array"))
          case (_, _, Left(reason), _) =>
            Left(AnswerError.MalformedOutput(modelId, reason))
          case (_, _, _, Left(reason)) =>
            Left(AnswerError.MalformedOutput(modelId, reason))
          case (
                Some(summaryText),
                Some(claimValues),
                Right(uncertaintyValues),
                Right(abstainedValue)
              ) =>
            val parsed = claimValues.zipWithIndex.map { case (value, index) =>
              parseClaim(bundle, value, index)
            }
            val problems = parsed.collect { case Left(reason) => reason }
            if (problems.nonEmpty)
              Left(AnswerError.MalformedOutput(modelId, problems.mkString("; ")))
            else {
              val draft = AnswerDraft(
                summary = summaryText,
                claims = parsed.collect { case Right(claim) => claim },
                uncertainties = uncertaintyValues,
                abstained = abstainedValue
              )
              AnswerValidator.validate(draft, bundle) match {
                case Left(AnswerError.MalformedOutput(_, reason)) =>
                  Left(AnswerError.MalformedOutput(modelId, reason))
                case Left(error) => Left(AnswerError.MalformedOutput(modelId, error.message))
                case Right(valid) => Right(valid)
              }
            }
        }
    }
  }

  private def parseAbstained(root: ujson.Obj): Either[String, Boolean] =
    JsonSupport.field(root, "abstained") match {
      case None => Right(false)
      case Some(value: ujson.Bool) => Right(value.value)
      case Some(_) => Left("the abstained field is not a boolean")
    }

  private def parseUncertainties(root: ujson.Obj): Either[String, Vector[String]] =
    JsonSupport.field(root, "uncertainties") match {
      case None => Right(Vector.empty)
      case Some(value: ujson.Arr) =>
        val entries = value.value.toVector
        val nonStrings = entries.count(entry => !entry.isInstanceOf[ujson.Str])
        if (nonStrings > 0) Left("the uncertainties array contains a non-string entry")
        else Right(entries.collect { case entry: ujson.Str => entry.value.trim }.filter(_.nonEmpty))
      case Some(_) => Left("the uncertainties field is not an array")
    }

  private def parseClaim(
      bundle: EvidenceBundle,
      value: ujson.Value,
      index: Int
  ): Either[String, AnswerClaim] =
    value match {
      case obj: ujson.Obj =>
        val label = "claim " + (index + 1).toString
        val claimId = JsonSupport.string(obj, "claimId").map(_.trim).filter(_.nonEmpty)
        val claimTypeName = JsonSupport.string(obj, "claimType").map(_.trim).filter(_.nonEmpty)
        val text = JsonSupport.string(obj, "text").map(_.trim).filter(_.nonEmpty)
        val missing = Vector(
          if (claimId.isEmpty) Some("claimId") else None,
          if (claimTypeName.isEmpty) Some("claimType") else None,
          if (text.isEmpty) Some("text") else None
        ).flatten
        if (missing.nonEmpty) Left(label + " has no " + missing.mkString(", "))
        else
          ClaimType.fromWireName(claimTypeName.getOrElse("")) match {
            case None =>
              Left(label + " has unknown claimType '" + claimTypeName.getOrElse("") + "'")
            case Some(claimType) =>
              val id = claimId.getOrElse("")
              val declaredValue = parseValue(obj, id)
              val evidenceIds = parseEvidenceIds(obj, id)
              val subjectId = JsonSupport.string(obj, "subjectId").map(_.trim).filter(_.nonEmpty)
              val measure = JsonSupport.string(obj, "measure").map(_.trim).filter(_.nonEmpty)
              val problems = Vector.newBuilder[String]
              declaredValue match {
                case Left(reason) => problems += reason
                case Right(None) if claimType.assertsNumber =>
                  problems += "numeric claim " + id + " has no value"
                case Right(Some(raw)) if claimType.assertsNumber && raw.trim.isEmpty =>
                  problems += "numeric claim " + id + " has no value"
                case _ => ()
              }
              evidenceIds match {
                case Left(reason) => problems += reason
                case Right(ids) =>
                  if (ids.isEmpty) problems += "claim " + id + " cites no evidence"
                  else
                    ids.filterNot(evidenceId => bundle.item(evidenceId).isDefined).foreach {
                      unknown =>
                        problems += "claim " + id + " cites unknown evidence id '" + unknown + "'"
                    }
              }
              val found = problems.result()
              if (found.nonEmpty) Left(found.mkString("; "))
              else
                Right(
                  AnswerClaim(
                    claimId = id,
                    claimType = claimType,
                    text = text.getOrElse(""),
                    value = declaredValue.getOrElse(None),
                    subjectId = subjectId,
                    evidenceIds = evidenceIds.getOrElse(Vector.empty),
                    measure = measure
                  )
                )
          }
      case _ => Left("claim " + (index + 1).toString + " is not a JSON object")
    }

  private def parseValue(obj: ujson.Obj, claimId: String): Either[String, Option[String]] =
    JsonSupport.field(obj, "value") match {
      case None => Right(None)
      case Some(value: ujson.Str) => Right(Some(value.value))
      case Some(_) =>
        Left("claim " + claimId + " has a value that is not a JSON string")
    }

  private def parseEvidenceIds(
      obj: ujson.Obj,
      claimId: String
  ): Either[String, Vector[String]] =
    JsonSupport.field(obj, "evidenceIds") match {
      case None => Right(Vector.empty)
      case Some(value: ujson.Arr) =>
        val entries = value.value.toVector
        val hasNonString = entries.exists(entry => !entry.isInstanceOf[ujson.Str])
        if (hasNonString) Left("claim " + claimId + " has a non-string evidenceIds entry")
        else {
          val ids = entries.collect { case entry: ujson.Str => entry.value.trim }
          if (ids.exists(_.isEmpty))
            Left("claim " + claimId + " has a blank evidenceIds entry")
          else Right(ids)
        }
      case Some(_) => Left("claim " + claimId + " has a non-array evidenceIds field")
    }
}
