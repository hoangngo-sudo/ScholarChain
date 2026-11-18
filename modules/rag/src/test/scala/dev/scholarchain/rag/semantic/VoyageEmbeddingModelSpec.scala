package dev.scholarchain.rag.semantic

import dev.scholarchain.rag.remote.HttpRequest
import dev.scholarchain.rag.remote.JavaHttpTransport
import dev.scholarchain.rag.remote.RecordingHttpTransport
import dev.scholarchain.rag.remote.SecretError
import dev.scholarchain.rag.remote.SecretRef
import dev.scholarchain.rag.remote.TransportError

/** Focused tests for the Voyage AI embedding client.
  *
  * Every test uses a recording transport: no live call is made and no real API key exists. The
  * sample key below is a fixed test string, and several tests assert that it never appears in a
  * failure message, in the request body or outside the authorization header.
  */
class VoyageEmbeddingModelSpec extends munit.FunSuite {

  private val sampleKey = "voyage-test-key-0123456789"

  /** A test fixture model id. Production code has no default; a test may name a model. */
  private val testModelId = "voyage-4-lite"

  private def keyRef: SecretRef =
    SecretRef.inMemory(SecretRef.VoyageApiKeyEnvironment, sampleKey)

  private def newModel(
      transport: dev.scholarchain.rag.remote.HttpTransport,
      inputType: VoyageInputType = VoyageInputType.Document
  ): VoyageEmbeddingModel =
    new VoyageEmbeddingModel(transport, keyRef, testModelId, inputType = inputType)

  private def jsonArray(values: Vector[ujson.Value]): ujson.Arr = {
    val buffer = scala.collection.mutable.ArrayBuffer.empty[ujson.Value]
    values.foreach(value => buffer += value)
    ujson.Arr(buffer)
  }

  private def embeddingResponse(values: Vector[Double]): String =
    ujson
      .Obj(
        "data" -> ujson.Arr(
          ujson.Obj(
            "embedding" -> jsonArray(values.map(value => ujson.Num(value))),
            "index" -> ujson.Num(0)
          )
        ),
        "model" -> ujson.Str(testModelId)
      )
      .render()

  private val pinnedVector: Vector[Double] =
    Vector.fill(VoyageEmbeddingModel.DefaultDimension)(0.125)

  private def failureMessage(result: Either[SemanticError, Vector[Float]]): String =
    result match {
      case Left(error) => error.message
      case Right(_) => fail("expected a failure, found a vector")
    }

  test("the happy path sends the pinned request and returns a 1024-dimension vector") {
    val transport = RecordingHttpTransport.replying(200, embeddingResponse(pinnedVector))
    val voyage = newModel(transport)

    val vector = voyage
      .embed("Graph analysis over coauthor networks")
      .getOrElse(fail("the embedding failed"))

    assertEquals(vector.size, 1024)
    assertEquals(
      voyage.version,
      EmbeddingModelVersion("voyage-4-lite-d1024", 1024, "voyage-4", "voyage-ai")
    )
    assertEquals(transport.requestCount, 1)

    val sent = transport.requests.head
    assertEquals(sent.method, "POST")
    assertEquals(sent.url, "https://api.voyageai.com/v1/embeddings")
    assertEquals(sent.headers.keySet, Set("Authorization", "Content-Type", "Accept"))
    assertEquals(sent.headers.get("Authorization"), Some("Bearer " + sampleKey))
    assertEquals(sent.headers.get("Content-Type"), Some("application/json"))
    assertEquals(sent.timeout, VoyageEmbeddingModel.DefaultTimeout)
    assert(!sent.body.contains(sampleKey), "the API key must never appear in the request body")
    assertEquals(
      ujson.read(sent.body),
      ujson.Obj(
        "input" -> ujson.Arr(ujson.Str("Graph analysis over coauthor networks")),
        "model" -> ujson.Str(testModelId),
        "input_type" -> ujson.Str("document"),
        "output_dimension" -> ujson.Num(1024)
      )
    )
  }

  test("the configured input type is sent as input_type") {
    val transport = RecordingHttpTransport.replying(200, embeddingResponse(pinnedVector))
    val voyage = newModel(transport, VoyageInputType.Query)

    assert(voyage.embed("who works on coauthor networks?").isRight)
    assertEquals(ujson.read(transport.requests.head.body).obj("input_type").str, "query")
  }

  test("the declared dimension drives the request, the version and the response check") {
    val transport = RecordingHttpTransport.replying(200, embeddingResponse(Vector.fill(512)(0.5)))
    val voyage = new VoyageEmbeddingModel(transport, keyRef, testModelId, dimension = 512)

    val vector = voyage.embed("text").getOrElse(fail("the embedding failed"))

    assertEquals(vector.size, 512)
    assertEquals(voyage.version.id, "voyage-4-lite-d512")
    assertEquals(voyage.version.dimension, 512)
    assertEquals(ujson.read(transport.requests.head.body).obj("output_dimension").num, 512.0)
  }

