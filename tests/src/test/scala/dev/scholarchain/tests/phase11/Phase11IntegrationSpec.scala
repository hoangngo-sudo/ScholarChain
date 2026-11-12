package dev.scholarchain.tests.phase11

import java.util.Locale

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{
  EvidenceView,
  ExplainView,
  JobView,
  QueryAcceptedResponse,
  QueryRequest,
  QueryResponse
}
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.http.{HttpRequest, HttpResponse, ServiceRole, ServiceStack}
import dev.scholarchain.services.runtime.LocalRuntime
import dev.scholarchain.storage.fake.InMemoryVectorStore
import dev.scholarchain.storage.model.{LoadResult, RejectedRecord, VectorRecord}
import dev.scholarchain.storage.s3vectors.VectorPlan
import upickle.default.{read, write}

/** Cross-phase integration tests (Phase 11, human request §3).
  *
  * These tests wire together components from Phases 6–10. Every test states which parts are real
  * production code and which are local fakes/fixtures:
  *
  *   - **real:** Phase 10 `ServiceStack` and `Router`; Phase 9 `CollaborationWorkflow` and its
  *     agents; Phase 8 `RetrievalService` and the deterministic embedding double; Phase 7 storage
  *     contracts and the in-memory vector store.
  *   - **fixture/fake:** `LocalRuntime` supplies a hand-built three-researcher fixture (not a
  *     dataset reading). `InMemoryVectorStore` is a local double. No AWS service is involved and no
  *     end-to-end data ingestion is claimed — the Parquet→row-level boundary is unsupported until
  *     the Phase 11 Dependency D decision is authorised.
  */
object Phase11Kit {

  /** A test token. It is a literal, never a credential. */
  val Token: String = "phase11-test-token-0123456789"

  def config: ServiceConfig =
    ServiceConfig
      .localDefault(Token)
      .copy(
        port = 0,
        maxRequestBytes = 4096,
        jobWorkers = 2,
        jobQueueCapacity = 4,
        rateLimitPerMinute = 1000,
        resultCapacity = 64,
        idempotencyCapacity = 64,
        circuitFailureThreshold = 3,
        circuitCooldownMillis = 60000L
      )

  /** A stack over the real Phase 9 workflow and the local fixture. Owns its resources. */
  final class Kit(val stack: ServiceStack, val token: String) extends AutoCloseable {

    def request(
        method: String,
        path: String,
        body: String = "",
        token: Option[String] = Some(Token),
        headers: Map[String, String] = Map.empty,
        query: Map[String, Vector[String]] = Map.empty,
        contentType: Option[String] = Some("application/json")
    ): HttpResponse = {
      val all = scala.collection.mutable.LinkedHashMap.empty[String, String]
      token.foreach(value => all.update("authorization", "Bearer " + value))
      contentType.foreach(value => all.update("content-type", value))
      headers.foreach { case (key, value) =>
        all.update(key.toLowerCase(Locale.ROOT), value)
      }
      stack.router.handle(HttpRequest(method, path, query, all.toMap, body))
    }

    def postQuery(
        question: String,
        mode: Option[String] = None,
        idempotencyKey: Option[String] = None
    ): HttpResponse =
      request(
        "POST",
        "/v1/query",
        write(QueryRequest(question, mode)),
        headers = idempotencyKey.map(key => Map("idempotency-key" -> key)).getOrElse(Map.empty)
      )

    def close(): Unit = stack.close()
  }

  def realKit(): Kit = {
    val runtime = new LocalRuntime
    val stack = ServiceStack.local(
      config,
      runtime.workflowFactory,
      runtime.graph,
      ServiceRole.All,
      () => System.currentTimeMillis()
    )
    new Kit(stack, Token)
  }

  /** Poll the jobs endpoint until the job reaches a terminal state (bounded). */
  def awaitJob(kit: Kit, jobId: String, timeoutMillis: Long = 10000L): JobView = {
    val deadline = System.currentTimeMillis() + timeoutMillis
    var latest = read[JobView](kit.request("GET", "/v1/jobs/" + jobId).body)
    while (
      latest.status != "SUCCEEDED" && latest.status != "FAILED" && latest.status != "TIMED_OUT" &&
      System.currentTimeMillis() < deadline
    ) {
      Thread.sleep(25L)
      latest = read[JobView](kit.request("GET", "/v1/jobs/" + jobId).body)
    }
    latest
  }
}

