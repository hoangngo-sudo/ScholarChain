package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.util.Sha256

/** A rendered semantic document written to ordinary object storage.
  *
  * `textRef` is the object key, `sha256` is the hash of exactly the bytes that were written and
  * `byteLength` is their length. The hash is always computed from the written bytes, never supplied
  * by the caller, so a retrieval path can prove that the text it resolves is the text the vector
  * was built from.
  */
final case class StoredSemanticDocument(textRef: String, sha256: String, byteLength: Long)

/** Writes and reads rendered semantic text in ordinary object storage.
  *
  * Long text never travels in vector metadata; only its [[dev.scholarchain.storage.port.ObjectRef]]
  * key does. The key is derived from [[StorageKeys.s3ObjectKey]] under the `semantic-context`
  * prefix, so it is dataset-, run- and model-version-scoped and a reload of the same run overwrites
  * the same object with the same bytes (idempotent).
  *
  * The store performs no network call of its own: it drives whatever [[BlobStore]] it is given. In
  * the phase that introduced it, that is the local filesystem fake, which computes the same SHA-256
  * over the same bytes the S3 adapter would.
  */
final class SemanticDocumentStore(blobs: BlobStore, bucket: String, dataset: String) {

  /** The fixed prefix ordinary-S3 semantic text lives under. */
  val prefix: String = SemanticDocumentStore.Prefix

  /** The content type written for every semantic text object. */
  val contentType: String = SemanticDocumentStore.ContentType

  /** Write `text` as UTF-8 and return its key, its real SHA-256 and its byte length.
    *
    * `documentType` and `documentId` are joined into a **single** object-key segment
    * (`<documentType>-<documentId>.txt`), because [[StorageKeys.s3ObjectKey]] accepts one file-name
    * segment and rejects a nested path.
    */
  def put(
      runId: String,
      version: String,
      documentType: String,
      documentId: String,
      text: String
  ): Either[StorageError, StoredSemanticDocument] =
    if (text == null)
      Left(StorageError.MalformedRow(prefix, "semantic document text is null"))
    else {
      val bytes = text.getBytes(StandardCharsets.UTF_8)
      for {
        key <- StorageKeys.s3ObjectKey(
          prefix,
          dataset,
          runId,
          version,
          documentType + "-" + documentId + ".txt"
        )
        stored <- blobs.put(ObjectRef(bucket, key), bytes, contentType)
      } yield StoredSemanticDocument(key, stored.sha256, stored.byteLength)
    }

  /** Read the text at `textRef`. A blank reference is rejected before any store access. */
  def get(textRef: String): Either[StorageError, String] =
    bytesAt(textRef).map(bytes => new String(bytes, StandardCharsets.UTF_8))

  /** Read `textRef` and fail when the recomputed SHA-256 differs from `expectedSha256`.
    *
    * This is the gate's "source text fetchable via pointer" proof: a record that carries a
    * `textHash` can be checked against the object the pointer names. The hash is recomputed over
    * the bytes read back, not over a re-rendered string.
    */
  def verify(textRef: String, expectedSha256: String): Either[StorageError, Unit] =
    if (expectedSha256 == null || expectedSha256.trim.isEmpty)
      Left(StorageError.IllegalIdentifier(String.valueOf(expectedSha256), "expected hash is blank"))
    else
      bytesAt(textRef).flatMap { bytes =>
        val actual = Sha256.hex(bytes)
        if (actual == expectedSha256) Right(())
        else
          Left(
            StorageError.MalformedRow(
              prefix,
              "hash mismatch for '" + textRef + "': expected " + expectedSha256 +
                ", found " + actual
            )
          )
      }

  private def bytesAt(textRef: String): Either[StorageError, Array[Byte]] =
    if (textRef == null || textRef.trim.isEmpty)
      Left(StorageError.IllegalIdentifier(String.valueOf(textRef), "text reference is blank"))
    else blobs.get(ObjectRef(bucket, textRef))
}

/** Constants of the semantic-text location convention. */
object SemanticDocumentStore {

  /** The ordinary-S3 prefix every semantic document key starts with. */
  val Prefix: String = "semantic-context"

  /** The content type of a semantic document object. */
  val ContentType: String = "text/plain; charset=utf-8"
}
