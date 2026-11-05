package dev.scholarchain.storage.s3

import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

/** One object uploaded from a table directory, with its content hash and source reference. */
final case class UploadedObject(
    prefix: String,
    dataset: String,
    runId: String,
    version: String,
    fileName: String,
    key: String,
    sha256: String,
    byteLength: Long,
    sourceRef: String,
    contentType: String
)

/** Uploads a table directory to ordinary S3 under versioned keys, hashing every file.
  *
  * This is how the S3 adapter satisfies "versioned object keys and run manifests" and "content
  * hashes and source references". It uploads bytes and never parses them, so it works on the real
  * Phase 6 Parquet export without a Parquet reader (see `decisions.md` D1).
  *
  * `_SUCCESS`, `.crc`, hidden and macOS resource-fork files are skipped: they are filesystem
  * bookkeeping, not data. Every other regular file is uploaded.
  */
object TableUploader {

  /** Upload every data file of `sourceDir` under `<prefixRoot>/<dataset>/run=<runId>/v=<version>/`.
    */
  def upload(
      store: BlobStore,
      config: StorageConfig,
      prefix: String,
      dataset: String,
      runId: String,
      version: String,
      sourceDir: Path
  ): Either[StorageError, Vector[UploadedObject]] = {
    for {
      prefixRoot <- config
        .prefix(prefix)
        .toRight(StorageError.IllegalIdentifier(prefix, "unknown S3 prefix name"))
      files <- dataFiles(sourceDir)
      uploaded <- uploadEach(store, config, prefix, prefixRoot, dataset, runId, version, files)
    } yield uploaded
  }

  private def uploadEach(
      store: BlobStore,
      config: StorageConfig,
      prefix: String,
      prefixRoot: String,
      dataset: String,
      runId: String,
      version: String,
      files: Vector[Path]
  ): Either[StorageError, Vector[UploadedObject]] = {
    val results = Vector.newBuilder[UploadedObject]
    var error: Option[StorageError] = None
    files.foreach { file =>
      if (error.isEmpty) {
        val fileName = file.getFileName.toString
        val uploaded = for {
          key <- StorageKeys.s3ObjectKey(prefixRoot, dataset, runId, version, fileName)
          bytes = Files.readAllBytes(file)
          stored <- store.put(
            ObjectRef(config.bucket, key),
            bytes,
            contentType(fileName)
          )
        } yield UploadedObject(
          prefix,
          dataset,
          runId,
          version,
          fileName,
          key,
          stored.sha256,
          stored.byteLength,
          file.toAbsolutePath.normalize.toString,
          stored.contentType
        )
        uploaded match {
          case Left(failure) => error = Some(failure)
          case Right(value) => results += value
        }
      }
    }
    error.toLeft(results.result())
  }

  /** Upload a single byte array as one named object. Used for derived artefacts such as manifests.
    */
  def uploadOne(
      store: BlobStore,
      config: StorageConfig,
      prefix: String,
      dataset: String,
      runId: String,
      version: String,
      fileName: String,
      bytes: Array[Byte],
      sourceRef: String
  ): Either[StorageError, UploadedObject] = {
    for {
      prefixRoot <- config
        .prefix(prefix)
        .toRight(StorageError.IllegalIdentifier(prefix, "unknown S3 prefix name"))
      key <- StorageKeys.s3ObjectKey(prefixRoot, dataset, runId, version, fileName)
      stored <- store.put(ObjectRef(config.bucket, key), bytes, contentType(fileName))
    } yield UploadedObject(
      prefix,
      dataset,
      runId,
      version,
      fileName,
      key,
      stored.sha256,
      stored.byteLength,
      sourceRef,
      stored.contentType
    )
  }

  /** The data files in a directory, sorted, excluding bookkeeping files. */
  def dataFiles(directory: Path): Either[StorageError, Vector[Path]] = {
    if (!Files.isDirectory(directory))
      Left(StorageError.MalformedRow("upload", "not a directory: " + directory.toString))
    else {
      val stream = Files.list(directory)
      try {
        val files = Vector.newBuilder[Path]
        stream.forEach { candidate =>
          val name = candidate.getFileName.toString
          val bookkeeping =
            name == "_SUCCESS" || name.startsWith(".") || name.startsWith("._") || name.endsWith(
              ".crc"
            )
          if (Files.isRegularFile(candidate) && !bookkeeping) files += candidate
        }
        Right(files.result().sortBy(_.getFileName.toString))
      } finally stream.close()
    }
  }

  /** A content type for a file name, used only as object metadata, never for parsing. */
  def contentType(fileName: String): String =
    if (fileName.endsWith(".parquet")) "application/vnd.apache.parquet"
    else if (fileName.endsWith(".csv")) "text/csv"
    else if (fileName.endsWith(".ndjson") || fileName.endsWith(".jsonl")) "application/x-ndjson"
    else if (fileName.endsWith(".json")) "application/json"
    else "application/octet-stream"
}
