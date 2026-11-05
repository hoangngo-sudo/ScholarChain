package dev.scholarchain.storage.fake

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.neptune.NeptuneRuntime

/** A recording [[NeptuneRuntime]] for adapter-level tests.
  *
  * It records every bulk-load submission (job name, S3 URL, update strategy) so a test can assert
  * that the adapter uploaded the CSV and asked the runtime to load it, without a live cluster. When
  * `failuresBeforeSuccess > 0` it returns `BackendUnavailable` that many times, exercising the
  * adapter's failure path.
  */
final class RecordingNeptuneRuntime(failuresBeforeSuccess: Int = 0) extends NeptuneRuntime {

  private val submissions = mutable.ArrayBuffer.empty[(String, String, String)]
  private var attempts = 0

  def submissionCount: Int = submissions.size

  def recorded: Vector[(String, String, String)] = submissions.toVector

  def startBulkLoad(
      jobName: String,
      s3Url: String,
      updateStrategy: String
  ): Either[StorageError, String] = {
    attempts += 1
    if (attempts <= failuresBeforeSuccess)
      Left(StorageError.BackendUnavailable("neptune-fake", "simulated transient failure"))
    else {
      submissions += ((jobName, s3Url, updateStrategy))
      Right("loader-job-" + attempts.toString)
    }
  }

  def query(
      cypher: String,
      params: Map[String, StorageValue]
  ): Either[StorageError, Vector[Row]] =
    Right(
      Vector(
        Row.of(
          "cypher" -> StorageValue.Text(cypher),
          "paramCount" -> StorageValue.Number(BigDecimal(params.size))
        )
      )
    )
}
