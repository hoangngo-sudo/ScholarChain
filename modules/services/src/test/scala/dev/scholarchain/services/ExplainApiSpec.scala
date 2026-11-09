package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{ExplainView, QueryResponse}

class ExplainApiSpec extends munit.FunSuite {

  test("explain returns the plan, stages, versions, evidence and verification of a run") {
    val kit = ServiceFixture.realKit()
    try {
      val query = kit.json[QueryResponse](
        kit.postQuery("How many publications does Ada Lovelace have?")
      )
      val response = kit.request("GET", "/v1/explain/" + query.queryId)
      assertEquals(response.status, 200, response.body)
      val explain = kit.json[ExplainView](response)
      assertEquals(explain.queryId, query.queryId)
      assert(explain.auditQueryId.startsWith("q-"))
      assertEquals(explain.plan.operation, Some("collaboration-counts"))
      assert(explain.plan.researcherNames.contains("Ada Lovelace"))
      assert(explain.stages.contains("plan"))
      assert(explain.stages.contains("metrics"))
      assert(explain.stages.contains("verify"))
      assert(explain.stages.contains("audit"))
      assertEquals(explain.promptVersions.get("planner"), Some("phase-09-query-planner-1"))
      assert(explain.modelVersions.get("answerModel").isDefined)
      assert(explain.modelVersions.get("embeddingModel").isDefined)
      assert(explain.evidenceIds.nonEmpty)
      assertEquals(explain.evidenceIds.toSet, query.evidenceIds.toSet)
      assert(explain.verification.nonEmpty)
      assertEquals(explain.verificationStatus, "verified")
      assert(explain.counters.get("evidence.items").exists(_ > 0L))
      assert(explain.auditPersisted)
      assert(!explain.abstained)
    } finally kit.close()
  }

  test("explain does not expose a reasoning trace or removed claim text") {
    val kit = ServiceFixture.realKit()
    try {
      val query = kit.json[QueryResponse](
        kit.postQuery("How many publications does Ada Lovelace have?")
      )
      val response = kit.request("GET", "/v1/explain/" + query.queryId)
      val lower = response.body.toLowerCase(java.util.Locale.ROOT)
      assert(!lower.contains("chain-of-thought"), response.body)
      assert(!lower.contains("chain_of_thought"), response.body)
      assert(!lower.contains("reasoning"), response.body)
      val explain = kit.json[ExplainView](response)
      val removed = query.answer.removedClaimIds
      assertEquals(explain.removedClaimIds, removed)
    } finally kit.close()
  }

  test("an unknown or malformed query id is rejected") {
    val kit = ServiceFixture.realKit()
    try {
      val missing = kit.request("GET", "/v1/explain/q-" + "0" * 32)
      assertEquals(missing.status, 404, missing.body)
      assertEquals(kit.error(missing).error.code, "NOT_FOUND")

      val malformed = kit.request("GET", "/v1/explain/not-a-query")
      assertEquals(malformed.status, 400, malformed.body)
      assertEquals(kit.error(malformed).error.code, "INVALID_PATH_PARAMETER")
    } finally kit.close()
  }
}
