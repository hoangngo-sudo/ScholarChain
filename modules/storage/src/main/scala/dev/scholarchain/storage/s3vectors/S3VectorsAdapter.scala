package dev.scholarchain.storage.s3vectors

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorMatch

/** The S3 Vectors operations the adapter needs, abstracted so the adapter is testable without AWS.
  */
trait VectorIndexRuntime {

  /** Create the index if absent. */
  def ensureIndex(index: String, dimension: Int, metric: String): Either[StorageError, Unit]

  /** Describe an index, or `None`. */
  def describeIndex(index: String): Either[StorageError, Option[IndexSpec]]

  /** Write one batch of vectors (idempotent by key at the service). */
  def putBatch(index: String, records: Vector[VectorRecord]): Either[StorageError, Unit]

  /** Query one index. */
  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]]
}

/** The S3 Vectors [[dev.scholarchain.storage.port.VectorStore]] adapter.
  *
  * It validates and batches records, retries a batch while the failure is a transient
  * [[StorageError.BackendUnavailable]] up to `maxAttempts`, and reconciles written, skipped and
  * rejected counts. A batch that fails after every retry is returned as an error rather than being
  * counted as written.
  */
final class S3VectorsAdapter(
    runtime: VectorIndexRuntime,
    config: dev.scholarchain.storage.config.StorageConfig
) extends dev.scholarchain.storage.port.VectorStore {

  def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec] =
    runtime.ensureIndex(spec.name, spec.dimension, spec.metric).map(_ => spec)

  def describeIndex(name: String): Either[StorageError, Option[IndexSpec]] =
    runtime.describeIndex(name)

  def upsert(
      index: String,
      records: Vector[VectorRecord]
  ): Either[StorageError, dev.scholarchain.storage.model.LoadResult] =
    config.validated.flatMap { valid =>
      val plan = VectorBatchPlanner.plan(index, records, valid.batchSize)
      submitBatches(index, plan.batches).flatMap { _ =>
        val result = dev.scholarchain.storage.model.LoadResult(
          target = "s3-vectors",
          table = index,
          attempted = records.size.toLong,
          written = plan.accepted.size.toLong,
          skipped = plan.skippedDuplicates,
          rejected = plan.rejected
        )
        if (result.isReconciled) Right(result)
        else
          Left(
            StorageError.MalformedRow(
              index,
              "load counters do not reconcile: " + result.reconciliationLine
            )
          )
      }
    }

  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]] =
    runtime.query(index, embedding, topK, filter)

  private def submitBatches(
      index: String,
      batches: Vector[Vector[VectorRecord]]
  ): Either[StorageError, Unit] = {
    // Stop at the first failed batch. Submitting the remaining batches after a failure would write
    // data while returning an error, leaving a partially loaded index with no reconciliation.
    var error: Option[StorageError] = None
    var position = 0
    while (position < batches.size && error.isEmpty) {
      putWithRetry(index, batches(position)) match {
        case Left(failure) => error = Some(failure)
        case Right(_) => ()
      }
      position += 1
    }
    error.toLeft(())
  }

  private def putWithRetry(
      index: String,
      batch: Vector[VectorRecord]
  ): Either[StorageError, Unit] = {
    var attempt = 1
    var result = runtime.putBatch(index, batch)
    while (attempt < config.maxAttempts && isTransient(result)) {
      attempt += 1
      val delay = config.baseDelayMillis * (1L << math.min(attempt - 2, 6))
      if (delay > 0L) {
        try Thread.sleep(delay)
        catch { case _: InterruptedException => Thread.currentThread().interrupt() }
      }
      result = runtime.putBatch(index, batch)
    }
    result
  }

  private def isTransient(result: Either[StorageError, Unit]): Boolean =
    result match {
      case Left(_: StorageError.BackendUnavailable) => true
      case _ => false
    }
}
