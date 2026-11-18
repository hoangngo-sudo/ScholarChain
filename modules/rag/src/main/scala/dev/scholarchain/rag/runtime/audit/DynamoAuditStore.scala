package dev.scholarchain.rag.runtime.audit

import java.util.concurrent.atomic.AtomicInteger

import dev.scholarchain.storage.dynamodb.DynamoKeys
import dev.scholarchain.storage.dynamodb.DynamoTables
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** A deterministic canonical encoding of an [[AuditRecord]], and its content digest.
  *
  * The encoding exists so a repeated append of the same record rebuilds the same key and the
  * conditional put refuses the duplicate. It is built only from the record's own values, with maps
  * and vectors ordered so that two equal records always produce equal text; it reads no clock, no
  * random source and no locale. It is not a wire format and no reader parses it back.
  */
object AuditRecordEncoding {

  /** The schema version written beside the record. */
  val SchemaVersion: String = AuditRecord.SchemaVersion

  /** The record rendered as canonical text. */
  def canonical(record: AuditRecord): String = {
    if (record == null) return ""
    val obj = ujson.Obj()
    obj("schemaVersion") = ujson.Str(SchemaVersion)
    obj("queryId") = ujson.Str(text(record.queryId))
    obj("createdAtEpochMillis") = ujson.Num(record.createdAtEpochMillis.toDouble)
    obj("question") = ujson.Str(text(record.question))
    obj("plan") = ujson.Str(text(record.plan))
    obj("planOperation") = ujson.Str(text(record.planOperation))
    obj("resolvedResearcherIds") = values(record.resolvedResearcherIds)
    obj("resolutionOutcome") = ujson.Str(text(record.resolutionOutcome))
    obj("evidenceIds") = values(record.evidenceIds)
    obj("deterministicEvidenceCount") = ujson.Num(record.deterministicEvidenceCount.toDouble)
    obj("descriptiveEvidenceCount") = ujson.Num(record.descriptiveEvidenceCount.toDouble)
    obj("graphRunId") = ujson.Str(text(record.graphRunId))
    obj("metricVersion") = ujson.Str(text(record.metricVersion))
    obj("metricRunId") = ujson.Str(text(record.metricRunId))
    obj("plannerPromptVersion") = ujson.Str(text(record.plannerPromptVersion))
    obj("synthesisPromptVersion") = ujson.Str(text(record.synthesisPromptVersion))
    obj("queryPlanSchemaVersion") = ujson.Str(text(record.queryPlanSchemaVersion))
    obj("evidenceSchemaVersion") = ujson.Str(text(record.evidenceSchemaVersion))
    obj("verificationSchemaVersion") = ujson.Str(text(record.verificationSchemaVersion))
    obj("answerModelId") = ujson.Str(text(record.answerModelId))
    obj("embeddingModelVersion") = ujson.Str(text(record.embeddingModelVersion))
    val outcomes = ujson.Obj()
    record.verificationOutcomes.toVector.sortBy(_._1).foreach { case (key, value) =>
      outcomes(key) = ujson.Str(text(value))
    }
    obj("verificationOutcomes") = outcomes
    obj("abstained") = ujson.Bool(record.abstained)
    obj("removedClaimIds") = values(record.removedClaimIds)
    obj("weakenedClaimIds") = values(record.weakenedClaimIds)
    obj("answerHash") = ujson.Str(text(record.answerHash))
    obj("finalAnswerChars") = ujson.Num(record.finalAnswerChars.toDouble)
    obj("latencyMillis") = ujson.Num(record.latencyMillis.toDouble)
    obj("promptTokens") =
      record.promptTokens.map(number => ujson.Num(number.toDouble)).getOrElse(ujson.Null)
    obj("completionTokens") =
      record.completionTokens.map(number => ujson.Num(number.toDouble)).getOrElse(ujson.Null)
    obj("syntheticTokenEstimate") = ujson.Bool(record.syntheticTokenEstimate)
    obj("errors") = values(record.errors)
    obj.render()
  }

  /** The lowercase-hex SHA-256 of [[canonical]]. */
  def digest(record: AuditRecord): String = AuditRecord.hash(canonical(record))

  private def text(value: String): String = if (value == null) "" else value

