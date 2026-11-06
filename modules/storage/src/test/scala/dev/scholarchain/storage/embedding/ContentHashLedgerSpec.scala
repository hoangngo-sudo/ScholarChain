package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.port.BlobStore
import dev.scholarchain.storage.port.ObjectRef

class ContentHashLedgerSpec extends munit.FunSuite {

  private val bucket = "scholarchain-test"
  private val dataset = "openalex"
  private val id = "sch1:" + ("a" * 64)
  private val entityKind = "researcher-profile"
  private val modelA = "local-hashing-v1"
  private val modelB = "local-hashing-v2"
  private val hashA = "a" * 64
  private val hashB = "b" * 64

  private val keyA =
    EmbeddingFingerprint.vectorKey(entityKind, id, modelA, hashA).toOption.get
  private val keyB =
    EmbeddingFingerprint.vectorKey(entityKind, id, modelB, hashB).toOption.get

  private val previous = EmbeddingFingerprint(hashA, modelA, keyA)

  private def fingerprint(hash: String, model: String, key: String): EmbeddingFingerprint =
    EmbeddingFingerprint(hash, model, key)

  private def blobLedger[A](f: BlobStore => A): A =
    TestSupport.withTempDir { root => f(new LocalBlobStore(root)) }

  private def textAt(blobs: BlobStore, key: String): String = {
    val bytes = blobs.get(ObjectRef(bucket, key)) match {
      case Right(value) => value
      case Left(error) => fail("ledger object was not written: " + error.message)
    }
    new String(bytes, StandardCharsets.UTF_8)
  }

  test("an unrecorded entity key is embedded as new") {
    assertEquals(
      ContentHashLedger.decide("researcher-profile#" + id, None, previous),
      Right(LedgerDecision.EmbedNew)
    )
  }

  test("the same text and model version is skipped as unchanged") {
    assertEquals(
      ContentHashLedger.decide("k", Some(previous), previous),
      Right(LedgerDecision.SkipUnchanged)
    )
  }

  test("the same text under a new model version is re-embedded") {
    val next = fingerprint(hashA, modelB, keyB)
    assertEquals(
      ContentHashLedger.decide("k", Some(previous), next),
      Right(LedgerDecision.ReembedModelChanged(modelA))
    )
  }

  test("new text under the same model version replaces the content") {
    val next = fingerprint(hashB, modelA, keyB)
    assertEquals(
      ContentHashLedger.decide("k", Some(previous), next),
      Right(LedgerDecision.ReplaceContentChanged(hashA))
    )
  }

  test("new text under a new model version replaces the content") {
    val next = fingerprint(hashB, modelB, keyB)
    assertEquals(
      ContentHashLedger.decide("k", Some(previous), next),
      Right(LedgerDecision.ReplaceContentChanged(hashA))
    )
  }

  test("one vector key may not be recorded for two different texts") {
    val next = fingerprint(hashB, modelA, keyA)
    val decision = ContentHashLedger.decide("k", Some(previous), next)
    decision match {
      case Left(error: StorageError.MalformedMetadata) =>
        assert(error.detail.contains("two different texts"))
      case other => fail("expected a MalformedMetadata, found " + other.toString)
    }
  }

  test("one vector key may not carry two different model versions") {
    val next = fingerprint(hashA, modelB, keyA)
    val decision = ContentHashLedger.decide("k", Some(previous), next)
    decision match {
      case Left(error: StorageError.MalformedMetadata) =>
        assert(error.detail.contains("model version"))
      case other => fail("expected a MalformedMetadata, found " + other.toString)
    }
  }

  test("the same text and model version under a different vector key is a contradiction") {
    val next = fingerprint(hashA, modelA, keyB)
    val decision = ContentHashLedger.decide("k", Some(previous), next)
    decision match {
      case Left(error: StorageError.MalformedMetadata) =>
        assert(error.detail.contains("same text and model version"), error.detail)
        assert(error.detail.contains("different vector key"), error.detail)
      case other => fail("expected a MalformedMetadata, found " + other.toString)
    }
  }

