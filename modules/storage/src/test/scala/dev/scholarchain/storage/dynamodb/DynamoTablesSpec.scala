package dev.scholarchain.storage.dynamodb

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.model.Row

class DynamoTablesSpec extends munit.FunSuite {

  test("the five required tables are exactly the assignment's") {
    assertEquals(DynamoTables.Required.map(_.name), StorageNames.RequiredDynamoTables)
  }

  test("the optional table is present only when includeOptional is set") {
    assertEquals(DynamoTables.all(includeOptional = false).size, 5)
    assertEquals(DynamoTables.all(includeOptional = true).size, 6)
    assertEquals(DynamoTables.Optional.map(_.name), Vector("ResearcherMetricCache"))
  }

  test("every table declares explicit pk/sk key names and at least one access pattern") {
    DynamoTables.all(includeOptional = true).foreach { table =>
      assertEquals(table.partitionKey, "pk", table.name)
      assert(table.sortKey.isDefined, table.name + " must declare an explicit sort key")
      assert(table.accessPatterns.nonEmpty, table.name + " must state its access patterns")
    }
  }

  test("TTL is present only for genuinely disposable data") {
    assertEquals(DynamoTables.RunLedger.ttlAttribute, None)
    assertEquals(DynamoTables.ArtifactRegistry.ttlAttribute, None)
    assertEquals(DynamoTables.EntityLinkCache.ttlAttribute, Some("expiresAtEpochSeconds"))
    assertEquals(DynamoTables.QuerySession.ttlAttribute, Some("expiresAtEpochSeconds"))
    assertEquals(DynamoTables.EvidenceBundle.ttlAttribute, Some("expiresAtEpochSeconds"))
  }

  test("the ArtifactRegistry access pattern matches what its key builder serves") {
    assert(
      DynamoTables.ArtifactRegistry.accessPatterns.exists(_.contains("versions of one artifact")),
      DynamoTables.ArtifactRegistry.accessPatterns.mkString(" | ")
    )
    val key = DynamoKeys.artifact("report", "a1", "2").getOrElse(fail("key"))
    val sort = key.get("sk").collect { case StorageValue.Text(value) => value }.getOrElse("")
    assert(sort.startsWith("a1#v"), sort)
  }

  test("key builders produce the documented partition and sort values") {
    assert(
      DynamoKeys.runMeta("r1").map(key => (key.get("pk"), key.get("sk"))) ==
        Right((Some(StorageValue.Text("RUN#r1")), Some(StorageValue.Text("META"))))
    )
    assert(
      DynamoKeys.runStage("r1", "export").map(_.get("sk")) ==
        Right(Some(StorageValue.Text("STAGE#export")))
    )
    assert(
      DynamoKeys.entityLink("sch1-x", "orcid", "0000").map(_.get("sk")) ==
        Right(Some(StorageValue.Text("LINK#orcid#0000")))
    )
    assert(
      DynamoKeys.sessionTurn("s1", 7L).map(_.get("sk")) ==
        Right(Some(StorageValue.Text("TURN#000000000007")))
    )
    assert(
      DynamoKeys.artifact("report", "a1", "2").map(_.get("sk")) ==
        Right(Some(StorageValue.Text("a1#v2")))
    )
  }
}

class InMemoryKeyValueStoreSpec extends munit.FunSuite {

  private def item(pk: String, sk: String, value: String): Row =
    Row.of(
      "pk" -> StorageValue.Text(pk),
      "sk" -> StorageValue.Text(sk),
      "value" -> StorageValue.Text(value)
    )

  test("IfAbsent creates once and skips the second time") {
    val store = new InMemoryKeyValueStore
    assertEquals(
      store.put("RunLedger", item("RUN#r1", "META", "started"), WriteCondition.IfAbsent),
      Right(WriteOutcome.Created)
    )
    assertEquals(
      store.put("RunLedger", item("RUN#r1", "META", "again"), WriteCondition.IfAbsent),
      Right(WriteOutcome.Skipped("item already exists"))
    )
  }

  test("IfEquals writes only when the stored value matches") {
    val store = new InMemoryKeyValueStore
    store.put("RunLedger", item("RUN#r1", "META", "started"), WriteCondition.Always)
    assertEquals(
      store.put(
        "RunLedger",
        item("RUN#r1", "META", "done"),
        WriteCondition.IfEquals("value", StorageValue.Text("started"))
      ),
      Right(WriteOutcome.Updated)
    )
    assertEquals(
      store.put(
        "RunLedger",
        item("RUN#r1", "META", "later"),
        WriteCondition.IfEquals("value", StorageValue.Text("stale"))
      ),
      Right(WriteOutcome.Skipped("attribute precondition not met"))
    )
  }

  test("query returns one partition filtered by sort-key prefix") {
    val store = new InMemoryKeyValueStore
    store.put("RunLedger", item("RUN#r1", "STAGE#a", "1"), WriteCondition.Always)
    store.put("RunLedger", item("RUN#r1", "STAGE#b", "2"), WriteCondition.Always)
    store.put("RunLedger", item("RUN#r2", "STAGE#a", "3"), WriteCondition.Always)
    val rows = store
      .query("RunLedger", StorageValue.Text("RUN#r1"), Some("STAGE#"))
      .getOrElse(Vector.empty)
    assertEquals(rows.size, 2)
  }

  test("an unknown table is an error") {
    val store = new InMemoryKeyValueStore
    assert(store.describe("NoSuchTable").isLeft)
  }
}
