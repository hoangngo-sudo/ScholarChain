package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.QueryRequest
import upickle.default.write

class ValidationApiSpec extends munit.FunSuite {

  private def withKit[A](body: ServiceTestKit => A): A = {
    val kit = ServiceFixture.realKit()
    try body(kit)
    finally kit.close()
  }

  test("invalid JSON is 400 INVALID_JSON") {
    withKit { kit =>
      val response = kit.request("POST", "/v1/query", "{not json")
      assertEquals(response.status, 400)
      assertEquals(kit.error(response).error.code, "INVALID_JSON")
    }
  }

  test("an empty body is 400 INVALID_JSON") {
    withKit { kit =>
      val response = kit.request("POST", "/v1/query", "")
      assertEquals(response.status, 400)
      assertEquals(kit.error(response).error.code, "INVALID_JSON")
    }
  }

  test("an unsupported query constraint is 422 UNSUPPORTED_CONSTRAINT") {
    withKit { kit =>
      val response = kit.request(
        "POST",
        "/v1/query",
        """{"question":"How many publications does Ada Lovelace have?","operation":"rawCypher"}"""
      )
      assertEquals(response.status, 422, response.body)
      assertEquals(kit.error(response).error.code, "UNSUPPORTED_CONSTRAINT")
      assert(response.body.contains("operation"), response.body)
    }
  }

  test("query-string parameters on POST are an unsupported constraint") {
    withKit { kit =>
      val response = kit.request(
        "POST",
        "/v1/query",
        write(QueryRequest("How many publications does Ada Lovelace have?", None)),
        query = Map("constraint" -> Vector("unbounded"))
      )
      assertEquals(response.status, 422)
      assertEquals(kit.error(response).error.code, "UNSUPPORTED_CONSTRAINT")
    }
  }

  test("a blank question is 422 VALIDATION_FAILED") {
    withKit { kit =>
      val response = kit.request("POST", "/v1/query", write(QueryRequest("   ", None)))
      assertEquals(response.status, 422)
      assertEquals(kit.error(response).error.code, "VALIDATION_FAILED")
    }
  }

  test("a question longer than the bound is refused") {
    withKit { kit =>
      val response = kit.request(
        "POST",
        "/v1/query",
        write(QueryRequest("a" * 2001, None))
      )
      assertEquals(response.status, 422)
      assertEquals(kit.error(response).error.code, "VALIDATION_FAILED")
    }
  }

  test("an unsupported mode is refused") {
    withKit { kit =>
      val response = kit.request(
        "POST",
        "/v1/query",
        write(QueryRequest("How many publications does Ada Lovelace have?", Some("streaming")))
      )
      assertEquals(response.status, 422)
      assertEquals(kit.error(response).error.code, "UNSUPPORTED_CONSTRAINT")
    }
  }

  test("a non-JSON content type is 415") {
    withKit { kit =>
      val response = kit.request(
        "POST",
        "/v1/query",
        write(QueryRequest("How many publications does Ada Lovelace have?", None)),
        contentType = Some("text/plain")
      )
      assertEquals(response.status, 415)
      assertEquals(kit.error(response).error.code, "UNSUPPORTED_MEDIA_TYPE")
    }
  }

  test("an over-sized body is 413") {
    withKit { kit =>
      val oversize = "a" * (kit.config.maxRequestBytes + 1)
      val response = kit.request(
        "POST",
        "/v1/query",
        """{"question":"""" + oversize + """"}"""
      )
      assertEquals(response.status, 413, response.body)
      assertEquals(kit.error(response).error.code, "PAYLOAD_TOO_LARGE")
    }
  }

  test("an invalid idempotency key is refused") {
    withKit { kit =>
      val response = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        idempotencyKey = Some("short")
      )
      assertEquals(response.status, 422)
      assertEquals(kit.error(response).error.code, "VALIDATION_FAILED")
    }
  }
}