/** I1 — Phase 6 row counts must reconcile through the Phase 7 load contract. */
class Phase11StorageContractSpec extends munit.FunSuite {

  test("I1: a Phase 6 export row count reconciles through the Phase 7 load contract") {
    // Phase 6 exports N rows for a table; Phase 7 must account for every one of them.
    val offered = 3L
    val written = 2L
    val skipped = 0L
    val rejected = Vector(RejectedRecord("row-3", "blank identifier"))
    val result = LoadResult("neptune", "researcher", offered, written, skipped, rejected)
    assert(result.isReconciled, result.reconciliationLine)
    assertEquals(result.rejectedCount, 1L)
    // A load that claims more written than attempted must be refused, not reported as success.
    val dishonest = LoadResult("neptune", "researcher", 3L, 2L, 0L, Vector.empty)
    intercept[IllegalStateException](dishonest.requireReconciled())
  }

  test("I1: a vector upsert plan reconciles accepted + skipped + rejected against offered") {
    val record = VectorRecord("k1", Vector(1.0f, 0.0f), Vector("documentType" -> "work"), None)
    val duplicate = record.copy(key = "k1")
    val plan = VectorPlan(
      accepted = Vector(record),
      batches = Vector(Vector(record)),
      skippedDuplicates = 1L,
      rejected = Vector(RejectedRecord("k2", "metadata too large"))
    )
    assert(plan.isReconciled(3L), "offered 3 = accepted 1 + skipped 1 + rejected 1")
    assert(!plan.isReconciled(2L), "an unaccounted row must not reconcile")
  }
}

/** I2 — the storage vector port the Phase 8 retrieval service builds on. */
class Phase11VectorPortSpec extends munit.FunSuite {

  test("I2: the vector store returns the nearest neighbour with its metadata association") {
    val store = new InMemoryVectorStore
    val index = "researcher-profile-v1"
    val near = VectorRecord("doc-near", Vector(1.0f, 0.0f), Vector("kind" -> "profile"), None)
    val far = VectorRecord("doc-far", Vector(0.0f, 1.0f), Vector("kind" -> "profile"), None)
    assertEquals(store.upsert(index, Vector(near, far)).map(_.written), Right(2L))

    val hits = store.query(index, Vector(0.9f, 0.1f), 1, Vector("kind" -> "profile"))
    hits match {
      case Right(matches) =>
        assertEquals(matches.head.key, "doc-near")
        assert(matches.head.metadata.contains("kind" -> "profile"))
      case Left(error) => fail("vector query failed: " + error)
    }

    // A filter that matches nothing must return no hits, never an unfiltered fallback.
    assertEquals(
      store.query(index, Vector(1.0f, 0.0f), 1, Vector("kind" -> "absent")),
      Right(Vector.empty)
    )
  }
}

/** I5–I8 — the full request path through Phases 7–10. */
class Phase11IntegrationSpec extends munit.FunSuite {

