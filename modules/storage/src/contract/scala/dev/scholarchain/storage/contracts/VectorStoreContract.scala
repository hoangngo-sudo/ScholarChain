package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorStore

/** The behaviour every [[VectorStore]] must satisfy. */
abstract class VectorStoreContract(suiteName: String, newStore: () => VectorStore)
    extends munit.FunSuite {

  private val index = "collaboration-community-v1"
  private val spec = IndexSpec(index, 2, "cosine")

  private def record(key: String, community: String, embedding: Vector[Float]): VectorRecord =
    VectorRecord(
      key = key,
      embedding = embedding,
      metadata = Vector("communityId" -> community, "documentType" -> "collaboration-community"),
      textRef = None
    )

  test("createIndex then describeIndex returns the specification") {
    val store = newStore()
    assert(store.createIndex(spec).isRight)
    assertEquals(store.describeIndex(index).toOption.flatten, Some(spec))
  }

  test("an upsert writes vectors that a query can find") {
    val store = newStore()
    store.createIndex(spec)
    val result = store.upsert(
      index,
      Vector(record("k1", "c1", Vector(1.0f, 0.0f)), record("k2", "c2", Vector(0.0f, 1.0f)))
    )
    assert(result.isRight, result.toString)
    val hits = store.query(index, Vector(1.0f, 0.0f), 10, Vector.empty).getOrElse(Vector.empty)
    assertEquals(hits.size, 2)
    assertEquals(hits.head.key, "k1")
  }

  test("upserting the same keys twice is idempotent") {
    val store = newStore()
    store.createIndex(spec)
    store.upsert(index, Vector(record("k1", "c1", Vector(1.0f, 0.0f))))
    store.upsert(index, Vector(record("k1", "c1", Vector(1.0f, 0.0f))))
    val hits = store.query(index, Vector(1.0f, 0.0f), 10, Vector.empty).getOrElse(Vector.empty)
    assertEquals(hits.size, 1)
  }

  test("a metadata filter restricts the query result") {
    val store = newStore()
    store.createIndex(spec)
    store.upsert(
      index,
      Vector(record("k1", "c1", Vector(1.0f, 0.0f)), record("k2", "c2", Vector(1.0f, 0.1f)))
    )
    val hits = store
      .query(index, Vector(1.0f, 0.0f), 10, Vector("communityId" -> "c2"))
      .getOrElse(Vector.empty)
    assertEquals(hits.map(_.key), Vector("k2"))
  }

  test("a query respects topK") {
    val store = newStore()
    store.createIndex(spec)
    store.upsert(
      index,
      Vector(
        record("k1", "c1", Vector(1.0f, 0.0f)),
        record("k2", "c1", Vector(0.9f, 0.1f)),
        record("k3", "c1", Vector(0.0f, 1.0f))
      )
    )
    val hits = store.query(index, Vector(1.0f, 0.0f), 2, Vector.empty).getOrElse(Vector.empty)
    assertEquals(hits.size, 2)
  }
}
