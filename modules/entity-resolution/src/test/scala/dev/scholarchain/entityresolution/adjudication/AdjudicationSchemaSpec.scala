package dev.scholarchain.entityresolution.adjudication

/** Behavioural specification for the closed [[AdjudicationSchema]].
  *
  * The accept cases are complete payloads; the reject cases add exactly one forbidden thing at a
  * time. That shape is deliberate: it proves the schema refuses each individual way of smuggling
  * extra meaning into an answer instead of only refusing obviously broken documents.
  */
class AdjudicationSchemaSpec extends munit.FunSuite {

  private val Valid: String =
    "{\"schemaVersion\":\"2.0.0\",\"candidateAId\":\"sch1:a\"," +
      "\"candidateBId\":\"sch1:b\",\"outcome\":\"accept\",\"confidence\":0.75," +
      "\"reasonCodes\":[\"NAME_MATCH\"],\"citedFields\":[\"name-similarity\"]," +
      "\"policyVersion\":\"er-policy-1\"," +
      "\"promptVersion\":\"er-adjudication-prompt-1\",\"modelVersion\":\"deepseek-flash\"}"

  private def decode(text: String): AdjudicationResponse =
    AdjudicationSchema.decode(text) match {
      case Right(response) => response
      case Left(error) => fail("expected a valid payload, got " + error.message)
    }

  private def rejection(text: String): AdjudicationError =
    AdjudicationSchema.decode(text) match {
      case Right(response) => fail("expected a refusal, decoded " + response.toString)
      case Left(error) => error
    }

  test("decodes a complete payload") {
    val response = decode(Valid)
    assertEquals(response.schemaVersion, "2.0.0")
    assertEquals(response.candidateAId, "sch1:a")
    assertEquals(response.candidateBId, "sch1:b")
    assertEquals(response.outcome, AdjudicationOutcome.Accept)
    assertEquals(response.confidence, 0.75)
    assertEquals(response.reasonCodes, Vector("NAME_MATCH"))
    assertEquals(response.citedFields, Vector("name-similarity"))
    assertEquals(response.policyVersion, "er-policy-1")
    assertEquals(response.promptVersion, AdjudicationPrompt.Version)
    assertEquals(response.modelVersion, "deepseek-flash")
  }

  test("the contract publishes exactly ten fields") {
    assertEquals(AdjudicationSchema.FieldNames.length, 10)
    assertEquals(
      AdjudicationSchema.FieldNames,
      Vector(
        "schemaVersion",
        "candidateAId",
        "candidateBId",
        "outcome",
        "confidence",
        "reasonCodes",
        "citedFields",
        "policyVersion",
        "promptVersion",
        "modelVersion"
      )
    )
  }

  test("refuses a missing or blank candidate id, because an answer must name its pair") {
    assert(
      rejection(Valid.replace("\"candidateAId\":\"sch1:a\",", "")).message
        .contains("$.candidateAId: missing field")
    )
    assert(
      rejection(Valid.replace("sch1:b", " ")).message
        .contains("$.candidateBId: must not be blank")
    )
  }

  test("refuses a cited-field array that is not an array of unique non-blank names") {
    assert(
      rejection(Valid.replace("[\"name-similarity\"]", "\"name-similarity\"")).message
        .contains("array")
    )
    assert(
      rejection(Valid.replace("[\"name-similarity\"]", "[\"\"]")).message
        .contains("must not be blank")
    )
    assert(
      rejection(Valid.replace("[\"name-similarity\"]", "[\"A\",\"A\"]")).message
        .contains("duplicate cited field")
    )
  }

  test("accepts an abstention that cites no field") {
    val abstention = Valid
      .replace("\"accept\"", "\"abstain\"")
      .replace("[\"name-similarity\"]", "[]")
    assertEquals(decode(abstention).citedFields, Vector.empty[String])
  }

  test("decodes every outcome code and refuses an unknown one") {
    assertEquals(
      decode(Valid.replace("\"accept\"", "\"reject\"")).outcome,
      AdjudicationOutcome.Reject
    )
    assertEquals(
      decode(Valid.replace("\"accept\"", "\"abstain\"")).outcome,
      AdjudicationOutcome.Abstain
    )
    assert(rejection(Valid.replace("\"accept\"", "\"ACCEPT\"")).message.contains("unknown outcome"))
  }

  test("refuses an unknown field rather than ignoring it") {
    val withExtra = Valid.replace("\"modelVersion\"", "\"injected\":\"ORCID\",\"modelVersion\"")
    assert(rejection(withExtra).message.contains("unknown field 'injected'"))
  }

