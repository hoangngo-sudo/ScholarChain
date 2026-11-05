package dev.scholarchain.storage.source

import dev.scholarchain.storage.TestSupport
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.StorageValue

class NdjsonRowSourceSpec extends munit.FunSuite {

  test("reads scalar, list, null and nested values") {
    TestSupport.withTempDir { dir =>
      val line =
        """{"id":"sch1-a","n":3,"f":1.5,"b":true,"z":null,"tags":["p","q"],"nested":{"k":"v"}}"""
      TestSupport.write(dir, "part-00000.ndjson", line + "\n")
      val result = NdjsonRowSource("t").read(dir)
      assert(result.isRight, result.toString)
      val row = result.getOrElse(Vector.empty).head
      assertEquals(row.text("id"), Some("sch1-a"))
      assertEquals(row.long("n"), Some(3L))
      assertEquals(row.double("f"), Some(1.5))
      assertEquals(row.bool("b"), Some(true))
      assertEquals(row.get("z"), Some(StorageValue.NullValue))
      assertEquals(row.textList("tags"), Some(Vector("p", "q")))
      assertEquals(
        row.get("nested"),
        Some(StorageValue.Record(Vector("k" -> StorageValue.Text("v"))))
      )
    }
  }

  test("a non-object line is a malformed row, not skipped") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part-00000.ndjson", "[1,2,3]\n")
      val result = NdjsonRowSource("t").read(dir)
      assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]))
    }
  }

  test("an invalid JSON line is a malformed row") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part-00000.ndjson", "{not json\n")
      assert(NdjsonRowSource("t").read(dir).isLeft)
    }
  }

  test("blank lines are ignored") {
    TestSupport.withTempDir { dir =>
      TestSupport.write(dir, "part.ndjson", "{\"a\":1}\n\n{\"a\":2}\n")
      assert(NdjsonRowSource("t").read(dir).map(_.size) == Right(2))
    }
  }
}
