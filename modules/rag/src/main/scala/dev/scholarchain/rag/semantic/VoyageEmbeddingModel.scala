package dev.scholarchain.rag.semantic

import dev.scholarchain.rag.remote.HttpRequest
import dev.scholarchain.rag.remote.HttpTransport
import dev.scholarchain.rag.remote.JsonSupport
import dev.scholarchain.rag.remote.SecretRef
import scala.concurrent.duration.FiniteDuration

/** Which side of a Voyage embedding pair a text belongs to. */
sealed trait VoyageInputType extends Product with Serializable {

  /** The stable wire name sent as `input_type`. */
  def wireName: String
}

object VoyageInputType {

  /** A stored document. */
  case object Document extends VoyageInputType {
    val wireName: String = "document"
  }

  /** A retrieval query. */
  case object Query extends VoyageInputType {
    val wireName: String = "query"
  }

  /** Both types, in a fixed order. */
  val All: Vector[VoyageInputType] = Vector(Document, Query)

  /** Resolve a wire name, or `None`. */
  def fromWireName(name: String): Option[VoyageInputType] =
    if (name == null) None
    else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))
}

/** A live [[EmbeddingModel]] over the Voyage AI embeddings API.
  *
  * The model identifier is supplied by configuration (`AppConfig.models.embeddingModel`); the
  * client deliberately carries no default, because the configuration contract forbids one. The
  * output dimension is pinned to 1024 and is a single value used three times: in the request's
  * `output_dimension`, in [[EmbeddingModelVersion.dimension]] and in the length check of every
  * returned vector. A response of any other length is a failure rather than a short or padded
  * vector, so no stored vector can silently disagree with the declared index dimension.
  *
  * ## Error mapping
  *
  * | Condition                                                  | Result                                            | Retryable |
  * |:-----------------------------------------------------------|:--------------------------------------------------|:----------|
  * | blank or null text                                         | [[SemanticError.ModelOutput]]                     | no        |
  * | API key missing or unresolvable                            | [[SemanticError.InvalidInput]] (`field = apiKey`) | no        |
  * | transport timeout, connection failure, interruption        | `ModelUnavailable`                                | yes       |
  * | HTTP 429 or any 5xx                                        | [[SemanticError.ModelUnavailable]]                | yes       |
  * | any other non-2xx, including 400 and 401                   | [[SemanticError.ModelOutput]]                     | no        |
  * | malformed JSON, missing embedding, bad entry, wrong length | `ModelOutput`                                     | no        |
  *
  * `SemanticError` has no credential case, so an unresolvable key is reported as an invalid
  * `apiKey` input: it is a deterministic configuration failure, which `InvalidInput` expresses and
  * `ModelUnavailable` would wrongly mark retryable. Interruption also has no dedicated case; the
  * only available retryable mapping is [[SemanticError.ModelUnavailable]].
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
  *   the Voyage model identifier supplied by configuration; there is no default
  * @param dimension
  *   the pinned output dimension
  * @param endpoint
  *   the embeddings endpoint
  * @param inputType
  *   whether the text is a document or a query
  * @param requestTimeout
  *   the per-request timeout
  */
