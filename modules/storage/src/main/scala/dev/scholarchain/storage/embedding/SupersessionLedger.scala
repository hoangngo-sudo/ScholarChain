package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

/** One recorded supersession: the entity was re-embedded from `previousVectorKey` to
  * `nextVectorKey`, moving from `previousModelVersion` to `nextModelVersion`.
  *
  * The entry records only identities. It carries no text, no vector and no timestamp, so recording
  * it can never itself become a second copy of the content that was superseded.
  */
final case class SupersessionEntry(
    entityKey: String,
    previousVectorKey: String,
    nextVectorKey: String,
    previousModelVersion: String,
    nextModelVersion: String
)

/** The supersession port: which vector keys a re-render replaced.
  *
  * ## This ledger enumerates, it does not delete
  *
  * [[supersededKeys]] is what makes stale content **enumerable**. It exists so a later, separately
  * authorised bounded delete can act on an exact, reviewable list of keys instead of on a guess.
  * This phase performs **no deletion**: writing a supersession entry never removes a vector, a text
  * object or a ledger line, and no implementation here exposes a delete operation. Live deletion of
  * S3 or vector data remains a destructive action behind the human gate.
  *
  * ## Idempotency
  *
  * `record` is idempotent: recording the same entry twice is success and leaves the stored bytes
  * unchanged, because a retried load must not turn a success into a failure or duplicate a line.
  */
trait SupersessionLedger {

  /** Record that `entityKey` moved from its previous vector key to its next one. Idempotent. */
  def record(entry: SupersessionEntry): Either[StorageError, Unit]

  /** Every `previousVectorKey` ever recorded, in no particular order. */
  def supersededKeys: Either[StorageError, Set[String]]

  /** The supersession entries recorded for one entity key, in deterministic order. */
  def history(entityKey: String): Either[StorageError, Vector[SupersessionEntry]]
}

/** Validation and deterministic ordering shared by every ledger implementation. */
object SupersessionLedger {

  /** The number of tab-separated fields in one rendered entry. */
  val FieldCount: Int = 5

  /** Reject an entry that cannot be recorded faithfully.
    *
    * Both vector keys must satisfy the stable-key convention, both model versions must be usable as
    * a key segment, and no field may contain a TAB, CR or LF, because the ordinary-S3 format is one
    * line of tab-separated fields and such a value would silently change the file's shape.
    */
  def requireEntry(entry: SupersessionEntry): Either[StorageError, SupersessionEntry] =
    if (entry == null)
      Left(StorageError.IllegalIdentifier("null", "supersession entry is null"))
    else
      for {
        _ <- ContentHashLedger.requireEntityKey(entry.entityKey)
        _ <- StorageKeys.validateVectorKey(entry.previousVectorKey)
        _ <- StorageKeys.validateVectorKey(entry.nextVectorKey)
        _ <- requireModelVersion("previous model version", entry.previousModelVersion)
        _ <- requireModelVersion("next model version", entry.nextModelVersion)
      } yield entry

  /** The deterministic order of entries: entity key, previous key, next key, then model versions.
    */
  def sortKey(
      entry: SupersessionEntry
  ): (String, String, String, String, String) =
    (
      entry.entityKey,
      entry.previousVectorKey,
      entry.nextVectorKey,
      entry.previousModelVersion,
      entry.nextModelVersion
    )

  /** Sort entries by [[sortKey]]; the order is total, so the same set always renders the same way.
    */
  def sorted(entries: Vector[SupersessionEntry]): Vector[SupersessionEntry] =
    entries.sortBy(sortKey)

  /** The composite identity that may appear at most once: entity plus the two vector keys. */
  def identity(entry: SupersessionEntry): (String, String, String) =
    (entry.entityKey, entry.previousVectorKey, entry.nextVectorKey)

  private def requireModelVersion(name: String, value: String): Either[StorageError, Unit] =
    EmbeddingFingerprint.validateModelVersion(value).flatMap { checked =>
      if (ContentHashLedger.hasSeparator(checked))
        Left(
          StorageError.IllegalIdentifier(
            checked,
            name + " may not contain TAB, CR or LF"
          )
        )
      else Right(())
    }
}

/** A supersession ledger held in process memory, used by tests and by dry-run planning. */
final class InMemorySupersessionLedger extends SupersessionLedger {

  private val entries = mutable.LinkedHashMap.empty[String, Vector[SupersessionEntry]]

  def record(entry: SupersessionEntry): Either[StorageError, Unit] =
    SupersessionLedger.requireEntry(entry).map { checked =>
      val existing = entries.getOrElse(checked.entityKey, Vector.empty)
      if (!existing.contains(checked)) entries.update(checked.entityKey, existing :+ checked)
      ()
    }

  def supersededKeys: Either[StorageError, Set[String]] =
    Right(entries.valuesIterator.flatten.map(_.previousVectorKey).toSet)

  def history(entityKey: String): Either[StorageError, Vector[SupersessionEntry]] =
    ContentHashLedger.requireEntityKey(entityKey).map { checked =>
      SupersessionLedger.sorted(entries.getOrElse(checked, Vector.empty))
    }
}

/** A supersession ledger stored as one ordinary-S3 object under the `semantic-context` prefix.
  *
  * The object holds one entry per line in a deterministic, tab-separated text format:
  *
  * {{{
  * <entityKey>TAB<previousVectorKey>TAB<nextVectorKey>TAB<previousModelVersion>TAB<nextModelVersion>
  * }}}
  *
  * Lines are sorted by `(entityKey, previousVectorKey, nextVectorKey)`, identical entries are
  * de-duplicated and a non-empty file ends with a newline, so recording the same set of entries
  * always produces the same bytes. An absent object reads as an empty ledger; a malformed,
  * duplicated, short or long line is an error, never a silently skipped entry, because a skipped
  * entry would hide a stale key from the later bounded delete.
  */
