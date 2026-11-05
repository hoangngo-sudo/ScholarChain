package dev.scholarchain.storage

import scala.jdk.CollectionConverters._

import dev.scholarchain.storage.dynamodb.DynamoAttributes
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.source.CsvRowSource
import dev.scholarchain.storage.source.NdjsonRowSource

/** Serialization round-trips: a row written in each interchange form reads back unchanged. */
class SerializationRoundTripSpec extends munit.FunSuite {

  private val sample: Row = Row.of(
    "identityId" -> StorageValue.Text("sch1:" + ("a" * 64)),
    "workCount" -> StorageValue.Number(BigDecimal(3)),
    "active" -> StorageValue.Bool(true),
    "tags" -> StorageValue.TextList(Vector("p", "q")),
    "note" -> StorageValue.NullValue
  )

  test("a CSV row round-trips through text values") {
    TestSupport.withTempDir { dir =>
      val header = sample.columnNames
      val values = sample.fields.map { case (_, value) =>
        value match {
          case StorageValue.Text(text) => text
          case StorageValue.Number(number) => number.toString
          case StorageValue.Bool(flag) => flag.toString
          case StorageValue.TextList(items) => items.mkString(";")
          case _ => ""
        }
      }
      TestSupport.write(
        dir,
        "part-00000.csv",
        dev.scholarchain.storage.source.Csv.render(Vector(header, values))
      )
      val read = CsvRowSource("t").read(dir).getOrElse(Vector.empty).head
      assertEquals(read.text("identityId"), sample.text("identityId"))
      assertEquals(read.long("workCount"), Some(3L))
      assertEquals(read.bool("active"), Some(true))
    }
  }

  test("an NDJSON row round-trips through JSON scalars and lists") {
    TestSupport.withTempDir { dir =>
      val json = ujson.Obj(
        "identityId" -> ujson.Str("sch1:" + ("a" * 64)),
        "workCount" -> ujson.Num(3),
        "active" -> ujson.Bool(true),
        "tags" -> ujson.Arr(ujson.Str("p"), ujson.Str("q")),
        "note" -> ujson.Null
      )
      TestSupport.write(dir, "part-00000.ndjson", ujson.write(json) + "\n")
      val read = NdjsonRowSource("t").read(dir).getOrElse(Vector.empty).head
      assertEquals(read.text("identityId"), sample.text("identityId"))
      assertEquals(read.long("workCount"), Some(3L))
      assertEquals(read.bool("active"), Some(true))
      assertEquals(read.textList("tags"), Some(Vector("p", "q")))
      assertEquals(read.get("note"), Some(StorageValue.NullValue))
    }
  }

  test("a DynamoDB item round-trips through the attribute conversion") {
    val item = DynamoAttributes.rowToItem(sample).getOrElse(Map.empty)
    val back = DynamoAttributes.fromItem(item.asJava)
    assertEquals(back.text("identityId"), sample.text("identityId"))
    assertEquals(back.long("workCount"), Some(3L))
    assertEquals(back.bool("active"), Some(true))
    assertEquals(back.textList("tags"), Some(Vector("p", "q")))
  }
}
