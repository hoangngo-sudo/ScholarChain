package dev.scholarchain.tests.phase11

import dev.scholarchain.storage.fake.InMemoryVectorStore
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.s3vectors.VectorBatchPlanner

/** Local simulation of the ≥10,000-vector ingestion logic (Phase 11, human request §5, Dependency
  * G).
  *
  * This proves the **ingestion logic** — batching, duplicate handling, reconciliation and count
  * accounting — at 10,000-vector scale using the in-memory vector store. It does **not** and cannot
  * satisfy the AWS requirement: no live S3 Vectors call is made, the deterministic embedding double
  * is not a semantic model, and the actual stored-vector count in AWS remains **PENDING — NOT
  * SATISFIED**. See `docs/agent-runs/phase-11/vector-ingestion-prep.md`.
  */
class Phase11VectorIngestionPrepSpec extends munit.FunSuite {

  private val Dimension = 8

  private def key(i: Int): String = "researcher-profile#sch1:" + f"$i%064x" + "#v1"

  private def record(i: Int): VectorRecord = VectorRecord(
    key = key(i),
    embedding = Vector.fill(Dimension)((i % 7).toFloat / 7.0f),
    metadata = Vector(
      "documentType" -> "researcher-profile",
      "modelVersion" -> "local-hashing-v1",
      "textHash" -> f"$i%016x",
      "researcherId" -> ("sch1:" + f"$i%064x")
    ),
    textRef = Some("semantic-context/researcher-profile-" + i.toString + ".txt")
  )

  test("G: 10,000 vector records batch, dedupe and reconcile locally") {
    val distinct = 9000
    val duplicates = 1000
    val base = (0 until distinct).map(record).toVector
    val dups = (0 until duplicates).map(record).toVector // same keys as base 0..999
    val records = base ++ dups
    assertEquals(records.size, 10000)

    val plan = VectorBatchPlanner.plan("researcher-profile-v1", records, batchSize = 100)
    assertEquals(plan.rejected.size, 0, plan.rejected.mkString("; "))
    assertEquals(plan.accepted.size, distinct)
    assertEquals(plan.skippedDuplicates, duplicates.toLong)
    assert(plan.isReconciled(10000L), "offered 10,000 = accepted + skipped + rejected")
    assertEquals(plan.batches.size, distinct / 100)
    assert(plan.batches.forall(_.size <= 100))

    // Write through the storage port and verify the stored-vector count equals the distinct keys.
    val store = new InMemoryVectorStore
    val index = "researcher-profile-v1"
    var written = 0L
    plan.batches.foreach { batch =>
      store.upsert(index, batch) match {
        case Right(result) => written += result.written
        case Left(error) => fail("batch write failed: " + error)
      }
    }
    assertEquals(written, distinct.toLong)
    assertEquals(store.vectorCount(index), distinct)

    // Dimension and metadata association survive the round trip; a query resolves a planted key.
    plan.accepted.headOption.foreach(r => assertEquals(r.embedding.size, Dimension))
    store.query(
      index,
      record(42).embedding,
      1,
      Vector("documentType" -> "researcher-profile")
    ) match {
      case Right(hits) =>
        assertEquals(hits.size, 1)
        assert(hits.head.metadata.contains("modelVersion" -> "local-hashing-v1"))
      case Left(error) => fail("query failed: " + error)
    }
  }
}
