package dev.scholarchain.rag.runtime.audit

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.TableSchema
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** Tests for the DynamoDB-backed audit sink, over an in-memory key-value store.
  *
  * No AWS call is made: [[InMemoryKeyValueStore]] implements the same conditional-write contract,
  * including `IfAbsent` creating once and skipping afterwards.
  */
class DynamoAuditStoreSpec extends munit.FunSuite {

  private val Table = "AuditRecord"

  private def record(
      queryId: String,
      answerHash: String,
      verificationOutcomes: Map[String, String] = Map("claim-1" -> "supported")
  ): AuditRecord =
    AuditRecord(
      queryId = queryId,
      createdAtEpochMillis = 1700000000000L,
      question = "Which community does Ada Lovelace belong to?",
      plan = "plan",
      planOperation = "communities",
      resolvedResearcherIds = Vector("sch1:aaa"),
      resolutionOutcome = "resolved",
      evidenceIds = Vector("evidence-1"),
      deterministicEvidenceCount = 1,
      descriptiveEvidenceCount = 0,
      graphRunId = "graph-1",
      metricVersion = "metrics-1",
      metricRunId = "metrics-run-1",
      plannerPromptVersion = "planner-1",
      synthesisPromptVersion = "synthesis-1",
      queryPlanSchemaVersion = "query-plan-1",
      evidenceSchemaVersion = "evidence-1",
      verificationSchemaVersion = "verification-1",
      answerModelId = "deepseek-flash",
      embeddingModelVersion = "voyage-4-lite",
      verificationOutcomes = verificationOutcomes,
      abstained = false,
      removedClaimIds = Vector.empty,
      weakenedClaimIds = Vector.empty,
      answerHash = answerHash,
      finalAnswerChars = 42,
      latencyMillis = 10L,
      promptTokens = Some(5L),
      completionTokens = None,
      syntheticTokenEstimate = false,
      errors = Vector.empty
    )

  private def rowsOf(store: InMemoryKeyValueStore, queryId: String): Vector[Row] =
    store
      .query(Table, StorageValue.Text("QUERY#" + queryId), Some("AUDIT#"))
      .getOrElse(fail("expected the audit partition"))

  test("a first append creates one record") {
    val store = new InMemoryKeyValueStore()
    val audit = new DynamoAuditStore(store)
    assertEquals(audit.append(record("q-1", "hash-a")), Right(()))
    assertEquals(audit.size, 1)
    assertEquals(rowsOf(store, "q-1").size, 1)
  }

  test("a repeated append of the same record is a no-op") {
    val store = new InMemoryKeyValueStore()
    val audit = new DynamoAuditStore(store)
    val once = record("q-1", "hash-a")
    assertEquals(audit.append(once), Right(()))
    assertEquals(audit.append(once), Right(()))
    assertEquals(audit.size, 1)
    assertEquals(rowsOf(store, "q-1").size, 1)
  }

  test("a distinct record for the same query is accepted under its own digest key") {
    val store = new InMemoryKeyValueStore()
    val audit = new DynamoAuditStore(store)
    assertEquals(audit.append(record("q-1", "hash-a")), Right(()))
    assertEquals(audit.append(record("q-1", "hash-b")), Right(()))
    assertEquals(audit.size, 2)
    assertEquals(rowsOf(store, "q-1").size, 2)
    val sortKeys = rowsOf(store, "q-1").flatMap(_.text("sk")).sorted
    assertEquals(sortKeys.distinct.size, 2)
    assert(sortKeys.forall(_.startsWith("AUDIT#")), sortKeys.toString)
  }

  test("the stored record carries its digest and canonical body") {
    val store = new InMemoryKeyValueStore()
    new DynamoAuditStore(store).append(record("q-1", "hash-a"))
    val row = rowsOf(store, "q-1").head
    assertEquals(
      row.text("recordDigest"),
      Some(AuditRecordEncoding.digest(record("q-1", "hash-a")))
    )
    assert(row.text("recordJson").exists(_.contains("queryId")), row.text("recordJson").toString)
    assertEquals(row.text("pk"), Some("QUERY#q-1"))
  }

  test("the digest ignores map insertion order, so an equal record is the same key") {
    val first = record("q-1", "hash-a", Map("claim-1" -> "supported", "claim-2" -> "weakened"))
    val second = record("q-1", "hash-a", Map("claim-2" -> "weakened", "claim-1" -> "supported"))
    assertEquals(AuditRecordEncoding.digest(first), AuditRecordEncoding.digest(second))

    val store = new InMemoryKeyValueStore()
    val audit = new DynamoAuditStore(store)
    assertEquals(audit.append(first), Right(()))
    assertEquals(audit.append(second), Right(()))
    assertEquals(audit.size, 1)
    assertEquals(rowsOf(store, "q-1").size, 1)
  }

  test("a blank query id is refused and nothing is written") {
    val store = new InMemoryKeyValueStore()
    val audit = new DynamoAuditStore(store)
    assert(audit.append(record("   ", "hash-a")).isLeft)
    assertEquals(audit.size, 0)
  }

  test("a null record is refused") {
    val audit = new DynamoAuditStore(new InMemoryKeyValueStore())
    assert(audit.append(null).isLeft)
    assertEquals(audit.size, 0)
  }

  test("an unconfigured store fails instead of throwing") {
    val audit = new DynamoAuditStore(null)
    assert(audit.append(record("q-1", "hash-a")).isLeft)
    assertEquals(audit.size, 0)
  }

  test("a storage failure is a typed failure and does not count as an append") {
    val audit = new DynamoAuditStore(new FailingKeyValueStore)
    audit.append(record("q-1", "hash-a")) match {
      case Left(message) => assert(message.contains("BackendUnavailable"), message)
      case Right(_) => fail("expected the append to fail")
    }
    assertEquals(audit.size, 0)
  }

  /** A store whose every write fails, to prove the sink surfaces it as a typed failure. */
  private final class FailingKeyValueStore extends KeyValueStore {
    def describe(table: String): Either[StorageError, TableSchema] =
      Left(StorageError.MissingTable(table))
    def put(
        table: String,
        item: Row,
        condition: WriteCondition
    ): Either[StorageError, WriteOutcome] =
      Left(StorageError.BackendUnavailable("test", "down"))
    def get(table: String, key: Key): Either[StorageError, Option[Row]] =
      Left(StorageError.BackendUnavailable("test", "down"))
    def query(
        table: String,
        partitionKey: StorageValue,
        sortKeyPrefix: Option[String]
    ): Either[StorageError, Vector[Row]] =
      Left(StorageError.BackendUnavailable("test", "down"))
  }
}
