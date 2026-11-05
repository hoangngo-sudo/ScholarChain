package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** The conditional-write contract every [[KeyValueStore]] must satisfy. */
abstract class KeyValueStoreContract(suiteName: String, newStore: () => KeyValueStore)
    extends munit.FunSuite {

  private val table = "RunLedger"

  private def assertSkipped(outcome: Either[StorageError, WriteOutcome], clue: String): Unit =
    outcome match {
      case Right(_: WriteOutcome.Skipped) => ()
      case other => fail(clue + ": expected Skipped, got " + other)
    }

  private def item(pk: String, sk: String, value: String): Row =
    Row.of(
      "pk" -> StorageValue.Text(pk),
      "sk" -> StorageValue.Text(sk),
      "value" -> StorageValue.Text(value)
    )

  test("describe exposes the declared partition and sort key names") {
    val schema = newStore().describe(table)
    assert(schema.isRight, schema.toString)
    assertEquals(schema.toOption.map(_.partitionKey), Some("pk"))
    assertEquals(schema.toOption.flatMap(_.sortKey), Some("sk"))
  }

  test("IfAbsent creates the first time and skips a duplicate, making a reload idempotent") {
    val store = newStore()
    assertEquals(
      store.put(table, item("RUN#r", "META", "a"), WriteCondition.IfAbsent),
      Right(WriteOutcome.Created)
    )
    assertSkipped(
      store.put(table, item("RUN#r", "META", "b"), WriteCondition.IfAbsent),
      "duplicate IfAbsent"
    )
    val stored = store
      .get(
        table,
        Key(Vector("pk" -> StorageValue.Text("RUN#r"), "sk" -> StorageValue.Text("META")))
      )
      .toOption
      .flatten
    assertEquals(stored.flatMap(_.text("value")), Some("a"))
  }

  test("Always overwrites an existing item") {
    val store = newStore()
    store.put(table, item("RUN#r", "META", "a"), WriteCondition.Always)
    assertEquals(
      store.put(table, item("RUN#r", "META", "b"), WriteCondition.Always),
      Right(WriteOutcome.Updated)
    )
    val stored = store
      .get(
        table,
        Key(Vector("pk" -> StorageValue.Text("RUN#r"), "sk" -> StorageValue.Text("META")))
      )
      .toOption
      .flatten
    assertEquals(stored.flatMap(_.text("value")), Some("b"))
  }

  test("IfEquals writes only when the precondition holds") {
    val store = newStore()
    store.put(table, item("RUN#r", "META", "a"), WriteCondition.Always)
    assertEquals(
      store.put(
        table,
        item("RUN#r", "META", "b"),
        WriteCondition.IfEquals("value", StorageValue.Text("a"))
      ),
      Right(WriteOutcome.Updated)
    )
    assertSkipped(
      store.put(
        table,
        item("RUN#r", "META", "c"),
        WriteCondition.IfEquals("value", StorageValue.Text("a"))
      ),
      "stale IfEquals"
    )
  }

  test("query returns one partition filtered by sort-key prefix") {
    val store = newStore()
    store.put(table, item("RUN#r", "STAGE#a", "1"), WriteCondition.Always)
    store.put(table, item("RUN#r", "STAGE#b", "2"), WriteCondition.Always)
    store.put(table, item("RUN#other", "STAGE#a", "3"), WriteCondition.Always)
    val rows = store
      .query(table, StorageValue.Text("RUN#r"), Some("STAGE#"))
      .getOrElse(Vector.empty)
    assertEquals(rows.size, 2)
  }

  test("get of an absent key is None, not an error") {
    val store = newStore()
    val result = store.get(
      table,
      Key(Vector("pk" -> StorageValue.Text("RUN#none"), "sk" -> StorageValue.Text("META")))
    )
    assert(result == Right(None), result.toString)
  }
}
