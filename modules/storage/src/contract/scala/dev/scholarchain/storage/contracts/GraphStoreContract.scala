package dev.scholarchain.storage.contracts

import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.GraphStore
import dev.scholarchain.storage.port.VertexSpec

/** The behaviour every [[GraphStore]] must satisfy. */
abstract class GraphStoreContract(suiteName: String, newStore: () => GraphStore)
    extends munit.FunSuite {

  private val a = "sch1:" + ("a" * 64)
  private val b = "sch1:" + ("b" * 64)
  private val edge = "sch1:" + ("e" * 64)

  private val vertexSpec =
    VertexSpec("Researcher", "identityId", Vector("identityStatus"), Vector("identityStatus"))

  private val edgeSpec = EdgeSpec(
    "COAUTHORED_WITH",
    "pairKey",
    "researcherA",
    "researcherB",
    Vector("jointPublicationCount"),
    Vector("jointPublicationCount"),
    stableIdColumns = Vector("pairKey", "researcherA", "researcherB")
  )

  private def vertices: Vector[Row] = Vector(
    Row.of("identityId" -> StorageValue.Text(a), "identityStatus" -> StorageValue.Text("resolved")),
    Row.of("identityId" -> StorageValue.Text(b), "identityStatus" -> StorageValue.Text("resolved"))
  )

  private def edges: Vector[Row] = Vector(
    Row.of(
      "pairKey" -> StorageValue.Text(edge),
      "researcherA" -> StorageValue.Text(a),
      "researcherB" -> StorageValue.Text(b),
      "jointPublicationCount" -> StorageValue.Number(BigDecimal(1))
    )
  )

  test("the store reports itself read-only") {
    assert(newStore().readOnly, suiteName + " must be read-only")
  }

  test("loadVertices reconciles offered, accepted and rejected") {
    val store = newStore()
    val outcome = store.loadVertices(vertexSpec, vertices, "graph/vertices.csv")
    assert(outcome.isRight, outcome.toString)
    val result = outcome.toOption.get
    assertEquals(result.rowsOffered, 2L)
    assertEquals(result.accepted, 2L)
    assert(result.isReconciled)
  }

  test("loadEdges is idempotent: the same rows twice yield the same outcome") {
    val store = newStore()
    val first = store.loadEdges(edgeSpec, edges, "graph/edges.csv")
    val second = store.loadEdges(edgeSpec, edges, "graph/edges.csv")
    assertEquals(
      first.map(r => (r.label, r.accepted, r.artifactKey)),
      second.map(r => (r.label, r.accepted, r.artifactKey))
    )
  }

  test("a row without its identifier is rejected, not accepted with a blank id") {
    val store = newStore()
    val bad = Vector(Row.of("identityStatus" -> StorageValue.Text("resolved")))
    val result = store.loadVertices(vertexSpec, bad, "graph/bad.csv").toOption.get
    assertEquals(result.accepted, 0L)
    assertEquals(result.rejected.size, 1)
    assert(result.isReconciled)
  }

  test("query binds parameters rather than interpolating them") {
    val store = newStore()
    val result = store.query(
      "MATCH (r:Researcher {identityId: $id}) RETURN r",
      Map("id" -> StorageValue.Text(a), "limit" -> StorageValue.Number(BigDecimal(5)))
    )
    assert(result.isRight, result.toString)
    val rowCount = result.toOption.get.head.long("paramCount")
    assertEquals(rowCount, Some(2L))
  }
}
