package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

/** What the content-hash ledger says should happen to one offered embedding.
  *
  * A decision is never "write blindly": it is derived from the fingerprint that was recorded for
  * the same entity key, so re-running an unchanged document is a skip and new text is a new vector
  * key rather than a silent mutation of an existing vector.
  */
sealed trait LedgerDecision extends Product with Serializable

object LedgerDecision {

  /** Nothing was recorded for this entity key, so the vector must be embedded and written. */
  case object EmbedNew extends LedgerDecision

  /** Text hash and model version both match the recorded fingerprint. */
  case object SkipUnchanged extends LedgerDecision

  /** The text is unchanged but the embedding model changed, so the vector must be recomputed. */
  final case class ReembedModelChanged(previousModelVersion: String) extends LedgerDecision

  /** The text changed, so the fingerprinted vector key changed and a new vector must be written. */
  final case class ReplaceContentChanged(previousTextHash: String) extends LedgerDecision
}

/** The dedup port: what fingerprint is recorded for an entity key, and how to record one.
  *
  * `record` is idempotent: writing the same fingerprint twice is success, because a retried load
  * must be able to record the same fingerprint again without turning a success into a failure.
  */
trait ContentHashLedger {

  /** The fingerprint recorded for `entityKey`, or `None` when the key is new. */
  def find(entityKey: String): Either[StorageError, Option[EmbeddingFingerprint]]

  /** Idempotent record: writing the same fingerprint twice is success. */
  def record(entityKey: String, fingerprint: EmbeddingFingerprint): Either[StorageError, Unit]
}

/** The decision rule shared by every ledger implementation.
  *
  * The rule is a pure function of the previous fingerprint and the offered one. It never reads a
  * clock, a random source or a locale, so the same inputs decide the same way on every host.
  *
  * Two contradictions are errors rather than decisions, because accepting them would let one vector
  * key refer to two different texts or two different model versions:
  *
  *   - the recorded key equals the offered key but the text hashes differ (key/text binding);
  *   - the recorded key equals the offered key but the model versions differ, which cannot happen
  *     because the key embeds the model version;
  *   - the text hash and the model version both match but the keys differ, which cannot happen
  *     because the key is a pure function of the two. Returning `SkipUnchanged` there would hide an
  *     identity change and leave the offered key unwritten.
  */
object ContentHashLedger {

  /** Field separator of the ordinary-S3 ledger format. */
  val FieldSeparator: Char = '\t'

  /** Decide what to do for `next` given `previous`. */
  def decide(
      entityKey: String,
      previous: Option[EmbeddingFingerprint],
      next: EmbeddingFingerprint
  ): Either[StorageError, LedgerDecision] = {
    val label = String.valueOf(entityKey)
    if (next == null)
      Left(StorageError.IllegalIdentifier(label, "offered fingerprint is null"))
    else
      previous match {
        case None => Right(LedgerDecision.EmbedNew)
        case Some(prior) =>
          if (prior.vectorKey == next.vectorKey) {
            if (prior.textHash != next.textHash)
              Left(StorageError.MalformedMetadata(label, textContradiction(prior, next)))
            else if (prior.modelVersion != next.modelVersion)
              Left(StorageError.MalformedMetadata(label, modelContradiction(prior, next)))
            else Right(LedgerDecision.SkipUnchanged)
          } else if (prior.textHash == next.textHash && prior.modelVersion == next.modelVersion)
            Left(StorageError.MalformedMetadata(label, keyContradiction(prior, next)))
          else if (prior.textHash == next.textHash)
            Right(LedgerDecision.ReembedModelChanged(prior.modelVersion))
          else
            Right(LedgerDecision.ReplaceContentChanged(prior.textHash))
      }
  }

  /** Reject a fingerprint that cannot be written to a deterministic line format. */
  def requireRecordable(
      fingerprint: EmbeddingFingerprint
  ): Either[StorageError, EmbeddingFingerprint] =
    if (fingerprint == null)
      Left(StorageError.IllegalIdentifier("null", "embedding fingerprint is null"))
    else
      for {
        hash <- EmbeddingFingerprint.validateTextHash(fingerprint.textHash)
        model <- EmbeddingFingerprint.validateModelVersion(fingerprint.modelVersion)
        key <- StorageKeys.validateVectorKey(fingerprint.vectorKey)
      } yield EmbeddingFingerprint(hash, model, key)

