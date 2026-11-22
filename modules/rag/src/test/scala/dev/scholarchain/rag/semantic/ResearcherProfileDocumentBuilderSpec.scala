package dev.scholarchain.rag.semantic

import dev.scholarchain.rag.runtime.source.NdjsonFixture

/** Tests for the exported-relations -> `researcher-profile-v1` builder.
  *
  * The fixtures mirror the columns `GraphExporter` writes for `semantic-researcher-profile`,
  * `researcher-nodes` (including the nullable `displayName`), `authored-edges`, `coauthored-with`,
  * and `researcher-metrics`. No AWS call and no Parquet reader is involved: the bytes travel
  * through the real `LocalBlobStore` and the real NDJSON reader.
  */
class ResearcherProfileDocumentBuilderSpec extends munit.FunSuite {

  private val aaa = "sch1:" + ("a" * 64)
  private val bbb = "sch1:" + ("b" * 64)
  private val ccc = "sch1:" + ("c" * 64)
  private val ddd = "sch1:" + ("d" * 64)

  private def profile(
      id: String,
      scope: String,
      status: String,
      works: Long,
      first: Option[Int],
      last: Option[Int]
  ): String =
    "{\"researcherId\":\"" + id + "\",\"identityScope\":\"" + scope +
      "\",\"identityStatus\":\"" + status + "\",\"workCount\":" + works +
      ",\"firstYear\":" + first.map(_.toString).getOrElse("null") +
      ",\"lastYear\":" + last.map(_.toString).getOrElse("null") + "}"

  private def node(id: String, status: String, name: Option[String]): String =
    "{\"identityId\":\"" + id + "\",\"identityStatus\":\"" + status + "\",\"displayName\":" +
      name.map(value => "\"" + value + "\"").getOrElse("null") + "}"

  private def edge(author: String, work: String, source: String): String =
    "{\"authorId\":\"" + author + "\",\"authorKind\":\"researcher\",\"workId\":\"" + work +
      "\",\"source\":\"" + source + "\"}"

  private def coauthor(left: String, right: String): String =
    "{\"pairKey\":\"" + left + "|" + right + "\",\"researcherA\":\"" + left +
      "\",\"researcherB\":\"" + right + "\",\"jointPublicationCount\":1}"

  private def metric(
      id: String,
      distinct: Long,
      maxTeam: Long,
      weighted: Long
  ): String =
    "{\"researcherId\":\"" + id + "\"," +
      "\"distinctCoauthorCountResolvedOnly\":" + distinct + "," +
      "\"distinctCoauthorCountIncludingProvisional\":" + distinct + "," +
      "\"maxCoauthorsOnOneWorkResolvedOnly\":" + maxTeam + "," +
      "\"maxCoauthorsOnOneWorkIncludingProvisional\":" + maxTeam + "," +
      "\"weightedDegreeResolvedOnly\":" + weighted + "," +
      "\"weightedDegreeIncludingProvisional\":" + weighted + "}"

  /** Writes the same five relations an `all` export carries. */
  private def fixture(): NdjsonFixture = {
    val created = NdjsonFixture.create()
    created.write(
      ResearcherProfileDocumentBuilder.ProfilesRelation,
      Vector(
        // A resolved identity appears in both scopes; only the resolved-only copy is chosen.
        profile(aaa, "resolved-only", "resolved", 3L, Some(2015), Some(2024)),
        profile(aaa, "including-provisional", "resolved", 3L, Some(2015), Some(2024)),
        // A provisional identity appears only under including-provisional, and is chosen there.
        profile(bbb, "including-provisional", "provisional", 1L, Some(2020), Some(2020)),
        // An isolated resolved identity with no edges and no coauthors.
        profile(ddd, "resolved-only", "resolved", 0L, None, None)
      )
    )
    created.write(
      ResearcherProfileDocumentBuilder.NodesRelation,
      Vector(
        node(aaa, "resolved", Some("Ada Lovelace")),
        node(bbb, "provisional", None),
        node(ccc, "resolved", Some("Grace Hopper")),
        node(ddd, "resolved", Some("Mary Somerville"))
      )
    )
    created.write(
      ResearcherProfileDocumentBuilder.AuthoredEdgesRelation,
      Vector(
        edge(aaa, "W2", "dblp"),
        edge(aaa, "W1", "openalex"),
        edge(ccc, "W3", "crossref")
      )
    )
    created.write(
      ResearcherProfileDocumentBuilder.CoauthorEdgesRelation,
      Vector(
        coauthor(aaa, ccc),
        coauthor(bbb, ccc)
      )
    )
    created.write(
      ResearcherProfileDocumentBuilder.MetricsRelation,
      Vector(
        metric(aaa, distinct = 1L, maxTeam = 2L, weighted = 3L),
        metric(ccc, distinct = 1L, maxTeam = 1L, weighted = 1L)
      )
    )
    created
  }

