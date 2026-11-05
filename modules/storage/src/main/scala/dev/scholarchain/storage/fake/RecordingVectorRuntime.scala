package dev.scholarchain.storage.fake

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.s3vectors.VectorIndexRuntime

/** A recording [[VectorIndexRuntime]] for adapter-level tests.
  *
  * Records each accepted batch so a test can assert batching and retry. `failuresBeforeSuccess`
  * makes the first N `putBatch` calls fail transiently, exercising the adapter's retry loop.
  */
final class RecordingVectorRuntime(failuresBeforeSuccess: Int = 0) extends VectorIndexRuntime {

  private val batches = mutable.ArrayBuffer.empty[Vector[VectorRecord]]
  private var attempts = 0
  private var lastSpec: Option[IndexSpec] = None

  def batchCount: Int = batches.size

  def attemptedBatches: Int = attempts

  def batchSizes: Vector[Int] = batches.toVector.map(_.size)

  def ensureIndex(index: String, dimension: Int, metric: String): Either[StorageError, Unit] = {
    lastSpec = Some(IndexSpec(index, dimension, metric))
    Right(())
  }

  def describeIndex(index: String): Either[StorageError, Option[IndexSpec]] =
    Right(lastSpec.filter(_.name == index))

  def putBatch(index: String, records: Vector[VectorRecord]): Either[StorageError, Unit] = {
    attempts += 1
    if (attempts <= failuresBeforeSuccess)
      Left(StorageError.BackendUnavailable("s3vectors-fake", "simulated transient failure"))
    else {
      batches += records
      Right(())
    }
  }

  def query(
      index: String,
      embedding: Vector[Float],
      topK: Int,
      filter: Vector[(String, String)]
  ): Either[StorageError, Vector[VectorMatch]] =
    Right(Vector.empty)
}
