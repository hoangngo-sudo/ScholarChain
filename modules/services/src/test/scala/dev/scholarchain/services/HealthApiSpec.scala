package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.HealthView
import dev.scholarchain.services.service.ReadinessCheck

class HealthApiSpec extends munit.FunSuite {

  test("liveness is 200 and carries no checks") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.request("GET", "/healthz", token = None)
      assertEquals(response.status, 200)
      val health = kit.json[HealthView](response)
      assertEquals(health.status, "ok")
      assertEquals(health.checks, Vector.empty)
      assert(!response.body.contains(kit.config.apiToken))
    } finally kit.close()
  }

  test("readiness is 200 when every required check passes, and names the circuit state") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.request("GET", "/readyz", token = None)
      assertEquals(response.status, 200, response.body)
      val health = kit.json[HealthView](response)
      assertEquals(health.status, "ready")
      assert(health.checks.exists(_.name == "configuration"))
      assert(health.checks.exists(_.name == "workflow"))
      assert(health.checks.exists(_.name == "workflow.circuit"))
    } finally kit.close()
  }

  test("readiness is 503 when a required dependency check fails, while liveness stays 200") {
    val failing = Vector(ReadinessCheck("dependency", required = true, () => Left("unavailable")))
    val kit = ServiceFixture.realKit(checks = failing)
    try {
      val ready = kit.request("GET", "/readyz", token = None)
      assertEquals(ready.status, 503, ready.body)
      val health = kit.json[HealthView](ready)
      assertEquals(health.status, "not-ready")
      val dependency = health.checks.find(_.name == "dependency")
      assertEquals(dependency.map(_.status), Some("failed"))
      assert(!ready.body.contains("unavailable"))

      val live = kit.request("GET", "/healthz", token = None)
      assertEquals(live.status, 200)
    } finally kit.close()
  }

  test("metrics are 404 when disabled and text when enabled") {
    val disabled = ServiceFixture.realKit()
    try {
      assertEquals(disabled.request("GET", "/metrics", token = None).status, 404)
    } finally disabled.close()

    val enabledConfig = ServiceFixture.config.copy(metricsEnabled = true)
    val enabled = ServiceFixture.realKit(configValue = enabledConfig)
    try {
      enabled.request("GET", "/healthz", token = None)
      val response = enabled.request("GET", "/metrics", token = None)
      assertEquals(response.status, 200, response.body)
      assert(response.body.contains("scholarchain_http_responses_total_200"), response.body)
      assert(!response.body.contains(enabled.config.apiToken))
    } finally enabled.close()
  }

  test("the circuit opens after repeated downstream failures and readiness reports it") {
    val config = ServiceFixture.config.copy(circuitFailureThreshold = 2)
    val kit = ServiceFixture.fakeKit(
      gateway =>
        new FailingGateway(dev.scholarchain.services.workflow.GatewayFailure.Downstream("boom")),
      configValue = config
    )
    try {
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 502)
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 502)
      val blocked = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(blocked.status, 503)
      assertEquals(kit.error(blocked).error.code, "CIRCUIT_OPEN")

      val ready = kit.request("GET", "/readyz", token = None)
      assertEquals(ready.status, 200)
      assert(
        kit
          .json[HealthView](ready)
          .checks
          .exists(check => check.name == "workflow.circuit" && check.status == "open")
      )
    } finally kit.close()
  }
}
