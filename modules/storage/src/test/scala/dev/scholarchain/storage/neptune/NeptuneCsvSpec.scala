package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue

class NeptuneCsvSpec extends munit.FunSuite {

  private val a = "sch1:" + ("a" * 64)
  private val b = "sch1:" + ("b" * 64)
  private val edge = "sch1:" + ("e" * 64)
  private val w1 = "sch1:" + ("1" * 64)
  private val w2 = "sch1:" + ("2" * 64)

  private def coauthorRow: Row =
    Row.of(
      "pairKey" -> StorageValue.Text(edge),
      "researcherA" -> StorageValue.Text(a),
      "researcherB" -> StorageValue.Text(b),
      "identityProvenance" -> StorageValue.Text("resolved"),
      "jointPublicationCount" -> StorageValue.Number(BigDecimal(2)),
      "firstCollaborationYear" -> StorageValue.Number(BigDecimal(2019)),
      "lastCollaborationYear" -> StorageValue.Number(BigDecimal(2021)),
      "evidenceWorkIds" -> StorageValue.TextList(Vector(w1, w2)),
      "evidenceSnapshotIds" -> StorageValue.TextList(Vector("snap-1")),
      "evidenceTruncated" -> StorageValue.Bool(false),
      "observationCount" -> StorageValue.Number(BigDecimal(3)),
      "windowStartYear" -> StorageValue.Number(BigDecimal(1900)),
      "windowEndYear" -> StorageValue.Number(BigDecimal(2026))
    )

  test("a valid coauthor edge builds the Neptune edge header and row") {
    val result = NeptuneCsv.edges(Vector(coauthorRow), NeptuneSchema.CoauthorEdge)
    assert(result.isRight, result.toString)
    val built = result.toOption.get
    assertEquals(built.accepted, 1L)
    assertEquals(built.rejected, Vector.empty)
    val lines = built.csv.split("\n").toVector
    assertEquals(
      lines.head,
      "~id,~from,~to,~label,jointPublicationCount,firstCollaborationYear," +
        "lastCollaborationYear,identityProvenance,windowStartYear,windowEndYear," +
        "evidenceWorkIds,evidenceSnapshotIds,evidenceTruncated,observationCount"
    )
    assert(lines(1).startsWith(edge + "," + a + "," + b + ",COAUTHORED_WITH,2,2019,2021"))
    assert(lines(1).contains(w1 + ";" + w2))
  }

