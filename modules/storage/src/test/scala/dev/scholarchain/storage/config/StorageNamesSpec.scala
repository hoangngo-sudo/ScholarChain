package dev.scholarchain.storage.config

class StorageNamesSpec extends munit.FunSuite {

  test("the six required S3 prefixes are exactly the assignment's") {
    assertEquals(
      StorageNames.S3Prefixes,
      Vector("raw", "curated", "graph", "semantic-context", "reports", "logs")
    )
  }

  test("the five required vector indexes are exactly the assignment's") {
    assertEquals(
      StorageNames.RequiredVectorIndexes,
      Vector(
        "researcher-profile-v1",
        "collaboration-community-v1",
        "paper-abstract-v1",
        "collaboration-path-v1",
        "topic-institution-summary-v1"
      )
    )
    assertEquals(StorageNames.RequiredVectorIndexes.distinct.size, 5)
  }

  test("the five required DynamoDB tables are exactly the assignment's") {
    assertEquals(
      StorageNames.RequiredDynamoTables,
      Vector("RunLedger", "EntityLinkCache", "QuerySession", "EvidenceBundle", "ArtifactRegistry")
    )
  }

  test("the eight Neptune relationship types are exactly the assignment's") {
    assertEquals(StorageNames.NeptuneRelationshipTypes.size, 8)
    assertEquals(StorageNames.NeptuneRelationshipTypes.distinct.size, 8)
    assert(StorageNames.NeptuneRelationshipTypes.contains("COAUTHORED_WITH"))
  }
}
