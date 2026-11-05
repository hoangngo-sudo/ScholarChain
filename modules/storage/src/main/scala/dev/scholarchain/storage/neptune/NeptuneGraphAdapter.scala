package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.GraphLoadOutcome
import dev.scholarchain.storage.port.GraphStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.port.VertexSpec

/** The Neptune operations the adapter needs, abstracted so the adapter is testable without AWS.
  *
  * The real implementation wraps the `neptunedata` client; a fake records calls. Because the
  * adapter takes this trait, constructing it performs no AWS call and resolves no credential.
  */
trait NeptuneRuntime {

  /** Start a bulk load from an S3 URL; return the loader job id. */
  def startBulkLoad(
      jobName: String,
      s3Url: String,
      updateStrategy: String
  ): Either[StorageError, String]

  /** Run a parameterised openCypher query. */
  def query(cypher: String, params: Map[String, StorageValue]): Either[StorageError, Vector[Row]]
}

/** The Neptune [[GraphStore]] adapter.
  *
  * For each label it builds the bulk-load CSV from rows, uploads it to the object store at the
  * caller-named key, then asks the runtime to start the load. Rows that fail validation are
  * rejected and counted, never written with a blank identifier.
  *
  * It is read-only: the runtime credentials this port is designed for can query but not mutate the
  * graph out of band, and the adapter exposes no delete.
  */
final class NeptuneGraphAdapter(
    runtime: NeptuneRuntime,
    blobs: BlobStore,
    config: StorageConfig
) extends GraphStore {

  def loadVertices(
      spec: VertexSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome] =
    NeptuneCsv.vertices(rows, spec).flatMap { built =>
      if (built.accepted == 0L)
        // Nothing valid to load: report the rejections without uploading an empty file or starting
        // a loader job that can only do nothing.
        Right(
          GraphLoadOutcome(
            spec.label,
            rows.size.toLong,
            0L,
            built.rejected,
            "",
            GraphLoadOutcome.DefaultUpdateStrategy
          )
        )
      else
        upload(artifactKey, built.csv).flatMap { _ =>
          submit(spec.label, rows.size.toLong, built.accepted, built.rejected, artifactKey)
        }
    }

  def loadEdges(
      spec: EdgeSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome] =
    NeptuneCsv.edges(rows, spec).flatMap { built =>
      if (built.accepted == 0L)
        Right(
          GraphLoadOutcome(
            spec.relType,
            rows.size.toLong,
            0L,
            built.rejected,
            "",
            GraphLoadOutcome.DefaultUpdateStrategy
          )
        )
      else
        upload(artifactKey, built.csv).flatMap { _ =>
          submit(spec.relType, rows.size.toLong, built.accepted, built.rejected, artifactKey)
        }
    }

  private def upload(artifactKey: String, csv: String): Either[StorageError, Unit] = {
    val bytes = csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)
    blobs.put(ObjectRef(config.bucket, artifactKey), bytes, "text/csv").map(_ => ())
  }

  private def submit(
      label: String,
      offered: Long,
      accepted: Long,
      rejected: Vector[dev.scholarchain.storage.model.RejectedRecord],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome] = {
    val s3Url = "s3://" + config.bucket + "/" + artifactKey
    runtime
      .startBulkLoad(
        jobName = "scholarchain-" + label.toLowerCase,
        s3Url = s3Url,
        updateStrategy = GraphLoadOutcome.DefaultUpdateStrategy
      )
      .map(_ =>
        GraphLoadOutcome(
          label,
          offered,
          accepted,
          rejected,
          artifactKey,
          GraphLoadOutcome.DefaultUpdateStrategy
        )
      )
  }

  def query(
      cypher: String,
      params: Map[String, StorageValue]
  ): Either[StorageError, Vector[Row]] =
    runtime.query(cypher, params)

  def readOnly: Boolean = true
}