  /** Reject an entity key that is blank or would break the line format. */
  def requireEntityKey(entityKey: String): Either[StorageError, String] =
    if (entityKey == null || entityKey.trim.isEmpty)
      Left(StorageError.IllegalIdentifier(String.valueOf(entityKey), "entity key is blank"))
    else if (hasSeparator(entityKey))
      Left(
        StorageError.IllegalIdentifier(
          entityKey,
          "entity key may not contain TAB, CR or LF"
        )
      )
    else Right(entityKey)

  /** True when the value carries a character the line format cannot represent inside a field. */
  def hasSeparator(value: String): Boolean =
    value != null && value.exists(ch => ch == '\t' || ch == '\r' || ch == '\n')

  private def textContradiction(
      prior: EmbeddingFingerprint,
      next: EmbeddingFingerprint
  ): String =
    "vector key '" + prior.vectorKey + "' is recorded for text hash '" + prior.textHash +
      "' but was offered for text hash '" + next.textHash +
      "'; a vector key may not refer to two different texts"

  private def modelContradiction(
      prior: EmbeddingFingerprint,
      next: EmbeddingFingerprint
  ): String =
    "vector key '" + prior.vectorKey + "' embeds model version '" + prior.modelVersion +
      "' but was offered for model version '" + next.modelVersion +
      "'; the key and the model version must agree"

  private def keyContradiction(
      prior: EmbeddingFingerprint,
      next: EmbeddingFingerprint
  ): String =
    "recorded vector key '" + prior.vectorKey + "' and offered vector key '" +
      next.vectorKey + "' describe the same text and model version but a different vector key; " +
      "the derived key is a pure function of text and model, so this identity change is a " +
      "contradiction rather than an unchanged embedding"
}

/** A ledger held in process memory, used by tests and by dry-run planning.
  *
  * Recording replaces the entry for the key: contradiction detection belongs to
  * [[ContentHashLedger.decide]], which sees the previous entry before anything is written.
  */
final class InMemoryContentHashLedger extends ContentHashLedger {

  private val entries = mutable.LinkedHashMap.empty[String, EmbeddingFingerprint]

  def find(entityKey: String): Either[StorageError, Option[EmbeddingFingerprint]] =
    ContentHashLedger.requireEntityKey(entityKey).map(_ => entries.get(entityKey))

  def record(entityKey: String, fingerprint: EmbeddingFingerprint): Either[StorageError, Unit] =
    for {
      _ <- ContentHashLedger.requireEntityKey(entityKey)
      _ <- ContentHashLedger.requireRecordable(fingerprint)
    } yield {
      entries.update(entityKey, fingerprint)
      ()
    }
}

/** A ledger stored as one ordinary-S3 object under the `semantic-context` prefix.
  *
  * The object holds one entry per line in a deterministic text format:
  *
  * {{{
  * <entityKey>TAB<textHash>TAB<modelVersion>TAB<vectorKey>
  * }}}
  *
  * Lines are written sorted by entity key, so the same set of entries always produces the same
  * bytes and a reload is idempotent. A field may not contain a TAB, CR or LF; such a value is
  * rejected rather than silently corrupting the file. Reading tolerates an absent object as an
  * empty ledger, but a malformed line is an error, never a silently skipped entry: a skipped entry
  * would make a changed vector look unchanged.
  */
final class BlobContentHashLedger(
    blobs: BlobStore,
    bucket: String,
    dataset: String
) extends ContentHashLedger {

  /** The fixed prefix ordinary-S3 semantic text and ledgers live under. */
  val prefix: String = SemanticDocumentStore.Prefix

  /** The deterministic object key of this dataset's ledger. */
  val objectKey: Either[StorageError, String] = BlobContentHashLedger.objectKeyFor(dataset)

  def find(entityKey: String): Either[StorageError, Option[EmbeddingFingerprint]] =
    for {
      _ <- ContentHashLedger.requireEntityKey(entityKey)
      entries <- readEntries()
    } yield entries.collectFirst { case (key, fingerprint) if key == entityKey => fingerprint }

  def record(entityKey: String, fingerprint: EmbeddingFingerprint): Either[StorageError, Unit] =
    for {
      key <- objectKey
      _ <- ContentHashLedger.requireEntityKey(entityKey)
      _ <- ContentHashLedger.requireRecordable(fingerprint)
      entries <- readEntries()
      retained = entries.filterNot { case (existing, _) => existing == entityKey }
      bytes = BlobContentHashLedger
        .encode(retained :+ (entityKey -> fingerprint))
        .getBytes(StandardCharsets.UTF_8)
      _ <- blobs.put(ObjectRef(bucket, key), bytes, BlobContentHashLedger.ContentType)
    } yield ()

  private def readEntries(): Either[StorageError, Vector[(String, EmbeddingFingerprint)]] =
    for {
      key <- objectKey
      present <- blobs.exists(ObjectRef(bucket, key))
      entries <-
        if (!present) Right(Vector.empty[(String, EmbeddingFingerprint)])
        else
          blobs
            .get(ObjectRef(bucket, key))
            .flatMap(bytes =>
              BlobContentHashLedger.decode(new String(bytes, StandardCharsets.UTF_8), key)
            )
    } yield entries
}