final class VoyageEmbeddingModel(
    transport: HttpTransport,
    apiKey: SecretRef,
    val modelId: String,
    val dimension: Int = VoyageEmbeddingModel.DefaultDimension,
    val endpoint: String = VoyageEmbeddingModel.DefaultEndpoint,
    val inputType: VoyageInputType = VoyageInputType.Document,
    val requestTimeout: FiniteDuration = VoyageEmbeddingModel.DefaultTimeout
) extends EmbeddingModel {

  require(transport != null, "an HTTP transport is required")
  require(apiKey != null, "an API-key reference is required")
  require(modelId != null && modelId.trim.nonEmpty, "a Voyage model id is required")
  require(dimension > 0, "the embedding dimension must be positive")
  require(endpoint != null && endpoint.trim.nonEmpty, "a Voyage endpoint is required")
  require(inputType != null, "an input type is required")
  require(requestTimeout != null && requestTimeout.toMillis > 0, "a positive timeout is required")

  /** The pinned identity, including the model and dimension in the id. */
  val version: EmbeddingModelVersion =
    EmbeddingModelVersion(
      id = modelId + "-d" + dimension.toString,
      dimension = dimension,
      family = VoyageEmbeddingModel.Family,
      provider = VoyageEmbeddingModel.Provider
    )

  def embed(text: String): Either[SemanticError, Vector[Float]] =
    if (text == null || text.trim.isEmpty)
      Left(SemanticError.ModelOutput(version.id, "text is blank"))
    else
      apiKey.resolve() match {
        case Left(error) =>
          Left(SemanticError.InvalidInput("apiKey", error.message))
        case Right(key) =>
          val request = HttpRequest(
            method = "POST",
            url = endpoint,
            headers = VoyageEmbeddingModel.headers(key),
            body = VoyageEmbeddingModel.requestBody(text, modelId, inputType, dimension),
            timeout = requestTimeout
          )
          transport.send(request) match {
            case Left(error) =>
              Left(SemanticError.ModelUnavailable(version.id, error.message))
            case Right(response) =>
              if (response == null)
                Left(SemanticError.ModelOutput(version.id, "the transport returned no response"))
              else if (response.status == 429 || response.status >= 500)
                Left(
                  SemanticError.ModelUnavailable(
                    version.id,
                    "HTTP status " + response.status.toString
                  )
                )
              else if (response.status < 200 || response.status >= 300)
                Left(
                  SemanticError.ModelOutput(
                    version.id,
                    "the service rejected the request with HTTP status " + response.status.toString
                  )
                )
              else parseEmbedding(response.body)
          }
      }

  private def parseEmbedding(body: String): Either[SemanticError, Vector[Float]] =
    JsonSupport.parseObject(body) match {
      case None =>
        Left(SemanticError.ModelOutput(version.id, "the response is not a JSON object"))
      case Some(root) =>
        JsonSupport.array(root, "data").flatMap(_.headOption) match {
          case Some(item: ujson.Obj) =>
            JsonSupport.array(item, "embedding") match {
              case None =>
                Left(SemanticError.ModelOutput(version.id, "the response has no data[0].embedding"))
              case Some(values) => checkedVector(values)
            }
          case _ =>
            Left(SemanticError.ModelOutput(version.id, "the response has no data[0].embedding"))
        }
    }

  private def checkedVector(values: Vector[ujson.Value]): Either[SemanticError, Vector[Float]] = {
    val numbers = values.map {
      case value: ujson.Num => Some(value.value)
      case _ => None
    }
    if (numbers.exists(_.isEmpty))
      Left(SemanticError.ModelOutput(version.id, "the embedding contains a non-numeric value"))
    else if (values.size != dimension)
      Left(
        SemanticError.ModelOutput(
          version.id,
          "the response vector has dimension " + values.size.toString +
            ", expected " + dimension.toString
        )
      )
    else {
      val floats = numbers.flatten.map(value => value.toFloat)
      if (floats.exists(value => value.isNaN || value.isInfinite))
        Left(SemanticError.ModelOutput(version.id, "the embedding contains a non-finite value"))
      else Right(floats)
    }
  }
}

object VoyageEmbeddingModel {

  /** The pinned output dimension. */
  val DefaultDimension: Int = 1024

  /** The embeddings endpoint. */
  val DefaultEndpoint: String = "https://api.voyageai.com/v1/embeddings"

  /** The default per-request timeout. */
  val DefaultTimeout: FiniteDuration =
    FiniteDuration(30L, java.util.concurrent.TimeUnit.SECONDS)

  /** The documented model family. */
  val Family: String = "voyage-4"

  /** The provider name. */
  val Provider: String = "voyage-ai"

  private[semantic] def headers(key: String): Map[String, String] =
    Map(
      "Authorization" -> ("Bearer " + key),
      "Content-Type" -> "application/json",
      "Accept" -> "application/json"
    )

  private[semantic] def requestBody(
      text: String,
      modelId: String,
      inputType: VoyageInputType,
      dimension: Int
  ): String =
    ujson
      .Obj(
        "input" -> ujson.Arr(ujson.Str(text)),
        "model" -> ujson.Str(modelId),
        "input_type" -> ujson.Str(inputType.wireName),
        "output_dimension" -> ujson.Num(dimension.toDouble)
      )
      .render()
}