  test("a response vector of the wrong length is a non-retryable model output error") {
    val transport = RecordingHttpTransport.replying(200, embeddingResponse(Vector.fill(512)(0.5)))

    newModel(transport).embed("text") match {
      case Left(error: SemanticError.ModelOutput) =>
        assert(error.reason.contains("512"), error.reason)
        assert(error.reason.contains("1024"), error.reason)
        assert(!SemanticError.isRetryable(error), "ModelOutput must not be retryable")
      case other => fail("expected ModelOutput, found " + other.toString)
    }
  }

  test("malformed JSON, a missing embedding and a non-numeric entry are model output errors") {
    val bodies = Vector(
      "not json at all",
      """{"data":[]}""",
      """{"data":[{"index":0}]}""",
      """{"data":[{"embedding":["not-a-number"]}]}"""
    )
    bodies.foreach { body =>
      val transport = RecordingHttpTransport.replying(200, body)
      newModel(transport).embed("text") match {
        case Left(_: SemanticError.ModelOutput) => ()
        case other => fail("body " + body + " produced " + other.toString)
      }
    }
  }

  test("429 and 5xx are the only retryable statuses") {
    Vector(429, 500, 503).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"busy"}""")
      newModel(transport).embed("text") match {
        case Left(error: SemanticError.ModelUnavailable) =>
          assert(SemanticError.isRetryable(error), "status " + status.toString + " must retry")
        case other => fail("status " + status.toString + " produced " + other.toString)
      }
    }
  }

  test("401 and other non-2xx statuses are non-retryable model output errors") {
    Vector(302, 400, 401, 403, 404, 422).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"denied"}""")
      newModel(transport).embed("text") match {
        case Left(error: SemanticError.ModelOutput) =>
          assert(!SemanticError.isRetryable(error), "status " + status.toString + " must not retry")
        case other => fail("status " + status.toString + " produced " + other.toString)
      }
    }
  }

  test("a timeout, connection failure or interruption is a retryable model unavailable error") {
    val url = VoyageEmbeddingModel.DefaultEndpoint
    val errors = Vector(
      TransportError.Timeout(url, 30000L),
      TransportError.ConnectionFailure(url, "connection refused"),
      TransportError.Interrupted(url, "the calling thread was interrupted")
    )
    errors.foreach { transportError =>
      val transport = RecordingHttpTransport.failing(transportError)
      newModel(transport).embed("text") match {
        case Left(error: SemanticError.ModelUnavailable) =>
          assert(SemanticError.isRetryable(error), transportError.toString)
        case other => fail(transportError.toString + " produced " + other.toString)
      }
    }
  }

  test("an unresolvable API key fails before any network call") {
    val transport = RecordingHttpTransport.replying(200, embeddingResponse(pinnedVector))
    val missing = new SecretRef {
      val name: String = SecretRef.VoyageApiKeyEnvironment
      def resolve(): Either[SecretError, String] = Left(SecretError.NotConfigured(name))
    }

    new VoyageEmbeddingModel(transport, missing, testModelId).embed("text") match {
      case Left(error: SemanticError.InvalidInput) => assertEquals(error.field, "apiKey")
      case other => fail("expected InvalidInput, found " + other.toString)
    }
    assertEquals(transport.requestCount, 0)
  }

  test("blank text is a model output error and sends no request") {
    Vector("", "   ", null).foreach { text =>
      val transport = RecordingHttpTransport.replying(200, embeddingResponse(pinnedVector))
      newModel(transport).embed(text) match {
        case Left(_: SemanticError.ModelOutput) => ()
        case other => fail("blank text produced " + other.toString)
      }
      assertEquals(transport.requestCount, 0)
    }
  }

  test("no failure message contains the API key") {
    Vector(400, 401, 429, 500).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"denied"}""")
      val message = failureMessage(newModel(transport).embed("text"))
      assert(!message.contains(sampleKey), message)
    }
    val failing = RecordingHttpTransport.failing(
      TransportError.ConnectionFailure(VoyageEmbeddingModel.DefaultEndpoint, "connection refused")
    )
    assert(!failureMessage(newModel(failing).embed("text")).contains(sampleKey))
  }

  test("the Java transport returns typed failures instead of throwing") {
    val transport = new JavaHttpTransport()

    assert(transport.send(null).isLeft)

    transport.send(
      HttpRequest("POST", "http://[not-a-uri", body = "{}", timeout = HttpRequest.DefaultTimeout)
    ) match {
      case Left(_: TransportError.ConnectionFailure) => ()
      case other => fail("a malformed URI produced " + other.toString)
    }

    transport.send(
      HttpRequest("BAD METHOD", "https://example.invalid/embeddings", body = "{}")
    ) match {
      case Left(_: TransportError.ConnectionFailure) => ()
      case other => fail("an illegal method produced " + other.toString)
    }
  }
}
