package dev.scholarchain.storage.neptune

import java.time.Duration

import scala.jdk.CollectionConverters._

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model.BadRequestException
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryRequest
import software.amazon.awssdk.services.neptunedata.model.ExecuteOpenCypherQueryResponse
import software.amazon.awssdk.services.neptunedata.model.Format
import software.amazon.awssdk.services.neptunedata.model.InternalFailureException
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobRequest
import software.amazon.awssdk.services.neptunedata.model.StartLoaderJobResponse

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.sdk.ScriptedSdkClient

/** Request and error mapping for [[NeptuneSdkRuntime]], proved without a network call.
  *
  * Every test scripts the `NeptunedataClient` interface through a dynamic proxy, so the assertion
  * sees the exact SDK request object the runtime built and the runtime sees the exact exception the
  * service would raise.
  */
class NeptuneSdkRuntimeSpec extends munit.FunSuite {

  private val config = StorageConfig.localPlaceholder.copy(baseDelayMillis = 0L)

  /** Clearly synthetic: the account field is twelve zeros, not a real account id. */
  private val loaderRoleArn =
    "arn:aws:iam::" + ("0" * 12) + ":role/scholarchain-loader-placeholder"

  private val transientFailure =
    InternalFailureException.builder().statusCode(500).message("simulated 5xx").build()

  private val nonRetryableFailure =
    BadRequestException.builder().statusCode(400).message("simulated 400").build()

  private def runtime(
      script: Vector[Either[Throwable, AnyRef]]
  ): (NeptuneSdkRuntime, ScriptedSdkClient) = {
    val (client, calls) = ScriptedSdkClient.proxy(classOf[NeptunedataClient], script)
    (new NeptuneSdkRuntime(client, config, loaderRoleArn), calls)
  }

  private def loaderResponse(loadId: String): StartLoaderJobResponse =
    StartLoaderJobResponse
      .builder()
      .status("200 OK")
      .payload(Map("loadId" -> loadId).asJava)
      .build()

  private def document(entries: (String, Document)*): Document = {
    val map = new java.util.LinkedHashMap[String, Document]()
    entries.foreach { case (name, value) =>
      map.put(name, value)
      ()
    }
    Document.fromMap(map)
  }

  private def queryResponse(rows: Document*): ExecuteOpenCypherQueryResponse =
    ExecuteOpenCypherQueryResponse
      .builder()
      .results(document("results" -> Document.fromList(rows.asJava)))
      .build()

  test("startBulkLoad sends the loader contract and returns the load id") {
    val (rt, calls) = runtime(Vector(Right(loaderResponse("load-42"))))
    val result = rt.startBulkLoad(
      jobName = "scholarchain-vertex",
      s3Url = "s3://scholarchain-bucket/graph/vertex.csv",
      updateStrategy = "merge"
    )
    assertEquals(result, Right("load-42"))
    assertEquals(calls.callCount("startLoaderJob"), 1)
    val request = calls.requests.head.asInstanceOf[StartLoaderJobRequest]
    assertEquals(request.source(), "s3://scholarchain-bucket/graph/vertex.csv")
    assertEquals(request.format(), Format.CSV)
    assertEquals(request.modeAsString(), "merge")
    assertEquals(request.s3BucketRegionAsString(), config.region)
    assertEquals(request.iamRoleArn(), loaderRoleArn)
    assertEquals(calls.unconsumed, 0)
  }

  test("every call carries a bounded per-call timeout") {
    val (rt, calls) = runtime(Vector(Right(loaderResponse("load-7"))))
    assertEquals(rt.startBulkLoad("job", "s3://bucket/key.csv", "merge"), Right("load-7"))
    val request = calls.requests.head.asInstanceOf[StartLoaderJobRequest]
    assert(request.overrideConfiguration().isPresent)
    assertEquals(
      request.overrideConfiguration().get().apiCallTimeout().get(),
      NeptuneSdkRuntime.DefaultTimeout
    )
    assertEquals(
      request.overrideConfiguration().get().apiCallAttemptTimeout().get(),
      NeptuneSdkRuntime.DefaultTimeout
    )
    assertEquals(NeptuneSdkRuntime.DefaultTimeout, Duration.ofSeconds(30L))
  }

  test("query sends the cypher text and parameter JSON and maps every result value") {
    val results = document(
      "results" -> Document.fromList(
        Vector(
          document(
            "id" -> Document.fromString("sch1:" + ("a" * 64)),
            "count" -> Document.fromNumber(42),
            "active" -> Document.fromBoolean(true),
            "missing" -> Document.fromNull(),
            "tags" -> Document.fromList(
              Vector(Document.fromString("graph"), Document.fromString("ml")).asJava
            ),
            "nested" -> document("k" -> Document.fromString("v"))
          )
        ).asJava
      )
    )
    val (rt, calls) = runtime(
      Vector(Right(ExecuteOpenCypherQueryResponse.builder().results(results).build()))
    )
    val params = Map(
      "id" -> StorageValue.Text("sch1:" + ("a" * 64)),
      "limit" -> StorageValue.Number(BigDecimal(5))
    )
    val rows = rt.query("MATCH (n) RETURN n", params).toOption.get
    assertEquals(rows.size, 1)
    val row = rows.head
    assertEquals(row.get("id"), Some(StorageValue.Text("sch1:" + ("a" * 64))))
    assertEquals(row.get("count"), Some(StorageValue.Number(BigDecimal(42))))
    assertEquals(row.get("active"), Some(StorageValue.Bool(true)))
    assertEquals(row.get("missing"), Some(StorageValue.NullValue))
    assertEquals(row.get("tags"), Some(StorageValue.TextList(Vector("graph", "ml"))))
    assertEquals(
      row.get("nested"),
      Some(StorageValue.Record(Vector("k" -> StorageValue.Text("v"))))
    )

    val request = calls.requests.head.asInstanceOf[ExecuteOpenCypherQueryRequest]
    assertEquals(request.openCypherQuery(), "MATCH (n) RETURN n")
    val parsed = ujson.read(request.parameters())
    assertEquals(parsed.obj("id").str, "sch1:" + ("a" * 64))
    assertEquals(parsed.obj("limit").num, 5.0)
    assert(request.overrideConfiguration().isPresent)
  }

