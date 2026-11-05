package dev.scholarchain.storage.fake

import scala.collection.mutable

import dev.scholarchain.storage.dynamodb.DynamoTables
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.TableSchema
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** An in-memory [[KeyValueStore]] with the same conditional-write semantics as DynamoDB.
  *
  * `IfAbsent` creates once and skips afterwards; `IfEquals` writes only when the stored attribute
  * matches; `Always` overwrites. This lets the contract suite exercise conditional-write behaviour
  * without AWS, which is exactly what D2 asks for.
  */
final class InMemoryKeyValueStore extends KeyValueStore {

  private val data = mutable.LinkedHashMap.empty[(String, String, String), Row]

  def describe(table: String): Either[StorageError, TableSchema] =
    DynamoTables.byName(table).map(_.schema).toRight(StorageError.MissingTable(table))

  def put(
      table: String,
      item: Row,
      condition: WriteCondition
  ): Either[StorageError, WriteOutcome] =
    describe(table).flatMap { schema =>
      keyOf(schema, item).map { case (pk, sk) =>
        val slot = (table, pk, sk)
        val existing = data.get(slot)
        condition match {
          case WriteCondition.IfAbsent =>
            existing match {
              case Some(_) => WriteOutcome.Skipped("item already exists")
              case None =>
                data.update(slot, item)
                WriteOutcome.Created
            }
          case WriteCondition.Always =>
            data.update(slot, item)
            WriteOutcome.Updated
          case WriteCondition.IfEquals(attribute, expected) =>
            existing match {
              case Some(current) if current.get(attribute).contains(expected) =>
                data.update(slot, item)
                WriteOutcome.Updated
              case _ => WriteOutcome.Skipped("attribute precondition not met")
            }
        }
      }
    }

  def get(table: String, key: Key): Either[StorageError, Option[Row]] =
    describe(table).flatMap { schema =>
      val pk = key.get(schema.partitionKey).flatMap(asText)
      val sk = schema.sortKey match {
        case Some(name) => key.get(name).flatMap(asText)
        case None => Some("")
      }
      (pk, sk) match {
        case (Some(partition), Some(sort)) =>
          Right(data.get((table, partition, sort)))
        case _ => Left(StorageError.MalformedMetadata(table, "key is missing a key attribute"))
      }
    }

  def query(
      table: String,
      partitionKey: StorageValue,
      sortKeyPrefix: Option[String]
  ): Either[StorageError, Vector[Row]] =
    describe(table).flatMap { schema =>
      asText(partitionKey) match {
        case None => Left(StorageError.MalformedMetadata(table, "partition key is not text"))
        case Some(partition) =>
          val matches = data.collect {
            case ((tableName, pk, sk), row)
                if tableName == table && pk == partition &&
                  sortKeyPrefix.forall(prefix => sk.startsWith(prefix)) =>
              row
          }.toVector
          Right(matches)
      }
    }

  private def keyOf(schema: TableSchema, item: Row): Either[StorageError, (String, String)] = {
    val pk = item.text(schema.partitionKey)
    val sk = schema.sortKey match {
      case Some(name) => item.text(name)
      case None => Some("")
    }
    (pk, sk) match {
      case (Some(partition), Some(sort)) => Right((partition, sort))
      case _ =>
        Left(
          StorageError.MalformedMetadata(
            schema.name,
            "item is missing partition or sort key attribute"
          )
        )
    }
  }

  private def asText(value: StorageValue): Option[String] = value match {
    case StorageValue.Text(text) => Some(text)
    case other => Some(other.toString)
  }
}
