package dev.scholarchain.storage.s3vectors

import dev.scholarchain.storage.model.VectorRecord

class VectorBatchPlannerSpec extends munit.FunSuite {

  private val id = "sch1:" + ("a" * 64)

  private def scoped(label: String): String = "researcher-profile#" + id + "#" + label

  private def valid(key: String = scoped("v1")): VectorRecord =
    VectorRecord(
      key = key,
      embedding = Vector(1.0f, 0.0f),
      metadata = Vector(
        "researcherId" -> id,
        "identityScope" -> "resolved-only",
        "documentType" -> "researcher-profile"
      ),
      textRef = Some("reports/profiles/" + id + ".json")
    )

  test("the five indexes are exactly the assignment's") {
    assert(VectorIndexSchema.definesAllRequiredIndexes)
    assertEquals(
      VectorIndexSchema.All.map(_.name).toSet,
      dev.scholarchain.storage.config.StorageNames.RequiredVectorIndexes.toSet
    )
  }

  test("valid records are grouped into batches of the requested size") {
    val records = Vector(valid(scoped("k1")), valid(scoped("k2")), valid(scoped("k3")))
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", records, 2)
    assertEquals(plan.accepted.size, 3)
    assertEquals(plan.batches.map(_.size), Vector(2, 1))
    assert(plan.isReconciled(3L))
  }

  test("a duplicate key is skipped, keeping the last record") {
    val first = valid(scoped("dup"))
      .copy(metadata = Vector("researcherId" -> id, "documentType" -> "researcher-profile"))
    val second = first.copy(metadata =
      Vector("researcherId" -> id, "documentType" -> "researcher-profile", "source" -> "dblp")
    )
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(first, second), 10)
    assertEquals(plan.accepted.size, 1)
    assertEquals(plan.accepted.head.metadata.contains("source" -> "dblp"), true)
    assertEquals(plan.skippedDuplicates, 1L)
    assert(plan.isReconciled(2L))
  }

  test("an unknown metadata key rejects the record") {
    val record = valid().copy(metadata = Vector("researcherId" -> id, "bogusKey" -> "x"))
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("not allowed"))
  }

  test("a profile index rejects a record with no textRef") {
    val record = valid().copy(textRef = None)
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assert(plan.rejected.head.reason.contains("textRef"))
  }

  test("an oversized metadata value is rejected as long text") {
    val record = valid().copy(
      metadata = Vector("researcherId" -> id, "documentType" -> ("x" * 600))
    )
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assert(plan.rejected.head.reason.contains("policy maximum"))
  }

  test("an empty embedding is rejected") {
    val plan = VectorBatchPlanner.plan(
      "researcher-profile-v1",
      Vector(valid().copy(embedding = Vector.empty)),
      10
    )
    assertEquals(plan.accepted.size, 0)
    assert(plan.rejected.head.reason.contains("embedding"))
  }

  test("a key that does not match the stable vector-key shape is rejected") {
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(valid("k1")), 10)
    assertEquals(plan.accepted.size, 0)
    assert(plan.rejected.head.reason.contains("vector key"))
  }

  test("a non-positive batch size rejects every record instead of reporting a zero-write success") {
    val plan = VectorBatchPlanner.plan("researcher-profile-v1", Vector(valid()), 0)
    assertEquals(plan.accepted.size, 0)
    assertEquals(plan.batches.size, 0)
    assertEquals(plan.rejected.size, 1)
    assert(plan.rejected.head.reason.contains("batch size must be positive"))
  }

  test("paper-abstract-v1 also requires a textRef") {
    val record = VectorRecord(
      key = "paper-abstract#" + id + "#v1",
      embedding = Vector(1.0f, 0.0f),
      metadata = Vector("workId" -> id, "documentType" -> "paper-abstract"),
      textRef = None
    )
    val plan = VectorBatchPlanner.plan("paper-abstract-v1", Vector(record), 10)
    assertEquals(plan.accepted.size, 0)
    assert(plan.rejected.head.reason.contains("textRef"))
  }
}
