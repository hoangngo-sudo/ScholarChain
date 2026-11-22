package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.dynamodb.DynamoKeys
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** One item that could not be embedded, with the attempt count and the reason.
  *
  * Failures are recorded, never dropped: a run that reports zero failures while items are missing
  * is indistinguishable from a run that embedded everything.
  */
final case class EmbeddingFailure(itemKey: String, attempts: Int, reason: String)

/** The measured outcome of the embedding stage of one run.
  *
  * Every timestamp is supplied by the caller; this class never reads a clock, so two runs over the
  * same input with the same supplied timestamps produce the same row.
  *
  * `attempted = written + skippedUnchanged + skippedDuplicateKey + rejected` holds by construction
  * and is asserted before the row is written.
  */
final case class EmbeddingRunStage(
    runId: String,
    modelVersion: String,
    startedAt: String,
    endedAt: String,
    attempted: Long,
    written: Long,
    skippedUnchanged: Long,
    skippedDuplicateKey: Long,
    rejected: Long,
    retries: Long,
    failures: Vector[EmbeddingFailure]
) {

  /** Both kinds of skip, added for the reconciliation identity. */
  def totalSkipped: Long = skippedUnchanged + skippedDuplicateKey

  /** Whether `attempted = written + totalSkipped + rejected`. */
  def isReconciled: Boolean = attempted == written + totalSkipped + rejected
}

/** Writes the `META` and `STAGE#embedding` rows of one run into the `RunLedger` table.
  *
  * The class never calls AWS directly: it drives the supplied
  * [[dev.scholarchain.storage.port.KeyValueStore]] port, so the same code runs against the local
  * fake and against the DynamoDB adapter.
  *
  * `begin` uses [[WriteCondition.IfAbsent]], so a retried begin is `Skipped` rather than an error
  * and never rewrites the original start time. `finish` and `fail` use [[WriteCondition.Always]],
  * because the stage row is the latest measured outcome of the same run: a run that ended normally
  * carries `status = "finished"`, and a run that aborted carries `status = "failed"` plus the
  * reason it could not continue. A terminal row is always written, so an operator never sees a run
  * that simply stopped.
  */
