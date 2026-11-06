package dev.scholarchain.rag.semantic

class EmbeddingModelSpec extends munit.FunSuite {

  private val model = new LocalDeterministicEmbeddingModel

  private val goldenText = "Evidence provenance, measurement and classification."

  /** First four coordinates observed from this exact algorithm; a regression lock, not a quality
    * claim. The same values were reproduced independently before being recorded here.
    */
  private val goldenFirstFour =
    Vector(0.0, -0.40824830532073975, 0.40824830532073975, 0.40824830532073975)

  private def embed(text: String): Vector[Float] =
    model.embed(text) match {
      case Right(vector) => vector
      case Left(error) => fail("embedding failed: " + error.message)
    }

  private def assertClose(
      obtained: Double,
      expected: Double,
      tolerance: Double,
      label: String
  ): Unit =
    assert(
      math.abs(obtained - expected) <= tolerance,
      label + ": obtained " + obtained.toString + ", expected " + expected.toString
    )

  private def cosineDistance(left: Vector[Float], right: Vector[Float]): Double = {
    val dot = left.zip(right).map { case (a, b) => a.toDouble * b.toDouble }.sum
    1.0 - dot
  }

  test("the golden vector has the recorded first four coordinates and unit norm") {
    val vector = embed(goldenText)
    assertEquals(vector.size, 256)
    goldenFirstFour.zipWithIndex.foreach { case (expected, position) =>
      assertClose(vector(position).toDouble, expected, 1e-6, "coordinate " + position.toString)
    }
    val norm = math.sqrt(vector.map(value => value.toDouble * value.toDouble).sum)
    assertClose(norm, 1.0, 1e-6, "L2 norm")
    assertEquals(vector.count(value => value != 0.0f), 9)
  }

  test("embedding the same text twice returns the same vector") {
    assertEquals(model.embed(goldenText), model.embed(goldenText))
    assertEquals(model.embed("Ada Lovelace"), model.embed("Ada Lovelace"))
  }

  test("related texts are closer than unrelated texts") {
    val base = embed("graph analysis over coauthor networks")
    val related = embed("graph analytics on coauthor networks")
    val unrelated = embed("a recipe for sourdough bread")
    val relatedDistance = cosineDistance(base, related)
    val unrelatedDistance = cosineDistance(base, unrelated)
    assert(
      relatedDistance < unrelatedDistance,
      "related=" + relatedDistance.toString + " unrelated=" + unrelatedDistance.toString
    )
  }

  test("the test double declares its own identity and is not the Bedrock model") {
    assertEquals(model.version.id, "local-hashing-v1")
    assertEquals(model.version.dimension, 256)
    assertEquals(model.version.family, "hashing-trick")
    assertEquals(model.version.provider, "local-test-double")
    assert(model.version.id != BedrockEmbeddingModel.Version.id)
  }

  test("tokens are maximal letter-or-digit runs of the lowercased text") {
    assertEquals(
      LocalDeterministicEmbeddingModel.tokensOf("Ada,  Lovelace's Engine-1843!"),
      Vector("ada", "lovelace", "s", "engine", "1843")
    )
    assertEquals(LocalDeterministicEmbeddingModel.tokensOf(null), Vector.empty[String])
  }

  test("text without tokens is a model output error, not an empty vector") {
    val empty = model.embed("   ")
    val punctuation = model.embed("!!! ??? ...")
    Vector(empty, punctuation).foreach { result =>
      result match {
        case Left(SemanticError.ModelOutput(modelId, reason)) =>
          assertEquals(modelId, "local-hashing-v1")
          assertEquals(reason, "text has no tokens")
        case other => fail("expected ModelOutput, found " + other.toString)
      }
    }
  }

  test("the Bedrock descriptor refuses to call the service") {
    val descriptor = BedrockEmbeddingModel.disabled
    assertEquals(descriptor.version.id, "amazon.titan-embed-text-v2:0")
    assertEquals(descriptor.version.dimension, 1024)
    assertEquals(descriptor.version.family, "titan-text-embedding")
    assertEquals(descriptor.version.provider, "amazon-bedrock")
    assertEquals(
      descriptor.embed("anything"),
      Left(SemanticError.ModelInvocationDisabled("amazon.titan-embed-text-v2:0"))
    )
  }
}
