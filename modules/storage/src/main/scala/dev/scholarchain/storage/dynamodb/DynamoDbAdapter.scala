package dev.scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters._

import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.QueryRequest

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.TableSchema
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome

/** The DynamoDB [[KeyValueStore]] adapter.
  *
  * It takes a `DynamoDbClient`, so construction performs no AWS call. Conditional writes are
  * expressed with a DynamoDB `ConditionExpression`, which is the mechanism the assignment and the
  * gate require for idempotency: an `IfAbsent` write either creates the item or reports `Skipped`,
  * and a `ConditionalCheckFailedException` is a *skipped* write, not an error.
  */
final class DynamoDbAdapter(client: DynamoDbClient) extends KeyValueStore {

  private val storeName = "dynamodb"

  def describe(table: String): Either[StorageError, TableSchema] =
    DynamoTables
      .byName(table)
      .map(_.schema)
      .toRight(StorageError.MissingTable(table))

  def put(
      table: String,
      item: Row,
      condition: WriteCondition
  ): Either[StorageError, WriteOutcome] =
    describe(table).flatMap { schema =>
      requireKeyAttributes(schema, item).flatMap { _ =>
        DynamoAttributes.rowToItem(item).flatMap { attributes =>
          conditionParts(schema, condition).flatMap { parts =>
            val builder = PutItemRequest.builder().tableName(table).item(attributes.asJava)
            parts.expression.foreach(builder.conditionExpression)
            if (parts.names.nonEmpty) builder.expressionAttributeNames(parts.names.asJava)
            if (parts.values.nonEmpty) builder.expressionAttributeValues(parts.values.asJava)
            try {
              client.putItem(builder.build())
              val outcome =
                condition match {
                  case WriteCondition.IfAbsent => WriteOutcome.Created
                  case _ => WriteOutcome.Updated
                }
              Right(outcome)
            } catch {
              case _: ConditionalCheckFailedException =>
                Right(WriteOutcome.Skipped("condition not met"))
              case failure: SdkException =>
                Left(StorageError.BackendUnavailable(storeName, failure.getMessage))
            }
          }
        }
      }
    }

  private def requireKeyAttributes(schema: TableSchema, item: Row): Either[StorageError, Unit] = {
    val required = Vector(schema.partitionKey) ++ schema.sortKey.toVector
    val missing = required.filterNot(item.has)
    if (missing.isEmpty) Right(())
    else
      Left(
        StorageError.MalformedMetadata(
          schema.name,
          "item is missing key attribute(s) " + missing.mkString(", ")
        )
      )
  }

  private final case class ConditionParts(
      expression: Option[String],
      names: Map[String, String],
      values: Map[String, AttributeValue]
  )

  private def conditionParts(
      schema: TableSchema,
      condition: WriteCondition
  ): Either[StorageError, ConditionParts] = condition match {
    case WriteCondition.Always =>
      Right(ConditionParts(None, Map.empty, Map.empty))
    case WriteCondition.IfAbsent =>
      Right(
        ConditionParts(
          Some("attribute_not_exists(#pk)"),
          Map("#pk" -> schema.partitionKey),
          Map.empty
        )
      )
    case WriteCondition.IfEquals(attribute, expected) =>
      DynamoAttributes.toAttributeValue(expected).map { av =>
        ConditionParts(
          Some("#c = :c"),
          Map("#c" -> attribute),
          Map(":c" -> av)
        )
      }
  }

  def get(table: String, key: Key): Either[StorageError, Option[Row]] =
    describe(table).flatMap { schema =>
      keyMap(schema, key).flatMap { attributes =>
        val request = GetItemRequest.builder().tableName(table).key(attributes.asJava).build()
        try {
          val response = client.getItem(request)
          if (response.hasItem) Right(Some(DynamoAttributes.fromItem(response.item())))
          else Right(None)
        } catch {
          case failure: SdkException =>
            Left(StorageError.BackendUnavailable(storeName, failure.getMessage))
        }
      }
    }

  def query(
      table: String,
      partitionKey: StorageValue,
      sortKeyPrefix: Option[String]
  ): Either[StorageError, Vector[Row]] =
    describe(table).flatMap { schema =>
      DynamoAttributes.toAttributeValue(partitionKey).flatMap { pkValue =>
        val names = scala.collection.mutable.Map("#pk" -> schema.partitionKey)
        val values = scala.collection.mutable.Map(":pk" -> pkValue)
        val condition = schema.sortKey match {
          case Some(sortName) =>
            sortKeyPrefix match {
              case Some(prefix) =>
                names += ("#sk" -> sortName)
                values += (":sk" -> AttributeValue.fromS(prefix))
                "#pk = :pk AND begins_with(#sk, :sk)"
              case None => "#pk = :pk"
            }
          case None => "#pk = :pk"
        }
        val request = QueryRequest
          .builder()
          .tableName(table)
          .keyConditionExpression(condition)
          .expressionAttributeNames(names.asJava)
          .expressionAttributeValues(values.asJava)
          .build()
        try {
          Right(client.query(request).items().asScala.toVector.map(DynamoAttributes.fromItem))
        } catch {
          case failure: SdkException =>
            Left(StorageError.BackendUnavailable(storeName, failure.getMessage))
        }
      }
    }

  private def keyMap(
      schema: TableSchema,
      key: Key
  ): Either[StorageError, Map[String, AttributeValue]] = {
    val attributes = Vector(schema.partitionKey) ++ schema.sortKey.toVector
    val values = attributes.map { name =>
      key.get(name) match {
        case Some(value) => DynamoAttributes.toAttributeValue(value).map(av => name -> av)
        case None =>
          Left(
            StorageError.MalformedMetadata(
              schema.name,
              "key is missing attribute '" + name + "'"
            )
          )
      }
    }
    values
      .collectFirst { case Left(error) => Left(error) }
      .getOrElse(Right(values.collect { case Right(pair) =>
        pair
      }.toMap))
  }
}
