package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue

/** The keys of one item: one value per key attribute, in schema order. */
final case class Key(fields: Vector[(String, StorageValue)]) {

  /** The value for a named key attribute. */
  def get(name: String): Option[StorageValue] =
    fields.collectFirst { case (key, value) if key == name => value }
}

/** A condition attached to a write.
  *
  * [[WriteCondition.IfAbsent]] is how a load becomes idempotent: a reload either creates the item
  * the first time or reports `Skipped` the second time, never silently duplicates. That behaviour
  * is the DynamoDB conditional-write contract the gate names.
  */
sealed trait WriteCondition extends Product with Serializable

object WriteCondition {

  /** Write only when no item exists at the key. */
  case object IfAbsent extends WriteCondition

  /** Write unconditionally (overwrite). */
  case object Always extends WriteCondition

  /** Write only when `attribute` currently equals `value`. */
  final case class IfEquals(attribute: String, value: StorageValue) extends WriteCondition
}

/** The outcome of a write. */
sealed trait WriteOutcome extends Product with Serializable

object WriteOutcome {

  /** The item did not exist and was created. */
  case object Created extends WriteOutcome

  /** The item existed and was overwritten. */
  case object Updated extends WriteOutcome

  /** The condition did not hold, so nothing was written. Not an error. */
  final case class Skipped(reason: String) extends WriteOutcome
}

/** The declared key schema of a table. */
final case class TableSchema(name: String, partitionKey: String, sortKey: Option[String])

/** An operational key-value store (DynamoDB).
  *
  * Keys are explicit attributes named by a [[TableSchema]], never inferred, because the gate
  * requires the keys to support the *stated* access patterns. `put` carries a [[WriteCondition]] so
  * conditional-write behaviour is exercised by the same port the adapters use, not only by a test
  * double.
  */
trait KeyValueStore {

  /** The declared schema for a table, or an error when the table is unknown. */
  def describe(table: String): Either[StorageError, TableSchema]

  /** Write one item under a condition. */
  def put(table: String, item: Row, condition: WriteCondition): Either[StorageError, WriteOutcome]

  /** Get one item by full key. */
  def get(table: String, key: Key): Either[StorageError, Option[Row]]

  /** Query one partition, optionally restricted to a sort-key prefix. */
  def query(
      table: String,
      partitionKey: StorageValue,
      sortKeyPrefix: Option[String]
  ): Either[StorageError, Vector[Row]]
}
