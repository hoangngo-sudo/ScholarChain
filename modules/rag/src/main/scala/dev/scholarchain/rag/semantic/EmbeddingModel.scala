package dev.scholarchain.rag.semantic

import java.nio.charset.StandardCharsets
import java.util.Locale

/** The identity of one embedding model.
  *
  * The version string is stored on every vector and in the embedding run ledger, so a vector can
  * always be traced to the model that produced it. `dimension` is the vector length the model
  * guarantees, and `family` and `provider` say which algorithm and which host produced it.
  */
final case class EmbeddingModelVersion(id: String, dimension: Int, family: String, provider: String)

/** The embedding port.
  *
  * Implementations return `Either[SemanticError, Vector[Float]]` and never throw: an unusable text
  * is a [[SemanticError.ModelOutput]], a transient outage is [[SemanticError.ModelUnavailable]],
  * and a model that must not be called is [[SemanticError.ModelInvocationDisabled]].
  */
trait EmbeddingModel {

  /** The identity of this model, including the dimension it returns. */
  def version: EmbeddingModelVersion

  /** Embed one text, or explain why it cannot be embedded. */
  def embed(text: String): Either[SemanticError, Vector[Float]]

  /** Embed several texts in order, one result per text, or explain why the batch failed.
    *
    * The default calls [[embed]] once per text and stops at the first failure, so a model that does
    * not override this behaves exactly as before. A provider whose API accepts several inputs per
    * request (Voyage) overrides it to send one request for the whole batch, which is what makes
    * ingestion workable under a requests-per-minute limit (Phase 15).
    */
  def embedMany(texts: Vector[String]): Either[SemanticError, Vector[Vector[Float]]] = {
    val results = Vector.newBuilder[Vector[Float]]
    var failure: Option[SemanticError] = None
    var index = 0
    while (index < texts.size && failure.isEmpty) {
      embed(texts(index)) match {
        case Left(error) => failure = Some(error)
        case Right(vector) => results += vector
      }
      index += 1
    }
    failure.toLeft(results.result())
  }
}

/** A deterministic hashing-trick embedding, for tests and for planning only.
  *
  * This is a **TEST DOUBLE**, not a semantic model and not a Bedrock claim. It maps a text to a
  * fixed 256-dimensional signed hashing vector so that chunking, dedup and retrieval plumbing can
  * be exercised offline with byte-identical results. It has no learned parameters, so two genuinely
  * related sentences are only "close" because they share tokens; it must never be presented as a
  * model quality result.
  *
  * The exact algorithm, which the golden test locks down:
  *
  *   - lower-case the text with [[java.util.Locale.ROOT]];
  *   - a token is a maximal run of characters for which `Character.isLetterOrDigit` is true;
  *   - no tokens at all is a [[SemanticError.ModelOutput]] with reason `text has no tokens`;
  *   - features are every unigram (weight `1.0`) plus every adjacent bigram `a_b` (weight `0.5`);
  *   - each feature is hashed with 64-bit FNV-1a over its UTF-8 bytes, basis `0xcbf29ce484222325`,
  *     prime `0x100000001b3`;
  *   - the bucket is `Math.floorMod(hash, 256)` and the sign is `+1.0` when
  *     `((hash >>> 63) & 1) == 0`, otherwise `-1.0`;
  *   - contributions are summed, the vector is L2-normalised, and a zero norm is a
  *     [[SemanticError.ModelOutput]] with reason `zero vector`.
  *
  * The implementation reads no clock, no random source and no environment value, and never calls
  * `String.hashCode`.
  */
final class LocalDeterministicEmbeddingModel extends EmbeddingModel {

  /** The fixed identity of the test double. */
  val version: EmbeddingModelVersion = LocalDeterministicEmbeddingModel.Version

