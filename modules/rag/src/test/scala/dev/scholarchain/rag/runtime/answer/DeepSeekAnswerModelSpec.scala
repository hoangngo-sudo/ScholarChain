package dev.scholarchain.rag.runtime.answer

import dev.scholarchain.rag.remote.HttpTransport
import dev.scholarchain.rag.remote.RecordingHttpTransport
import dev.scholarchain.rag.remote.SecretError
import dev.scholarchain.rag.remote.SecretRef
import dev.scholarchain.rag.remote.TransportError
import dev.scholarchain.rag.runtime.evidence.DeclaredValue
import dev.scholarchain.rag.runtime.evidence.EvidenceBundle
import dev.scholarchain.rag.runtime.evidence.EvidenceItem
import dev.scholarchain.rag.runtime.evidence.EvidenceKind
import dev.scholarchain.rag.runtime.identity.ResolutionSet

/** Focused tests for the DeepSeek Flash answer-synthesis client.
  *
  * Every test uses a recording transport: no live call is made and no real API key exists. The spec
  * locks the mandatory draft validation, the status mapping and the rule that the sample key never
  * appears in a failure message.
  */
class DeepSeekAnswerModelSpec extends munit.FunSuite {

  private val sampleKey = "deepseek-test-key-0123456789"
  private val configuredModel = "deepseek-flash-configured-test-id"
  private val metricId = "EV-metric-1"

  private val bundle: EvidenceBundle =
    EvidenceBundle(
      question = "How many publications does Ada Lovelace have?",
      plan = "metric lookup for publication-count",
      resolutions = ResolutionSet(Vector.empty, Vector.empty, "test-policy"),
      items = Vector(
        EvidenceItem(
          evidenceId = metricId,
          kind = EvidenceKind.Metric,
          subjectId = "sch1:ada",
          label = "publication-count",
          value = "24",
          provenance = "metric store",
          declaredValues = Vector(DeclaredValue("publication-count", "24"))
        )
      ),
      omissions = Vector.empty,
      runId = "run-test",
      metricVersion = "metrics-test"
    )

  private val request: AnswerRequest = AnswerRequest(AnswerPrompt.render(bundle), bundle)

  private def keyRef: SecretRef =
    SecretRef.inMemory(SecretRef.DeepSeekApiKeyEnvironment, sampleKey)

  private def newModel(transport: HttpTransport): DeepSeekAnswerModel =
    new DeepSeekAnswerModel(transport, keyRef, configuredModel)

  private def chatResponse(content: String): String =
    ujson
      .Obj(
        "choices" -> ujson.Arr(
          ujson.Obj(
            "index" -> ujson.Num(0),
            "message" -> ujson.Obj(
              "role" -> ujson.Str("assistant"),
              "content" -> ujson.Str(content)
            )
          )
        )
      )
      .render()

  private def jsonArray(values: Vector[ujson.Value]): ujson.Arr = {
    val buffer = scala.collection.mutable.ArrayBuffer.empty[ujson.Value]
    values.foreach(value => buffer += value)
    ujson.Arr(buffer)
  }

  private def claimObject(
      claimId: String = "C1",
      claimType: String = "metric",
      text: String = "Ada Lovelace has 24 publications.",
      value: ujson.Value = ujson.Str("24"),
      subjectId: ujson.Value = ujson.Str("sch1:ada"),
      evidenceIds: Vector[String] = Vector(metricId),
      measure: ujson.Value = ujson.Str("publication-count")
  ): ujson.Obj =
    ujson.Obj(
      "claimId" -> ujson.Str(claimId),
      "claimType" -> ujson.Str(claimType),
      "text" -> ujson.Str(text),
      "value" -> value,
      "subjectId" -> subjectId,
      "evidenceIds" -> jsonArray(evidenceIds.map(id => ujson.Str(id))),
      "measure" -> measure
    )

  private def draftContent(
      claims: Vector[ujson.Value],
      abstained: Boolean = false
  ): String =
    ujson
      .Obj(
        "summary" -> ujson.Str("Ada Lovelace has 24 publications."),
        "claims" -> jsonArray(claims),
        "uncertainties" -> ujson.Arr(),
        "abstained" -> ujson.Bool(abstained)
      )
      .render()

