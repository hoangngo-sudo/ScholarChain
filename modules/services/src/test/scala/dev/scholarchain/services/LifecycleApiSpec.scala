package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{EvidenceView, ExplainView, QueryResponse}

/** The full query-to-evidence lifecycle, through the HTTP surface, over the real Phase 9 workflow.
  */
class LifecycleApiSpec extends munit.FunSuite {

  test("a query reaches an evidence-backed, verified answer and every link resolves") {
    val kit = ServiceFixture.realKit()
    try {
      val queryResponse = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(queryResponse.status, 200, queryResponse.body)
      val query = kit.json[QueryResponse](queryResponse)
      assert(!query.answer.abstained, query.answer.uncertainties.mkString("; "))
      assert(query.answer.claims.nonEmpty)
      assert(query.answer.allVerified)
      assertEquals(query.verificationStatus, "verified")

      val claim = query.answer.claims.head
      assert(claim.evidenceIds.nonEmpty)
      claim.evidenceIds.foreach { evidenceId =>
        val evidenceResponse = kit.request("GET", "/v1/evidence/" + evidenceId)
        assertEquals(evidenceResponse.status, 200, evidenceResponse.body)
        val evidence = kit.json[EvidenceView](evidenceResponse)
        assertEquals(evidence.queryId, query.queryId)
        assert(evidence.deterministic || evidence.kind == "semantic-context")
      }

      val explainResponse = kit.request("GET", "/v1/explain/" + query.queryId)
      assertEquals(explainResponse.status, 200, explainResponse.body)
      val explain = kit.json[ExplainView](explainResponse)
      claim.evidenceIds.foreach(id => assert(explain.evidenceIds.contains(id), id))
      assert(explain.verification.exists(_.claimId == claim.claimId))
      assertEquals(explain.verificationStatus, "verified")
      assertEquals(explain.auditPersisted, true)
    } finally kit.close()
  }

  test("an unknown researcher produces an abstention that names what is missing, not a guess") {
    val kit = ServiceFixture.realKit()
    try {
      // The local fixture has one Ada; a name that matches nothing must abstain.
      val response = kit.postQuery("How many publications does Nobody At All have?")
      assertEquals(response.status, 200, response.body)
      val query = kit.json[QueryResponse](response)
      assert(query.answer.abstained)
      assertEquals(query.verificationStatus, "abstained")
      assert(query.answer.uncertainties.nonEmpty)
      assert(query.answer.claims.isEmpty)
    } finally kit.close()
  }
}