  def embed(text: String): Either[SemanticError, Vector[Float]] = {
    val tokens = LocalDeterministicEmbeddingModel.tokensOf(text)
    if (tokens.isEmpty)
      Left(SemanticError.ModelOutput(version.id, "text has no tokens"))
    else {
      val accumulator = Array.fill[Double](version.dimension)(0.0)
      tokens.foreach(token => accumulate(accumulator, token, 1.0))
      // `sliding(2)` yields a one-element window for a single-token text, so pair the tokens
      // explicitly instead of indexing a short window.
      tokens.zip(tokens.drop(1)).foreach { case (left, right) =>
        accumulate(accumulator, left + "_" + right, 0.5)
      }
      val squares = accumulator.foldLeft(0.0)((sum, value) => sum + value * value)
      val norm = math.sqrt(squares)
      if (norm == 0.0) Left(SemanticError.ModelOutput(version.id, "zero vector"))
      else {
        val normalised = accumulator.map(value => (value / norm).toFloat).toVector
        Right(normalised)
      }
    }
  }

  private def accumulate(accumulator: Array[Double], feature: String, weight: Double): Unit = {
    val hash = LocalDeterministicEmbeddingModel.fnv1a64(feature)
    val bucket = Math.floorMod(hash, version.dimension)
    val sign = if (((hash >>> 63) & 1L) == 0L) 1.0 else -1.0
    accumulator(bucket) = accumulator(bucket) + sign * weight
    ()
  }
}

object LocalDeterministicEmbeddingModel {

  /** The 64-bit FNV-1a offset basis. */
  val FnvOffsetBasis: Long = 0xcbf29ce484222325L

  /** The 64-bit FNV-1a prime. */
  val FnvPrime: Long = 0x100000001b3L

  /** The identity of the test double, declared once. */
  val Version: EmbeddingModelVersion =
    EmbeddingModelVersion("local-hashing-v1", 256, "hashing-trick", "local-test-double")

  /** A new test-double model. */
  def apply(): LocalDeterministicEmbeddingModel = new LocalDeterministicEmbeddingModel

  /** Maximal runs of letters and digits after a root-locale lower-case. */
  def tokensOf(text: String): Vector[String] = {
    if (text == null) Vector.empty
    else {
      val lowered = text.toLowerCase(Locale.ROOT)
      val out = Vector.newBuilder[String]
      val current = new StringBuilder
      lowered.foreach { ch =>
        if (Character.isLetterOrDigit(ch)) current.append(ch)
        else if (current.nonEmpty) {
          out.addOne(current.toString)
          current.clear()
          ()
        }
      }
      if (current.nonEmpty) {
        out.addOne(current.toString)
        ()
      }
      out.result()
    }
  }

  /** 64-bit FNV-1a over the UTF-8 bytes of `value`. */
  def fnv1a64(value: String): Long = {
    val bytes = value.getBytes(StandardCharsets.UTF_8)
    var hash = FnvOffsetBasis
    var offset = 0
    while (offset < bytes.length) {
      hash = (hash ^ (bytes(offset) & 0xffL)) * FnvPrime
      offset += 1
    }
    hash
  }
}

/** The declared Amazon Titan text-embedding descriptor.
  *
  * The descriptor exists so the pipeline can record the model version it would use, but **live
  * invocation is PENDING**: it needs separate authorization, an approved environment and the AWS
  * SDK wiring that belongs to the storage/infra owners. This object therefore imports no AWS SDK,
  * performs no HTTP call and reads no environment variable, and every `embed` returns
  * [[SemanticError.ModelInvocationDisabled]] without touching the network.
  */
object BedrockEmbeddingModel {

  /** The declared Titan v2 identity; dimension 1024 is the Titan v2 default. */
  val Version: EmbeddingModelVersion =
    EmbeddingModelVersion(
      "amazon.titan-embed-text-v2:0",
      1024,
      "titan-text-embedding",
      "amazon-bedrock"
    )

  /** A descriptor whose `embed` always refuses instead of calling the service. */
  val disabled: EmbeddingModel = new EmbeddingModel {

    def version: EmbeddingModelVersion = Version

    def embed(text: String): Either[SemanticError, Vector[Float]] =
      Left(SemanticError.ModelInvocationDisabled(Version.id))
  }
}
