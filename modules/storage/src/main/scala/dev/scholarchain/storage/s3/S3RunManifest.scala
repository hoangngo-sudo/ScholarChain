package dev.scholarchain.storage.s3

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.StoredObject
import dev.scholarchain.storage.source.Csv

/** A run manifest: the durable record of exactly what a run uploaded, with hashes and sources.
  *
  * It is written under the `reports` prefix as `<reports>/run-manifests/run=<runId>/v=<version>/`
  * `manifest.csv`. Each row names the prefix, dataset, version, object key, content SHA-256, byte
  * length and the local source it came from. A run manifest is the artefact that lets a later
  * reader prove an object's bytes and trace it back to a source file, which the assignment's
  * "content hashes and source references" requirement asks for.
  */
object S3RunManifest {

  /** The manifest data set name, distinct from any data table. */
  val Dataset: String = "run-manifests"

  /** The manifest file name. */
  val FileName: String = "manifest.csv"

  private val Header: Vector[String] = Vector(
    "prefix",
    "dataset",
    "runId",
    "version",
    "fileName",
    "key",
    "sha256",
    "byteLength",
    "sourceRef"
  )

  /** Render the manifest as CSV. Deterministic: entries are sorted by key. */
  def render(entries: Vector[UploadedObject]): String = {
    val rows = entries.sortBy(_.key).map { entry =>
      Vector(
        entry.prefix,
        entry.dataset,
        entry.runId,
        entry.version,
        entry.fileName,
        entry.key,
        entry.sha256,
        entry.byteLength.toString,
        entry.sourceRef
      )
    }
    Csv.render(Header +: rows)
  }

  /** Upload the manifest under the reports prefix and return the stored object. */
  def write(
      store: BlobStore,
      config: StorageConfig,
      runId: String,
      version: String,
      entries: Vector[UploadedObject]
  ): Either[StorageError, StoredObject] = {
    val bytes = render(entries).getBytes(java.nio.charset.StandardCharsets.UTF_8)
    for {
      prefixRoot <- config
        .prefix("reports")
        .toRight(StorageError.IllegalIdentifier("reports", "unknown S3 prefix name"))
      key <- dev.scholarchain.storage.ids.StorageKeys
        .s3ObjectKey(prefixRoot, Dataset, runId, version, FileName)
      stored <- store.put(
        dev.scholarchain.storage.port.ObjectRef(config.bucket, key),
        bytes,
        "text/csv"
      )
    } yield stored
  }
}
