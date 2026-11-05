package dev.scholarchain.storage.ids

import dev.scholarchain.storage.error.StorageError

class StorageKeysSpec extends munit.FunSuite {

  private val validId = "sch1:" + ("a" * 64)

  test("a well-formed stable id is accepted") {
    assert(StorageKeys.requireStableId(validId) == Right(validId))
  }

  test("a stable id must carry the sch1: prefix") {
    val result = StorageKeys.requireStableId("abc:" + ("a" * 64))
    assert(result.left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
  }

  test("a stable id body must be 64 lowercase hex characters") {
    assert(StorageKeys.requireStableId("sch1:" + ("A" * 64)).isLeft)
    assert(StorageKeys.requireStableId("sch1:" + ("a" * 63)).isLeft)
  }

  test("an S3 object key is versioned and run-scoped") {
    val key = StorageKeys.s3ObjectKey("raw", "dblp", "s12-local-007", "v3", "part-0.parquet")
    assert(key == Right("raw/dblp/run=s12-local-007/v=v3/part-0.parquet"), key.toString)
  }

  test("a mutable 'latest' version is rejected") {
    assert(StorageKeys.s3ObjectKey("raw", "dblp", "run", "latest", "f").isLeft)
    assert(StorageKeys.s3ObjectKey("raw", "dblp", "run", "LATEST", "f").isLeft)
  }

  test("a segment may not contain the delimiter") {
    assert(StorageKeys.composite("RUN", "a#b").isLeft)
  }

  test("a composite key joins segments with the delimiter") {
    assert(StorageKeys.composite("RUN", "r1") == Right("RUN#r1"))
  }

  test("a vector key is deterministic and carries the stable id") {
    val first = StorageKeys.vectorKey("researcher-profile", validId, "phase-06-export")
    val second = StorageKeys.vectorKey("researcher-profile", validId, "phase-06-export")
    assertEquals(first, second)
    assert(first.exists(_.startsWith("researcher-profile#")))
  }

  test("a vector key rejects a non-stable id") {
    assert(StorageKeys.vectorKey("researcher-profile", "researcherId", "v1").isLeft)
  }

  test("partition and sort keys are composed, not inferred") {
    assert(StorageKeys.partitionKey("RUN", "r1") == Right("RUN#r1"))
    assert(StorageKeys.sortKey("STAGE", "export") == Right("STAGE#export"))
  }
}
