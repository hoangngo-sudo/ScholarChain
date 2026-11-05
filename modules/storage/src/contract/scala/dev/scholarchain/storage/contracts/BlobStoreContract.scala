package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.util.Sha256

/** The behaviour every [[BlobStore]] must satisfy, independent of backend.
  *
  * A concrete suite supplies a fresh store. The local-filesystem fake runs this by default; the
  * gated AWS suite runs the same expectations against S3 when a human enables it. Because the
  * expectations are identical, a difference between the fake and S3 is a real difference in
  * behaviour, not a difference in the test.
  */
abstract class BlobStoreContract(suiteName: String, newStore: () => BlobStore)
    extends munit.FunSuite {

  /** The backend name, used in failure clues. */
  protected def backend: String = suiteName

  private val bucket = "contract-bucket"

  test("put then get returns the same bytes") {
    val store = newStore()
    val ref = ObjectRef(bucket, "raw/d/run=r/v=v1/part-0")
    val bytes = "hello".getBytes(java.nio.charset.StandardCharsets.UTF_8)
    val stored = store.put(ref, bytes, "text/plain")
    assert(stored.isRight, stored.toString)
    assertEquals(stored.toOption.map(_.sha256), Some(Sha256.hex(bytes)))
    assertEquals(
      store.get(ref).map(bytes => new String(bytes, java.nio.charset.StandardCharsets.UTF_8)),
      Right("hello")
    )
  }

  test("the content hash is stable and equals the hash of the bytes") {
    val store = newStore()
    val ref = ObjectRef(bucket, "raw/d/run=r/v=v1/a")
    val bytes = Array[Byte](1, 2, 3, 4)
    assert(store.put(ref, bytes, "application/octet-stream").isRight)
    assertEquals(store.contentHash(ref), Right(Sha256.hex(bytes)))
  }

  test("exists reports true after a put and false for an absent key") {
    val store = newStore()
    val ref = ObjectRef(bucket, "raw/d/run=r/v=v1/b")
    assertEquals(store.exists(ref), Right(false))
    assert(store.put(ref, Array[Byte](9), "text/plain").isRight)
    assertEquals(store.exists(ref), Right(true))
  }

  test("get of an absent key is an error, not empty bytes") {
    val store = newStore()
    val result = store.get(ObjectRef(bucket, "raw/d/run=r/v=v1/missing"))
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
  }

  test("contentHash of an absent key is an error, not the hash of empty bytes") {
    val store = newStore()
    val result = store.contentHash(ObjectRef(bucket, "raw/d/run=r/v=v1/missing"))
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
  }

  test("list returns every object under the prefix, sorted") {
    val store = newStore()
    assert(store.put(ObjectRef(bucket, "curated/ds/run=r/v=v1/z"), Array[Byte](1), "t").isRight)
    assert(store.put(ObjectRef(bucket, "curated/ds/run=r/v=v1/a"), Array[Byte](2), "t").isRight)
    val listed = store.list(bucket, "curated", "ds")
    assert(listed.isRight, listed.toString)
    assertEquals(
      listed.map(_.map(_.key)),
      Right(Vector("curated/ds/run=r/v=v1/a", "curated/ds/run=r/v=v1/z"))
    )
  }

  test("a path-traversal key is refused") {
    val store = newStore()
    val result = store.put(ObjectRef(bucket, "../escape"), Array[Byte](1), "t")
    assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
  }
}
