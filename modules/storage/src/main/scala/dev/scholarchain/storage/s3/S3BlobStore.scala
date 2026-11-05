package dev.scholarchain.storage.s3

import scala.jdk.CollectionConverters._

import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.port.StoredObject
import dev.scholarchain.storage.util.Sha256

/** Ordinary-S3 adapter.
  *
  * It takes an `S3Client` rather than building one, so constructing the adapter performs **no**
  * credential resolution and **no** network call. Only the gated integration suite or a deployed
  * service constructs a client; the local test path uses
  * [[dev.scholarchain.storage.fake.LocalBlobStore]] instead. This is the structural reason Phase 7
  * cannot accidentally reach AWS.
  *
  * The content hash is written as object metadata (`sha256`) at put time and read back at
  * `contentHash` time; if an object predates that metadata, the bytes are re-hashed.
  */
final class S3BlobStore(client: S3Client) extends BlobStore {

  private val storeName = "s3"
  private val HashMetadataKey = "sha256"

  def put(
      ref: ObjectRef,
      bytes: Array[Byte],
      contentType: String
  ): Either[StorageError, StoredObject] =
    dev.scholarchain.storage.port.ObjectKeyPolicy.validate(ref.key).flatMap { _ =>
      val hash = Sha256.hex(bytes)
      val request = PutObjectRequest
        .builder()
        .bucket(ref.bucket)
        .key(ref.key)
        .contentType(contentType)
        .metadata(Map(HashMetadataKey -> hash).asJava)
        .build()
      wrap("put " + ref.key) {
        val response = client.putObject(request, RequestBody.fromBytes(bytes))
        val version = Option(response.versionId())
        StoredObject(ref.copy(version = version), hash, bytes.length.toLong, contentType)
      }
    }

  def get(ref: ObjectRef): Either[StorageError, Array[Byte]] =
    dev.scholarchain.storage.port.ObjectKeyPolicy.validate(ref.key).flatMap { _ =>
      wrap("get " + ref.key) {
        val request = GetObjectRequest.builder().bucket(ref.bucket).key(ref.key).build()
        client.getObjectAsBytes(request).asByteArray()
      }
    }

  def contentHash(ref: ObjectRef): Either[StorageError, String] =
    dev.scholarchain.storage.port.ObjectKeyPolicy.validate(ref.key).flatMap { _ =>
      try {
        val head = client.headObject(headRequest(ref))
        Option(head.metadata()).flatMap(metadata => Option(metadata.get(HashMetadataKey))) match {
          case Some(hash) => Right(hash)
          case None =>
            // No stored hash: re-hash the actual bytes. Never fall back to the hash of an empty
            // array, which would silently report a wrong provenance for a failed read.
            get(ref).map(Sha256.hex)
        }
      } catch {
        case failure: software.amazon.awssdk.core.exception.SdkException =>
          Left(
            StorageError.BackendUnavailable(
              storeName,
              "hash " + ref.key + ": " + failure.getMessage
            )
          )
      }
    }

  def exists(ref: ObjectRef): Either[StorageError, Boolean] =
    dev.scholarchain.storage.port.ObjectKeyPolicy.validate(ref.key).flatMap { _ =>
      try Right(client.headObject(headRequest(ref)) != null)
      catch {
        case _: NoSuchKeyException => Right(false)
        case failure: S3Exception if failure.statusCode() == 404 => Right(false)
        case failure: software.amazon.awssdk.core.exception.SdkException =>
          Left(
            StorageError
              .BackendUnavailable(storeName, "head " + ref.key + ": " + failure.getMessage)
          )
      }
    }

  def list(
      bucket: String,
      prefixRoot: String,
      dataset: String
  ): Either[StorageError, Vector[ObjectRef]] = {
    val prefix = prefixRoot + "/" + dataset + "/"
    wrap("list " + prefix) {
      val request = ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build()
      client
        .listObjectsV2Paginator(request)
        .contents()
        .asScala
        .toVector
        .map(summary => ObjectRef(bucket, summary.key()))
        .sortBy(_.key)
    }
  }

  private def headRequest(ref: ObjectRef): HeadObjectRequest = {
    val builder = HeadObjectRequest.builder().bucket(ref.bucket).key(ref.key)
    ref.version.foreach(builder.versionId)
    builder.build()
  }

  private def wrap[A](operation: String)(body: => A): Either[StorageError, A] =
    try Right(body)
    catch {
      case failure: S3Exception =>
        Left(StorageError.BackendUnavailable(storeName, operation + ": " + failure.getMessage))
      case scala.util.control.NonFatal(failure) =>
        Left(StorageError.BackendUnavailable(storeName, operation + ": " + failure.getMessage))
    }
}

object S3BlobStore {

  /** Build a client for a region. Only a gated or deployed path calls this.
    *
    * Credentials are resolved by the AWS SDK default chain; they are never read or stored here.
    */
  def buildClient(region: String): S3Client =
    S3Client.builder().region(Region.of(region)).build()
}
