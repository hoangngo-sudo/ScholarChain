package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.embedding.EmbeddingFingerprint

class ChunkingPolicySpec extends munit.FunSuite {

  private val policy = ChunkingPolicy()

  private val paragraph =
    ("Alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu. " * 5).trim

  private val longText = Vector.fill(9)(paragraph).mkString("\n\n")

  private def chunked(
      text: String = longText,
      settings: ChunkingPolicy = policy,
      documentId: String = "profile-doc"
  ): Vector[SemanticChunk] =
    ChunkingPolicy.chunk(documentId, text, settings) match {
      case Right(chunks) => chunks
      case Left(error) => fail("chunking failed: " + error.message)
    }

  private def invalidField(
      result: Either[SemanticError, Vector[SemanticChunk]]
  ): Option[String] =
    result.swap.toOption.collect { case SemanticError.InvalidInput(field, _) => field }

  test("every chunk respects maxChars and the ids are contiguous from one") {
    val chunks = chunked()
    assert(chunks.size >= 2, "the fixture must produce more than one chunk")
    chunks.foreach { chunk =>
      assert(chunk.text.length <= policy.maxChars, chunk.chunkId + " is " + chunk.text.length)
      assert(chunk.text.trim.nonEmpty, chunk.chunkId)
      assert(!chunk.text.startsWith(" "), chunk.chunkId)
      assert(!chunk.text.endsWith(" "), chunk.chunkId)
      assertEquals(chunk.textHash, EmbeddingFingerprint.textHashOf(chunk.text))
    }
    assertEquals(
      chunks.map(_.chunkId),
      (1 to chunks.size).map(position => "profile-doc-c" + position.toString).toVector
    )
    assertEquals(chunks.map(_.chunkIndex), (1 to chunks.size).toVector)
  }

  test("neighbouring chunks overlap at a word boundary within overlapChars") {
    val chunks = chunked()
    val first = chunks(0).text
    val second = chunks(1).text
    var overlap = 0
    var candidate = math.min(second.length, policy.overlapChars)
    while (candidate > 0 && overlap == 0) {
      if (first.endsWith(second.take(candidate))) overlap = candidate
      candidate -= 1
    }
    assert(overlap > 0, "no overlap was found between the first two chunks")
    assert(overlap <= policy.overlapChars, "overlap " + overlap.toString + " exceeds the policy")
    if (overlap < second.length) {
      val boundary = second.charAt(overlap)
      assert(
        boundary == '\n' || boundary == ' ',
        "the overlap must end at a word boundary, found '" + boundary.toString + "'"
      )
    }
  }

  test("no word is split across a chunk boundary") {
    val chunks = chunked()
    val sourceWords = longText.split("\\s+").toSet
    chunks.foreach { chunk =>
      val words = chunk.text.split("\\s+").filter(_.nonEmpty)
      assert(words.nonEmpty, chunk.chunkId)
      words.foreach { word =>
        assert(sourceWords.contains(word), "fragment '" + word + "' in " + chunk.chunkId)
      }
    }
  }

  test("chunking is deterministic for the same text and policy") {
    val first = chunked()
    val second = chunked()
    assertEquals(first, second)
    assertEquals(first.map(_.textHash), second.map(_.textHash))
  }

  test("chunks other than the last meet the preferred minimum size") {
    val chunks = chunked()
    chunks.dropRight(1).foreach { chunk =>
      assert(
        chunk.text.length >= policy.minChars,
        chunk.chunkId + " is only " + chunk.text.length.toString + " characters"
      )
    }
  }

  test("a short text yields one chunk with a stable id and hash") {
    val chunks = ChunkingPolicy.chunk("doc", "  Alpha beta.  ", policy) match {
      case Right(value) => value
      case Left(error) => fail("chunking failed: " + error.message)
    }
    assertEquals(chunks.size, 1)
    assertEquals(chunks.head.chunkId, "doc-c1")
    assertEquals(chunks.head.chunkIndex, 1)
    assertEquals(chunks.head.text, "Alpha beta.")
    assertEquals(chunks.head.textHash, EmbeddingFingerprint.textHashOf("Alpha beta."))
  }

  test("a final chunk below minChars is merged when the merged text still fits") {
    val head = "x" * 69
    val tail = "y" * 30
    val settings = ChunkingPolicy(maxChars = 100, minChars = 40, overlapChars = 0)
    val chunks = chunked(text = head + "\n\n" + tail, settings = settings, documentId = "merge-doc")
    assertEquals(chunks.size, 1)
    assertEquals(chunks.head.text, head + "\n" + tail)
    assert(chunks.head.text.length <= settings.maxChars)
  }

  test("a final chunk below minChars is kept when merging would exceed maxChars") {
    val head = "x" * 80
    val tail = "y" * 30
    val settings = ChunkingPolicy(maxChars = 100, minChars = 40, overlapChars = 0)
    val chunks = chunked(text = head + "\n\n" + tail, settings = settings, documentId = "keep-doc")
    assertEquals(chunks.size, 2)
    assertEquals(chunks.head.text, head)
    assertEquals(chunks(1).text, tail)
    assert(chunks(1).text.length < settings.minChars)
  }

  test("invalid policies and blank inputs are rejected with the offending field") {
    assertEquals(
      invalidField(ChunkingPolicy.chunk("doc", "text", ChunkingPolicy(maxChars = 0))),
      Some("maxChars")
    )
    assertEquals(
      invalidField(
        ChunkingPolicy.chunk("doc", "text", ChunkingPolicy(maxChars = 100, minChars = 100))
      ),
      Some("minChars")
    )
    assertEquals(
      invalidField(
        ChunkingPolicy.chunk("doc", "text", ChunkingPolicy(maxChars = 100, minChars = -1))
      ),
      Some("minChars")
    )
    assertEquals(
      invalidField(
        ChunkingPolicy.chunk(
          "doc",
          "text",
          ChunkingPolicy(maxChars = 100, minChars = 10, overlapChars = 100)
        )
      ),
      Some("overlapChars")
    )
    assertEquals(
      invalidField(
        ChunkingPolicy.chunk(
          "doc",
          "text",
          ChunkingPolicy(maxChars = 100, minChars = 10, overlapChars = -1)
        )
      ),
      Some("overlapChars")
    )
    assertEquals(invalidField(ChunkingPolicy.chunk("doc", "text", null)), Some("policy"))
    assertEquals(invalidField(ChunkingPolicy.chunk("doc", "   \n\n ", policy)), Some("text"))
    assertEquals(invalidField(ChunkingPolicy.chunk("  ", "text", policy)), Some("documentId"))
  }
}