final class EmbeddingRunLedger(
    store: KeyValueStore,
    table: String = "RunLedger"
) {

  /** Create the `META` row for a run; a retried begin is idempotent. */
  def begin(
      runId: String,
      modelVersion: String,
      startedAt: String
  ): Either[StorageError, WriteOutcome] =
    for {
      _ <- requireText("model version", modelVersion)
      _ <- requireText("started at", startedAt)
      key <- DynamoKeys.runMeta(runId)
      row <- rowFromKey(
        key,
        Vector(
          "status" -> (StorageValue.Text("started"): StorageValue),
          "modelVersion" -> StorageValue.Text(modelVersion),
          "startedAt" -> StorageValue.Text(startedAt)
        )
      )
      outcome <- store.put(table, row, WriteCondition.IfAbsent)
    } yield outcome

  /** Write the `STAGE#embedding` row with `status = "finished"` and no failure reason.
    *
    * Refuses, without writing anything:
    *   - counters that do not reconcile;
    *   - more recorded failures than rejected items;
    *   - a retry count smaller than the retried attempts the recorded failures imply.
    */
  def finish(stage: EmbeddingRunStage): Either[StorageError, WriteOutcome] =
    validateStage(stage, requireReconciled = true)
      .flatMap(_ => writeStageRow(stage, EmbeddingRunLedger.FinishedStatus, None))

  /** Write the `STAGE#embedding` row with `status = "failed"` and `failureReason = reason`.
    *
    * This method deliberately does **not** require [[EmbeddingRunStage.isReconciled]]: a fatal
    * abort (for example a disabled model or a non-retryable backend error) stops the stage with
    * partial counters that can no longer be balanced, and refusing the row would leave the run with
    * no terminal evidence at all. Every other check [[finish]] performs still applies, including
    * the failure/retry consistency checks, so a failed row can never claim more than it measured.
    */
  def fail(
      stage: EmbeddingRunStage,
      reason: String
  ): Either[StorageError, WriteOutcome] =
    validateStage(stage, requireReconciled = false)
      .flatMap(_ => requireText("failure reason", reason))
      .flatMap(_ => writeStageRow(stage, EmbeddingRunLedger.FailedStatus, Some(reason)))

  /** The `META` row of a run, when it exists. */
  def readMeta(runId: String): Either[StorageError, Option[Row]] =
    DynamoKeys.runMeta(runId).flatMap(key => store.get(table, key))

  /** The `STAGE#embedding` row of a run, when it exists. */
  def readStage(runId: String): Either[StorageError, Option[Row]] =
    DynamoKeys.runStage(runId, EmbeddingRunLedger.StageName).flatMap(key => store.get(table, key))

  private def writeStageRow(
      stage: EmbeddingRunStage,
      status: String,
      failureReason: Option[String]
  ): Either[StorageError, WriteOutcome] =
    for {
      key <- DynamoKeys.runStage(stage.runId, EmbeddingRunLedger.StageName)
      row <- rowFromKey(key, stageAttributes(stage, status, failureReason))
      outcome <- store.put(table, row, WriteCondition.Always)
    } yield outcome

  private def stageAttributes(
      stage: EmbeddingRunStage,
      status: String,
      failureReason: Option[String]
  ): Vector[(String, StorageValue)] = {
    val base: Vector[(String, StorageValue)] = Vector(
      "stage" -> (StorageValue.Text(EmbeddingRunLedger.StageName): StorageValue),
      "status" -> StorageValue.Text(status),
      "modelVersion" -> StorageValue.Text(stage.modelVersion),
      "startedAt" -> StorageValue.Text(stage.startedAt),
      "endedAt" -> StorageValue.Text(stage.endedAt),
      "attempted" -> StorageValue.long(stage.attempted),
      "written" -> StorageValue.long(stage.written),
      "skippedUnchanged" -> StorageValue.long(stage.skippedUnchanged),
      "skippedDuplicateKey" -> StorageValue.long(stage.skippedDuplicateKey),
      "rejected" -> StorageValue.long(stage.rejected),
      "totalSkipped" -> StorageValue.long(stage.totalSkipped),
      "retries" -> StorageValue.long(stage.retries),
      "failureCount" -> StorageValue.int(stage.failures.size),
      "failuresStored" -> StorageValue.int(
        math.min(stage.failures.size, EmbeddingRunLedger.MaxStoredFailures)
      ),
      "failures" -> StorageValue.TextList(
        stage.failures
          .take(EmbeddingRunLedger.MaxStoredFailures)
          .map(EmbeddingRunLedger.renderFailure)
      )
    )
    failureReason
      .map(value => (base :+ ("failureReason" -> (StorageValue.Text(value): StorageValue))))
      .getOrElse(base)
  }

  /** Every check both terminal writes share; reconciliation is the only optional one. */
  private def validateStage(
      stage: EmbeddingRunStage,
      requireReconciled: Boolean
  ): Either[StorageError, Unit] =
    if (stage == null)
      Left(StorageError.IllegalIdentifier("null", "embedding run stage is null"))
    else if (requireReconciled && !stage.isReconciled)
      Left(
        StorageError.MalformedRow(
          table,
          "stage counters do not reconcile: " + EmbeddingRunLedger.reconciliationLine(stage)
        )
      )
    else
      for {
        _ <- requireText("run id", stage.runId)
        _ <- requireText("model version", stage.modelVersion)
        _ <- requireText("started at", stage.startedAt)
        _ <- requireText("ended at", stage.endedAt)
        _ <- requireCounters(stage)
        _ <- requireFailures(stage.failures)
        _ <- requireFailureCoverage(stage)
      } yield ()

  /** Reject a failure list the rejected and retry counters cannot account for.
    *
    * Two independent contradictions are refused:
    *   - more recorded failures than rejected items, because every failure is a rejected item and
    *     the list can never be longer than that count;
    *   - fewer retries than the recorded failures imply, because a failure with `attempts = n`
    *     consumed `n - 1` retries and the count must cover their sum.
    */
  private def requireFailureCoverage(stage: EmbeddingRunStage): Either[StorageError, Unit] =
    if (stage.failures == null)
      Left(StorageError.MalformedRow(table, "failures vector is null"))
    else {
      val recorded = stage.failures.size.toLong
      val retriedAttempts = stage.failures.map { failure =>
        if (failure == null) 0L else math.max(0L, failure.attempts.toLong - 1L)
      }.sum
      if (recorded > stage.rejected)
        Left(
          StorageError.MalformedRow(
            table,
            "recorded " + recorded.toString + " failure(s) but only " +
              stage.rejected.toString +
              " rejected item(s); failures cannot outnumber rejected items"
          )
        )
      else if (stage.retries < retriedAttempts)
        Left(
          StorageError.MalformedRow(
            table,
            "failures record " + retriedAttempts.toString +
              " retried attempt(s) but only " + stage.retries.toString +
              " retry was counted; a failure's attempts must be covered by the retry count"
          )
        )
      else Right(())
    }

  private def rowFromKey(
      key: Key,
      attributes: Vector[(String, StorageValue)]
  ): Either[StorageError, Row] = {
    val names = key.fields.map(_._1).toSet ++ attributes.map(_._1).toSet
    if (names.size != key.fields.size + attributes.size)
      Left(StorageError.MalformedRow(table, "run ledger row would carry a duplicate attribute"))
    else Right(Row(key.fields ++ attributes))
  }

  private def requireText(name: String, value: String): Either[StorageError, Unit] =
    if (value == null || value.trim.isEmpty)
      Left(
        StorageError.IllegalIdentifier(String.valueOf(value), name + " is missing or blank")
      )
    else Right(())

  private def requireCounters(stage: EmbeddingRunStage): Either[StorageError, Unit] = {
    val counters = Vector(
      "attempted" -> stage.attempted,
      "written" -> stage.written,
      "skippedUnchanged" -> stage.skippedUnchanged,
      "skippedDuplicateKey" -> stage.skippedDuplicateKey,
      "rejected" -> stage.rejected,
      "retries" -> stage.retries
    )
    counters
      .collectFirst {
        case (name, value) if value < 0L =>
          StorageError.MalformedRow(
            table,
            "counter '" + name + "' must be >= 0, found " + value.toString
          )
      }
      .toLeft(())
  }

  private def requireFailures(
      failures: Vector[EmbeddingFailure]
  ): Either[StorageError, Unit] =
    if (failures == null)
      Left(StorageError.MalformedRow(table, "failures vector is null"))
    else
      failures.zipWithIndex
        .collectFirst {
          case (failure, offset) if failure == null =>
            StorageError.MalformedRow(
              table,
              "failure " + offset.toString + " is null"
            )
          case (failure, offset) if failure.itemKey == null || failure.itemKey.trim.isEmpty =>
            StorageError.MalformedRow(
              table,
              "failure " + offset.toString + " has a blank item key"
            )
          case (failure, offset) if failure.reason == null || failure.reason.trim.isEmpty =>
            StorageError.MalformedRow(
              table,
              "failure " + offset.toString + " has a blank reason"
            )
          case (failure, offset) if failure.attempts < 0 =>
            StorageError.MalformedRow(
              table,
              "failure " + offset.toString + " has a negative attempt count"
            )
        }
        .toLeft(())
}