final class BlobSupersessionLedger(
    blobs: BlobStore,
    bucket: String,
    dataset: String
) extends SupersessionLedger {

  /** The fixed prefix ordinary-S3 semantic text and ledgers live under. */
  val prefix: String = SemanticDocumentStore.Prefix

  /** The deterministic object key of this dataset's supersession ledger. */
  val objectKey: Either[StorageError, String] = BlobSupersessionLedger.objectKeyFor(dataset)

  def record(entry: SupersessionEntry): Either[StorageError, Unit] =
    for {
      key <- objectKey
      _ <- SupersessionLedger.requireEntry(entry)
      entries <- readEntries()
      bytes = BlobSupersessionLedger
        .encode(entries :+ entry)
        .getBytes(StandardCharsets.UTF_8)
      _ <- blobs.put(ObjectRef(bucket, key), bytes, BlobSupersessionLedger.ContentType)
    } yield ()

  def supersededKeys: Either[StorageError, Set[String]] =
    readEntries().map(_.map(_.previousVectorKey).toSet)

  def history(entityKey: String): Either[StorageError, Vector[SupersessionEntry]] =
    for {
      _ <- ContentHashLedger.requireEntityKey(entityKey)
      entries <- readEntries()
    } yield SupersessionLedger.sorted(entries.filter(_.entityKey == entityKey))

  private def readEntries(): Either[StorageError, Vector[SupersessionEntry]] =
    for {
      key <- objectKey
      present <- blobs.exists(ObjectRef(bucket, key))
      entries <-
        if (!present) Right(Vector.empty[SupersessionEntry])
        else
          blobs
            .get(ObjectRef(bucket, key))
            .flatMap(bytes =>
              BlobSupersessionLedger.decode(new String(bytes, StandardCharsets.UTF_8), key)
            )
    } yield entries
}

/** Constants and codec of the ordinary-S3 supersession ledger. */
object BlobSupersessionLedger {

  /** The sub-prefix of the ledger object below `semantic-context/<dataset>`. */
  val SubPrefix: String = "embedding-ledger"

  /** The deterministic file name of the ledger object. */
  val FileName: String = "supersession-ledger.tsv"

  /** The content type of the ledger object. */
  val ContentType: String = "text/tab-separated-values; charset=utf-8"

  /** The deterministic object key for a dataset, or a typed error for an unusable dataset. */
  def objectKeyFor(dataset: String): Either[StorageError, String] =
    StorageKeys.requireSegment("dataset", dataset).map { checked =>
      SemanticDocumentStore.Prefix + "/" + checked + "/" + SubPrefix + "/" + FileName
    }

  /** Render entries de-duplicated and sorted, with a trailing newline for a non-empty ledger. */
  def encode(entries: Vector[SupersessionEntry]): String = {
    val rendered = entries.distinct
      .sortBy(SupersessionLedger.sortKey)
      .map { entry =>
        entry.entityKey + ContentHashLedger.FieldSeparator + entry.previousVectorKey +
          ContentHashLedger.FieldSeparator + entry.nextVectorKey +
          ContentHashLedger.FieldSeparator + entry.previousModelVersion +
          ContentHashLedger.FieldSeparator + entry.nextModelVersion
      }
      .mkString("\n")
    if (rendered.isEmpty) "" else rendered + "\n"
  }

  /** Parse a ledger object, rejecting any malformed or duplicated line rather than skipping it. */
  def decode(
      text: String,
      source: String
  ): Either[StorageError, Vector[SupersessionEntry]] =
    if (text == null || text.isEmpty) Right(Vector.empty)
    else {
      val lines = text.split("\n", -1).toVector
      val body = if (lines.lastOption.contains("")) lines.dropRight(1) else lines
      val seen = mutable.HashSet.empty[(String, String, String)]
      val entries = Vector.newBuilder[SupersessionEntry]
      var problem: Option[StorageError] = None
      var offset = 0
      while (offset < body.size && problem.isEmpty) {
        parseLine(body(offset), offset + 1, source) match {
          case Left(error) => problem = Some(error)
          case Right(entry) =>
            if (!seen.add(SupersessionLedger.identity(entry)))
              problem = Some(
                StorageError.MalformedRow(
                  source,
                  "line " + (offset + 1).toString + " repeats entry '" +
                    SupersessionLedger.identity(entry)._2 + "' -> '" +
                    SupersessionLedger.identity(entry)._3 + "' for entity '" +
                    entry.entityKey + "'"
                )
              )
            else entries += entry
        }
        offset += 1
      }
      problem.toLeft(entries.result())
    }

  private def parseLine(
      line: String,
      number: Int,
      source: String
  ): Either[StorageError, SupersessionEntry] = {
    val fields = line.split(ContentHashLedger.FieldSeparator.toString, -1).toVector
    val fail: String => Either[StorageError, SupersessionEntry] = detail =>
      Left(StorageError.MalformedRow(source, "line " + number.toString + ": " + detail))
    if (fields.size != SupersessionLedger.FieldCount)
      fail(
        "expected " + SupersessionLedger.FieldCount.toString + " tab-separated fields, found " +
          fields.size.toString
      )
    else {
      val entry = SupersessionEntry(
        entityKey = fields(0),
        previousVectorKey = fields(1),
        nextVectorKey = fields(2),
        previousModelVersion = fields(3),
        nextModelVersion = fields(4)
      )
      if (entry.entityKey.trim.isEmpty) fail("entity key is blank")
      else
        SupersessionLedger
          .requireEntry(entry)
          .left
          .map(error =>
            StorageError.MalformedRow(source, "line " + number.toString + ": " + error.message)
          )
    }
  }
}