  test("I5/I8: a verified answer flows through the real workflow with consistent identifiers") {
    val kit = Phase11Kit.realKit()
    try {
      val response = kit.postQuery("How many publications does Ada Lovelace have?")
      assertEquals(response.status, 200, response.body)
      val query = read[QueryResponse](response.body)
      assert(!query.answer.abstained, query.answer.uncertainties.mkString("; "))
      assert(query.answer.allVerified)
      assertEquals(query.verificationStatus, "verified")
      assert(query.evidenceIds.nonEmpty)
      assertEquals(query.stages.head, "plan")

      // Every evidence id resolves and agrees on the query id (Phase 7 provenance → Phase 10 view).
      query.evidenceIds.foreach { evidenceId =>
        val evidenceResponse = kit.request("GET", "/v1/evidence/" + evidenceId)
        assertEquals(evidenceResponse.status, 200, evidenceResponse.body)
        val evidence = read[EvidenceView](evidenceResponse.body)
        assertEquals(evidence.queryId, query.queryId)
      }

      // Explain agrees with the query and the audit record was persisted (Phase 9 audit).
      val explainResponse = kit.request("GET", "/v1/explain/" + query.queryId)
      assertEquals(explainResponse.status, 200, explainResponse.body)
      val explain = read[ExplainView](explainResponse.body)
      assertEquals(explain.auditQueryId, query.queryId)
      query.evidenceIds.foreach(id => assert(explain.evidenceIds.contains(id), id))
      assertEquals(explain.auditPersisted, true)
      assertEquals(explain.abstained, false)

      // Trace headers are present and match the body (Phase 10 request tracing).
      assert(response.header("X-Request-Id").exists(_.nonEmpty))
      assert(response.header("X-Trace-Id").exists(_.nonEmpty))
      assertEquals(response.header("X-Request-Id"), Some(query.requestId))
      assertEquals(response.header("X-Trace-Id"), Some(query.traceId))
    } finally kit.close()
  }

  test("I6: async submit → completion → result → explain resolves the same query") {
    val kit = Phase11Kit.realKit()
    try {
      val accepted =
        kit.postQuery("How many publications does Ada Lovelace have?", mode = Some("async"))
      assertEquals(accepted.status, 202, accepted.body)
      val job = read[QueryAcceptedResponse](accepted.body)
      assert(job.jobId.nonEmpty)
      assert(accepted.header("Location").contains(job.statusUrl))

      val view = Phase11Kit.awaitJob(kit, job.jobId)
      assertEquals(view.status, "SUCCEEDED", view.error.map(_.message).getOrElse(""))
      assertEquals(view.queryId, job.queryId)

      val resultResponse = kit.request("GET", "/v1/jobs/" + job.jobId + "/result")
      assertEquals(resultResponse.status, 200, resultResponse.body)
      val result = read[QueryResponse](resultResponse.body)
      assertEquals(result.queryId, job.queryId)
      assert(!result.answer.abstained)

      val explain = kit.request("GET", "/v1/explain/" + job.queryId)
      assertEquals(explain.status, 200, explain.body)
      val explainView = read[ExplainView](explain.body)
      assertEquals(explainView.queryId, job.queryId)
      assert(explainView.auditQueryId.nonEmpty)
    } finally kit.close()
  }

  test("I7: an unknown researcher abstains and names the missing identity, never guessing") {
    val kit = Phase11Kit.realKit()
    try {
      val response = kit.postQuery("How many publications does Nobody At All have?")
      assertEquals(response.status, 200, response.body)
      val query = read[QueryResponse](response.body)
      assert(query.answer.abstained)
      assertEquals(query.verificationStatus, "abstained")
      assert(query.answer.claims.isEmpty)
      assert(query.answer.uncertainties.nonEmpty)
    } finally kit.close()
  }

  test("I7: a bounded graph neighborhood is returned and bad parameters are rejected") {
    val kit = Phase11Kit.realKit()
    try {
      val nodeId = LocalRuntime.AdaId
      val ok = kit.request("GET", "/v1/graph/nodes/" + nodeId + "/neighbors")
      assertEquals(ok.status, 200, ok.body)
      val view = read[dev.scholarchain.services.api.GraphNeighborhoodView](ok.body)
      assertEquals(view.depth, 1)
      assert(view.nodes.nonEmpty)
      assert(view.edges.nonEmpty)

      // Non-integer depth is a client error, not a silent default.
      assertEquals(
        kit
          .request(
            "GET",
            "/v1/graph/nodes/" + nodeId + "/neighbors",
            query = Map("depth" -> Vector("abc"))
          )
          .status,
        400
      )
      // An unsupported query parameter is refused (typed, 422).
      assertEquals(
        kit
          .request(
            "GET",
            "/v1/graph/nodes/" + nodeId + "/neighbors",
            query = Map("bogus" -> Vector("1"))
          )
          .status,
        422
      )
    } finally kit.close()
  }
}
