package dev.scholarchain.services

import java.util.concurrent.{CountDownLatch, TimeUnit}

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.QueryResponse
import dev.scholarchain.services.runtime.LocalRuntime

class ConcurrencyApiSpec extends munit.FunSuite {

  test("concurrent queries are independent and return distinct run identities") {
    val kit = ServiceFixture.realKit(ServiceFixture.config.copy(jobWorkers = 4))
    try {
      val questions = Vector(
        "How many publications does Ada Lovelace have?",
        "How many publications does Grace Hopper have?",
        "How many publications does Alan Turing have?"
      )
      val requests = (1 to 8).toVector.map(index =>
        questions(index % questions.size) + (" " * (index / questions.size + 1))
      )
      val results =
        new Array[Either[Throwable, dev.scholarchain.services.http.HttpResponse]](requests.size)
      val start = new CountDownLatch(1)
      val threads = requests.indices.map { index =>
        val thread = new Thread(
          new Runnable {
            def run(): Unit = {
              start.await(5, TimeUnit.SECONDS)
              results(index) =
                try Right(kit.postQuery(requests(index)))
                catch { case error: Throwable => Left(error) }
            }
          },
          "concurrent-query-" + index.toString
        )
        thread.start()
        thread
      }
      start.countDown()
      threads.foreach(_.join(30000L))

      results.foreach {
        case Left(error) => fail("a concurrent request threw: " + error.getClass.getSimpleName)
        case Right(response) => assertEquals(response.status, 200, response.body)
      }

      val bodies = results.toVector.map {
        case Right(response) => kit.json[QueryResponse](response)
        case Left(_) => fail("unreachable")
      }
      assertEquals(bodies.map(_.queryId).distinct.size, bodies.size)
      assertEquals(bodies.flatMap(_.evidenceIds).distinct.size, bodies.flatMap(_.evidenceIds).size)
      bodies.foreach { body =>
        assert(!body.answer.abstained, body.answer.uncertainties.mkString("; "))
        body.answer.claims.foreach(claim =>
          claim.subjectId.foreach(subject =>
            assert(
              Set(
                LocalRuntime.AdaId,
                LocalRuntime.GraceId,
                LocalRuntime.AlanId,
                LocalRuntime.RunId
              ).contains(subject),
              subject
            )
          )
        )
      }
    } finally kit.close()
  }

  test("the rate limiter refuses the second request when the budget is one") {
    val kit = ServiceFixture.realKit(ServiceFixture.config.copy(rateLimitPerMinute = 1))
    try {
      assertEquals(kit.postQuery("How many publications does Ada Lovelace have?").status, 200)
      val limited = kit.postQuery("How many publications does Grace Hopper have?")
      assertEquals(limited.status, 429, limited.body)
      assertEquals(kit.error(limited).error.code, "RATE_LIMITED")
    } finally kit.close()
  }

  test("a saturated async queue is refused with 429") {
    var blocking: BlockingGateway = null
    val kit = ServiceFixture.fakeKit(
      gateway => {
        blocking = new BlockingGateway(gateway)
        blocking
      },
      configValue = ServiceFixture.config.copy(jobWorkers = 1, jobQueueCapacity = 0)
    )
    try {
      val accepted =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(accepted.status, 202, accepted.body)
      assert(blocking.started.await(5, TimeUnit.SECONDS))
      val refused =
        kit.postQuery("How many publications does Grace Hopper have?", mode = Some("async"))
      assertEquals(refused.status, 429, refused.body)
      assertEquals(kit.error(refused).error.code, "QUEUE_SATURATED")
      blocking.release.countDown()
    } finally {
      if (blocking != null) blocking.release.countDown()
      kit.close()
    }
  }
}
