package dev.scholarchain.storage.fake

import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.port.StoredObject
import dev.scholarchain.storage.util.Sha256

/** A local-filesystem [[BlobStore]] used for local verification and contract tests.
  *
  * It exists because Phase 7 must prove the S3 adapter's behaviour **without** a live AWS call
  * (D2). It stores an object as a file at `<root>/<bucket>/<key>`, computes the real SHA-256 of the
  * bytes, and therefore exercises the same hashing and idempotency contract the real adapter uses.
  *
  * Limitation, stated so it is not mistaken for S3: this fake keeps a **single** version per key.
  * Putting new bytes at the same key replaces them, so it cannot emulate reading an older
  * `versionId`. A read with an explicit version is satisfied from the current bytes. The real S3
  * adapter passes the version to the service; the fake only proves the *contract shape*.
  */
final class LocalBlobStore(root: Path) extends BlobStore {

  private val storeName = "local-blob"

  def put(
      ref: ObjectRef,
      bytes: Array[Byte],
      contentType: String
  ): Either[StorageError, StoredObject] =
    resolve(ref).map { target =>
      Files.createDirectories(target.getParent)
      Files.write(target, bytes)
      val hash = Sha256.hex(bytes)
      StoredObject(ref.copy(version = Some(hash)), hash, bytes.length.toLong, contentType)
    }

  def get(ref: ObjectRef): Either[StorageError, Array[Byte]] =
    resolve(ref).flatMap { target =>
      if (Files.isRegularFile(target)) Right(Files.readAllBytes(target))
      else Left(StorageError.BackendUnavailable(storeName, "no object at " + ref.uri))
    }

  def contentHash(ref: ObjectRef): Either[StorageError, String] =
    get(ref).map(Sha256.hex)

  def exists(ref: ObjectRef): Either[StorageError, Boolean] =
    resolve(ref).map(path => Files.isRegularFile(path))

  def list(
      bucket: String,
      prefixRoot: String,
      dataset: String
  ): Either[StorageError, Vector[ObjectRef]] = {
    val base = root.resolve(bucket).resolve(prefixRoot).resolve(dataset).normalize
    if (!base.startsWith(root)) Left(StorageError.IllegalIdentifier(prefixRoot, "escapes the root"))
    else if (!Files.isDirectory(base)) Right(Vector.empty)
    else {
      val stream = Files.walk(base)
      try {
        val refs = Vector.newBuilder[ObjectRef]
        stream.forEach { candidate =>
          if (Files.isRegularFile(candidate)) {
            val key = root.resolve(bucket).relativize(candidate).toString.replace('\\', '/')
            refs += ObjectRef(bucket, key)
          }
        }
        Right(refs.result().sortBy(_.key))
      } finally stream.close()
    }
  }

  private def resolve(ref: ObjectRef): Either[StorageError, Path] =
    dev.scholarchain.storage.port.ObjectKeyPolicy.validate(ref.key).flatMap { _ =>
      val candidate = root.resolve(ref.bucket).resolve(ref.key).normalize
      if (candidate.startsWith(root)) Right(candidate)
      else Left(StorageError.IllegalIdentifier(ref.key, "key escapes the store root"))
    }
}
