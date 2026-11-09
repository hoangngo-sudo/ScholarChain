package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{EvidenceView, QueryResponse}

class EvidenceApiSpec extends munit.FunSuite {

  test("evidence from a completed query is served with provenance and kind") {
    val kit = ServiceFixture.realKit()
    try {
      val query = kit.json[QueryResponse](
        kit.postQuery("How many publications does Ada Lovelace have?")
      )
      assert(query.evidenceIds.nonEmpty)
      val evidenceId = query.evidenceIds.head
      val response = kit.request("GET", "/v1/evidence/" + evidenceId)
      assertEquals(response.status, 200, response.body)
      val evidence = kit.json[EvidenceView](response)
      assertEquals(evidence.evidenceId, evidenceId)
      assertEquals(evidence.queryId, query.queryId)
      assert(evidence.bundleEvidenceId.startsWith("EV-"))
      assert(evidence.kind.nonEmpty)
      assert(evidence.label.nonEmpty)
      assert(evidence.provenance.nonEmpty)
      assert(evidence.subjectId.nonEmpty)
    } finally kit.close()
  }

  test("evidence ids are run-scoped: two runs with the same bundle id get different registry ids") {
    val kit = ServiceFixture.realKit()
    try {
      val first = kit.json[QueryResponse](
        kit.postQuery("How many publications does Ada Lovelace have?")
      )
      val second = kit.json[QueryResponse](
        kit.postQuery("How many publications does Ada Lovelace have? ")
      )
      assertNotEquals(first.queryId, second.queryId)
      val firstEvidence = kit.json[EvidenceView](
        kit.request("GET", "/v1/evidence/" + first.evidenceIds.head)
      )
      val secondEvidence = kit.json[EvidenceView](
        kit.request("GET", "/v1/evidence/" + second.evidenceIds.head)
      )
      assertEquals(firstEvidence.bundleEvidenceId, secondEvidence.bundleEvidenceId)
      assertNotEquals(firstEvidence.evidenceId, secondEvidence.evidenceId)
    } finally kit.close()
  }

  test("missing evidence is 404 and a malformed evidence id is 400") {
    val kit = ServiceFixture.realKit()
    try {
      val missing = kit.request("GET", "/v1/evidence/ev-0000000000000000")
      assertEquals(missing.status, 404, missing.body)
      assertEquals(kit.error(missing).error.code, "NOT_FOUND")

      val malformed = kit.request("GET", "/v1/evidence/ev-not-a-real-id")
      assertEquals(malformed.status, 400, malformed.body)
      assertEquals(kit.error(malformed).error.code, "INVALID_PATH_PARAMETER")
    } finally kit.close()
  }
}
