package dev.scholarchain.services

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api._
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.http.{HttpRequest, ServiceRole, ServiceStack}
import dev.scholarchain.services.runtime.LocalRuntime
import upickle.default.{ReadWriter, read, write}

/** The wire contract, checked against the published examples.
  *
  * The examples live in `src/contract/resources/api-examples.json` and are the same shapes a reader
  * sees in the Phase 10 report. A change to a codec without the example, or the example without the
  * codec, fails here.
  */
class ApiContractSpec extends munit.FunSuite {

  private lazy val examples: ujson.Value = {
    val stream = getClass.getResourceAsStream("/api-examples.json")
    assert(stream != null, "api-examples.json is missing from the contract resources")
    val text =
      try scala.io.Source.fromInputStream(stream, "UTF-8").mkString
      finally stream.close()
    ujson.read(text)
  }

  private def roundTrip[A: ReadWriter](value: ujson.Value): A = {
    val first = read[A](write(value))
    val second = read[A](write(first))
    assertEquals(second, first)
    first
  }

  test("every documented error code maps to its documented HTTP status") {
    val expected = Map(
      ErrorCode.InvalidJson -> 400,
      ErrorCode.InvalidParameter -> 400,
      ErrorCode.InvalidPathParameter -> 400,
      ErrorCode.Unauthorized -> 401,
      ErrorCode.Forbidden -> 403,
      ErrorCode.NotFound -> 404,
      ErrorCode.MethodNotAllowed -> 405,
      ErrorCode.UnsupportedMediaType -> 415,
      ErrorCode.IdempotencyConflict -> 409,
      ErrorCode.IdempotencyInProgress -> 409,
      ErrorCode.JobNotFinished -> 409,
      ErrorCode.JobNotSucceeded -> 409,
      ErrorCode.PayloadTooLarge -> 413,
      ErrorCode.UnsupportedConstraint -> 422,
      ErrorCode.ValidationFailed -> 422,
      ErrorCode.RateLimited -> 429,
      ErrorCode.QueueSaturated -> 429,
      ErrorCode.InternalError -> 500,
      ErrorCode.DownstreamFailure -> 502,
      ErrorCode.NotReady -> 503,
      ErrorCode.CircuitOpen -> 503,
      ErrorCode.QueryTimeout -> 504,
      ErrorCode.JobTimedOut -> 504
    )
    expected.foreach { case (code, status) =>
      assertEquals(ErrorCode.statusFor(code), status, code)
    }
  }

  test("every published request and response example round-trips through the codecs") {
    val request = roundTrip[QueryRequest](examples("queryRequest"))
    assert(request.question.nonEmpty)
    roundTrip[QueryResponse](examples("queryResponse"))
    roundTrip[QueryAcceptedResponse](examples("queryAccepted"))
    roundTrip[JobView](examples("jobView"))
    roundTrip[EvidenceView](examples("evidenceView"))
    roundTrip[GraphNodeView](examples("graphNode"))
    roundTrip[GraphNeighborhoodView](examples("graphNeighborhood"))
    roundTrip[ExplainView](examples("explainView"))
    roundTrip[HealthView](examples("healthView"))
    val error = roundTrip[ErrorEnvelope](examples("errorEnvelope"))
    assertEquals(ErrorCode.statusFor(error.error.code), 401)
  }

  test("the examples carry the gate's required fields") {
    val query = roundTrip[QueryResponse](examples("queryResponse"))
    assert(query.answer.claims.forall(_.evidenceIds.nonEmpty))
    assertEquals(query.verificationStatus, "verified")
    assert(query.evidenceIds.nonEmpty)

    val graph = roundTrip[GraphNeighborhoodView](examples("graphNeighborhood"))
    assert(graph.edges.nonEmpty)
    assert(graph.edgeTypes == Vector("COAUTHORED_WITH"))
    val endpointIds = graph.edges.flatMap(edge => Vector(edge.fromId, edge.toId)).toSet
    assert(endpointIds.subsetOf(graph.nodes.map(_.nodeId).toSet))

    val job = roundTrip[JobView](examples("jobView"))
    assert(job.queryId.startsWith("job-"), "a job keeps the id it was accepted under")
    assert(job.resultUrl.isDefined)

    val health = roundTrip[HealthView](examples("healthView"))
    assert(health.checks.exists(_.name == "configuration"))
    assert(health.checks.exists(_.name == "workflow.circuit"))

    val explain = roundTrip[ExplainView](examples("explainView"))
    assert(explain.verification.nonEmpty)
    assert(explain.removedClaimIds.isEmpty)

    val error = roundTrip[ErrorEnvelope](examples("errorEnvelope"))
    assert(error.error.requestId.nonEmpty)
    assert(error.error.traceId.nonEmpty)
    assert(!error.error.message.toLowerCase(java.util.Locale.ROOT).contains("token value"))
  }

  test("the request policy rejects an unsupported constraint rather than ignoring it") {
    val request = ujson.read(
      """{"question":"How many publications does Ada Lovelace have?","operation":"rawCypher"}"""
    )
    assertEquals(QueryRequest.unsupportedFields(request), Vector("operation"))
    val allowed = ujson.read(
      """{"question":"How many publications does Ada Lovelace have?","mode":"sync"}"""
    )
    assertEquals(QueryRequest.unsupportedFields(allowed), Vector.empty)
  }

  test("the query response example has exactly the field shape a live response produces") {
    val runtime = new LocalRuntime
    val config = ServiceConfig
      .localDefault("contract-token-0123456789")
      .copy(maxRequestBytes = 4096, rateLimitPerMinute = 1000)
    val stack = ServiceStack.local(
      config,
      runtime.workflowFactory,
      runtime.graph,
      ServiceRole.All,
      () => System.currentTimeMillis()
    )
    try {
      val response = stack.router.handle(
        HttpRequest(
          method = "POST",
          path = "/v1/query",
          headers = Map(
            "authorization" -> ("Bearer " + config.apiToken),
            "content-type" -> "application/json"
          ),
          body = write(QueryRequest("How many publications does Ada Lovelace have?", None))
        )
      )
      assertEquals(response.status, 200, response.body)
      val actual = ujson.read(response.body)
      val example = ujson.read(write(read[QueryResponse](write(examples("queryResponse")))))
      assertEquals(keyPaths(actual), keyPaths(example))
    } finally stack.close()
  }

  /** Every object key path in a JSON value; array element positions are ignored. */
  private def keyPaths(value: ujson.Value, prefix: String = ""): Set[String] = value match {
    case ujson.Obj(map) =>
      map.keys.flatMap(key => Set(prefix + key) ++ keyPaths(map(key), prefix + key + ".")).toSet
    case ujson.Arr(items) => items.flatMap(item => keyPaths(item, prefix)).toSet
    case _ => Set.empty
  }
}
