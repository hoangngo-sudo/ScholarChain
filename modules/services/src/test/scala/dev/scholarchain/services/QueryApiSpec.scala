package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{QueryAcceptedResponse, QueryResponse}

class QueryApiSpec extends munit.FunSuite {

  test("a synchronous query reaches the real Phase 9 workflow and returns a verified answer") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 200, response.body)
      val body = kit.json[QueryResponse](response)
      assertEquals(body.status, "completed")
      assert(!body.answer.abstained, body.answer.uncertainties.mkString("; "))
      assert(body.answer.text.contains("24"), body.answer.text)
      assert(body.answer.claims.nonEmpty)
      assert(body.answer.allVerified)
      assertEquals(body.verificationStatus, "verified")
      assert(body.auditPersisted)
      assert(body.evidenceIds.nonEmpty)
      assert(body.queryId.startsWith("q-"))
      assert(response.header("X-Request-Id").exists(_.startsWith("req-")))
      assert(response.header("X-Trace-Id").isDefined)
      body.answer.claims.foreach { claim =>
        assert(claim.evidenceIds.nonEmpty, claim.claimId)
        claim.evidenceIds.foreach(id => assert(id.startsWith("ev-"), id))
      }
    } finally kit.close()
  }

  test("an async query is accepted and produces a job reference") {
    val kit = ServiceFixture.realKit()
    try {
      val response =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(response.status, 202, response.body)
      val accepted = kit.json[QueryAcceptedResponse](response)
      assertEquals(accepted.status, "QUEUED")
      assert(accepted.jobId.startsWith("job-"))
      assertEquals(accepted.statusUrl, "/v1/jobs/" + accepted.jobId)
      assertEquals(accepted.resultUrl, "/v1/jobs/" + accepted.jobId + "/result")
      assert(response.header("Location").isDefined)
    } finally kit.close()
  }

  test("a request id supplied by the caller is echoed only when it is a safe identifier") {
    val kit = ServiceFixture.realKit()
    try {
      val accepted = kit.request(
        "GET",
        "/healthz",
        token = None,
        headers = Map("x-request-id" -> "req-caller-123")
      )
      assertEquals(accepted.status, 200)
      assertEquals(accepted.header("X-Request-Id"), Some("req-caller-123"))

      val rejected = kit.request(
        "GET",
        "/healthz",
        token = None,
        headers = Map("x-request-id" -> "has spaces and <script>")
      )
      assertEquals(rejected.status, 200)
      assert(rejected.header("X-Request-Id").exists(_.startsWith("req-")))
      assert(!rejected.header("X-Request-Id").contains("has spaces"))
    } finally kit.close()
  }

  test("a wrong method is 405 with an Allow header") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.request("GET", "/v1/query")
      assertEquals(response.status, 405, response.body)
      assertEquals(response.header("Allow"), Some("POST"))
      assertEquals(kit.error(response).error.traceId, kit.contextOf(response).traceId)
    } finally kit.close()
  }

  test("an unknown route is 404 with a trace id") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.request("GET", "/v1/nope")
      assertEquals(response.status, 404)
      val envelope = kit.error(response)
      assertEquals(envelope.error.code, "NOT_FOUND")
      assertEquals(envelope.error.traceId, kit.contextOf(response).traceId)
    } finally kit.close()
  }
}
