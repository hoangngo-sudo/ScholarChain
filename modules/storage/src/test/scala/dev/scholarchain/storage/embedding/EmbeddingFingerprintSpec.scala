package dev.scholarchain.storage.embedding

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.util.Sha256

class EmbeddingFingerprintSpec extends munit.FunSuite {

  private val id = "sch1:" + ("a" * 64)
  private val entityKind = "researcher-profile"
  private val modelVersion = "local-hashing-v1"
  private val text = "Researcher profile for Ada Lovelace. Works on analysis engines."
  private val textHash = EmbeddingFingerprint.textHashOf(text)

  private def keyFor(
      kind: String = entityKind,
      stableId: String = id,
      model: String = modelVersion,
      hash: String = textHash
  ): Either[StorageError, String] =
    EmbeddingFingerprint.vectorKey(kind, stableId, model, hash)

  test("the text hash is the lowercase-hex SHA-256 of the UTF-8 bytes") {
    assertEquals(textHash, Sha256.hexOfText(text))
    assertEquals(textHash.length, 64)
    assert(textHash.forall(character => "0123456789abcdef".contains(character)))
  }

  test("the content version is the model version plus 16 hex characters") {
    assertEquals(
      EmbeddingFingerprint.contentVersion(modelVersion, textHash),
      Right(modelVersion + "-" + textHash.take(16))
    )
  }

  test("the same entity, text and model produce the same key") {
    val first = keyFor()
    val second = keyFor()
    assertEquals(first, second)
    assertEquals(first, Right(entityKind + "#" + id + "#" + modelVersion + "-" + textHash.take(16)))
  }

  test("different text produces a different key") {
    val otherHash = EmbeddingFingerprint.textHashOf(text + " Extra sentence.")
    assert(textHash != otherHash)
    assert(keyFor() != keyFor(hash = otherHash))
  }

  test("different model version produces a different key") {
    assert(keyFor() != keyFor(model = "local-hashing-v2"))
  }

  test("a different entity produces a different key") {
    val otherId = "sch1:" + ("b" * 64)
    assert(keyFor() != keyFor(stableId = otherId))
  }

  test("an invalid text hash is rejected") {
    val invalid = Vector(
      textHash.toUpperCase,
      textHash.take(63),
      textHash + "0",
      "",
      "zz" + textHash.drop(2)
    )
    invalid.foreach { candidate =>
      val result = EmbeddingFingerprint.contentVersion(modelVersion, candidate)
      assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]), candidate)
    }
    assert(EmbeddingFingerprint.contentVersion(modelVersion, null).isLeft)
  }

  test("an invalid model version is rejected") {
    val invalid = Vector("", "   ", "model/1", "model#1", "model 1", "model\t1")
    invalid.foreach { candidate =>
      val result = EmbeddingFingerprint.contentVersion(candidate, textHash)
      assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]), candidate)
    }
    assert(EmbeddingFingerprint.contentVersion(null, textHash).isLeft)
  }

  test("an entity kind that carries the key delimiter is rejected") {
    assert(keyFor(kind = "researcher#profile").isLeft)
  }

  test("an unstable entity id is rejected") {
    assert(keyFor(stableId = "researcher-001").isLeft)
    assert(keyFor(stableId = "sch1:" + ("A" * 64)).isLeft)
  }

  test("the produced key validates under StorageKeys.validateVectorKey") {
    val key = keyFor().toOption.get
    assertEquals(StorageKeys.validateVectorKey(key), Right(key))
  }

  test("the fingerprint carries the hash, the model version and the key") {
    val fingerprint =
      EmbeddingFingerprint.fingerprint(entityKind, id, modelVersion, textHash).toOption.get
    assertEquals(fingerprint.textHash, textHash)
    assertEquals(fingerprint.modelVersion, modelVersion)
    assertEquals(fingerprint.vectorKey, keyFor().toOption.get)
  }

  test("the fingerprint rejects an invalid input instead of throwing") {
    assert(EmbeddingFingerprint.fingerprint(entityKind, id, modelVersion, "short").isLeft)
    assert(EmbeddingFingerprint.fingerprint(entityKind, "nope", modelVersion, textHash).isLeft)
  }
}
