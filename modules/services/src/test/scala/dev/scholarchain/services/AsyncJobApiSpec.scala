package dev.scholarchain.services

import java.util.concurrent.TimeUnit

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{JobView, QueryAcceptedResponse, QueryResponse}

class AsyncJobApiSpec extends munit.FunSuite {

  test("an asynchronous query completes and its result matches the synchronous answer shape") {
    val kit = ServiceFixture.realKit()
    try {
      val acceptedResponse =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(acceptedResponse.status, 202, acceptedResponse.body)
      val accepted = kit.json[QueryAcceptedResponse](acceptedResponse)

      val job = kit.stack.jobService.await(accepted.jobId, 10000L)
      assert(job.isDefined)
      assertEquals(job.map(_.status), Some("SUCCEEDED"))
      assert(job.flatMap(_.startedAtEpochMillis).isDefined)
      assert(job.flatMap(_.completedAtEpochMillis).isDefined)

      val status = kit.request("GET", "/v1/jobs/" + accepted.jobId)
      assertEquals(status.status, 200, status.body)
      val view = kit.json[JobView](status)
      assertEquals(view.status, "SUCCEEDED")
      assertEquals(view.stage, Some("complete"))
      assertEquals(view.error, None)
      assert(view.resultUrl.isDefined)

      val result = kit.request("GET", "/v1/jobs/" + accepted.jobId + "/result")
      assertEquals(result.status, 200, result.body)
      val answer = kit.json[QueryResponse](result)
      assertEquals(answer.status, "completed")
      assert(!answer.answer.abstained)
      assert(answer.answer.text.contains("24"), answer.answer.text)

      // The id the caller was given at acceptance must resolve for explain.
      val explain = kit.request("GET", "/v1/explain/" + accepted.queryId)
      assertEquals(explain.status, 200, explain.body)
      assertEquals(
        kit.json[dev.scholarchain.services.api.ExplainView](explain).queryId,
        answer.queryId
      )
    } finally kit.close()
  }

  test("the result endpoint reports 409 while the job is still running") {
    var blocking: BlockingGateway = null
    val kit = ServiceFixture.fakeKit { gateway =>
      blocking = new BlockingGateway(gateway)
      blocking
    }
    try {
      val acceptedResponse =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(acceptedResponse.status, 202, acceptedResponse.body)
      val accepted = kit.json[QueryAcceptedResponse](acceptedResponse)

      assert(blocking.started.await(5, TimeUnit.SECONDS))
      val running = kit.request("GET", "/v1/jobs/" + accepted.jobId + "/result")
      assertEquals(running.status, 409, running.body)
      assertEquals(kit.error(running).error.code, "JOB_NOT_FINISHED")

      blocking.release.countDown()
      val job = kit.stack.jobService.await(accepted.jobId, 10000L)
      assertEquals(job.map(_.status), Some("SUCCEEDED"))
      val result = kit.request("GET", "/v1/jobs/" + accepted.jobId + "/result")
      assertEquals(result.status, 200, result.body)
    } finally {
      if (blocking != null) blocking.release.countDown()
      kit.close()
    }
  }

  test("an unknown job is 404 and a malformed job id is 400") {
    val kit = ServiceFixture.realKit()
    try {
      val missing = kit.request("GET", "/v1/jobs/job-00000000000000000000")
      assertEquals(missing.status, 404)
      assertEquals(kit.error(missing).error.code, "NOT_FOUND")

      val malformed = kit.request("GET", "/v1/jobs/not-a-job")
      assertEquals(malformed.status, 400)
      assertEquals(kit.error(malformed).error.code, "INVALID_PATH_PARAMETER")
    } finally kit.close()
  }
}
