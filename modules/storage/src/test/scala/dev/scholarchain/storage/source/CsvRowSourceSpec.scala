package dev.scholarchain.storage.source

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.port.RowFormat

class RowFormatSpec extends munit.FunSuite {

  test("csv and ndjson are recognised") {
    assert(RowFormat.parse("csv") == Right(RowFormat.Csv))
    assert(RowFormat.parse("CSV") == Right(RowFormat.Csv))
    assert(RowFormat.parse("ndjson") == Right(RowFormat.Ndjson))
    assert(RowFormat.parse("jsonl") == Right(RowFormat.Ndjson))
  }

  test("parquet is refused with the recorded dependency implication") {
    val result = RowFormat.parse("parquet")
    assert(result.left.exists(_.isInstanceOf[StorageError.UnsupportedFormat]))
    assert(result.left.exists(_.message.contains("decisions.md")))
  }

  test("an unknown format is refused") {
    assert(RowFormat.parse("xml").isLeft)
    assert(RowFormat.parse("").isLeft)
  }
}

class CsvSpec extends munit.FunSuite {

  test("parse handles quoted fields, commas and doubled quotes") {
    val text = "a,b\n1,\"x,y\"\n2,\"he said \"\"hi\"\"\"\n"
    val expected =
      Vector(Vector("a", "b"), Vector("1", "x,y"), Vector("2", "he said \"hi\""))
    assert(Csv.parse(text) == Right(expected), Csv.parse(text).toString)
  }

  test("parse skips blank lines") {
    assert(Csv.parse("a,b\n\n1,2\n\n") == Right(Vector(Vector("a", "b"), Vector("1", "2"))))
  }

  test("parse rejects an unterminated quote") {
    assert(Csv.parse("a,b\n1,\"oops\n").isLeft)
  }

  test("render quotes only when required and round-trips") {
    val rows = Vector(Vector("a", "b"), Vector("1", "x,y"), Vector("2", "plain"))
    val rendered = Csv.render(rows)
    assert(Csv.parse(rendered) == Right(rows))
  }
}

class CsvRowSourceSpec extends munit.FunSuite {

  test("reads a CSV table directory into typed rows") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(
        dir,
        "part-00000.csv",
        "researcherId,workCount,name\nsch1-x,3,\"Doe, Jane\"\n"
      )
      val result = CsvRowSource("researcher-nodes").read(dir)
      assert(result.isRight, result.toString)
      val rows = result.getOrElse(Vector.empty)
      assertEquals(rows.size, 1)
      assertEquals(rows.head.text("name"), Some("Doe, Jane"))
      assertEquals(rows.head.long("workCount"), Some(3L))
    }
  }

  test("a row with the wrong field count is a malformed row, not padded") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part-00000.csv", "a,b\n1\n")
      val result = CsvRowSource("t").read(dir)
      assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]))
    }
  }

  test("a missing path is an error") {
    val result = CsvRowSource("t").read(java.nio.file.Paths.get("/nonexistent/for/sure"))
    assert(result.isLeft)
  }

  test("a duplicate header column is rejected, not silently collapsed") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part-00000.csv", "a,a\n1,2\n")
      val result = CsvRowSource("t").read(dir)
      assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]))
      assert(result.left.exists(_.message.contains("duplicate column")))
    }
  }
}
