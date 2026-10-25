package dev.scholarchain.core.version

import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.validation.ValidationError

class SchemaVersionSpec extends munit.FunSuite {

  test("supported set is exactly the documented versions") {
    assertEquals(SchemaVersion.supported, Vector(SchemaVersion.V1_0_0))
    assertEquals(SchemaVersion.Current, SchemaVersion.V1_0_0)
    assertEquals(SchemaVersion.V1_0_0.version, "1.0.0")
    assertEquals(SchemaVersion.V1_0_0.toString, "1.0.0")
  }

  test("parse accepts a supported version") {
    assertEquals(SchemaVersion.parse("1.0.0"), Right(SchemaVersion.V1_0_0))
  }

  test("parse rejects an unsupported version without coercing it") {
    SchemaVersion.parse("2.0.0") match {
      case Left(ValidationError.UnsupportedSchemaVersion(value)) => assertEquals(value, "2.0.0")
      case other => fail("expected UnsupportedSchemaVersion, got " + other)
    }
    SchemaVersion.parse("1.0.1") match {
      case Left(ValidationError.UnsupportedSchemaVersion(value)) => assertEquals(value, "1.0.1")
      case other => fail("expected UnsupportedSchemaVersion, got " + other)
    }
  }

  test("parse rejects malformed versions without defaulting") {
    val malformed = Vector("", "  ", "1", "1.0", "1.0.0.0", "01.0.0", "v1.0.0", "1.0.x")
    malformed.foreach { raw =>
      SchemaVersion.parse(raw) match {
        case Left(ValidationError.MalformedSchemaVersion(_)) => ()
        case other => fail("expected MalformedSchemaVersion for '" + raw + "', got " + other)
      }
    }
    SchemaVersion.parse(null) match {
      case Left(ValidationError.MalformedSchemaVersion(_)) => ()
      case other => fail("expected MalformedSchemaVersion for null, got " + other)
    }
  }

  test("json decoding rejects an unsupported schema version") {
    val decoded = JsonCodecs.decodeEither[SchemaVersion]("\"9.9.9\"")
    assert(decoded.isLeft, "unsupported schema version must not decode")
  }

  test("json round-trips the supported version as a bare string") {
    val json = JsonCodecs.encode(SchemaVersion.V1_0_0)
    assertEquals(json, "\"1.0.0\"")
    assertEquals(JsonCodecs.decodeEither[SchemaVersion](json), Right(SchemaVersion.V1_0_0))
  }

  test("equality is defined by the version string") {
    assertEquals(SchemaVersion.unsafe("1.0.0"), SchemaVersion.V1_0_0)
  }
}
