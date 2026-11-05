package dev.scholarchain.storage.neptune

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

  test("the schema defines exactly the assignment's eight relationship types") {
    assert(NeptuneSchema.definesAllRequiredTypes)
    assertEquals(NeptuneSchema.AllEdgeSpecs.size, 8)
    assertEquals(NeptuneSchema.AllVertexSpecs.size, 5)
  }

  test("DERIVED_FROM accepts a raw sourceRecordId as an explicitly opaque endpoint") {
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "derivedId" -> StorageValue.Text(a),
      "sourceRecordId" -> StorageValue.Text("dblp:conf/example/paper"),
      "source" -> StorageValue.Text("dblp"),
      "transformVersion" -> StorageValue.Text("v1")
    )
    val built = NeptuneCsv.edges(Vector(row), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(built.accepted, 1L)
    assertEquals(built.rejected, Vector.empty)
    // The raw reference itself must reach the `~to` cell; "not rejected" is not enough.
    assertEquals(built.csv.split("\n").toVector(1).split(",")(2), "dblp:conf/example/paper")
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

  test("DERIVED_FROM rejects a missing or blank opaque sourceRecordId") {
    val base = Vector(
      "edgeId" -> (StorageValue.Text(edge): StorageValue),
      "derivedId" -> (StorageValue.Text(a): StorageValue),
      "source" -> (StorageValue.Text("dblp"): StorageValue),
      "transformVersion" -> (StorageValue.Text("v1"): StorageValue)
    )
    val missing = Row(base)
    val blank = Row(base :+ ("sourceRecordId" -> (StorageValue.Text(""): StorageValue)))

    val builtMissing =
      NeptuneCsv.edges(Vector(missing), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(builtMissing.accepted, 0L)
    assertEquals(builtMissing.rejected.size, 1)
    assert(builtMissing.rejected.head.reason.contains("sourceRecordId"))

    val builtBlank = NeptuneCsv.edges(Vector(blank), NeptuneSchema.DerivedFromEdge).toOption.get
    assertEquals(builtBlank.accepted, 0L)
    assert(builtBlank.rejected.head.reason.contains("sourceRecordId"))
  }

  test("DERIVED_FROM rejects a list-valued or whitespace-only opaque sourceRecordId") {
    def rowFor(sourceRecordId: StorageValue): Row =
      Row(
        Vector(
          "edgeId" -> (StorageValue.Text(edge): StorageValue),
          "derivedId" -> (StorageValue.Text(a): StorageValue),
          "source" -> (StorageValue.Text("dblp"): StorageValue),
          "transformVersion" -> (StorageValue.Text("v1"): StorageValue),
          "sourceRecordId" -> sourceRecordId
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
        built.rejected.head.reason.contains("sourceRecordId"),
        "reason should name the column: " + built.rejected.head.reason
      )
      // The CSV ends with a trailing newline, so "no data row" means exactly one line: the header.
      assertEquals(
        built.csv.split("\n").toVector.size,
        1,
        "no edge row may be written: " + built.csv
      )
    }

    // A single-element list has no blank member, so it must fail on shape rather than on presence.
    val single = NeptuneCsv
      .edges(
        Vector(rowFor(StorageValue.TextList(Vector("dblp:conf/example/paper")))),
        NeptuneSchema.DerivedFromEdge
      )
      .toOption
      .get
    assertEquals(single.accepted, 0L)
    assert(single.rejected.head.reason.contains("single value"), single.rejected.head.reason)
  }

  test("an opaque exemption that names a non-endpoint column rejects every row") {
    val spec = NeptuneSchema.DerivedFromEdge.copy(opaqueEndpointColumns = Vector("edgeId"))
    val row = Row.of(
      "edgeId" -> StorageValue.Text(edge),
      "derivedId" -> StorageValue.Text(a),
      "sourceRecordId" -> StorageValue.Text("dblp:conf/example/paper"),
      "source" -> StorageValue.Text("dblp"),
      "transformVersion" -> StorageValue.Text("v1")
    )
    val built = NeptuneCsv.edges(Vector(row), spec).toOption.get
    assertEquals(built.accepted, 0L)
    assertEquals(built.rejected.size, 1)
    assert(built.rejected.head.reason.contains("non-endpoint"), built.rejected.head.reason)
  }
}
