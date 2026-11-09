package dev.scholarchain.rag.runtime.audit

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** The record of one complete workflow run.
  *
  * The record is what makes an answer reproducible: it holds the plan, the resolved identities, the
  * evidence ids, the metric and graph run ids, the prompt and model versions, the verification
  * verdicts, the latency and — where a model reports them — the token counts. It holds **no**
  * reasoning trace: there is no field into which a hidden chain of thought could be written, and
  * the workflow never produces one.
  *
  * ## Answer hash
  *
  * `answerHash` is the lowercase-hex SHA-256 of the exact final answer text the user sees. It lets
  * a later reader prove which text a record describes without storing the text twice.
  */
final case class AuditRecord(
    queryId: String,
    createdAtEpochMillis: Long,
    question: String,
    plan: String,
    planOperation: String,
    resolvedResearcherIds: Vector[String],
    resolutionOutcome: String,
    evidenceIds: Vector[String],
    deterministicEvidenceCount: Int,
    descriptiveEvidenceCount: Int,
    graphRunId: String,
    metricVersion: String,
    metricRunId: String,
    plannerPromptVersion: String,
    synthesisPromptVersion: String,
    queryPlanSchemaVersion: String,
    evidenceSchemaVersion: String,
    verificationSchemaVersion: String,
    answerModelId: String,
    embeddingModelVersion: String,
    verificationOutcomes: Map[String, String],
    abstained: Boolean,
    removedClaimIds: Vector[String],
    weakenedClaimIds: Vector[String],
    answerHash: String,
    finalAnswerChars: Int,
    latencyMillis: Long,
    promptTokens: Option[Long],
    completionTokens: Option[Long],
    syntheticTokenEstimate: Boolean,
    errors: Vector[String]
)

/** The append-only audit sink.
  *
  * A sink has exactly one write operation and no read or delete. That shape is deliberate: an audit
  * record may never be amended to match a later story, and a live implementation can be an
  * object-store append or a DynamoDB conditional put without changing this contract.
  */
trait AuditStore {

  /** Append one record. */
  def append(record: AuditRecord): Either[String, Unit]

  /** The number of records appended so far, for tests and diagnostics. */
  def size: Int
}

/** An in-memory [[AuditStore]] that keeps records in append order. */
final class InMemoryAuditStore extends AuditStore {

  private val records = scala.collection.mutable.ArrayBuffer.empty[AuditRecord]

  def append(record: AuditRecord): Either[String, Unit] =
    if (record == null) Left("refusing to append a null audit record")
    else if (record.queryId == null || record.queryId.trim.isEmpty)
      Left("refusing to append an audit record with a blank query id")
    else {
      records += record
      Right(())
    }

  def size: Int = records.size

  /** The appended records, in append order. Exposed for a test to inspect. */
  def all: Vector[AuditRecord] = records.toVector
}

/** Pure helpers the workflow uses to fill an [[AuditRecord]]. */
object AuditRecord {

  /** The schema version of the audit record. */
  val SchemaVersion: String = "phase-09-audit-1"

  /** The lowercase-hex SHA-256 of `text` under UTF-8. */
  def hash(text: String): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest((if (text == null) "" else text).getBytes(StandardCharsets.UTF_8))
    bytes.map(byte => String.format("%02x", Integer.valueOf(byte & 0xff))).mkString
  }

  /** A deterministic, non-secret query id derived from the question and the clock.
    *
    * The id is a hash, not a credential: it reveals neither the question nor the clock. Two calls
    * at the same millisecond with the same question produce the same id, which is intended — the
    * same question at the same instant is the same query.
    */
  def queryIdFor(question: String, epochMillis: Long, salt: String): String =
    "q-" + hash(String.valueOf(question) + "|" + epochMillis.toString + "|" + String.valueOf(salt))
      .take(32)

  /** A crude token estimate for a text, used only when a model reports no token usage.
    *
    * The estimate is `ceil(chars / 4)`. A record built with it **must** set
    * `syntheticTokenEstimate = true`; an estimate is never presented as measured usage.
    */
  def estimateTokens(text: String): Long = {
    val length = if (text == null) 0 else text.length
    ((length + 3) / 4).toLong
  }
}
