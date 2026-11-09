package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.http.ServiceRole

class BoundaryApiSpec extends munit.FunSuite {

  test("a query-only role does not expose evidence, graph, jobs, explain or ops routes") {
    val kit = ServiceFixture.realKit(role = ServiceRole.Query)
    try {
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 200)
      assertEquals(kit.request("GET", "/v1/query").status, 405)
      assertEquals(kit.request("POST", "/v1/evidence/ev-0000000000000000").status, 404)
      assertEquals(kit.request("GET", "/v1/evidence/ev-0000000000000000").status, 404)
      assertEquals(kit.request("GET", "/v1/graph/nodes/sch1:" + "a" * 64).status, 404)
      assertEquals(kit.request("GET", "/v1/jobs/job-00000000000000000000").status, 404)
      assertEquals(kit.request("GET", "/v1/explain/q-" + "0" * 32).status, 404)
      assertEquals(kit.request("GET", "/healthz", token = None).status, 404)
    } finally kit.close()
  }

  test("an evidence-only role does not expose the query route") {
    val kit = ServiceFixture.realKit(role = ServiceRole.Evidence)
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 404, response.body)
      assertEquals(kit.error(response).error.code, "NOT_FOUND")
      assert(kit.request("GET", "/v1/evidence/ev-0000000000000000").status == 404)
      assertEquals(kit.request("POST", "/v1/evidence/ev-0000000000000000").status, 405)
    } finally kit.close()
  }

  test("the ops role exposes only health, readiness and metrics") {
    val kit = ServiceFixture.realKit(role = ServiceRole.Ops)
    try {
      assertEquals(kit.request("GET", "/healthz", token = None).status, 200)
      assertEquals(kit.request("GET", "/readyz", token = None).status, 200)
      assertEquals(kit.request("GET", "/metrics", token = None).status, 404)
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 404)
    } finally kit.close()
  }

  test("role parsing accepts --role, a bare name and rejects an unknown role") {
    assertEquals(ServiceRole.fromArgs(Array("--role=graph")), Right(ServiceRole.Graph))
    assertEquals(ServiceRole.fromArgs(Array("evidence")), Right(ServiceRole.Evidence))
    assertEquals(ServiceRole.fromArgs(Array.empty[String]), Right(ServiceRole.All))
    assert(ServiceRole.fromArgs(Array("--role=admin")).isLeft)
    assert(ServiceRole.fromArgs(Array("superuser")).isLeft)
  }
}
