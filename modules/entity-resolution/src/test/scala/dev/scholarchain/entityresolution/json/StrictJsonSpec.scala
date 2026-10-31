package dev.scholarchain.entityresolution.json

/** Behavioural specification for [[StrictJson]].
  *
  * The suite is written as a list of documents that must parse and documents that must be refused.
  * The refusals are the interesting half: each one is a way a permissive reader would accept a
  * payload that the closed adjudication schema is supposed to reject.
  */
class StrictJsonSpec extends munit.FunSuite {

  private def accepts(text: String): JsonValue =
    StrictJson.parse(text) match {
      case Right(value) => value
      case Left(error) => fail("expected a parse, got " + error.message)
    }

  private def rejects(text: String): JsonError =
    StrictJson.parse(text) match {
      case Right(value) => fail("expected a refusal, parsed " + StrictJson.Render.render(value))
      case Left(error) => error
    }

  test("parses a scalar document") {
    assertEquals(accepts("42"), JsonValue.JNumber("42", 42.0))
    assertEquals(accepts("\"text\""), JsonValue.JString("text"))
    assertEquals(accepts("true"), JsonValue.JBool(true))
    assertEquals(accepts("false"), JsonValue.JBool(false))
    assertEquals(accepts("null"), JsonValue.JNull)
  }

  test("parses nested objects and arrays, preserving document order") {
    val value = accepts(" {\"b\" : [1, 2, {\"c\": -3.5e2}], \"a\": null} ")
    value match {
      case JsonValue.JObject(fields) =>
        assertEquals(fields.map(entry => entry._1), Vector("b", "a"))
      case other => fail("expected an object, got " + other.toString)
    }
  }

  test("decodes every string escape") {
    val value = accepts("\"a\\\"b\\\\c\\/d\\be\\ff\\ng\\rh\\ti\\u0041\"")
    assertEquals(value, JsonValue.JString("a\"b\\c/d\be\ff\ng\rh\tiA"))
  }

  test("refuses null and empty input") {
    assert(rejects(null).message.contains("null"))
    assert(rejects("").message.contains("empty"))
    assert(rejects("   ").message.contains("empty"))
  }

  test("refuses trailing content after the document") {
    assert(rejects("{\"a\":1}{\"b\":2}").message.contains("trailing"))
    assert(rejects("1 2").message.contains("trailing"))
  }

  test("refuses a duplicate object key") {
    assert(rejects("{\"a\":1,\"a\":2}").message.contains("duplicate field"))
  }

  test("refuses a number with a leading zero or a bare sign") {
    assert(rejects("01").message.contains("leading zeros"))
    assert(rejects("+1").message.contains("unexpected character"))
    assert(rejects("1.").message.contains("invalid fraction"))
    assert(rejects("1e").message.contains("invalid exponent"))
  }

  test("refuses an unterminated string, a bad escape and a raw control character") {
    assert(rejects("\"abc").message.contains("unterminated"))
    assert(rejects("\"a\\q\"").message.contains("invalid escape"))
    assert(rejects("\"a\nb\"").message.contains("control character"))
    assert(rejects("\"a\\u00g1\"").message.contains("invalid \\u escape"))
  }

  test("refuses an incomplete structural document") {
    assert(rejects("{\"a\":1").message.contains("unexpected end of input"))
    assert(rejects("[1,2").message.contains("unexpected end of input"))
    assert(rejects("{\"a\" 1}").message.contains("expected ':'"))
    assert(rejects("{\"a\":1 \"b\":2}").message.contains("expected ',' or '}'"))
    assert(rejects("[1 2]").message.contains("expected ',' or ']'"))
  }

  test("refuses nesting deeper than the published limit") {
    val tooDeep = "[" * (StrictJson.MaxDepth + 2) + "]" * (StrictJson.MaxDepth + 2)
    assert(rejects(tooDeep).message.contains("nesting deeper"))
  }

  test("renders canonical text with no whitespace and quoted controls") {
    val value = JsonValue.JObject(
      Vector(
        ("a", JsonValue.JString("x y")),
        ("b", JsonValue.JArray(Vector(JsonValue.JNumber("1.500000", 1.5), JsonValue.JNull)))
      )
    )
    assertEquals(StrictJson.Render.render(value), "{\"a\":\"x y\",\"b\":[1.500000,null]}")
  }

  test("renders a non-ASCII character as an escape so the bytes are stable") {
    assertEquals(StrictJson.Render.quote("é"), "\"\\u00e9\"")
  }

  test("exposes structural helpers that never raise") {
    assertEquals(StrictJson.Shape.asObject(null, "$").isLeft, true)
    assertEquals(StrictJson.Shape.asArray(JsonValue.JBool(true), "$.x").isLeft, true)
    assertEquals(StrictJson.Shape.asString(JsonValue.JNumber("1", 1.0), "$.x").isLeft, true)
    assertEquals(
      StrictJson.Shape.asNumber(JsonValue.JString("1"), "$.x").left.map(_.message),
      Left("$.x: expected a number")
    )
  }

  test("rejects an unknown key, naming the first offender") {
    val fields = Vector[(String, JsonValue)](("a", JsonValue.JNull), ("b", JsonValue.JNull))
    assertEquals(
      StrictJson.Shape.rejectUnknownKeys(fields, Vector("a"), "$").left.map(_.message),
      Left("$: unknown field 'b'")
    )
    assertEquals(StrictJson.Shape.rejectUnknownKeys(fields, Vector("a", "b"), "$"), Right(()))
  }
}