  test("a transient failure is retried and succeeds on the second attempt") {
    val (rt, calls) =
      runtime(Vector(Left(transientFailure), Right(loaderResponse("load-after-retry"))))
    val result = rt.startBulkLoad("job", "s3://bucket/key.csv", "merge")
    assertEquals(result, Right("load-after-retry"))
    assertEquals(calls.callCount("startLoaderJob"), 2)
  }

  test("a transport failure is retried and then reported as BackendUnavailable") {
    val transport = SdkClientException.create("connection reset")
    val script: Vector[Either[Throwable, AnyRef]] =
      Vector.fill(config.maxAttempts)(Left(transport))
    val (rt, calls) = runtime(script)
    val result = rt.query("MATCH (n) RETURN n", Map.empty)
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
    assertEquals(calls.callCount("executeOpenCypherQuery"), config.maxAttempts)
  }

  test("a non-retryable failure is attempted once and mapped to BackendUnavailable") {
    val (rt, calls) =
      runtime(Vector(Left(nonRetryableFailure), Right(loaderResponse("must-not-be-used"))))
    val result = rt.startBulkLoad("job", "s3://bucket/key.csv", "merge")
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
    assertEquals(calls.callCount("startLoaderJob"), 1)
    assertEquals(calls.unconsumed, 1)
  }

  test("a failure detail names the job but never a credential") {
    val (rt, calls) = runtime(Vector(Left(nonRetryableFailure)))
    val result = rt.startBulkLoad("nightly-vertex", "s3://bucket/key.csv", "merge")
    val detail = result.left.toOption.get.asInstanceOf[StorageError.BackendUnavailable].detail
    assert(detail.contains("nightly-vertex"))
    assert(!detail.contains(loaderRoleArn))
  }

  test("a response without a loadId is malformed metadata") {
    val (rt, _) = runtime(Vector(Right(StartLoaderJobResponse.builder().build())))
    val result = rt.startBulkLoad("job", "s3://bucket/key.csv", "merge")
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedMetadata]))
  }

  test("a result row that is not an object is a malformed row") {
    val (rt, _) = runtime(
      Vector(
        Right(
          ExecuteOpenCypherQueryResponse
            .builder()
            .results(
              document("results" -> Document.fromList(Vector(Document.fromString("x")).asJava))
            )
            .build()
        )
      )
    )
    val result = rt.query("MATCH (n) RETURN n", Map.empty)
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedRow]))
  }

  test("blank inputs and a non-s3 source are rejected without a call") {
    val (rt, calls) = runtime(Vector.empty)
    assert(
      rt.startBulkLoad("  ", "s3://bucket/key.csv", "merge")
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.startBulkLoad("job", "  ", "merge")
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.startBulkLoad("job", "file:///tmp/key.csv", "merge")
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.startBulkLoad("job", "s3://bucket/key.csv", "  ")
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(rt.query("   ", Map.empty).left.exists(_.isInstanceOf[StorageError.IllegalIdentifier]))
    assertEquals(calls.calls.size, 0)
  }

  test("a blank loader role ARN is rejected as invalid configuration") {
    val (client, calls) = ScriptedSdkClient.proxy(classOf[NeptunedataClient], Vector.empty)
    val rt = new NeptuneSdkRuntime(client, config, "  ")
    val result = rt.startBulkLoad("job", "s3://bucket/key.csv", "merge")
    assert(result.left.exists(_.isInstanceOf[StorageError.InvalidConfiguration]))
    assertEquals(calls.calls.size, 0)
  }

  test("the built client is addressed to the cluster endpoint, not a regional default") {
    // Phase 16: `NeptunedataClient.builder().region(...)` alone targets a host that does not exist
    // for a private cluster, so every graph read failed with UnknownHostException.
    val client = NeptuneSdkRuntime.buildClient(
      "us-east-2",
      "example.cluster-abc123.us-east-2.neptune.amazonaws.com",
      8182
    )
    try {
      val seen = client.serviceClientConfiguration().endpointOverride()
      assert(seen.isPresent, "the client must carry an endpoint override")
      assertEquals(
        seen.get.toString,
        "https://example.cluster-abc123.us-east-2.neptune.amazonaws.com:8182"
      )
    } finally client.close()
  }

  test("an unusable endpoint or port is refused before any client exists") {
    intercept[IllegalArgumentException](NeptuneSdkRuntime.endpointUri(" ", 8182))
    intercept[IllegalArgumentException](NeptuneSdkRuntime.endpointUri("https://host", 8182))
    intercept[IllegalArgumentException](NeptuneSdkRuntime.endpointUri("host/path", 8182))
    intercept[IllegalArgumentException](NeptuneSdkRuntime.endpointUri("host", 0))
    intercept[IllegalArgumentException](NeptuneSdkRuntime.endpointUri("host", 70000))
    assertEquals(NeptuneSdkRuntime.endpointUri(" host ", 8182).toString, "https://host:8182")
  }
}