  test("the in-memory ledger records idempotently and finds what it recorded") {
    val ledger: ContentHashLedger = new InMemoryContentHashLedger
    val entityKey = "researcher-profile#" + id
    assertEquals(ledger.find(entityKey), Right(None))
    assertEquals(ledger.record(entityKey, previous), Right(()))
    assertEquals(ledger.record(entityKey, previous), Right(()))
    assertEquals(ledger.find(entityKey), Right(Some(previous)))
  }

  test("the in-memory ledger rejects a blank entity key") {
    val ledger: ContentHashLedger = new InMemoryContentHashLedger
    assert(ledger.find("").left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
    assert(
      ledger.record("   ", previous).left.exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
  }

  test("the blob ledger round-trips an entry and persists across instances") {
    blobLedger { blobs =>
      val first = new BlobContentHashLedger(blobs, bucket, dataset)
      val entityKey = "researcher-profile#" + id
      assertEquals(first.find(entityKey), Right(None))
      assertEquals(first.record(entityKey, previous), Right(()))
      assertEquals(first.find(entityKey), Right(Some(previous)))

      val second = new BlobContentHashLedger(blobs, bucket, dataset)
      assertEquals(second.find(entityKey), Right(Some(previous)))
    }
  }

  test("the blob ledger writes entries sorted by entity key") {
    blobLedger { blobs =>
      val ledger = new BlobContentHashLedger(blobs, bucket, dataset)
      val second = fingerprint(hashB, modelA, keyB)
      assertEquals(ledger.record("zzz#" + id, previous), Right(()))
      assertEquals(ledger.record("aaa#" + id, second), Right(()))
      val key = ledger.objectKey.toOption.get
      val lines = textAt(blobs, key).split("\n", -1).toVector.filter(_.nonEmpty)
      assertEquals(lines.size, 2)
      assert(lines(0).startsWith("aaa#"))
      assert(lines(1).startsWith("zzz#"))
    }
  }

  test("recording the same fingerprint twice leaves one line") {
    blobLedger { blobs =>
      val ledger = new BlobContentHashLedger(blobs, bucket, dataset)
      val entityKey = "researcher-profile#" + id
      assertEquals(ledger.record(entityKey, previous), Right(()))
      val afterFirst = textAt(blobs, ledger.objectKey.toOption.get)
      assertEquals(ledger.record(entityKey, previous), Right(()))
      assertEquals(textAt(blobs, ledger.objectKey.toOption.get), afterFirst)
      assertEquals(afterFirst.split("\n", -1).toVector.count(_.nonEmpty), 1)
    }
  }

  test("an absent ledger object reads as an empty ledger") {
    blobLedger { blobs =>
      val ledger = new BlobContentHashLedger(blobs, bucket, dataset)
      assertEquals(ledger.find("researcher-profile#" + id), Right(None))
    }
  }

  test("a malformed ledger line is an error, never a skipped entry") {
    blobLedger { blobs =>
      val ledger = new BlobContentHashLedger(blobs, bucket, dataset)
      val key = ledger.objectKey.toOption.get
      val bytes = "only\ttwo fields\n".getBytes(StandardCharsets.UTF_8)
      assertEquals(blobs.put(ObjectRef(bucket, key), bytes, "text/plain").isRight, true)
      ledger.find("anything") match {
        case Left(error: StorageError.MalformedRow) =>
          assert(error.detail.contains("tab-separated fields"))
        case other => fail("expected a MalformedRow, found " + other.toString)
      }
    }
  }

  test("the blob ledger rejects a field containing TAB, CR or LF") {
    blobLedger { blobs =>
      val ledger = new BlobContentHashLedger(blobs, bucket, dataset)
      assert(
        ledger
          .record("a\tb", previous)
          .left
          .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
      )
      assert(
        ledger
          .record("a\nb", previous)
          .left
          .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
      )
      assert(
        ledger
          .record("a\rb", previous)
          .left
          .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
      )
      val badModel = fingerprint(hashA, "model\nversion", keyA)
      assert(
        ledger
          .record("safe#key", badModel)
          .left
          .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
      )
    }
  }
}
