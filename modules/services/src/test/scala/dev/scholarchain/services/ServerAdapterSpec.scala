package dev.scholarchain.services

import java.net.URI
import java.net.http.{HttpClient, HttpRequest => JHttpRequest, HttpResponse => JHttpResponse}
import java.net.http.HttpResponse.BodyHandlers

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.QueryRequest
import dev.scholarchain.services.http.JdkHttpServer
import upickle.default.write

class ServerAdapterSpec extends munit.FunSuite {

  test("the JDK adapter serves the router over a real socket, with bounds and headers") {
    val kit = ServiceFixture.realKit()
    val server =
      new JdkHttpServer("127.0.0.1", 0, kit.stack.router, kit.config.maxRequestBytes, poolSize = 4)
    try {
      server.start()
      val base = "http://127.0.0.1:" + server.boundPort.toString
      val client = HttpClient.newHttpClient()

      val query = JHttpRequest
        .newBuilder(URI.create(base + "/v1/query"))
        .header("Authorization", "Bearer " + kit.config.apiToken)
        .header("Content-Type", "application/json")
        .POST(
          JHttpRequest.BodyPublishers.ofString(
            write(QueryRequest("How many publications does Ada Lovelace have?", None))
          )
        )
        .build()
      val queryResponse = client.send(query, BodyHandlers.ofString())
      assertEquals(queryResponse.statusCode(), 200, queryResponse.body())
      assert(queryResponse.body().contains("\"status\":\"completed\""), queryResponse.body())
      assert(queryResponse.headers().firstValue("X-Trace-Id").isPresent)

      val health = JHttpRequest.newBuilder(URI.create(base + "/healthz")).GET().build()
      val healthResponse = client.send(health, BodyHandlers.ofString())
      assertEquals(healthResponse.statusCode(), 200, healthResponse.body())
      assert(!healthResponse.body().contains(kit.config.apiToken))

      val oversize = "a" * (kit.config.maxRequestBytes + 512)
      val tooLarge = JHttpRequest
        .newBuilder(URI.create(base + "/v1/query"))
        .header("Authorization", "Bearer " + kit.config.apiToken)
        .header("Content-Type", "application/json")
        .POST(JHttpRequest.BodyPublishers.ofString("""{"question":"""" + oversize + """"}"""))
        .build()
      val tooLargeResponse = client.send(tooLarge, BodyHandlers.ofString())
      assertEquals(tooLargeResponse.statusCode(), 413, tooLargeResponse.body())
    } finally {
      server.stop()
      kit.close()
    }
  }
}
