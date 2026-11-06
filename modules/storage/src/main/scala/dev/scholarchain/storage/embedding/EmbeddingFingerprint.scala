package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.util.Sha256

/** Everything that decides the identity of one embedding.
  *
  * `textHash` is the SHA-256 of the exact UTF-8 bytes of the rendered text, `modelVersion` is the
  * embedding model that produced the vector, and `vectorKey` is the derived stable key. Binding the
  * three together is what stops "same key, different text" from happening silently: a different
  * text or a different model produces a different key, never a mutation of an existing vector.
  */
final case class EmbeddingFingerprint(textHash: String, modelVersion: String, vectorKey: String)

/** Deterministic content versions and vector keys for embeddings.
  *
  * The content version is `<modelVersion>-<first 16 hex chars of textHash>`. It is a pure function
  * of its inputs: it reads no clock, random source, locale or host name, so reloading the same
  * document under the same model reproduces the same vector key and the write is idempotent.
  *
  * Sixteen hex characters (64 bits) is enough to separate renderings of the same entity while
  * keeping the key short. The full hash is not discarded: it travels in the vector metadata and in
  * the embedding ledger, so a collision in the key would still be detected.
  */
object EmbeddingFingerprint {

  /** Number of leading hex characters of the text hash used in the content version. */
  val ContentVersionHashLength: Int = 16

  private val hex64 = "^[0-9a-f]{64}$".r

  /** Lowercase-hex SHA-256 of the UTF-8 bytes of `text`.
    *
    * The caller must supply the text to hash; a null argument is a programming error and is not
    * modelled as a [[dev.scholarchain.storage.error.StorageError]].
    */
  def textHashOf(text: String): String = Sha256.hexOfText(text)

  /** Deterministic content version: `<modelVersion>-<first 16 hex chars of textHash>`.
    *
    * Returns `Left(StorageError.IllegalIdentifier(...))` when `textHash` is not 64 lowercase hex
    * characters, or when `modelVersion` is blank or contains `#`, `/`, whitespace or a control
    * character. Both restrictions exist because the result becomes one segment of a composite key.
    */
  def contentVersion(modelVersion: String, textHash: String): Either[StorageError, String] =
    for {
      model <- validateModelVersion(modelVersion)
      hash <- validateTextHash(textHash)
    } yield model + "-" + hash.take(ContentVersionHashLength)

  /** Stable vector key: [[StorageKeys.vectorKey]] over the content version derived above. */
  def vectorKey(
      entityKind: String,
      stableId: String,
      modelVersion: String,
      textHash: String
  ): Either[StorageError, String] =
    contentVersion(modelVersion, textHash).flatMap { version =>
      StorageKeys.vectorKey(entityKind, stableId, version)
    }

  /** The full fingerprint of one embedding, or the first reason it cannot be formed. */
  def fingerprint(
      entityKind: String,
      stableId: String,
      modelVersion: String,
      textHash: String
  ): Either[StorageError, EmbeddingFingerprint] =
    for {
      hash <- validateTextHash(textHash)
      key <- vectorKey(entityKind, stableId, modelVersion, hash)
    } yield EmbeddingFingerprint(hash, modelVersion, key)

  /** Validate a model version for use as a key segment. */
  def validateModelVersion(modelVersion: String): Either[StorageError, String] = {
    def fail(reason: String): Either[StorageError, String] =
      Left(StorageError.IllegalIdentifier(String.valueOf(modelVersion), reason))
    if (modelVersion == null || modelVersion.trim.isEmpty) fail("model version is blank")
    else if (modelVersion.indexOf('#') >= 0) fail("model version may not contain '#'")
    else if (modelVersion.indexOf('/') >= 0) fail("model version may not contain '/'")
    else if (modelVersion.exists(_.isWhitespace)) fail("model version may not contain whitespace")
    else if (modelVersion.exists(_.isControl))
      fail("model version may not contain control characters")
    else Right(modelVersion)
  }

  /** Validate a text hash: exactly 64 lowercase hex characters. */
  def validateTextHash(textHash: String): Either[StorageError, String] = {
    val detail = "text hash must be 64 lowercase hex characters"
    if (textHash == null) Left(StorageError.IllegalIdentifier("null", detail))
    else if (!hex64.matches(textHash))
      Left(
        StorageError.IllegalIdentifier(
          textHash,
          detail + ", found " + textHash.length.toString + " characters"
        )
      )
    else Right(textHash)
  }
}
