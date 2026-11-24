package dev.scholarchain.storage.s3vectors

import java.time.Duration

import scala.jdk.CollectionConverters._

import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model.ConflictException
import software.amazon.awssdk.services.s3vectors.model.CreateIndexRequest
import software.amazon.awssdk.services.s3vectors.model.CreateIndexResponse
import software.amazon.awssdk.services.s3vectors.model.GetIndexRequest
import software.amazon.awssdk.services.s3vectors.model.GetIndexResponse
import software.amazon.awssdk.services.s3vectors.model.Index
import software.amazon.awssdk.services.s3vectors.model.NotFoundException
import software.amazon.awssdk.services.s3vectors.model.PutVectorsRequest
import software.amazon.awssdk.services.s3vectors.model.PutVectorsResponse
import software.amazon.awssdk.services.s3vectors.model.QueryOutputVector
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsRequest
import software.amazon.awssdk.services.s3vectors.model.QueryVectorsResponse
import software.amazon.awssdk.services.s3vectors.model.ServiceUnavailableException
import software.amazon.awssdk.services.s3vectors.model.ValidationException

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.sdk.ScriptedSdkClient

/** Request and error mapping for [[S3VectorsSdkRuntime]], proved without a network call.
  *
  * Every test scripts the `S3VectorsClient` interface through a dynamic proxy, so assertions see
  * the exact SDK request object the runtime built.
  */
class S3VectorsSdkRuntimeSpec extends munit.FunSuite {

  private val id = "sch1:" + ("a" * 64)
  private val index = "researcher-profile-v1"
  private val config = StorageConfig.localPlaceholder.copy(
    vectorDimension = 2,
    batchSize = 2,
    maxAttempts = 3,
    baseDelayMillis = 0L
  )

  private def key(version: String): String =
    StorageKeys.vectorKey("researcher-profile", id, version).getOrElse(fail("bad vector key"))

  private def record(version: String): VectorRecord =
    VectorRecord(
      key = key(version),
      embedding = Vector(1.0f, 0.0f),
      metadata = Vector(
        "researcherId" -> id,
        "documentType" -> "researcher-profile"
      ),
      textRef = Some("reports/profiles/" + id + ".json")
    )

  private def runtime(
      script: Vector[Either[Throwable, AnyRef]]
  ): (S3VectorsSdkRuntime, ScriptedSdkClient) = {
    val (client, calls) = ScriptedSdkClient.proxy(classOf[S3VectorsClient], script)
    (new S3VectorsSdkRuntime(client, config), calls)
  }

  private def indexResponse(dimension: Int, metric: String): GetIndexResponse =
    GetIndexResponse
      .builder()
      .index(
        Index
          .builder()
          .vectorBucketName(config.vectorBucket)
          .indexName(index)
          .dimension(Integer.valueOf(dimension))
          .distanceMetric(metric)
          .build()
      )
      .build()

  private def document(metadata: Vector[(String, String)]): Document = {
    val map = new java.util.LinkedHashMap[String, Document]()
    metadata.foreach { case (name, value) =>
      map.put(name, Document.fromString(value))
      ()
    }
    Document.fromMap(map)
  }

  private def queryResponse(
      vectorKey: String,
      distance: Float,
      metadata: Vector[(String, String)]
  ): QueryVectorsResponse =
    QueryVectorsResponse
      .builder()
      .vectors(
        Vector(
          QueryOutputVector
            .builder()
            .key(vectorKey)
            .distance(java.lang.Float.valueOf(distance))
            .metadata(document(metadata))
            .build()
        ).asJava
      )
      .build()

  private val transientFailure =
    ServiceUnavailableException.builder().statusCode(503).message("simulated 5xx").build()

  private val nonRetryableFailure =
    ValidationException.builder().statusCode(400).message("simulated 400").build()

  private val missingIndex =
    NotFoundException.builder().statusCode(404).message("missing index").build()

  private val conflict =
    ConflictException.builder().statusCode(409).message("already exists").build()

  test("ensureIndex describes first and creates an absent index with the pinned dimension") {
    val (rt, calls) = runtime(
      Vector(
        Left(missingIndex),
        Right(CreateIndexResponse.builder().build())
      )
    )
    assertEquals(rt.ensureIndex(index, 2, "cosine"), Right(()))
    assertEquals(calls.callCount("getIndex"), 1)
    assertEquals(calls.callCount("createIndex"), 1)
    val describeRequest = calls.requests.head.asInstanceOf[GetIndexRequest]
    assertEquals(describeRequest.vectorBucketName(), config.vectorBucket)
    assertEquals(describeRequest.indexName(), index)
    val createRequest = calls.requests(1).asInstanceOf[CreateIndexRequest]
    assertEquals(createRequest.vectorBucketName(), config.vectorBucket)
    assertEquals(createRequest.indexName(), index)
    assertEquals(createRequest.dimension(), Integer.valueOf(2))
    assertEquals(createRequest.distanceMetricAsString(), "cosine")
    assert(createRequest.overrideConfiguration().isPresent)
    assertEquals(
      createRequest.overrideConfiguration().get().apiCallTimeout().get(),
      Duration.ofSeconds(30L)
    )
    assertEquals(calls.unconsumed, 0)
  }

