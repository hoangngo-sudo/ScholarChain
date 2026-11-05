package dev.scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters._

import software.amazon.awssdk.services.dynamodb.model.AttributeValue

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue

/** Conversion between [[StorageValue]] and DynamoDB attribute values.
  *
  * Only the value kinds the storage layer actually writes are supported. A nested
  * [[StorageValue.Record]] is refused rather than flattened implicitly, because a silent flatten
  * changes an item's shape in a way a reader cannot see.
  */
object DynamoAttributes {

  /** Convert one value to a DynamoDB attribute value. */
  def toAttributeValue(value: StorageValue): Either[StorageError, AttributeValue] = value match {
    case StorageValue.NullValue => Right(AttributeValue.fromNul(true))
    case StorageValue.Text(text) => Right(AttributeValue.fromS(text))
    case StorageValue.Number(number) => Right(AttributeValue.fromN(number.toString))
    case StorageValue.Bool(flag) => Right(AttributeValue.fromBool(flag))
    case StorageValue.TextList(values) =>
      Right(AttributeValue.fromL(values.map(AttributeValue.fromS).asJava))
    case StorageValue.Record(_) =>
      Left(
        StorageError.MalformedRow("dynamodb", "nested records are not supported as an attribute")
      )
  }

  /** Convert a row to an item map. */
  def rowToItem(row: Row): Either[StorageError, Map[String, AttributeValue]] = {
    val duplicates = row.duplicateNames
    if (duplicates.nonEmpty)
      Left(
        StorageError.MalformedRow(
          "dynamodb",
          "duplicate attribute name(s) " + duplicates.mkString(", ")
        )
      )
    else {
      val builder = Map.newBuilder[String, AttributeValue]
      var error: Option[StorageError] = None
      row.fields.foreach { case (name, value) =>
        if (error.isEmpty)
          toAttributeValue(value) match {
            case Left(failure) => error = Some(failure)
            case Right(av) => builder += (name -> av)
          }
      }
      error.toLeft(builder.result())
    }
  }

  /** Convert an item map back to a row. Attribute order follows the service's map iteration. */
  def fromItem(item: java.util.Map[String, AttributeValue]): Row =
    Row(
      item.asScala.toVector.sortBy(_._1).map { case (name, av) => name -> fromAttributeValue(av) }
    )

  /** Convert one attribute value back to a storage value. */
  def fromAttributeValue(av: AttributeValue): StorageValue =
    if (Option(av.nul()).contains(true)) StorageValue.NullValue
    else if (av.s() != null) StorageValue.Text(av.s())
    else if (av.n() != null) StorageValue.Number(BigDecimal(av.n()))
    else if (av.bool() != null) StorageValue.Bool(av.bool())
    else if (av.hasL) StorageValue.TextList(av.l().asScala.toVector.map(listValue => listValue.s()))
    else StorageValue.NullValue
}