  test("an edge whose evidence list is missing is rejected") {
    val row = Row(coauthorRow.fields.filterNot(_._1 == "evidenceWorkIds"))
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.CoauthorEdge).toOption.get
    assertEquals(built.accepted, 0L)
    assertEquals(built.rejected.size, 1)
    assert(built.rejected.head.reason.contains("evidenceWorkIds"))
  }

  test("an edge whose evidence contains a non-stable id is rejected") {
    val row = Row.of(
      coauthorRow.fields.map { case (name, value) =>
        if (name == "evidenceWorkIds")
          name -> (StorageValue.TextList(Vector("not-an-id")): StorageValue)
        else name -> value
      }: _*
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.CoauthorEdge).toOption.get
    assertEquals(built.accepted, 0L)
    assert(built.rejected.head.reason.contains("non-stable id"))
  }

  test("an edge endpoint that is not a stable id is rejected") {
    val row = Row.of(
      coauthorRow.fields.map { case (name, value) =>
        if (name == "researcherA") name -> (StorageValue.Text("researcherA"): StorageValue)
        else name -> value
      }: _*
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.CoauthorEdge).toOption.get
    assertEquals(built.accepted, 0L)
    assert(built.rejected.head.reason.contains("stable id"))
  }

  test("a valid researcher vertex builds the Neptune vertex header and row") {
    val row = Row.of(
      "identityId" -> StorageValue.Text(a),
      "identityStatus" -> StorageValue.Text("resolved"),
      "clusterId" -> StorageValue.Text("c1"),
      "memberCount" -> StorageValue.Number(BigDecimal(1)),
      "clusterPolicyVersion" -> StorageValue.Text("p1"),
      "windowStartYear" -> StorageValue.Number(BigDecimal(1900)),
      "windowEndYear" -> StorageValue.Number(BigDecimal(2026))
    )
    val built = NeptuneCsv.vertices(Vector(row), NeptuneSchema.ResearcherNode).toOption.get
    assertEquals(built.accepted, 1L)
    val lines = built.csv.split("\n").toVector
    assertEquals(
      lines.head,
      "~id,~label,identityStatus,clusterId,memberCount,clusterPolicyVersion,windowStartYear,windowEndYear"
    )
    assert(lines(1).startsWith(a + ",Researcher,resolved,c1,1"))
  }

  test("a vertex whose id is not a stable id is rejected") {
    val row = Row.of(
      "identityId" -> StorageValue.Text("abc"),
      "identityStatus" -> StorageValue.Text("resolved")
    )
    val built = NeptuneCsv.vertices(Vector(row), NeptuneSchema.ResearcherNode).toOption.get
    assertEquals(built.accepted, 0L)
    assertEquals(built.rejected.size, 1)
  }

  private val requiredVertexLabels: Vector[String] =
    Vector("Researcher", "Work", "Venue", "Institution", "Topic", "SourceRecord")

  private val requiredEdgeTypes: Vector[String] =
    Vector(
      "AUTHORED",
      "COAUTHORED_WITH",
      "PUBLISHED_IN",
      "AFFILIATED_WITH",
      "HAS_TOPIC",
      "RESOLVES_TO",
      "DERIVED_FROM",
      "SUPPORTED_BY"
    )

  test("the schema defines exactly six vertex labels including SourceRecord") {
    val labels = NeptuneSchema.AllVertexSpecs.map(_.label)
    assertEquals(labels.size, 6)
    assertEquals(labels, requiredVertexLabels)
    assertEquals(labels.toSet.size, 6)
    assertEquals(StorageNames.NeptuneVertexLabels, requiredVertexLabels)
  }

  test("the five original vertex labels are unchanged in name and order") {
    assertEquals(
      NeptuneSchema.AllVertexSpecs.take(5).map(_.label),
      Vector("Researcher", "Work", "Venue", "Institution", "Topic")
    )
  }

  test("the schema defines exactly the assignment's eight relationship types, in order") {
    assert(NeptuneSchema.definesAllRequiredTypes)
    assertEquals(NeptuneSchema.AllEdgeSpecs.size, 8)
    assertEquals(NeptuneSchema.AllEdgeSpecs.map(_.relType), requiredEdgeTypes)
    assertEquals(StorageNames.NeptuneRelationshipTypes, requiredEdgeTypes)
  }

  test("SourceRecord is a stable-id vertex that carries the raw provenance") {
    val spec = NeptuneSchema.SourceRecordNode
    assertEquals(spec.label, "SourceRecord")
    assertEquals(spec.idColumn, "sourceRecordVertexId")
    assertEquals(spec.properties, Vector("source", "sourceRecordId", "ingestedRunId"))
    assertEquals(spec.requiredNonEmpty, Vector("source", "sourceRecordId"))
  }

  test("DERIVED_FROM targets the SourceRecord vertex id and no longer exempts its endpoint") {
    val spec = NeptuneSchema.DerivedFromEdge
    assertEquals(spec.relType, "DERIVED_FROM")
    assertEquals(spec.properties, Vector("source", "transformVersion"))
    assertEquals(spec.toColumn, "sourceRecordVertexId")
    assertEquals(spec.toColumn, NeptuneSchema.SourceRecordNode.idColumn)
    assert(
      spec.opaqueEndpointColumns.isEmpty,
      "DERIVED_FROM must not exempt an endpoint from stable-id validation"
    )
  }

  test("DERIVED_FROM accepts a stable SourceRecord id as ~to") {
    val sourceRecordVertex = "sch1:" + ("f" * 64)
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "derivedId" -> StorageValue.Text(a),
      "sourceRecordVertexId" -> StorageValue.Text(sourceRecordVertex),
      "source" -> StorageValue.Text("dblp"),
      "transformVersion" -> StorageValue.Text("v1")
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(built.accepted, 1L)
    assertEquals(built.rejected, Vector.empty)
    // `~to` must be the stable SourceRecord vertex id, not the raw upstream key.
    assertEquals(built.csv.split("\n").toVector(1).split(",")(2), sourceRecordVertex)
  }

  test("a spec without an opaque endpoint still rejects a non-stable endpoint") {
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "workId" -> StorageValue.Text(a),
      "venueId" -> StorageValue.Text("not-a-stable-id"),
      "source" -> StorageValue.Text("dblp")
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.PublishedInEdge).toOption.get
    assertEquals(built.accepted, 0L)
    assert(built.rejected.head.reason.contains("stable id"))
  }

  test("DERIVED_FROM rejects a missing or blank target endpoint") {
    val base = Vector(
      "edgeId" -> (StorageValue.Text(edge): StorageValue),
      "derivedId" -> (StorageValue.Text(a): StorageValue),
      "source" -> (StorageValue.Text("dblp"): StorageValue),
      "transformVersion" -> (StorageValue.Text("v1"): StorageValue)
    )
    val missing = Row(base)
    val blank = Row(base :+ ("sourceRecordVertexId" -> (StorageValue.Text(""): StorageValue)))

    val builtMissing =
      NeptuneCsv.edges(Vector(missing), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(builtMissing.accepted, 0L)
    assertEquals(builtMissing.rejected.size, 1)
    assert(builtMissing.rejected.head.reason.contains("sourceRecordVertexId"))

    val builtBlank = NeptuneCsv.edges(Vector(blank), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(builtBlank.accepted, 0L)
    assert(builtBlank.rejected.head.reason.contains("sourceRecordVertexId"))
  }

  test("DERIVED_FROM rejects a raw upstream key used as the target endpoint") {
    // Option C1 removed the opaque exemption: the upstream key is a SourceRecord property, not
    // an id, so writing it as `~to` must be rejected rather than producing a dangling edge.
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "derivedId" -> StorageValue.Text(a),
      "sourceRecordVertexId" -> StorageValue.Text("dblp:conf/example/paper"),
      "source" -> StorageValue.Text("dblp"),
      "transformVersion" -> StorageValue.Text("v1")
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(built.accepted, 0L)
    assertEquals(built.rejected.size, 1)
    assert(built.rejected.head.reason.contains("stable id"), built.rejected.head.reason)
    // No data row may be written; the CSV holds only the header.
    assertEquals(built.csv.split("\n").toVector.size, 1, built.csv)
  }

  test("DERIVED_FROM rejects a list-valued or whitespace-only target endpoint") {
    def rowFor(sourceRecordVertexId: StorageValue): Row =
      Row(
        Vector(
          "edgeId" -> (StorageValue.Text(edge): StorageValue),
          "derivedId" -> (StorageValue.Text(a): StorageValue),
          "source" -> (StorageValue.Text("dblp"): StorageValue),
          "transformVersion" -> (StorageValue.Text("v1"): StorageValue),
          "sourceRecordVertexId" -> sourceRecordVertexId
        )
      )

    val cases = Vector[StorageValue](
      StorageValue.TextList(Vector("")),
      StorageValue.TextList(Vector("   ")),
      StorageValue.TextList(Vector.empty),
      StorageValue.Text("   "),
      StorageValue.NullValue
    )
    cases.foreach { value =>
      val built =
        NeptuneCsv.edges(Vector(rowFor(value)), NeptuneSchema.DerivedFromEdge).toOption.get
      assertEquals(built.accepted, 0L, "value should be rejected: " + value.toString)
      assertEquals(built.rejected.size, 1, "value should be rejected: " + value.toString)
      assert(
        built.rejected.head.reason.contains("sourceRecordVertexId"),
        "reason should name the column: " + built.rejected.head.reason
      )
      assertEquals(
        built.csv.split("\n").toVector.size,
        1,
        "no edge row may be written: " + built.csv
      )
    }
  }

  test("an opaque exemption that names a non-endpoint column rejects every row") {
    val spec = NeptuneSchema.DerivedFromEdge.copy(opaqueEndpointColumns = Vector("edgeId"))
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "derivedId" -> StorageValue.Text(a),
      "sourceRecordVertexId" -> StorageValue.Text("sch1:" + ("f" * 64)),
      "source" -> StorageValue.Text("dblp"),
      "transformVersion" -> StorageValue.Text("v1")
    )
    val built = NeptuneCsv.edges(Vector(row), spec).toOption.get
    assertEquals(built.accepted, 0L)
    assertEquals(built.rejected.size, 1)
    assert(built.rejected.head.reason.contains("non-endpoint"), built.rejected.head.reason)
  }
}