  test("a real exported shape maps to the expected ResearcherProfileInput fields") {
    val sources = readSources(fixture())
    val inputs = ResearcherProfileDocumentBuilder
      .inputs(sources)
      .fold(error => fail("build failed: " + error.message), identity)

    assertEquals(inputs.map(_.researcherId), Vector(aaa, bbb, ddd))

    val ada = inputs.head
    assertEquals(ada.displayName, "Ada Lovelace")
    assertEquals(ada.identityScope, "resolved-only")
    assertEquals(ada.publicationCount, Some(3L))
    assertEquals(ada.yearStart, Some(2015))
    assertEquals(ada.yearEnd, Some(2024))
    assertEquals(ada.evidenceWorkIds, Vector("W1", "W2"))
    assertEquals(ada.sourceDataset, "dblp, openalex")
    assertEquals(ada.coauthorNames, Vector("Grace Hopper"))
    assertEquals(ada.distinctCoauthorCount, Some(1L))
    // The fixture carries `maxCoauthorsOnOneWork*`, which counts coauthors, not team members. The
    // builder must not quote it as `maxTeamSize`.
    assertEquals(ada.maxTeamSize, None)
    assertEquals(ada.weightedDegree, Some(3.0))
    assertEquals(ada.componentId, None)

    // The provisional identity is chosen from including-provisional and has no metrics row.
    val provisional = inputs(1)
    assertEquals(provisional.identityScope, "including-provisional")
    assertEquals(provisional.publicationCount, Some(1L))
    assertEquals(provisional.distinctCoauthorCount, None)
    assertEquals(provisional.maxTeamSize, None)
    assertEquals(provisional.weightedDegree, None)
  }

  test("one document per identity even though a resolved identity has two scoped rows") {
    val documents = ResearcherProfileDocumentBuilder
      .fromLocation(fixture().location)
      .fold(error => fail("build failed: " + error.message), identity)
    assertEquals(documents.size, 3)
    assertEquals(documents.map(_.entityId), Vector(aaa, bbb, ddd))
    assertEquals(documents.map(_.entityId).distinct.size, documents.size)
  }

  test("the entity id and schema are the expected Researcher kind values") {
    val document = ResearcherProfileDocumentBuilder
      .fromLocation(fixture().location)
      .fold(error => fail("build failed: " + error.message), identity)
      .head
    assertEquals(SemanticEntityKind.Researcher.primaryIdAttribute, "researcherId")
    assert(document.kind == SemanticEntityKind.Researcher, document.kind.toString)
    assertEquals(document.entityId, aaa)
    assertEquals(document.index, "researcher-profile-v1")
    assertEquals(document.documentType, "researcher-profile")
    assert(document.matchesDeclaredSchema)
    assertEquals(document.textHash.length, 64)
  }

  test("a null displayName is an omission, never the identity id as a placeholder") {
    val document = ResearcherProfileDocumentBuilder
      .fromLocation(fixture().location)
      .fold(error => fail("build failed: " + error.message), identity)
      .find(_.entityId == bbb)
      .getOrElse(fail("expected the provisional document"))

    assert(
      !document.body.linesIterator.exists(_.startsWith("Name:")),
      "an unnamed profile must not render a Name line: " + document.body
    )
    assert(!document.title.contains(bbb), document.title)
    // The body necessarily carries the id on the provenance line "Researcher id:", so the
    // no-placeholder assertion is scoped to the name/title, which is where a name is claimed.
    assert(!document.body.contains("Name: " + bbb), document.body)
  }

