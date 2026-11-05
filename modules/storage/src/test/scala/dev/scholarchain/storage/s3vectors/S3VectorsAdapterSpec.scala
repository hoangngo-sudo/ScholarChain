package dev.scholarchain.storage.s3vectors

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.RecordingVectorRuntime
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.VectorRecord

class S3VectorsAdapterSpec extends munit.FunSuite {

  private val id = "sch1:" + ("a" * 64)
  private val index = "researcher-profile-v1"

  private def key(label: String): String =
    StorageKeys.vectorKey("researcher-profile", id, label).getOrElse(fail("bad key"))

  private def record(label: String): VectorRecord =
    VectorRecord(
      key = key(label),
      embedding = Vector(1.0f, 0.0f),
      metadata = Vector(
        "researcherId" -> id,
        "documentType" -> "researcher-profile"
      ),
      textRef = Some("reports/profiles/" + id + ".json")
    )

  test("records are batched according to the configured batch size") {
    val runtime = new RecordingVectorRuntime()
    val config = StorageConfig.localPlaceholder.copy(batchSize = 2)
    val adapter = new S3VectorsAdapter(runtime, config)
    val result = adapter
      .upsert(index, Vector(record("v1"), record("v2"), record("v3")))
      .toOption
      .get
    assertEquals(result.written, 3L)
    assertEquals(runtime.batchSizes, Vector(2, 1))
    assert(result.isReconciled)
  }

  test("a duplicate key is skipped, keeping the last record") {
    val runtime = new RecordingVectorRuntime()
    val adapter = new S3VectorsAdapter(runtime, StorageConfig.localPlaceholder)
    val first = record("v1")
    val second = first.copy(metadata = first.metadata :+ ("source" -> "dblp"))
    val result = adapter.upsert(index, Vector(first, second)).toOption.get
    assertEquals(result.written, 1L)
    assertEquals(result.skipped, 1L)
    assert(result.isReconciled)
  }

  test("malformed metadata is rejected, not written") {
    val runtime = new RecordingVectorRuntime()
    val adapter = new S3VectorsAdapter(runtime, StorageConfig.localPlaceholder)
    val bad = record("v1").copy(metadata = Vector("bogusKey" -> "x"))
    val result = adapter.upsert(index, Vector(bad)).toOption.get
    assertEquals(result.written, 0L)
    assertEquals(result.rejected.size, 1)
    assertEquals(runtime.batchCount, 0)
    assert(result.isReconciled)
  }

  test("a transient batch failure is retried and then succeeds") {
    val runtime = new RecordingVectorRuntime(failuresBeforeSuccess = 2)
    val config = StorageConfig.localPlaceholder.copy(maxAttempts = 3, baseDelayMillis = 0L)
    val adapter = new S3VectorsAdapter(runtime, config)
    val result = adapter.upsert(index, Vector(record("v1"))).toOption.get
    assertEquals(result.written, 1L)
    assertEquals(runtime.attemptedBatches, 3)
    assertEquals(runtime.batchCount, 1)
  }

  test("an invalid configuration is refused rather than reporting a zero-write success") {
    val runtime = new RecordingVectorRuntime()
    val adapter = new S3VectorsAdapter(runtime, StorageConfig.localPlaceholder.copy(batchSize = 0))
    val result = adapter.upsert(index, Vector(record("v1")))
    assert(result.left.exists(_.isInstanceOf[StorageError.InvalidConfiguration]))
    assertEquals(runtime.batchCount, 0)
  }

  test("retries exhausted on a batch stop later batches from being submitted") {
    val runtime = new RecordingVectorRuntime(failuresBeforeSuccess = 1)
    val config =
      StorageConfig.localPlaceholder.copy(batchSize = 1, maxAttempts = 1, baseDelayMillis = 0L)
    val adapter = new S3VectorsAdapter(runtime, config)
    val result = adapter.upsert(index, Vector(record("v1"), record("v2"), record("v3")))
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
    assertEquals(runtime.attemptedBatches, 1)
    assertEquals(runtime.batchCount, 0)
  }
}