  test("refuses an identifier-shaped field, which is the reason the schema is closed") {
    val withOrcid = Valid.replaceFirst("\\{", "{\"orcid\":\"0000-0002-1825-0097\",")
    assert(rejection(withOrcid).message.contains("unknown field 'orcid'"))
  }

  test("refuses a missing field") {
    val withoutConfidence = Valid.replace("\"confidence\":0.75,", "")
    assert(rejection(withoutConfidence).message.contains("$.confidence: missing field"))
  }

  test("refuses a blank string field") {
    assert(
      rejection(Valid.replace("\"deepseek-flash\"", "\" \"")).message
        .contains("$.modelVersion: must not be blank")
    )
  }

  test("refuses an out-of-range confidence and a non-numeric one") {
    assert(
      rejection(Valid.replace("0.75", "1.5")).message.contains("must be inside [0.0, 1.0]")
    )
    assert(rejection(Valid.replace("0.75", "\"0.75\"")).message.contains("expected a number"))
  }

  test("refuses a reason-code array that is not an array of non-blank strings") {
    assert(rejection(Valid.replace("[\"NAME_MATCH\"]", "\"NAME_MATCH\"")).message.contains("array"))
    assert(
      rejection(Valid.replace("[\"NAME_MATCH\"]", "[\"\"]")).message.contains("must not be blank")
    )
    assert(
      rejection(Valid.replace("[\"NAME_MATCH\"]", "[\"A\",\"A\"]")).message
        .contains("duplicate code")
    )
  }

  test("refuses an unsupported schema version") {
    assert(
      rejection(Valid.replace("\"2.0.0\"", "\"3.0.0\"")).message
        .contains("unsupported version 3.0.0")
    )
  }

  test("refuses a duplicate key, a trailing document and a non-object payload") {
    assert(
      rejection(Valid.replaceFirst("\\{", "{\"outcome\":\"reject\",")).message.contains("duplicate")
    )
    assert(rejection(Valid + "{}").message.contains("trailing"))
    assert(rejection("[]").message.contains("expected an object"))
    assert(rejection(null).message.contains("input is null"))
  }

  test("round-trips through canonical encoding") {
    val response = decode(Valid)
    assertEquals(decode(AdjudicationSchema.encode(response)), response)
    assertEquals(
      AdjudicationSchema.encode(response),
      "{\"schemaVersion\":\"2.0.0\",\"candidateAId\":\"sch1:a\"," +
        "\"candidateBId\":\"sch1:b\",\"outcome\":\"accept\",\"confidence\":0.750000," +
        "\"reasonCodes\":[\"NAME_MATCH\"],\"citedFields\":[\"name-similarity\"]," +
        "\"policyVersion\":\"er-policy-1\"," +
        "\"promptVersion\":\"er-adjudication-prompt-1\",\"modelVersion\":\"deepseek-flash\"}"
    )
  }

  test("renders a payload confidence with exactly six decimals") {
    val response = decode(Valid.replace("0.75", "0.123456789"))
    assertEquals(response.confidence, 0.123457)
    assert(AdjudicationSchema.encode(response).contains("\"confidence\":0.123457"))
  }

  test("the abstaining adjudicator answers with a schema-valid abstention") {
    val request = AdjudicationRequest(
      candidateAId = "sch1:a",
      candidateBId = "sch1:b",
      entityKind = dev.scholarchain.entityresolution.policy.MatchEntityKind.Author,
      features = dev.scholarchain.entityresolution.features.FeatureVector(Vector.empty),
      policyVersion = "er-policy-1",
      promptVersion = AdjudicationPrompt.Version,
      modelVersion = "no-model"
    )
    val payload = new AbstainingAdjudicator().adjudicate(request) match {
      case Right(text) => text
      case Left(error) => fail("the abstaining adjudicator must not fail: " + error.message)
    }
    val response = decode(payload)
    assertEquals(response.outcome, AdjudicationOutcome.Abstain)
    assertEquals(response.candidateAId, "sch1:a")
    assertEquals(response.candidateBId, "sch1:b")
    assertEquals(response.citedFields, Vector.empty[String])
    assertEquals(response.confidence, 0.0)
    assertEquals(
      response.reasonCodes,
      Vector(AdjudicationSchema.AdjudicationReasonCodes.ABSTAIN_BY_CONFIGURATION)
    )
    assertEquals(response.modelVersion, "no-model")
  }

  test("the abstaining adjudicator reports a null request instead of raising") {
    val result = new AbstainingAdjudicator().adjudicate(null)
    assertEquals(result.isLeft, true)
  }
}
