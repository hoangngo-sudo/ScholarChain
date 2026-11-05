package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError

/** A reference to one immutable, versioned object.
  *
  * `version` is `Some` once the object exists; a caller writing a new object may leave it `None`
  * and the store returns the version it assigned. It is never a mutable label.
  */
final case class ObjectRef(bucket: String, key: String, version: Option[String] = None) {

  /** The fully qualified location, for diagnostics and manifests. */
  def uri: String = "s3://" + bucket + "/" + key + version.map(v => "?versionId=" + v).getOrElse("")
}

/** The result of a successful put: where it landed, and a hash of exactly what was written. */
final case class StoredObject(ref: ObjectRef, sha256: String, byteLength: Long, contentType: String)

/** Ordinary object storage: the six required prefixes, versioned keys, content hashes.
  *
  * This port is byte-oriented on purpose. The S3 adapter uploads whatever bytes it is given (today,
  * the Phase 6 Parquet files, which it never parses) and records a content hash, so the S3 path is
  * fully exercisable against the real export without a Parquet reader.
  */
trait BlobStore {

  /** Write `bytes`, returning the stored reference and a hash of the written bytes.
    *
    * A put is idempotent: writing identical bytes at the same key and version overwrites with the
    * same content and produces the same hash.
    */
  def put(
      ref: ObjectRef,
      bytes: Array[Byte],
      contentType: String
  ): Either[StorageError, StoredObject]

  /** Read the object's bytes. */
  def get(ref: ObjectRef): Either[StorageError, Array[Byte]]

  /** The lowercase-hex SHA-256 of the stored bytes. */
  def contentHash(ref: ObjectRef): Either[StorageError, String]

  /** Whether an object exists at the reference. */
  def exists(ref: ObjectRef): Either[StorageError, Boolean]

  /** All object references under `<prefixRoot>/<dataset>` in a bucket, in ascending key order. */
  def list(
      bucket: String,
      prefixRoot: String,
      dataset: String
  ): Either[StorageError, Vector[ObjectRef]]
}
