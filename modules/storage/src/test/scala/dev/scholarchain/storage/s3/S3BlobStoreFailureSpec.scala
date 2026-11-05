package dev.scholarchain.storage.s3

import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.HeadObjectResponse

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.ObjectRef

/** Guards the `contentHash` failure path without a live S3 call.
  *
  * A dynamic proxy stands in for `S3Client`: `headObject` returns a response with **no** `sha256`
  * metadata, and `getObjectAsBytes` throws an SDK client exception. The adapter must report a typed
  * error, not the SHA-256 of empty bytes.
  */
class S3BlobStoreFailureSpec extends munit.FunSuite {

  private def proxyClient(failGet: Boolean): S3Client = {
    val handler = new java.lang.reflect.InvocationHandler {
      override def invoke(
          proxy: AnyRef,
          method: java.lang.reflect.Method,
          args: Array[AnyRef]
      ): AnyRef =
        method.getName match {
          case "headObject" => HeadObjectResponse.builder().build()
          case "getObjectAsBytes" =>
            if (failGet) throw SdkClientException.create("simulated read failure")
            else null
          case "serviceName" => "s3"
          case "close" => null
          case "equals" => java.lang.Boolean.valueOf(proxy eq args(0))
          case "hashCode" => Integer.valueOf(System.identityHashCode(proxy))
          case "toString" => "S3ClientProxy"
          case _ => null
        }
    }
    java.lang.reflect.Proxy
      .newProxyInstance(getClass.getClassLoader, Array(classOf[S3Client]), handler)
      .asInstanceOf[S3Client]
  }

  test("contentHash reports an error when read fails instead of hashing empty bytes") {
    val store = new S3BlobStore(proxyClient(failGet = true))
    val result = store.contentHash(ObjectRef("bucket", "raw/d/run=r/v=v1/x"))
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]), result.toString)
  }

  test("contentHash validates the key before touching the client") {
    val store = new S3BlobStore(proxyClient(failGet = true))
    val result = store.contentHash(ObjectRef("bucket", "../escape"))
    assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
  }
}