  private def values(items: Vector[String]): ujson.Arr = {
    val array = ujson.Arr()
    (if (items == null) Vector.empty else items).foreach(item =>
      array.value += ujson.Str(text(item))
    )
    array
  }
}

/** An append-only [[AuditStore]] over a [[KeyValueStore]], backed by the `AuditRecord` table.
  *
  * ## Write-once, retry-safe
  *
  * The key is the one [[DynamoKeys.auditRecord]] builds: `pk = QUERY#<queryId>` and
  * `sk = AUDIT#<recordDigest>`, where the digest is the SHA-256 of the record's canonical encoding.
  * Every append is a conditional put with [[WriteCondition.IfAbsent]], so the first append creates
  * the item and a retried append of the same record is a no-op (`Skipped`), never a duplicate or an
  * overwrite. That is why the sink needs no read: a counter allocated by reading a maximum would
  * append a duplicate after an ambiguous failure.
  *
  * ## Size
  *
  * [[size]] counts the appends this process observed as created. It is **diagnostics only**: it
  * resets on restart and does not count records another process wrote. The table's own count scan
  * is the durable figure and no hot path depends on either.
  *
  * ## Never throws
  *
  * A missing store, a null record, a blank query id and a rejected key are all typed `Left`
  * failures. A message never contains a secret, an ARN or an account id: a storage failure is
  * rendered as its case name only.
  *
  * @param store
  *   the key-value store the records are written to; `null` makes every append fail rather than
  *   throwing
  * @param table
  *   the table name; defaults to the `AuditRecord` catalogue entry
  */
final class DynamoAuditStore(
    store: KeyValueStore,
    table: String = DynamoTables.AuditRecord.name
) extends AuditStore {

  private val created = new AtomicInteger(0)

  /** Append one record; a repeated append of the same record is a no-op. */
  def append(record: AuditRecord): Either[String, Unit] = {
    if (store == null) Left("the audit store is not configured, so the record was not persisted")
    else if (record == null) Left("refusing to append a null audit record")
    else if (record.queryId == null || record.queryId.trim.isEmpty)
      Left("refusing to append an audit record with a blank query id")
    else {
      val digest = AuditRecordEncoding.digest(record)
      DynamoKeys.auditRecord(record.queryId, digest) match {
        case Left(error) =>
          Left("the audit record key was rejected: " + error.productPrefix)
        case Right(key) =>
          key.get("pk") match {
            case None =>
              Left("the audit record key carries no partition key")
            case Some(pk) =>
              val item = rowOf(key.get("pk"), key.get("sk"), record, digest)
              store.put(table, item, WriteCondition.IfAbsent) match {
                case Left(error) =>
                  Left("the audit store rejected the write: " + error.productPrefix)
                case Right(WriteOutcome.Created) =>
                  created.incrementAndGet()
                  Right(())
                case Right(WriteOutcome.Skipped(_)) =>
                  // The record is already stored: a retried append is a no-op by design.
                  Right(())
                case Right(WriteOutcome.Updated) =>
                  Left("an if-absent audit write reported an overwrite, which must not happen")
              }
          }
      }
    }
  }

  /** The number of records this process created. Diagnostics only; it is not a durable count. */
  def size: Int = created.get()

  private def rowOf(
      partitionKey: Option[StorageValue],
      sortKey: Option[StorageValue],
      record: AuditRecord,
      digest: String
  ): Row = {
    val keyFields = Vector(
      partitionKey.map(value => "pk" -> value),
      sortKey.map(value => "sk" -> value)
    ).flatten
    Row(
      keyFields ++ Vector[(String, StorageValue)](
        "queryId" -> StorageValue.Text(record.queryId),
        "recordDigest" -> StorageValue.Text(digest),
        "recordSchemaVersion" -> StorageValue.Text(AuditRecord.SchemaVersion),
        "createdAtEpochMillis" -> StorageValue.Number(BigDecimal(record.createdAtEpochMillis)),
        "answerHash" -> StorageValue.Text(if (record.answerHash == null) "" else record.answerHash),
        "finalAnswerChars" -> StorageValue.Number(BigDecimal(record.finalAnswerChars)),
        "abstained" -> StorageValue.Bool(record.abstained),
        "recordJson" -> StorageValue.Text(AuditRecordEncoding.canonical(record))
      )
    )
  }
}