/** Constants and codec of the ordinary-S3 content-hash ledger. */
object BlobContentHashLedger {

  /** The sub-prefix of the ledger object below `semantic-context/<dataset>`. */
  val SubPrefix: String = "embedding-ledger"

  /** The deterministic file name of the ledger object. */
  val FileName: String = "content-hash-ledger.tsv"

  /** The content type of the ledger object. */
  val ContentType: String = "text/tab-separated-values; charset=utf-8"

  /** The number of fields per line. */
  val FieldCount: Int = 4

  /** The deterministic object key for a dataset, or a typed error for an unusable dataset. */
  def objectKeyFor(dataset: String): Either[StorageError, String] =
    StorageKeys.requireSegment("dataset", dataset).map { checked =>
      SemanticDocumentStore.Prefix + "/" + checked + "/" + SubPrefix + "/" + FileName
    }

  /** Render entries sorted by entity key, with a trailing newline for a non-empty ledger. */
  def encode(entries: Vector[(String, EmbeddingFingerprint)]): String = {
    val rendered = entries
      .sortBy { case (entityKey, _) => entityKey }
      .map { case (entityKey, fingerprint) =>
        entityKey + ContentHashLedger.FieldSeparator + fingerprint.textHash +
          ContentHashLedger.FieldSeparator + fingerprint.modelVersion +
          ContentHashLedger.FieldSeparator + fingerprint.vectorKey
      }
      .mkString("\n")
    if (rendered.isEmpty) "" else rendered + "\n"
  }

  /** Parse a ledger object, rejecting any malformed line rather than skipping it. */
  def decode(
      text: String,
      source: String
  ): Either[StorageError, Vector[(String, EmbeddingFingerprint)]] =
    if (text == null || text.isEmpty) Right(Vector.empty)
    else {
      val lines = text.split("\n", -1).toVector
      val body = if (lines.lastOption.contains("")) lines.dropRight(1) else lines
      val seen = mutable.HashSet.empty[String]
      val entries = Vector.newBuilder[(String, EmbeddingFingerprint)]
      var problem: Option[StorageError] = None
      var offset = 0
      while (offset < body.size && problem.isEmpty) {
        parseLine(body(offset), offset + 1, source) match {
          case Left(error) => problem = Some(error)
          case Right(entry @ (entityKey, _)) =>
            if (!seen.add(entityKey))
              problem = Some(
                StorageError.MalformedRow(
                  source,
                  "line " + (offset + 1).toString + " repeats entity key '" + entityKey + "'"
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
  ): Either[StorageError, (String, EmbeddingFingerprint)] = {
    val fields = line.split(ContentHashLedger.FieldSeparator.toString, -1).toVector
    val fail: String => Either[StorageError, (String, EmbeddingFingerprint)] = detail =>
      Left(StorageError.MalformedRow(source, "line " + number.toString + ": " + detail))
    if (fields.size != FieldCount)
      fail(
        "expected " + FieldCount.toString + " tab-separated fields, found " +
          fields.size.toString
      )
    else {
      val entityKey = fields(0)
      val textHash = fields(1)
      val modelVersion = fields(2)
      val vectorKey = fields(3)
      if (entityKey.trim.isEmpty) fail("entity key is blank")
      else if (ContentHashLedger.hasSeparator(entityKey))
        fail("entity key contains a TAB, CR or LF")
      else
        EmbeddingFingerprint.validateTextHash(textHash) match {
          case Left(error) => fail(error.message)
          case Right(_) =>
            EmbeddingFingerprint.validateModelVersion(modelVersion) match {
              case Left(error) => fail(error.message)
              case Right(_) =>
                StorageKeys.validateVectorKey(vectorKey) match {
                  case Left(error) => fail(error.message)
                  case Right(_) =>
                    Right((entityKey, EmbeddingFingerprint(textHash, modelVersion, vectorKey)))
                }
            }
        }
    }
  }
}
