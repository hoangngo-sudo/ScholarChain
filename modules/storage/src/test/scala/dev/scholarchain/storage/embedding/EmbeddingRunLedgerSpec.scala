package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.port.WriteOutcome

class EmbeddingRunLedgerSpec extends munit.FunSuite {

  private val runId = "s1b-local-001"
  private val modelVersion = "local-hashing-v1"
  private val startedAt = "2026-11-05T12:00:00Z"
  private val endedAt = "2026-11-05T12:04:00Z"

  private def stage(
      attempted: Long = 10L,
      written: Long = 6L,
      skippedUnchanged: Long = 2L,
      skippedDuplicateKey: Long = 1L,
      rejected: Long = 1L,
      retries: Long = 3L,
      failures: Vector[EmbeddingFailure] = Vector(EmbeddingFailure("k1", 2, "timeout"))
  ): EmbeddingRunStage =
    EmbeddingRunStage(
      runId = runId,
      modelVersion = modelVersion,
      startedAt = startedAt,
      endedAt = endedAt,
      attempted = attempted,
      written = written,
      skippedUnchanged = skippedUnchanged,
      skippedDuplicateKey = skippedDuplicateKey,
      rejected = rejected,
      retries = retries,
      failures = failures
    )

  test("begin creates the META row") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    assertEquals(ledger.begin(runId, modelVersion, startedAt), Right(WriteOutcome.Created))
    val row = ledger.readMeta(runId).toOption.flatten.get
    assertEquals(row.text("status"), Some("started"))
    assertEquals(row.text("modelVersion"), Some(modelVersion))
    assertEquals(row.text("startedAt"), Some(startedAt))
    assertEquals(row.duplicateNames, Vector.empty)
  }

  test("a retried begin with IfAbsent is skipped, not an error") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    assertEquals(ledger.begin(runId, modelVersion, startedAt), Right(WriteOutcome.Created))
    val second = ledger.begin(runId, modelVersion, startedAt)
    assert(
      second.exists { case WriteOutcome.Skipped(_) => true; case _ => false },
      second.toString
    )
  }

  test("finish writes the STAGE row with retries, failure count and failures") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    val outcome = stage()
    assert(outcome.isReconciled, outcome.toString)
    assertEquals(ledger.finish(outcome), Right(WriteOutcome.Updated))

    val row = ledger.readStage(runId).toOption.flatten.get
    assertEquals(row.text("stage"), Some(EmbeddingRunLedger.StageName))
    assertEquals(row.text("status"), Some(EmbeddingRunLedger.FinishedStatus))
    assertEquals(row.text("status"), Some("finished"))
    assertEquals(row.text("failureReason"), None)
    assertEquals(row.text("modelVersion"), Some(modelVersion))
    assertEquals(row.text("startedAt"), Some(startedAt))
    assertEquals(row.text("endedAt"), Some(endedAt))
    assertEquals(row.long("attempted"), Some(10L))
    assertEquals(row.long("written"), Some(6L))
    assertEquals(row.long("skippedUnchanged"), Some(2L))
    assertEquals(row.long("skippedDuplicateKey"), Some(1L))
    assertEquals(row.long("rejected"), Some(1L))
    assertEquals(row.long("totalSkipped"), Some(3L))
    assertEquals(row.long("retries"), Some(3L))
    assertEquals(row.long("failureCount"), Some(1L))
    assertEquals(row.textList("failures"), Some(Vector("k1|2|timeout")))
    assertEquals(row.duplicateNames, Vector.empty)
  }

  test("finish refuses counters that do not reconcile and writes nothing") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    val broken = stage(attempted = 10L, written = 5L, skippedUnchanged = 1L, rejected = 0L)
    assert(!broken.isReconciled)
    val result = ledger.finish(broken)
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]), result.toString)
    assert(result.left.exists(_.message.contains("do not reconcile")), result.toString)
    assertEquals(ledger.readStage(runId), Right(None))
  }

  test("readMeta and readStage return what was written") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    assertEquals(ledger.begin(runId, modelVersion, startedAt), Right(WriteOutcome.Created))
    assertEquals(ledger.finish(stage()), Right(WriteOutcome.Updated))
    assertEquals(
      ledger.readMeta(runId).toOption.flatten.map(_.text("status")),
      Some(Some("started"))
    )
    assertEquals(
      ledger.readStage(runId).toOption.flatten.map(_.long("attempted")),
      Some(Some(10L))
    )
  }

  test("reading a run that was never begun returns None") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    assertEquals(ledger.readMeta("never-begun"), Right(None))
    assertEquals(ledger.readStage("never-begun"), Right(None))
  }

  test("finish rejects a negative counter") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val negative = stage(
      attempted = 0L,
      written = 0L,
      skippedUnchanged = 0L,
      skippedDuplicateKey = 0L,
      rejected = 0L,
      retries = -1L
    )
    val result = ledger.finish(negative)
    assert(result.left.exists(_.message.contains(">= 0")), result.toString)
  }

  test("finish rejects a blank failure reason") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val withBlank = stage(failures = Vector(EmbeddingFailure("k1", 1, " ")))
    val result = ledger.finish(withBlank)
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]), result.toString)
  }

  test("begin rejects a run id that cannot be a key segment") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    assert(
      ledger
        .begin("run/with/slash", modelVersion, startedAt)
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
  }

  private def abortedStage: EmbeddingRunStage =
    stage(
      attempted = 10L,
      written = 3L,
      skippedUnchanged = 0L,
      skippedDuplicateKey = 0L,
      rejected = 0L,
      retries = 0L,
      failures = Vector.empty
    )

  test("fail writes a terminal failed row with the reason and the partial counters") {
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    val partial = abortedStage
    assert(!partial.isReconciled, "the aborted stage must not reconcile")
    assertEquals(
      ledger.fail(partial, "model refused: Bedrock is disabled"),
      Right(WriteOutcome.Updated)
    )
    val row = ledger.readStage(runId).toOption.flatten.get
    assertEquals(row.text("stage"), Some(EmbeddingRunLedger.StageName))
    assertEquals(row.text("status"), Some("failed"))
    assertEquals(row.text("failureReason"), Some("model refused: Bedrock is disabled"))
    assertEquals(row.long("attempted"), Some(10L))
    assertEquals(row.long("written"), Some(3L))
    assertEquals(row.long("rejected"), Some(0L))
    assertEquals(row.long("failureCount"), Some(0L))
    assertEquals(row.duplicateNames, Vector.empty)
  }

  test("readStage returns the failed row fail wrote") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    assertEquals(ledger.readStage(runId), Right(None))
    assertEquals(ledger.fail(abortedStage, "storage error"), Right(WriteOutcome.Updated))
    assertEquals(
      ledger.readStage(runId).toOption.flatten.map(_.text("status")),
      Some(Some("failed"))
    )
  }

  test("fail rejects a blank reason and writes nothing") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val result = ledger.fail(abortedStage, "   ")
    assert(
      result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]),
      result.toString
    )
    assertEquals(ledger.readStage(runId), Right(None))
  }

  test("finish refuses more recorded failures than rejected items") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val over = stage(
      attempted = 10L,
      written = 10L,
      skippedUnchanged = 0L,
      skippedDuplicateKey = 0L,
      rejected = 0L,
      retries = 1L,
      failures = Vector(EmbeddingFailure("k1", 2, "timeout"))
    )
    assert(over.isReconciled, over.toString)
    val result = ledger.finish(over)
    assert(
      result.left.exists(_.message.contains("cannot outnumber rejected items")),
      result.toString
    )
    assertEquals(ledger.readStage(runId), Right(None))
  }

  test("finish refuses a retry count that does not cover the recorded attempts") {
    val ledger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val under = stage(
      attempted = 10L,
      written = 6L,
      skippedUnchanged = 2L,
      skippedDuplicateKey = 1L,
      rejected = 1L,
      retries = 0L,
      failures = Vector(EmbeddingFailure("k1", 3, "timeout"))
    )
    assert(under.isReconciled, under.toString)
    val result = ledger.finish(under)
    assert(
      result.left.exists(_.message.contains("retried attempt")),
      result.toString
    )
    assertEquals(ledger.readStage(runId), Right(None))
  }

  test("a STAGE row stores at most MaxStoredFailures failures but always the full count") {
    // Phase 15: thousands of refused requests made the row exceed DynamoDB's 400 KB item limit,
    // so the run's whole stage record was lost.
    val store = new InMemoryKeyValueStore
    val ledger = new EmbeddingRunLedger(store)
    val many =
      (1 to 3021).toVector.map(i => EmbeddingFailure("k" + i.toString, 1, "HTTP status 429"))
    val outcome = stage(
      attempted = 3021L,
      written = 0L,
      skippedUnchanged = 0L,
      skippedDuplicateKey = 0L,
      rejected = 3021L,
      retries = 0L,
      failures = many
    )
    assert(outcome.isReconciled, outcome.toString)
    assertEquals(ledger.finish(outcome), Right(WriteOutcome.Updated))

    val row = ledger.readStage(runId).toOption.flatten.get
    assertEquals(row.long("failureCount"), Some(3021L))
    assertEquals(row.long("failuresStored"), Some(EmbeddingRunLedger.MaxStoredFailures.toLong))
    assertEquals(
      row.textList("failures").map(_.size),
      Some(EmbeddingRunLedger.MaxStoredFailures)
    )
    assertEquals(row.textList("failures").flatMap(_.headOption), Some("k1|1|HTTP status 429"))
  }
}