  private def draftWith(claim: ujson.Value): Either[AnswerError, AnswerDraft] =
    newModel(RecordingHttpTransport.replying(200, chatResponse(draftContent(Vector(claim)))))
      .draft(request)

  private def malformedReason(result: Either[AnswerError, AnswerDraft]): String =
    result match {
      case Left(error: AnswerError.MalformedOutput) => error.reason
      case other => fail("expected MalformedOutput, found " + other.toString)
    }

  test("the happy path sends the configured model and returns a validated draft") {
    val transport = RecordingHttpTransport.replying(
      200,
      chatResponse(draftContent(Vector(claimObject())))
    )
    val model = newModel(transport)

    val draft = model.draft(request).getOrElse(fail("the draft failed"))

    assertEquals(draft.summary, "Ada Lovelace has 24 publications.")
    assertEquals(draft.claims.size, 1)
    val claim = draft.claims.head
    assertEquals(claim.claimId, "C1")
    assertEquals(claim.claimType, ClaimType.Metric)
    assertEquals(claim.text, "Ada Lovelace has 24 publications.")
    assertEquals(claim.value, Some("24"))
    assertEquals(claim.subjectId, Some("sch1:ada"))
    assertEquals(claim.evidenceIds, Vector(metricId))
    assertEquals(claim.measure, Some("publication-count"))
    assert(!draft.abstained)
    assertEquals(model.modelId, configuredModel)
    assertEquals(model.promptVersion, AnswerPrompt.Version)

    assertEquals(transport.requestCount, 1)
    val sent = transport.requests.head
    assertEquals(sent.method, "POST")
    assertEquals(sent.url, "https://api.deepseek.com/chat/completions")
    assertEquals(sent.headers.keySet, Set("Authorization", "Content-Type", "Accept"))
    assertEquals(sent.headers.get("Authorization"), Some("Bearer " + sampleKey))
    assertEquals(sent.timeout, DeepSeekAnswerModel.DefaultTimeout)
    assert(!sent.body.contains(sampleKey), "the API key must never appear in the request body")

    val body = ujson.read(sent.body).obj
    assertEquals(body("model").str, configuredModel)
    assertEquals(body("temperature").num, 0.0)
    assertEquals(body("response_format").obj("type").str, "json_object")
    val messages = body("messages").arr.toVector
    assertEquals(messages.size, 2)
    assertEquals(messages.head.obj("role").str, "system")
    assert(
      messages.head.obj("content").str.contains("JSON object only"),
      messages.head.obj("content").str
    )
    assertEquals(messages(1).obj("role").str, "user")
    assert(
      messages(1).obj("content").str.contains(bundle.question),
      messages(1).obj("content").str
    )
  }

  test("non-JSON assistant content is malformed output") {
    val transport = RecordingHttpTransport.replying(
      200,
      chatResponse("Here is your answer, in prose rather than JSON.")
    )

    newModel(transport).draft(request) match {
      case Left(error: AnswerError.MalformedOutput) =>
        assert(error.reason.contains("JSON"), error.reason)
      case other => fail("expected MalformedOutput, found " + other.toString)
    }
  }

  test("an unknown evidence id rejects the whole draft, not only the bad claim") {
    val valid = claimObject()
    val unknown = claimObject(claimId = "C2", evidenceIds = Vector("EV-does-not-exist-1"))
    val transport = RecordingHttpTransport.replying(
      200,
      chatResponse(draftContent(Vector(valid, unknown)))
    )

    val reason = malformedReason(newModel(transport).draft(request))
    assert(reason.contains("EV-does-not-exist-1"), reason)
    assert(reason.contains("C2"), reason)
  }

  test("a claim with an empty evidenceIds array is rejected") {
    val reason = malformedReason(draftWith(claimObject(evidenceIds = Vector.empty)))
    assert(reason.contains("cites no evidence"), reason)
  }

  test("a numeric claim with no value is rejected") {
    val noValue = malformedReason(draftWith(claimObject(value = ujson.Null)))
    assert(noValue.contains("no value"), noValue)

    val numericLiteral = malformedReason(draftWith(claimObject(value = ujson.Num(24))))
    assert(numericLiteral.contains("not a JSON string"), numericLiteral)
  }

