package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.QueryResponse
import dev.scholarchain.services.auth.Scopes

class AuthApiSpec extends munit.FunSuite {

  test("a request without a bearer token is 401 with a challenge") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?", token = None)
      assertEquals(response.status, 401)
      assertEquals(kit.error(response).error.code, "UNAUTHORIZED")
      assertEquals(response.header("WWW-Authenticate"), Some("Bearer"))
    } finally kit.close()
  }

  test("a wrong bearer token is 401 and does not reveal why") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        token = Some("wrong-token-0123456789")
      )
      assertEquals(response.status, 401)
      assertEquals(kit.error(response).error.code, "UNAUTHORIZED")
      assertEquals(kit.error(response).error.message, "a valid bearer token is required")
    } finally kit.close()
  }

  test("a valid token is accepted") {
    val kit = ServiceFixture.realKit()
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 200, response.body)
      val body = kit.json[QueryResponse](response)
      assert(body.answer.claims.nonEmpty)
    } finally kit.close()
  }

  test("a token without the query scope is 403") {
    val kit = ServiceFixture.fakeKit(
      gateway => gateway,
      scopes = Set(Scopes.Evidence)
    )
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 403, response.body)
      assertEquals(kit.error(response).error.code, "FORBIDDEN")
    } finally kit.close()
  }

  test("health endpoints need no token and expose none") {
    val kit = ServiceFixture.realKit()
    try {
      val health = kit.request("GET", "/healthz", token = None)
      assertEquals(health.status, 200)
      assert(!health.body.contains(kit.config.apiToken))
      val ready = kit.request("GET", "/readyz", token = None)
      assertEquals(ready.status, 200)
      assert(!ready.body.contains(kit.config.apiToken))
    } finally kit.close()
  }
}
