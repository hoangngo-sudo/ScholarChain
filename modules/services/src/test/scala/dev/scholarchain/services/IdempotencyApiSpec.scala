package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.QueryResponse

class IdempotencyApiSpec extends munit.FunSuite {

  test("a repeated request with the same key returns the stored response and does not rerun") {
    var recording: RecordingGateway = null
    val kit = ServiceFixture.fakeKit { gateway =>
      recording = new RecordingGateway(gateway)
      recording
    }
    try {
      val first = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        idempotencyKey = Some("idem-key-0001")
      )
      assertEquals(first.status, 200, first.body)
      val firstBody = kit.json[QueryResponse](first)

      val second = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        idempotencyKey = Some("idem-key-0001")
      )
      assertEquals(second.status, 200, second.body)
      assertEquals(second.header("Idempotency-Replayed"), Some("true"))
      val replayed = kit.json[QueryResponse](second)
      assertEquals(replayed.queryId, firstBody.queryId)
      assertEquals(replayed.requestId, kit.contextOf(second).requestId)
      assertEquals(replayed.traceId, kit.contextOf(second).traceId)
      assertEquals(replayed.answer.text, firstBody.answer.text)
      assertEquals(recording.calls.get(), 1)
    } finally kit.close()
  }

  test("the same key with a different body is 409, never a silent replay") {
    var recording: RecordingGateway = null
    val kit = ServiceFixture.fakeKit { gateway =>
      recording = new RecordingGateway(gateway)
      recording
    }
    try {
      val first = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        idempotencyKey = Some("idem-key-0002")
      )
      assertEquals(first.status, 200, first.body)
      val conflict = kit.postQuery(
        "How many publications does Grace Hopper have?",
        idempotencyKey = Some("idem-key-0002")
      )
      assertEquals(conflict.status, 409, conflict.body)
      assertEquals(kit.error(conflict).error.code, "IDEMPOTENCY_CONFLICT")
      assertEquals(recording.calls.get(), 1)
    } finally kit.close()
  }

  test("requests without a key are not deduplicated") {
    var recording: RecordingGateway = null
    val kit = ServiceFixture.fakeKit { gateway =>
      recording = new RecordingGateway(gateway)
      recording
    }
    try {
      val first = kit.postQuery("How many publications does Ada Lovelace have?")
      val second = kit.postQuery("How many publications does Grace Hopper have?")
      assertEquals(first.status, 200, first.body)
      assertEquals(second.status, 200, second.body)
      assertEquals(recording.calls.get(), 2)
      assertNotEquals(
        kit.json[QueryResponse](first).queryId,
        kit.json[QueryResponse](second).queryId
      )
    } finally kit.close()
  }

  test("a replayed async acceptance keeps its location and retry headers") {
    val kit = ServiceFixture.realKit()
    try {
      val key = "idem-async-0001"
      val first = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        mode = Some("async"),
        idempotencyKey = Some(key)
      )
      assertEquals(first.status, 202, first.body)
      val second = kit.postQuery(
        "How many publications does Ada Lovelace have?",
        mode = Some("async"),
        idempotencyKey = Some(key)
      )
      assertEquals(second.status, 202, second.body)
      assertEquals(second.header("Idempotency-Replayed"), Some("true"))
      assert(second.header("Location").isDefined)
      assertEquals(second.header("Retry-After"), Some("1"))
    } finally kit.close()
  }

  test("concurrent requests with one key execute exactly once") {
    var recording: RecordingGateway = null
    var blocking: BlockingGateway = null
    val kit = ServiceFixture.fakeKit { gateway =>
      blocking = new BlockingGateway(gateway)
      recording = new RecordingGateway(blocking)
      recording
    }
    try {
      val question = "How many publications does Ada Lovelace have?"
      val key = "idem-concurrent-0001"
      val leaderResult = new java.util.concurrent.atomic.AtomicReference[Int](-1)
      val leader = new Thread(new Runnable {
        def run(): Unit =
          leaderResult.set(kit.postQuery(question, idempotencyKey = Some(key)).status)
      })
      leader.start()
      assert(blocking.started.await(5, java.util.concurrent.TimeUnit.SECONDS))

      val concurrent =
        (1 to 5).toVector.map(_ => kit.postQuery(question, idempotencyKey = Some(key)))
      concurrent.foreach { response =>
        assertEquals(response.status, 409, response.body)
        assertEquals(kit.error(response).error.code, "IDEMPOTENCY_IN_PROGRESS")
      }

      blocking.release.countDown()
      leader.join(10000L)
      assertEquals(leaderResult.get(), 200)
      assertEquals(recording.calls.get(), 1)

      val replay = kit.postQuery(question, idempotencyKey = Some(key))
      assertEquals(replay.status, 200, replay.body)
      assertEquals(replay.header("Idempotency-Replayed"), Some("true"))
      assertEquals(recording.calls.get(), 1)
    } finally {
      if (blocking != null) blocking.release.countDown()
      kit.close()
    }
  }
}