/** Constants and rendering helpers of the embedding run ledger. */
object EmbeddingRunLedger {

  /** The most failures stored on the `STAGE#embedding` row. `failureCount` is always the full
    * count; only the list is cut, because DynamoDB refuses an item over 400 KB and a run with
    * thousands of refused requests then lost its whole stage row (Phase 15, run
    * `emb-p15-dblp10500-002-002`).
    */
  val MaxStoredFailures: Int = 100

  /** The stage name recorded on the `STAGE#embedding` row. */
  val StageName: String = "embedding"

  /** The `status` value of a stage that ran to completion. */
  val FinishedStatus: String = "finished"

  /** The `status` value of a stage that aborted. */
  val FailedStatus: String = "failed"

  /** The field separator of the rendered failure entries. */
  val FailureSeparator: Char = '|'

  /** Render one failure as `<itemKey>|<attempts>|<reason>`. */
  def renderFailure(failure: EmbeddingFailure): String =
    failure.itemKey + FailureSeparator + failure.attempts.toString + FailureSeparator +
      failure.reason

  /** The reconciliation identity, rendered for diagnostics. */
  def reconciliationLine(stage: EmbeddingRunStage): String =
    "attempted=" + stage.attempted.toString + " written=" + stage.written.toString +
      " skippedUnchanged=" + stage.skippedUnchanged.toString +
      " skippedDuplicateKey=" + stage.skippedDuplicateKey.toString +
      " rejected=" + stage.rejected.toString +
      " totalSkipped=" + stage.totalSkipped.toString
}
