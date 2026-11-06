package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

class SupersessionLedgerSpec extends munit.FunSuite {

  private val bucket = "scholarchain-test"
  private val dataset = "openalex"
  private val id = "sch1:" + ("a" * 64)
  private val entityKey = "researcher-profile#" + id
  private val otherEntityKey = "paper-abstract#" + id
  private val modelA = "local-hashing-v1"
  private val modelB = "local-hashing-v2"
  private val hashA = "a" * 64
  private val hashB = "b" * 64

  private def keyOf(model: String, hash: String): String =
    EmbeddingFingerprint
      .vectorKey("researcher-profile", id, model, hash)
      .fold(error => fail("fixture key is invalid: " + error.message), identity)

  private val keyA = keyOf(modelA, hashA)
  private val keyB = keyOf(modelB, hashB)
  private val keyC = keyOf(modelB, hashA)

  private def entry(
      previous: String = keyA,
      next: String = keyB,
      key: String = entityKey,
      previousModel: String = modelA,
      nextModel: String = modelB
  ): SupersessionEntry =
    SupersessionEntry(key, previous, next, previousModel, nextModel)

  private def blobLedger[A](f: BlobStore => A): A =
    TestSupport.withTempDir { root => f(new LocalBlobStore(root)) }

  private def textAt(blobs: BlobStore, key: String): String =
    blobs.get(ObjectRef(bucket, key)) match {
      case Right(bytes) => new String(bytes, StandardCharsets.UTF_8)
      case Left(error) => fail("ledger object was not written: " + error.message)
    }

  private def linesOf(text: String): Vector[String] =
    text.split("\n", -1).toVector.filter(_.nonEmpty)

  test("the in-memory ledger records an entry and reports it in history and superseded keys") {
    val ledger: SupersessionLedger = new InMemorySupersessionLedger
    assertEquals(ledger.history(entityKey), Right(Vector.empty))
    assertEquals(ledger.record(entry()), Right(()))
    assertEquals(ledger.history(entityKey), Right(Vector(entry())))
    assertEquals(ledger.supersededKeys, Right(Set(keyA)))
    assertEquals(ledger.history(otherEntityKey), Right(Vector.empty))
  }

  test("the in-memory ledger de-duplicates a repeated entry") {
    val ledger: SupersessionLedger = new InMemorySupersessionLedger
    assertEquals(ledger.record(entry()), Right(()))
    assertEquals(ledger.record(entry()), Right(()))
    assertEquals(ledger.history(entityKey).map(_.size), Right(1))
  }

  test("the blob ledger records an entry and persists it across instances") {
    blobLedger { blobs =>
      val first = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(first.history(entityKey), Right(Vector.empty))
      assertEquals(first.record(entry()), Right(()))

      val second = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(second.history(entityKey), Right(Vector(entry())))
      assertEquals(second.supersededKeys, Right(Set(keyA)))
    }
  }

