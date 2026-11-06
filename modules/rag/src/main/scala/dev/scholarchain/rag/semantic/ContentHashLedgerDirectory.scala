package dev.scholarchain.rag.semantic

import java.nio.charset.StandardCharsets

import dev.scholarchain.storage.embedding.BlobContentHashLedger
import dev.scholarchain.storage.embedding.ContentHashLedger
import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

/** Enumerates the ledger entries of one dataset so orphaned chunks can be superseded.
  *
  * The storage `ContentHashLedger` port is lookup-only: [[ContentHashLedger.find]] answers one key
  * and nothing answers "which keys exist". A shrinking re-render therefore leaves the ledger
  * entries and vectors of the chunk indices that no longer exist untouched, and no supersession can
  * be recorded for them. This rag-owned port is the read side that closes that gap without changing
  * the storage module.
  *
  * The port never deletes: it only lists what is recorded.
  */
trait ContentHashLedgerDirectory {

  /** Every `(entityKey, fingerprint)` this dataset's ledger holds, in the ledger's own order. */
  def entries: Either[StorageError, Vector[(String, EmbeddingFingerprint)]]
}

/** Adapters that make an enumerable content-hash ledger readable through
  * [[ContentHashLedgerDirectory]].
  *
  * ## Which ledgers are enumerable
  *
  * Only [[BlobContentHashLedger]] can be enumerated, because its public `objectKey` names the one
  * ledger object it owns, and that object is a deterministic sorted TSV of every entry
  * ([[BlobContentHashLedger.decode]]). These adapters re-decode that object with the storage
  * module's own codec; they do not invent a second format.
  *
  * [[dev.scholarchain.storage.embedding.InMemoryContentHashLedger]] keeps its entries in a private
  * map with no public enumeration member, so it is **not** enumerable. A structural or reflective
  * lookup is deliberately rejected: reaching into another module's private state would depend on an
  * implementation detail no contract protects. A non-enumerable ledger therefore becomes a typed
  * [[SemanticError.InvalidInput]], which the pipeline reports as a counted, disclosed limitation
  * rather than a silent one.
  *
  * ## No reflection
  *
  * A [[BlobContentHashLedger]] does not expose the blob store it writes through. The adapters
  * therefore take that store from the call site, which built the ledger and already holds it:
  * [[fromBlobs]] and the two `apply` overloads. No method is looked up by name.
  */
object ContentHashLedgerDirectory {

  /** The reason recorded when the supplied ledger has no enumeration capability. */
  val NotEnumerableReason: String =
    "ledger cannot be enumerated; orphan detection is unavailable"

  /** The enumerable directory of the content-hash ledger stored under
    * `semantic-context/<dataset>/embedding-ledger/content-hash-ledger.tsv`.
    *
    * This is the primary construction path. An absent ledger object reads as no entries; a
    * malformed one is a `Left`, never a silently skipped line.
    */
  def fromBlobs(
      blobs: BlobStore,
      bucket: String,
      dataset: String
  ): Either[SemanticError, ContentHashLedgerDirectory] =
    if (blobs == null) Left(SemanticError.InvalidInput("blobs", "blob store is null"))
    else
      BlobContentHashLedger.objectKeyFor(dataset) match {
        case Left(error) => Left(SemanticError.StorageFailure(error))
        case Right(key) => Right(new BlobLedgerDirectory(blobs, bucket, key))
      }

  /** Adapt `ledger` to the directory port, or refuse a ledger that cannot be enumerated.
    *
    * Accepts [[BlobContentHashLedger]] and refuses every other ledger, including
    * [[dev.scholarchain.storage.embedding.InMemoryContentHashLedger]], with the typed
    * [[NotEnumerableReason]].
    */
  def apply(
      ledger: ContentHashLedger,
      blobs: BlobStore,
      bucket: String,
      dataset: String
  ): Either[SemanticError, ContentHashLedgerDirectory] =
    ledger match {
      case null => Left(SemanticError.InvalidInput("ledger", NotEnumerableReason))
      case _: BlobContentHashLedger => fromBlobs(blobs, bucket, dataset)
      case _ => Left(SemanticError.InvalidInput("ledger", NotEnumerableReason))
    }

  /** The enumerable view of one ordinary-object content-hash ledger object. */
  private final class BlobLedgerDirectory(
      blobs: BlobStore,
      bucket: String,
      objectKey: String
  ) extends ContentHashLedgerDirectory {

    def entries: Either[StorageError, Vector[(String, EmbeddingFingerprint)]] =
      blobs.exists(ObjectRef(bucket, objectKey)).flatMap { present =>
        if (!present) Right(Vector.empty[(String, EmbeddingFingerprint)])
        else
          blobs
            .get(ObjectRef(bucket, objectKey))
            .flatMap(bytes =>
              BlobContentHashLedger.decode(new String(bytes, StandardCharsets.UTF_8), objectKey)
            )
      }
  }
}