  test("absent topics, institutions, coauthors and evidence are not fabricated") {
    val document = ResearcherProfileDocumentBuilder
      .fromLocation(fixture().location)
      .fold(error => fail("build failed: " + error.message), identity)
      .find(_.entityId == ddd)
      .getOrElse(fail("expected the isolated document"))

    assert(document.body.contains("Topics: none recorded"), document.body)
    assert(document.body.contains("Institutions: none recorded"), document.body)
    assert(document.body.contains("Coauthors: none recorded"), document.body)
    assert(document.body.contains("Evidence works: none recorded"), document.body)
    assert(!document.body.contains("null"), document.body)
  }

  test("a missing required relation is a typed error, not an empty document set") {
    val created = fixture()
    val location = created.location
    // Remove every relation by pointing at a run that was never written.
    val absent = location.copy(runId = "never-written")
    ResearcherProfileDocumentBuilder.fromLocation(absent) match {
      case Left(ResearcherBuildError.MissingRelation(relation, _)) =>
        assertEquals(relation, ResearcherProfileDocumentBuilder.ProfilesRelation)
      case other => fail("expected a missing relation, got " + other.toString)
    }
  }

  test("an empty profile relation is a typed empty input, distinguishable from success") {
    val created = NdjsonFixture.create()
    created.write(ResearcherProfileDocumentBuilder.ProfilesRelation, Vector.empty)
    created.write(ResearcherProfileDocumentBuilder.NodesRelation, Vector.empty)
    created.write(ResearcherProfileDocumentBuilder.AuthoredEdgesRelation, Vector.empty)
    created.write(ResearcherProfileDocumentBuilder.CoauthorEdgesRelation, Vector.empty)
    created.write(ResearcherProfileDocumentBuilder.MetricsRelation, Vector.empty)

    ResearcherProfileDocumentBuilder.fromLocation(created.location) match {
      case Left(ResearcherBuildError.EmptyInput(_)) => ()
      case other => fail("expected an empty input, got " + other.toString)
    }
  }

  private def readSources(
      fixture: NdjsonFixture
  ): ResearcherProfileDocumentBuilder.Sources = {
    val reader = new dev.scholarchain.rag.runtime.source.NdjsonRelationReader(fixture.location)
    def rows(relation: String): Vector[dev.scholarchain.storage.model.Row] =
      reader.read(relation).fold(error => fail(error.message), identity)
    ResearcherProfileDocumentBuilder.Sources(
      profiles = rows(ResearcherProfileDocumentBuilder.ProfilesRelation),
      nodes = rows(ResearcherProfileDocumentBuilder.NodesRelation),
      authoredEdges = rows(ResearcherProfileDocumentBuilder.AuthoredEdgesRelation),
      coauthorEdges = rows(ResearcherProfileDocumentBuilder.CoauthorEdgesRelation),
      metrics = rows(ResearcherProfileDocumentBuilder.MetricsRelation)
    )
  }

  test("relation names are the exported table names the live read stores use") {
    // Spark's load manifest names every exported table with its identity scope
    // (`researcher-nodes-all`, `semantic-researcher-profile-all`, ...), and the runtime stores read
    // those names. The builder used the bare names, which no export contains, so ingestion over
    // a real upload failed with "relation 'semantic-researcher-profile' is missing"
    // (docs/agent-runs/phase-15/vector-ingestion.md).
    assertEquals(
      ResearcherProfileDocumentBuilder.NodesRelation,
      dev.scholarchain.rag.runtime.identity.NdjsonResearcherDirectory.ResearcherNodesRelation
    )
    assertEquals(
      ResearcherProfileDocumentBuilder.MetricsRelation,
      dev.scholarchain.rag.runtime.metrics.NdjsonMetricStore.ResearcherMetricsRelation
    )
    assertEquals(
      ResearcherProfileDocumentBuilder.ProfilesRelation,
      "semantic-researcher-profile-all"
    )
    assertEquals(ResearcherProfileDocumentBuilder.AuthoredEdgesRelation, "authored-edges-all")
    assertEquals(ResearcherProfileDocumentBuilder.CoauthorEdgesRelation, "coauthored-with-all")
  }
}