  test("the blob ledger writes the documented object key") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(
        ledger.objectKey,
        Right("semantic-context/openalex/embedding-ledger/supersession-ledger.tsv")
      )
      assertEquals(ledger.record(entry()), Right(()))
      assert(blobs.exists(ObjectRef(bucket, ledger.objectKey.toOption.get)).contains(true))
    }
  }

  test("the blob ledger writes one line per entry, sorted, with a trailing newline") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(ledger.record(entry(key = otherEntityKey)), Right(()))
      assertEquals(ledger.record(entry()), Right(()))
      val text = textAt(blobs, ledger.objectKey.toOption.get)
      assert(text.endsWith("\n"), text)
      val lines = linesOf(text)
      assertEquals(lines.size, 2)
      assert(lines(0).startsWith(otherEntityKey + "\t"), lines(0))
      assert(lines(1).startsWith(entityKey + "\t"), lines(1))
      val fields = lines(1).split("\t", -1).toVector
      assertEquals(
        fields,
        Vector(entityKey, keyA, keyB, modelA, modelB)
      )
    }
  }

  test("recording the same entry again rewrites identical bytes") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(ledger.record(entry()), Right(()))
      assertEquals(ledger.record(entry(key = otherEntityKey)), Right(()))
      val before = textAt(blobs, ledger.objectKey.toOption.get)
      assertEquals(ledger.record(entry()), Right(()))
      assertEquals(textAt(blobs, ledger.objectKey.toOption.get), before)
      assertEquals(linesOf(before).size, 2)
    }
  }

  test("superseded keys never contain a next key unless it was itself replaced") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(ledger.record(entry(previous = keyA, next = keyB)), Right(()))
      assertEquals(ledger.supersededKeys, Right(Set(keyA)))
      assert(!ledger.supersededKeys.toOption.get.contains(keyB))
      assertEquals(ledger.record(entry(previous = keyB, next = keyC)), Right(()))
      assertEquals(ledger.supersededKeys, Right(Set(keyA, keyB)))
      assert(!ledger.supersededKeys.toOption.get.contains(keyC))
      assertEquals(ledger.history(entityKey).map(_.size), Right(2))
    }
  }

  test("an absent ledger object reads as an empty ledger") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      assertEquals(ledger.supersededKeys, Right(Set.empty[String]))
      assertEquals(ledger.history(entityKey), Right(Vector.empty))
    }
  }

  test("a short ledger line is an error, never a skipped entry") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      val key = ledger.objectKey.toOption.get
      val bytes = (entityKey + "\t" + keyA + "\n").getBytes(StandardCharsets.UTF_8)
      assertEquals(blobs.put(ObjectRef(bucket, key), bytes, "text/plain").isRight, true)
      ledger.supersededKeys match {
        case Left(error: StorageError.MalformedRow) =>
          assert(error.detail.contains("tab-separated fields"), error.detail)
        case other => fail("expected a MalformedRow, found " + other.toString)
      }
    }
  }

  test("a long ledger line is an error, never a skipped entry") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      val key = ledger.objectKey.toOption.get
      val line = Vector(entityKey, keyA, keyB, modelA, modelB, "extra").mkString("\t")
      val bytes = (line + "\n").getBytes(StandardCharsets.UTF_8)
      assertEquals(blobs.put(ObjectRef(bucket, key), bytes, "text/plain").isRight, true)
      ledger.history(entityKey) match {
        case Left(error: StorageError.MalformedRow) =>
          assert(error.detail.contains("tab-separated fields"), error.detail)
        case other => fail("expected a MalformedRow, found " + other.toString)
      }
    }
  }

  test("a duplicated ledger line is an error, never a silent de-duplication") {
    blobLedger { blobs =>
      val ledger = new BlobSupersessionLedger(blobs, bucket, dataset)
      val key = ledger.objectKey.toOption.get
      val line = Vector(entityKey, keyA, keyB, modelA, modelB).mkString("\t")
      val bytes = (line + "\n" + line + "\n").getBytes(StandardCharsets.UTF_8)
      assertEquals(blobs.put(ObjectRef(bucket, key), bytes, "text/plain").isRight, true)
      ledger.supersededKeys match {
        case Left(error: StorageError.MalformedRow) =>
          assert(error.detail.contains("repeats entry"), error.detail)
        case other => fail("expected a MalformedRow, found " + other.toString)
      }
    }
  }

  test("an entry field containing TAB, CR or LF is rejected") {
    val ledger: SupersessionLedger = new InMemorySupersessionLedger
    assert(
      ledger
        .record(entry(key = entityKey + "\tother"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      ledger
        .record(entry(key = entityKey + "\r"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      ledger
        .record(entry(key = entityKey + "\n"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      ledger
        .record(entry(previousModel = "model\nversion"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      ledger
        .record(entry(nextModel = "model\tversion"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
  }

  test("an invalid vector key is rejected") {
    val ledger: SupersessionLedger = new InMemorySupersessionLedger
    assert(
      ledger
        .record(entry(previous = "not-a-vector-key"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      ledger
        .record(entry(next = "researcher-profile#not-a-stable-id#local-hashing-v2"))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assertEquals(ledger.supersededKeys, Right(Set.empty[String]))
  }
}