  test("a claim with no claimId, claimType or text is rejected") {
    val variants = Vector(
      claimObject(claimId = ""),
      claimObject(claimType = ""),
      claimObject(text = ""),
      claimObject(claimType = "not-a-claim-type")
    )
    variants.foreach { claim =>
      val transport = RecordingHttpTransport.replying(
        200,
        chatResponse(draftContent(Vector(claim)))
      )
      newModel(transport).draft(request) match {
        case Left(_: AnswerError.MalformedOutput) => ()
        case other => fail("claim " + claim.render() + " produced " + other.toString)
      }
    }
  }

  test("a numeric claim without a measure is rejected before verification") {
    val reason = malformedReason(draftWith(claimObject(measure = ujson.Null)))
    assert(reason.contains("measure"), reason)
  }

  test("an abstaining draft with no claims is accepted") {
    val content = ujson
      .Obj(
        "summary" -> ujson.Str("The evidence does not answer the question."),
        "claims" -> ujson.Arr(),
        "uncertainties" -> ujson.Arr(ujson.Str("no deterministic evidence for the question")),
        "abstained" -> ujson.Bool(true)
      )
      .render()
    val transport = RecordingHttpTransport.replying(200, chatResponse(content))

    val draft = newModel(transport).draft(request).getOrElse(fail("the draft failed"))

    assert(draft.abstained)
    assertEquals(draft.claims, Vector.empty)
    assertEquals(draft.uncertainties, Vector("no deterministic evidence for the question"))
  }

  test("429 and 5xx are retryable model unavailable errors") {
    Vector(429, 500, 503).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"busy"}""")
      newModel(transport).draft(request) match {
        case Left(_: AnswerError.ModelUnavailable) => ()
        case other => fail("status " + status.toString + " produced " + other.toString)
      }
    }
  }

  test("401 and other non-transient non-2xx statuses are malformed output") {
    Vector(400, 401, 403, 404, 422).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"denied"}""")
      newModel(transport).draft(request) match {
        case Left(_: AnswerError.MalformedOutput) => ()
        case other => fail("status " + status.toString + " produced " + other.toString)
      }
    }
  }

  test("a transport timeout is a model unavailable error") {
    val transport = RecordingHttpTransport.failing(
      TransportError.Timeout(DeepSeekAnswerModel.DefaultEndpoint, 30000L)
    )
    newModel(transport).draft(request) match {
      case Left(_: AnswerError.ModelUnavailable) => ()
      case other => fail("expected ModelUnavailable, found " + other.toString)
    }
  }

  test("a response with no choices is malformed output") {
    val transport = RecordingHttpTransport.replying(200, """{"id":"x"}""")
    val reason = malformedReason(newModel(transport).draft(request))
    assert(reason.contains("choices"), reason)
  }

  test("an unresolvable API key stops before any network call") {
    val transport = RecordingHttpTransport.replying(
      200,
      chatResponse(draftContent(Vector(claimObject())))
    )
    val missing = new SecretRef {
      val name: String = SecretRef.DeepSeekApiKeyEnvironment
      def resolve(): Either[SecretError, String] = Left(SecretError.NotConfigured(name))
    }

    new DeepSeekAnswerModel(transport, missing, configuredModel).draft(request) match {
      case Left(_: AnswerError.ModelInvocationDisabled) => ()
      case other => fail("expected ModelInvocationDisabled, found " + other.toString)
    }
    assertEquals(transport.requestCount, 0)
  }

  test("no failure message contains the API key") {
    Vector(400, 401, 429, 500).foreach { status =>
      val transport = RecordingHttpTransport.replying(status, """{"error":"denied"}""")
      newModel(transport).draft(request) match {
        case Left(error) => assert(!error.message.contains(sampleKey), error.message)
        case Right(_) => fail("status " + status.toString + " unexpectedly succeeded")
      }
    }
    val malformed = newModel(
      RecordingHttpTransport.replying(200, chatResponse("not json"))
    ).draft(request)
    malformed match {
      case Left(error) => assert(!error.message.contains(sampleKey), error.message)
      case Right(_) => fail("malformed content unexpectedly succeeded")
    }
    val failing = RecordingHttpTransport.failing(
      TransportError.ConnectionFailure(DeepSeekAnswerModel.DefaultEndpoint, "connection refused")
    )
    newModel(failing).draft(request) match {
      case Left(error) => assert(!error.message.contains(sampleKey), error.message)
      case Right(_) => fail("a transport failure unexpectedly succeeded")
    }
  }
}
