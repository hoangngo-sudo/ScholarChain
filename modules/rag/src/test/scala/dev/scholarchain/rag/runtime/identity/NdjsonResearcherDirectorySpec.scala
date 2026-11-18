package dev.scholarchain.rag.runtime.identity

import dev.scholarchain.rag.runtime.source.NdjsonFixture
import dev.scholarchain.rag.runtime.source.RelationError

/** Tests for the NDJSON-backed researcher directory.
  *
  * The fixtures carry the identity columns the export writes. Two of them also carry `displayName`
  * and `aliases`, which the shipped `researcher-nodes` relation does **not** carry: the suite
  * proves both that the directory uses a recorded name when one exists and that it invents none
  * when none is recorded.
  */
class NdjsonResearcherDirectorySpec extends munit.FunSuite {

  private val Relation = "researcher-nodes-all"

  private def row(
      id: String,
      status: String,
      extras: Vector[String]
  ): String = {
    val base = "{\"identityId\":\"" + id + "\",\"identityStatus\":\"" + status +
      "\",\"clusterId\":\"cluster-1\",\"memberCount\":2," +
      "\"memberMentionIds\":[\"mention-1\",\"mention-2\"]," +
      "\"clusterPolicyVersion\":\"phase-05-policy\",\"windowStartYear\":2015," +
      "\"windowEndYear\":2024"
    val tail = if (extras.isEmpty) "" else "," + extras.mkString(",")
    base + tail + "}"
  }

  private def named(id: String, name: String, aliases: Vector[String]): String = {
    val aliasJson = aliases.map(alias => "\"" + alias + "\"").mkString("[", ",", "]")
    row(
      id,
      "resolved",
      Vector("\"displayName\":\"" + name + "\"", "\"aliases\":" + aliasJson)
    )
  }

  private def nameless(id: String): String = row(id, "resolved", Vector.empty)

  test("a recorded display name and alias resolve to the canonical identity") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(
        named("sch1:aaa", "Ada Lovelace", Vector("A. Lovelace", "Ada King")),
        named("sch1:bbb", "Grace Hopper", Vector.empty)
      )
    )
    val directory = new NdjsonResearcherDirectory(fixture.location)

    assertEquals(directory.loadResult.map(_.size), Right(2))
    // Display name, an alias, and a reordered form all normalise to the same key.
    assertEquals(
      directory.findByNormalizedName("Ada Lovelace").map(_.canonicalId),
      Vector("sch1:aaa")
    )
    assertEquals(
      directory.findByNormalizedName("A. Lovelace").map(_.canonicalId),
      Vector("sch1:aaa")
    )
    assertEquals(
      directory.findByNormalizedName("Lovelace, Ada").map(_.canonicalId),
      Vector("sch1:aaa")
    )
    assertEquals(directory.findById("sch1:bbb").map(_.displayName), Some("Grace Hopper"))
    assertEquals(directory.all.map(_.canonicalId), Vector("sch1:aaa", "sch1:bbb"))
  }

  test("an array-typed alias column is preserved as a list of aliases") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(named("sch1:aaa", "Ada Lovelace", Vector("A. Lovelace", "Ada King")))
    )
    val researcher = new NdjsonResearcherDirectory(fixture.location).all.head
    assertEquals(researcher.aliases, Vector("A. Lovelace", "Ada King"))
  }

  test("a missing relation is a typed failure and yields no researchers") {
    val fixture = NdjsonFixture.create()
    val directory = new NdjsonResearcherDirectory(fixture.location)
    directory.loadResult match {
      case Left(RelationError.MissingRelation(relation, _, _)) => assertEquals(relation, Relation)
      case other => fail("expected a missing relation, got " + other.toString)
    }
    assertEquals(directory.all, Vector.empty)
    assertEquals(directory.findById("sch1:aaa"), None)
    assertEquals(directory.findByNormalizedName("Ada Lovelace"), Vector.empty)
  }

  test("a malformed line is a typed failure and yields no partial directory") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(Relation, "{\"identityId\":\"sch1:aaa\"}\nnot-json\n")
    val directory = new NdjsonResearcherDirectory(fixture.location)
    directory.loadResult match {
      case Left(RelationError.MalformedLine(_, _, 2, _)) => ()
      case other => fail("expected a malformed line, got " + other.toString)
    }
    assertEquals(directory.all, Vector.empty)
  }

  test("a null display name is a recorded absence: the id resolves, no name does") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(
        "{\"identityId\":\"sch1:aaa\",\"identityStatus\":\"resolved\",\"displayName\":null,\"aliases\":null,\"windowStartYear\":2015,\"windowEndYear\":2024}"
      )
    )
    val directory = new NdjsonResearcherDirectory(fixture.location)
    assertEquals(directory.findById("sch1:aaa").map(_.displayName), Some(""))
    assertEquals(directory.findById("sch1:aaa").map(_.aliases), Some(Vector.empty))
    assertEquals(directory.findByNormalizedName("Ada Lovelace"), Vector.empty)
  }

  test("the shipped schema, which records no name, is not given an invented one") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(nameless("sch1:aaa")))
    val directory = new NdjsonResearcherDirectory(fixture.location)
    val researcher = directory.findById("sch1:aaa").getOrElse(fail("expected the identity"))
    assertEquals(researcher.displayName, "")
    assertEquals(researcher.aliases, Vector.empty)
    assertEquals(researcher.identityScope, DirectoryResearcher.ResolvedOnly)
    assertEquals(directory.findByNormalizedName("Ada Lovelace"), Vector.empty)
  }

  test("a provisional node is scoped including-provisional, never resolved-only") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(
        row(
          "sch1:ccc",
          "provisional",
          Vector.empty
        )
      )
    )
    val researcher =
      new NdjsonResearcherDirectory(fixture.location)
        .findById("sch1:ccc")
        .getOrElse(
          fail("expected the provisional identity")
        )
    assertEquals(researcher.identityScope, DirectoryResearcher.IncludingProvisional)
  }

  test("an unknown identity status is refused rather than guessed") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(
      Relation,
      "{\"identityId\":\"sch1:aaa\",\"identityStatus\":\"maybe\",\"windowStartYear\":2015,\"windowEndYear\":2024}\n"
    )
    new NdjsonResearcherDirectory(fixture.location).loadResult match {
      case Left(RelationError.MalformedRow(_, 0, detail)) =>
        assert(detail.contains("identityStatus"), detail)
      case other => fail("expected a malformed row, got " + other.toString)
    }
  }
}
