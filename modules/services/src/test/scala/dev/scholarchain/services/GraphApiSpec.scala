package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{GraphNeighborhoodView, GraphNodeView}
import dev.scholarchain.services.runtime.LocalRuntime

class GraphApiSpec extends munit.FunSuite {

  test("a known node reports its name and observed degree") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.request("GET", "/v1/graph/nodes/" + LocalRuntime.AdaId)
      assertEquals(response.status, 200, response.body)
      val node = kit.json[GraphNodeView](response)
      assertEquals(node.nodeId, LocalRuntime.AdaId)
      assertEquals(node.displayName, Some("Ada Lovelace"))
      assertEquals(node.degree, 2)
    } finally kit.close()
  }

  test("neighbours are bounded, named and cursorable") {
    val kit = ServiceFixture.realKit()
    try {
      val first = kit.request(
        "GET",
        "/v1/graph/nodes/" + LocalRuntime.AdaId + "/neighbors",
        query = Map("limit" -> Vector("1"))
      )
      assertEquals(first.status, 200, first.body)
      val page = kit.json[GraphNeighborhoodView](first)
      assertEquals(page.nodeId, LocalRuntime.AdaId)
      assertEquals(page.edges.size, 1)
      assertEquals(page.depth, 1)
      assert(page.nextCursor.isDefined)
      assert(page.requestId.startsWith("req-"))
      assert(page.nodes.exists(_.nodeId == LocalRuntime.AdaId))
      assertEquals(page.edgeTypes, Vector("COAUTHORED_WITH"))

      val second = kit.request(
        "GET",
        "/v1/graph/nodes/" + LocalRuntime.AdaId + "/neighbors",
        query = Map("limit" -> Vector("1"), "cursor" -> Vector(page.nextCursor.getOrElse("")))
      )
      assertEquals(second.status, 200, second.body)
      val next = kit.json[GraphNeighborhoodView](second)
      assertEquals(next.edges.size, 1)
      assertNotEquals(next.edges.head.toId, page.edges.head.toId)
      assertEquals(next.nextCursor, None)
    } finally kit.close()
  }

  test("an unknown stable node id is 404 and a malformed id is 400") {
    val kit = ServiceFixture.realKit()
    try {
      val unknown = kit.request("GET", "/v1/graph/nodes/sch1:" + "0" * 64)
      assertEquals(unknown.status, 404, unknown.body)
      assertEquals(kit.error(unknown).error.code, "NOT_FOUND")

      val malformed = kit.request("GET", "/v1/graph/nodes/ada")
      assertEquals(malformed.status, 400, malformed.body)
      assertEquals(kit.error(malformed).error.code, "INVALID_PATH_PARAMETER")
    } finally kit.close()
  }

  test("unsupported depth, limit, edge type and cursor are refused") {
    val kit = ServiceFixture.realKit()
    try {
      val base = "/v1/graph/nodes/" + LocalRuntime.AdaId + "/neighbors"
      assertEquals(kit.request("GET", base, query = Map("depth" -> Vector("3"))).status, 422)
      val tooDeep = kit.request("GET", base, query = Map("depth" -> Vector("2")))
      assertEquals(tooDeep.status, 422, tooDeep.body)
      assertEquals(kit.error(tooDeep).error.code, "UNSUPPORTED_CONSTRAINT")
      assertEquals(kit.request("GET", base, query = Map("depth" -> Vector("1"))).status, 200)
      assertEquals(kit.request("GET", base, query = Map("limit" -> Vector("0"))).status, 422)
      assertEquals(
        kit.request("GET", base, query = Map("edgeTypes" -> Vector("WRITES"))).status,
        422
      )
      assertEquals(
        kit.request("GET", base, query = Map("cursor" -> Vector("made-up"))).status,
        422
      )
      val unknownParameter = kit.request("GET", base, query = Map("cypher" -> Vector("MATCH")))
      assertEquals(unknownParameter.status, 422, unknownParameter.body)
      assertEquals(kit.error(unknownParameter).error.code, "UNSUPPORTED_CONSTRAINT")

      val malformed = kit.request("GET", base, query = Map("limit" -> Vector("abc")))
      assertEquals(malformed.status, 400, malformed.body)
      assertEquals(kit.error(malformed).error.code, "INVALID_PARAMETER")
    } finally kit.close()
  }
}