  test("ensureIndex tolerates an existing index that matches") {
    val (rt, calls) = runtime(Vector(Right(indexResponse(2, "cosine"))))
    assertEquals(rt.ensureIndex(index, 2, "cosine"), Right(()))
    assertEquals(calls.callCount("createIndex"), 0)
  }

  test("ensureIndex accepts an index created concurrently by another writer") {
    val (rt, calls) = runtime(
      Vector(
        Left(missingIndex),
        Left(conflict),
        Right(indexResponse(2, "cosine"))
      )
    )
    assertEquals(rt.ensureIndex(index, 2, "cosine"), Right(()))
    assertEquals(calls.callCount("createIndex"), 1)
    assertEquals(calls.callCount("getIndex"), 2)
  }

  test("ensureIndex rejects an existing index with a different dimension") {
    val (rt, calls) = runtime(Vector(Right(indexResponse(512, "cosine"))))
    val result = rt.ensureIndex(index, 2, "cosine")
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedMetadata]))
    assertEquals(calls.callCount("createIndex"), 0)
  }

  test("ensureIndex rejects a dimension that contradicts the configured pin") {
    val (rt, calls) = runtime(Vector.empty)
    val result = rt.ensureIndex(index, 3, "cosine")
    assert(result.left.exists(_.isInstanceOf[StorageError.InvalidConfiguration]))
    assertEquals(calls.calls.size, 0)
  }

  test("describeIndex returns the index and maps a missing index to None") {
    val (found, foundCalls) = runtime(Vector(Right(indexResponse(2, "cosine"))))
    assertEquals(
      found.describeIndex(index),
      Right(Some(dev.scholarchain.storage.port.IndexSpec(index, 2, "cosine")))
    )
    assertEquals(foundCalls.callCount("getIndex"), 1)

    val (missing, _) = runtime(Vector(Left(missingIndex)))
    assertEquals(missing.describeIndex(index), Right(None))
  }

  test("putBatch writes the exact vector fields and chunks by the configured bound") {
    val records = Vector(record("v1"), record("v2"), record("v3"))
    val (rt, calls) = runtime(
      Vector(
        Right(PutVectorsResponse.builder().build()),
        Right(PutVectorsResponse.builder().build())
      )
    )
    assertEquals(rt.putBatch(index, records), Right(()))
    assertEquals(calls.callCount("putVectors"), 2)
    val first = calls.requests(0).asInstanceOf[PutVectorsRequest]
    val second = calls.requests(1).asInstanceOf[PutVectorsRequest]
    assertEquals(first.vectorBucketName(), config.vectorBucket)
    assertEquals(first.indexName(), index)
    assertEquals(first.vectors().size(), 2)
    assertEquals(second.vectors().size(), 1)
    val vector = first.vectors().get(0)
    assertEquals(vector.key(), key("v1"))
    assertEquals(vector.data().float32().asScala.toVector.map(_.floatValue()), Vector(1.0f, 0.0f))
    assertEquals(vector.metadata().asMap().get("researcherId").asString(), id)
    assertEquals(vector.metadata().asMap().get("documentType").asString(), "researcher-profile")
    assert(first.overrideConfiguration().isPresent)
  }

  test("putBatch rejects an embedding that contradicts the pinned dimension") {
    val (rt, calls) = runtime(Vector.empty)
    val bad = record("v1").copy(embedding = Vector(1.0f))
    val result = rt.putBatch(index, Vector(bad))
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedMetadata]))
    assertEquals(calls.calls.size, 0)
  }

  test("putBatch rejects metadata that violates the vector metadata policy") {
    val (rt, calls) = runtime(Vector.empty)
    val bad = record("v1").copy(metadata = Vector("" -> "value"))
    val result = rt.putBatch(index, Vector(bad))
    assert(result.left.exists(_.isInstanceOf[StorageError.MalformedVectorMetadata]))
    assertEquals(calls.calls.size, 0)
  }

  test("putBatch with no records is a no-op") {
    val (rt, calls) = runtime(Vector.empty)
    assertEquals(rt.putBatch(index, Vector.empty), Right(()))
    assertEquals(calls.calls.size, 0)
  }

  test("a transient write failure is retried and succeeds on the second attempt") {
    val (rt, calls) = runtime(
      Vector(
        Left(transientFailure),
        Right(PutVectorsResponse.builder().build())
      )
    )
    assertEquals(rt.putBatch(index, Vector(record("v1"))), Right(()))
    assertEquals(calls.callCount("putVectors"), 2)
  }

  test("query maps topK, the embedding and the filter and returns mapped matches") {
    val metadata = Vector("researcherId" -> id, "documentType" -> "researcher-profile")
    val (rt, calls) = runtime(Vector(Right(queryResponse(key("v1"), 0.25f, metadata))))
    val matches = rt
      .query(
        index,
        Vector(1.0f, 0.0f),
        topK = 3,
        filter = Vector("documentType" -> "researcher-profile")
      )
      .toOption
      .get
    assertEquals(matches, Vector(VectorMatch(key("v1"), 0.25, metadata)))
    val request = calls.requests.head.asInstanceOf[QueryVectorsRequest]
    assertEquals(request.vectorBucketName(), config.vectorBucket)
    assertEquals(request.indexName(), index)
    assertEquals(request.topK(), Integer.valueOf(3))
    assertEquals(
      request.queryVector().float32().asScala.toVector.map(_.floatValue()),
      Vector(1.0f, 0.0f)
    )
    assertEquals(request.filter().asMap().get("documentType").asString(), "researcher-profile")
    assertEquals(request.returnMetadata(), java.lang.Boolean.TRUE)
    assertEquals(request.returnDistance(), java.lang.Boolean.TRUE)
    assert(request.overrideConfiguration().isPresent)
  }

  test(
    "a filter with several conditions is sent as $and of $eq, never as several top-level fields"
  ) {
    // Phase 16: S3 Vectors answers `{"researcherId": ..., "modelVersion": ...}` with
    // ValidationException "Invalid filter"; the same conditions under `$and` are accepted.
    val (rt, calls) =
      runtime(Vector(Right(queryResponse(key("v1"), 0.25f, Vector("researcherId" -> id)))))
    rt.query(
      index,
      Vector(1.0f, 0.0f),
      topK = 3,
      filter = Vector("researcherId" -> id, "modelVersion" -> "voyage-4-lite-d1024")
    )
    val sent = calls.requests.head.asInstanceOf[QueryVectorsRequest].filter().asMap()
    assertEquals(sent.keySet().asScala.toSet, Set("$and"))
    val conditions = sent.get("$and").asList().asScala.toVector.map(_.asMap())
    assertEquals(
      conditions.map(c =>
        c.keySet().asScala.head -> c.values().asScala.head.asMap().get("$eq").asString()
      ),
      Vector("researcherId" -> id, "modelVersion" -> "voyage-4-lite-d1024")
    )
  }

  test("a missing index on query maps to MissingTable") {
    val (rt, calls) = runtime(Vector(Left(missingIndex)))
    val result = rt.query(index, Vector(1.0f, 0.0f), 1, Vector.empty)
    assert(result.left.exists(_.isInstanceOf[StorageError.MissingTable]))
    assertEquals(calls.callCount("queryVectors"), 1)
  }

  test("a non-retryable query failure is attempted once and mapped to BackendUnavailable") {
    val (rt, calls) = runtime(
      Vector(
        Left(nonRetryableFailure),
        Right(queryResponse(key("v1"), 0.25f, Vector.empty))
      )
    )
    val result = rt.query(index, Vector(1.0f, 0.0f), 1, Vector.empty)
    assert(result.left.exists(_.isInstanceOf[StorageError.BackendUnavailable]))
    assertEquals(calls.callCount("queryVectors"), 1)
    assertEquals(calls.unconsumed, 1)
  }

  test("blank and invalid inputs are rejected without a call") {
    val (rt, calls) = runtime(Vector.empty)
    assert(
      rt.ensureIndex("  ", 2, "cosine")
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.ensureIndex(index, 2, "  ")
        .left
        .exists(_.isInstanceOf[StorageError.InvalidConfiguration])
    )
    assert(
      rt.putBatch("  ", Vector(record("v1")))
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.query("  ", Vector(1.0f, 0.0f), 1, Vector.empty)
        .left
        .exists(_.isInstanceOf[StorageError.IllegalIdentifier])
    )
    assert(
      rt.query(index, Vector.empty, 1, Vector.empty)
        .left
        .exists(_.isInstanceOf[StorageError.MalformedMetadata])
    )
    assert(
      rt.query(index, Vector(1.0f, 0.0f), 0, Vector.empty)
        .left
        .exists(_.isInstanceOf[StorageError.MalformedMetadata])
    )
    assert(
      rt.query(index, Vector(1.0f, 0.0f), 1, Vector("  " -> "value"))
        .left
        .exists(_.isInstanceOf[StorageError.MalformedMetadata])
    )
    assert(
      rt.query(index, Vector(1.0f, 0.0f), 1, Vector("a" -> "x", "a" -> "y"))
        .left
        .exists(_.isInstanceOf[StorageError.MalformedMetadata])
    )
    assertEquals(calls.calls.size, 0)
  }
}
