package dev.scholarchain.storage.embedding

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.util.Sha256

class SemanticDocumentStoreSpec extends munit.FunSuite {

  private val bucket = "scholarchain-test"
  private val dataset = "openalex"
  private val runId = "s1a-local-001"
  private val modelVersion = "local-hashing-v1"
  private val documentType = "researcher-profile"
  private val documentId = "sch1:" + ("a" * 64)

  private val text = "Researcher profile for Ada Lovelace.\nWorks on analysis engines."

  private def withStore[A](f: SemanticDocumentStore => A): A = {
    val root = Files.createTempDirectory("scholarchain-semantic-store-")
    try f(new SemanticDocumentStore(new LocalBlobStore(root), bucket, dataset))
    finally deleteRecursively(root)
  }

  private def putText(
      store: SemanticDocumentStore,
      value: String
  ): StoredSemanticDocument =
    store
      .put(runId, modelVersion, documentType, documentId, value)
      .fold(error => fail("put failed: " + error.message), identity)

  test("a written document is readable again unchanged") {
    withStore { store =>
      val stored = putText(store, text)
      assertEquals(store.get(stored.textRef), Right(text))
    }
  }

  test("the stored hash is the SHA-256 of exactly the UTF-8 bytes written") {
    withStore { store =>
      val stored = putText(store, text)
      assertEquals(stored.sha256, Sha256.hexOfText(text))
      assertEquals(stored.byteLength, text.getBytes(StandardCharsets.UTF_8).length.toLong)
    }
  }

  test("the object key starts with the semantic-context prefix and is run and version scoped") {
    withStore { store =>
      val stored = putText(store, text)
      assertEquals(
        stored.textRef,
        "semantic-context/" + dataset + "/run=" + runId + "/v=" + modelVersion + "/" +
          documentType + "-" + documentId + ".txt"
      )
      assert(stored.textRef.startsWith("semantic-context/"))
    }
  }

  test("verify passes for the hash of the stored bytes") {
    withStore { store =>
      val stored = putText(store, text)
      assertEquals(store.verify(stored.textRef, stored.sha256), Right(()))
    }
  }

  test("verify fails when the bytes at the key were replaced") {
    withStore { store =>
      val original = putText(store, text)
      val replacement = putText(store, text + " Rewritten after the fact.")
      assertEquals(replacement.textRef, original.textRef)
      assert(replacement.sha256 != original.sha256)
      store.verify(original.textRef, original.sha256) match {
        case Left(error: StorageError.MalformedRow) =>
          assert(error.detail.contains("hash mismatch"))
        case other => fail("expected a MalformedRow, found " + other.toString)
      }
    }
  }

  test("verify fails when the expected hash is wrong") {
    withStore { store =>
      val stored = putText(store, text)
      assert(store.verify(stored.textRef, "0" * 64).isLeft)
    }
  }

  test("a blank text reference is rejected before any store access") {
    withStore { store =>
      assert(store.get("").left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
      assert(store.get("   ").isLeft)
      assert(store.verify("", text).isLeft)
    }
  }

  test("a document type carrying a path separator is rejected") {
    withStore { store =>
      val result = store.put(runId, modelVersion, "researcher/profile", documentId, text)
      assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
    }
  }

  test("a mutable version label is rejected") {
    withStore { store =>
      assert(store.put(runId, "latest", documentType, documentId, text).isLeft)
    }
  }

  test("reading a key that was never written fails with a backend error") {
    withStore { store =>
      val missing = "semantic-context/" + dataset + "/run=none/v=none/missing.txt"
      assert(store.get(missing).left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
    }
  }

  private def deleteRecursively(root: Path): Unit = {
    val stream = Files.walk(root)
    try {
      stream
        .sorted(java.util.Comparator.reverseOrder())
        .forEach { path =>
          Files.deleteIfExists(path)
          ()
        }
    } finally stream.close()
  }
}
