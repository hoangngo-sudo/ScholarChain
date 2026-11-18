package dev.scholarchain.storage.dynamodb

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.model.Row

class DynamoTablesSpec extends munit.FunSuite {

  test("the assignment's five tables are exactly the required non-audit tables") {
    assertEquals(
      DynamoTables.Required.map(_.name).filterNot(_ == DynamoTables.AuditRecord.name),
      StorageNames.RequiredDynamoTables
    )
  }

  test("the optional table is present only when includeOptional is set") {
    assertEquals(DynamoTables.all(includeOptional = false).size, 6)
    assertEquals(DynamoTables.all(includeOptional = true).size, 7)
    assertEquals(DynamoTables.Optional.map(_.name), Vector("ResearcherMetricCache"))
  }

  test("the audit table is well formed, keyed, and never expires") {
    val audit = DynamoTables.AuditRecord
    assert(audit.name.trim.nonEmpty, "the audit table needs a name")
    assert(audit.partitionKey.trim.nonEmpty, "the audit table needs a partition key")
    assertEquals(audit.partitionKey, "pk")
    assertEquals(audit.sortKey, Some("sk"), "an append-only table needs a sort key")
    assertEquals(audit.ttlAttribute, None, "an audit record is provenance and must not expire")
    assert(audit.accessPatterns.nonEmpty, "the audit table must state its access patterns")
    assert(
      audit.accessPatterns.exists(_.contains("QUERY#<queryId>")),
      audit.accessPatterns.mkString(" | ")
    )
    assert(
      audit.accessPatterns.exists(_.contains("conditional put")),
      "the append pattern must state that the write is conditional: " +
        audit.accessPatterns.mkString(" | ")
    )
  }

  test("the audit table is required and appears exactly once in either catalogue") {
    val audit = DynamoTables.AuditRecord
    assert(DynamoTables.Required.contains(audit), "the aws runtime cannot start without it")
    assert(!DynamoTables.Optional.contains(audit), "a required table may not also be optional")
    assertEquals(DynamoTables.all(includeOptional = true).count(_.name == audit.name), 1)
    assertEquals(DynamoTables.all(includeOptional = false).count(_.name == audit.name), 1)
    assertEquals(DynamoTables.byName(audit.name), Some(audit))
    val names = DynamoTables.all(includeOptional = true).map(_.name)
    assertEquals(names.distinct.size, names.size, "a table name may appear only once")
  }

  test("the audit key is a pure function of the record, so a retried append is a no-op") {
    val digest = "a" * 64
    val key = DynamoKeys.auditRecord("q-1", digest).getOrElse(fail("key"))
    assertEquals(key.get("pk"), Some(StorageValue.Text("QUERY#q-1")))
    assertEquals(key.get("sk"), Some(StorageValue.Text("AUDIT#" + digest)))
    assertEquals(DynamoKeys.auditRecord("q-1", digest), DynamoKeys.auditRecord("q-1", digest))
    assert(DynamoKeys.auditRecord("q-1", "not-a-digest").isLeft, "a digest must be 64 hex chars")
    assert(DynamoKeys.auditRecord("q-1", "A" * 64).isLeft, "a digest must be lowercase")
    assert(DynamoKeys.auditRecord("", digest).isLeft, "a query id may not be blank")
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
