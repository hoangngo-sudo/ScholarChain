package dev.scholarchain.rag.runtime.source

import dev.scholarchain.storage.model.StorageValue

/** Tests for the NDJSON relation reader shared by the three read ports.
  *
  * The suite is deliberately about *distinguishability*: a missing relation, an empty relation and
  * a malformed line each produce a different typed failure, and an array or a null keeps its type
  * instead of being stringified or dropped.
  */
class NdjsonRelationReaderSpec extends munit.FunSuite {

  private val Relation = "researcher-metrics-all"

  private def readerOf(fixture: NdjsonFixture): NdjsonRelationReader =
    new NdjsonRelationReader(fixture.location)

  test("a missing relation is its own typed failure, not an empty result") {
    val fixture = NdjsonFixture.create()
    readerOf(fixture).read(Relation) match {
      case Left(RelationError.MissingRelation(relation, runId, version)) =>
        assertEquals(relation, Relation)
        assertEquals(runId, fixture.RunId)
        assertEquals(version, fixture.Version)
      case other => fail("expected a missing relation, got " + other.toString)
    }
  }

  test("an empty relation is distinguishable from a missing one") {
    val fixture = NdjsonFixture.create()
    fixture.writeEmpty(Relation)
    readerOf(fixture).read(Relation) match {
      case Left(RelationError.EmptyRelation(relation, _, _)) => assertEquals(relation, Relation)
      case other => fail("expected an empty relation, got " + other.toString)
    }
  }

  test("a malformed line names the object and the one-based line number") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(Relation, "{\"researcherId\":\"r1\"}\n{ this is not json }\n")
    readerOf(fixture).read(Relation) match {
      case Left(RelationError.MalformedLine(relation, file, line, _)) =>
        assertEquals(relation, Relation)
        assert(file.endsWith(".ndjson"), file)
        assertEquals(line, 2)
      case other => fail("expected a malformed line, got " + other.toString)
    }
  }

  test("a non-object line is refused rather than skipped") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(Relation, "[1,2,3]\n")
    readerOf(fixture).read(Relation) match {
      case Left(RelationError.MalformedLine(_, _, 1, detail)) =>
        assert(detail.contains("expected a JSON object"), detail)
      case other => fail("expected a malformed line, got " + other.toString)
    }
  }

  test("an array-typed column is preserved as an array, never stringified") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector("{\"researcherId\":\"r1\",\"maxCoauthorsWorkIdsResolvedOnly\":[\"w1\",\"w2\"]}")
    )
    val rows = readerOf(fixture).read(Relation).getOrElse(fail("expected rows"))
    assertEquals(rows.size, 1)
    assertEquals(rows.head.textList("maxCoauthorsWorkIdsResolvedOnly"), Some(Vector("w1", "w2")))
    assert(
      rows.head
        .get("maxCoauthorsWorkIdsResolvedOnly")
        .contains(
          StorageValue.TextList(Vector("w1", "w2"))
        )
    )
  }

  test("an array with a non-string element is refused, because it has no row value") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector("{\"researcherId\":\"r1\",\"tags\":[1,2]}"))
    readerOf(fixture).read(Relation) match {
      case Left(RelationError.MalformedLine(_, _, 1, detail)) =>
        assert(detail.contains("arrays must contain only strings"), detail)
      case other => fail("expected a malformed line, got " + other.toString)
    }
  }

  test("a JSON null is carried as a null value, not as empty text or zero") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector("{\"researcherId\":\"r1\",\"firstYear\":null}"))
    val rows = readerOf(fixture).read(Relation).getOrElse(fail("expected rows"))
    assertEquals(rows.head.get("firstYear"), Some(StorageValue.NullValue))
    assertEquals(rows.head.long("firstYear"), None)
  }

  test("numbers keep their integer or decimal shape") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector("{\"researcherId\":\"r1\",\"whole\":42,\"fractional\":2.5}"))
    val row = readerOf(fixture).read(Relation).getOrElse(fail("expected rows")).head
    assertEquals(row.long("whole"), Some(42L))
    assertEquals(row.double("fractional"), Some(2.5))
  }

  test("a nested object is carried as a record") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector("{\"researcherId\":\"r1\",\"window\":{\"start\":2015}}"))
    val row = readerOf(fixture).read(Relation).getOrElse(fail("expected rows")).head
    row.get("window") match {
      case Some(StorageValue.Record(fields)) =>
        assert(fields.exists { case (name, value) =>
          name == "start" && value == StorageValue.long(2015)
        })
      case other => fail("expected a record, got " + other.toString)
    }
  }

  test("a relation nested under the configured dataset segment is found by the primary listing") {
    val fixture = NdjsonFixture.create()
    val nested = "graph/" + fixture.Dataset + "/" + Relation + "/run=" + fixture.RunId +
      "/v=" + fixture.Version + "/part-00000-nested-c000.snappy.ndjson"
    val written = fixture.store.put(
      dev.scholarchain.storage.port.ObjectRef(fixture.Bucket, nested),
      "{\"researcherId\":\"r1\"}\n".getBytes(java.nio.charset.StandardCharsets.UTF_8),
      "application/x-ndjson"
    )
    assert(written.isRight, written.toString)
    val rows = readerOf(fixture).read(Relation).getOrElse(fail("expected rows"))
    assertEquals(rows.size, 1)
  }

  test("a sibling of another run or version is ignored") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector("{\"researcherId\":\"r1\"}"))
    val otherRun = "graph/" + Relation + "/run=run-2/v=" + fixture.Version +
      "/part-00000-other-c000.snappy.ndjson"
    val otherVersion = "graph/" + Relation + "/run=" + fixture.RunId + "/v=v9/" +
      "part-00000-other-c000.snappy.ndjson"
    Vector(otherRun, otherVersion).foreach { key =>
      val written = fixture.store.put(
        dev.scholarchain.storage.port.ObjectRef(fixture.Bucket, key),
        "{\"researcherId\":\"other\"}\n".getBytes(java.nio.charset.StandardCharsets.UTF_8),
        "application/x-ndjson"
      )
      assert(written.isRight, written.toString)
    }
    val rows = readerOf(fixture).read(Relation).getOrElse(fail("expected rows"))
    assertEquals(rows.map(row => row.text("researcherId")), Vector(Some("r1")))
  }

  test("the mutable version label latest is refused") {
    val fixture = NdjsonFixture.create()
    val location = fixture.location.copy(version = "latest")
    new NdjsonRelationReader(location).read(Relation) match {
      case Left(RelationError.InvalidLocation(detail)) =>
        assert(detail.contains("latest"), detail)
      case other => fail("expected an invalid location, got " + other.toString)
    }
  }
}
