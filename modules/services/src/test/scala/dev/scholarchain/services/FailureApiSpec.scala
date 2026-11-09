package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.workflow.GatewayFailure

class FailureApiSpec extends munit.FunSuite {

  test("a workflow deadline is 504 QUERY_TIMEOUT with a trace id") {
    val kit = ServiceFixture.fakeKit(_ => new FailingGateway(GatewayFailure.TimedOut(10000L)))
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 504, response.body)
      val envelope = kit.error(response)
      assertEquals(envelope.error.code, "QUERY_TIMEOUT")
      assertEquals(envelope.error.traceId, kit.contextOf(response).traceId)
      assert(envelope.error.traceId.nonEmpty)
    } finally kit.close()
  }

  test("a downstream failure is 502 DOWNSTREAM_FAILURE and leaks no internals") {
    val kit =
      ServiceFixture.fakeKit(_ => new FailingGateway(GatewayFailure.Downstream("secret detail")))
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 502, response.body)
      val envelope = kit.error(response)
      assertEquals(envelope.error.code, "DOWNSTREAM_FAILURE")
      assert(!response.body.contains("secret detail"))
      assert(!response.body.contains("Exception"))
      assertEquals(envelope.error.traceId, kit.contextOf(response).traceId)
    } finally kit.close()
  }

  test("the circuit opens after the configured consecutive failures and then reports 503") {
    val config = ServiceFixture.config.copy(circuitFailureThreshold = 2)
    val kit = ServiceFixture.fakeKit(
      _ => new FailingGateway(GatewayFailure.Downstream("down")),
      configValue = config
    )
    try {
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 502)
      assertEquals(kit.postQuery("How many publications does Grace Hopper have?").status, 502)
      val third = kit.postQuery("How many publications does Alan Turing have?")
      assertEquals(third.status, 503, third.body)
      assertEquals(kit.error(third).error.code, "CIRCUIT_OPEN")

      val asyncBlocked = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        mode = Some("async")
      )
      assertEquals(asyncBlocked.status, 503, asyncBlocked.body)
      assertEquals(kit.error(asyncBlocked).error.code, "CIRCUIT_OPEN")
    } finally kit.close()
  }

  test("the circuit closes again after a successful probe following the cooldown") {
    var now = 1000L
    val config = ServiceFixture.config.copy(
      circuitFailureThreshold = 1,
      circuitCooldownMillis = 1000L
    )
    val kit = ServiceFixture.fakeKit(
      gateway => new FailThenSucceedGateway(1, GatewayFailure.Downstream("down"), gateway),
      configValue = config,
      clock = () => now
    )
    try {
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 502)
      now += 1500L
      val afterCooldown = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(afterCooldown.status, 200, afterCooldown.body)
    } finally kit.close()
  }

  test("a thrown gateway failure releases the idempotency reservation for a retry") {
    val kit = ServiceFixture.fakeKit(gateway => new ThrowThenSucceedGateway(gateway))
    try {
      val key = "idem-throw-0001"
      val first =
        kit.postQuery("How many publications does Ada Lovelace have?", idempotencyKey = Some(key))
      assertEquals(first.status, 500, first.body)
      assertEquals(kit.error(first).error.code, "INTERNAL_ERROR")

      val retry =
        kit.postQuery("How many publications does Ada Lovelace have?", idempotencyKey = Some(key))
      assertEquals(retry.status, 200, retry.body)
      assert(!kit.json[dev.scholarchain.services.api.QueryResponse](retry).answer.abstained)
    } finally kit.close()
  }

  test("an async job records a timeout as TIMED_OUT") {
    val kit = ServiceFixture.fakeKit(_ => new FailingGateway(GatewayFailure.TimedOut(10000L)))
    try {
      val accepted =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(accepted.status, 202, accepted.body)
      val jobId = kit.json[dev.scholarchain.services.api.QueryAcceptedResponse](accepted).jobId
      val job = kit.stack.jobService.await(jobId, 10000L)
      assertEquals(job.map(_.status), Some("TIMED_OUT"))
      val result = kit.request("GET", "/v1/jobs/" + jobId + "/result")
      assertEquals(result.status, 504, result.body)
      assertEquals(kit.error(result).error.code, "JOB_TIMED_OUT")
    } finally kit.close()
  }
}
