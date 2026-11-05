package dev.scholarchain.storage.demo

import dev.scholarchain.storage.fake.InMemoryGraphStore
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.VertexSpec

/** State-level idempotency for the in-memory graph fake.
  *
  * The shared `GraphStoreContract` can only compare reported counts, so these tests additionally
  * read the fake's stored state. They prove a reload does not duplicate a vertex or an edge, rather
  * than only proving two reported outcomes are equal.
  */
class InMemoryGraphStoreSpec extends munit.FunSuite {

  private val a = "sch1:" + ("a" * 64)
  private val b = "sch1:" + ("b" * 64)
  private val edge = "sch1:" + ("e" * 64)

  private val vertexSpec = VertexSpec("Researcher", "identityId", Vector("identityStatus"))

  private val edgeSpec =
    EdgeSpec("COAUTHORED_WITH", "pairKey", "researcherA", "researcherB", Vector.empty)

  private def vertex(id: String): Row =
    Row.of("identityId" -> StorageValue.Text(id), "identityStatus" -> StorageValue.Text("resolved"))

  private val edgeRow: Row = Row.of(
    "pairKey" -> StorageValue.Text(edge),
    "researcherA" -> StorageValue.Text(a),
    "researcherB" -> StorageValue.Text(b)
  )

  test("reloading the same vertices does not duplicate stored nodes") {
    val store = new InMemoryGraphStore
    store.loadVertices(vertexSpec, Vector(vertex(a), vertex(b)), "graph/v.csv")
    store.loadVertices(vertexSpec, Vector(vertex(a), vertex(b)), "graph/v.csv")
    assertEquals(store.vertexCount, 2)
  }

  test("reloading the same edge does not duplicate the stored edge") {
    val store = new InMemoryGraphStore
    store.loadEdges(edgeSpec, Vector(edgeRow), "graph/e.csv")
    store.loadEdges(edgeSpec, Vector(edgeRow), "graph/e.csv")
    assertEquals(store.edgeCount, 1)
  }
}
