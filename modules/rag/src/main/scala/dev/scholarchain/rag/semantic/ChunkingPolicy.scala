package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.embedding.EmbeddingFingerprint

/** Deterministic chunking policy for rendered semantic text.
  *
  * The policy is a pure value: the same text and the same policy always produce the same chunks on
  * every host, with no clock, locale, random source or environment input.
  *
  * @param maxChars
  *   the hard upper bound of one chunk, in characters, except for a single word longer than the
  *   bound (a word is never split)
  * @param minChars
  *   the preferred lower bound; a final chunk below it is merged into its predecessor when the
  *   merged text still fits `maxChars`
  * @param overlapChars
  *   the maximum number of characters of the previous chunk repeated at the start of the next one,
  *   cut at a word boundary
  */
final case class ChunkingPolicy(
    maxChars: Int = ChunkingPolicy.DefaultMaxChars,
    minChars: Int = ChunkingPolicy.DefaultMinChars,
    overlapChars: Int = ChunkingPolicy.DefaultOverlapChars
) {

  /** `Right(this)` when the parameters are consistent, otherwise the first violated constraint. */
  def validate: Either[SemanticError, ChunkingPolicy] = {
    import SemanticError.InvalidInput
    if (maxChars <= 0)
      Left(InvalidInput("maxChars", "maxChars must be positive, found " + maxChars.toString))
    else if (minChars < 0)
      Left(InvalidInput("minChars", "minChars must not be negative, found " + minChars.toString))
    else if (minChars >= maxChars)
      Left(
        InvalidInput(
          "minChars",
          "minChars must be below maxChars, found " + minChars.toString + " and " +
            maxChars.toString
        )
      )
    else if (overlapChars < 0)
      Left(
        InvalidInput(
          "overlapChars",
          "overlapChars must not be negative, found " + overlapChars.toString
        )
      )
    else if (overlapChars >= maxChars)
      Left(
        InvalidInput(
          "overlapChars",
          "overlapChars must be below maxChars, found " + overlapChars.toString + " and " +
            maxChars.toString
        )
      )
    else Right(this)
  }
}

object ChunkingPolicy {

  /** Default hard upper bound of one chunk. */
  val DefaultMaxChars: Int = 1200

  /** Default preferred lower bound of one chunk. */
  val DefaultMinChars: Int = 200

  /** Default repeated-prefix length between neighbouring chunks. */
  val DefaultOverlapChars: Int = 120

  private final case class Unit(separator: String, text: String)

  private final case class Packed(text: String, overlapPrefix: Int)

  /** Split `text` into deterministic chunks.
    *
    * The text is normalized (line endings folded to `\n`, trimmed) and split into paragraphs, then
    * sentences, then words. Packing is greedy up to `maxChars`; a break preferred at a paragraph or
    * sentence boundary, and a word is never split. The next chunk starts with an overlap suffix of
    * the previous chunk cut at a word boundary, capped at `overlapChars` and always keeping the
    * chunk within `maxChars`.
    *
    * Chunk ids are `<documentId>-c<1-based index>` and each chunk carries the SHA-256 of exactly
    * its own text.
    */
  def chunk(
      documentId: String,
      text: String,
      policy: ChunkingPolicy
  ): Either[SemanticError, Vector[SemanticChunk]] =
    for {
      active <- Option(policy)
        .toRight(SemanticError.InvalidInput("policy", "chunking policy is null"))
      validated <- active.validate
      id <- requireText("documentId", documentId)
      body <- requireText("text", text)
      chunks <- packDocument(id, body, validated)
    } yield chunks

  private def requireText(field: String, value: String): Either[SemanticError, String] =
    if (value == null || value.trim.isEmpty)
      Left(SemanticError.InvalidInput(field, "must not be blank"))
    else Right(value.trim)

  private def packDocument(
      documentId: String,
      text: String,
      policy: ChunkingPolicy
  ): Either[SemanticError, Vector[SemanticChunk]] = {
    val units = unitsOf(text, policy)
    if (units.isEmpty)
      Left(SemanticError.Chunking("text has no content after normalisation"))
    else {
      val packed = mergeShortTail(pack(units, policy), policy)
      Right(
        packed.zipWithIndex.map { case (chunk, offset) =>
          toChunk(documentId, offset + 1, chunk.text)
        }
      )
    }
  }

  private def toChunk(documentId: String, position: Int, text: String): SemanticChunk =
    SemanticChunk(
      chunkIndex = position,
      chunkId = documentId + "-c" + position.toString,
      text = text,
      textHash = EmbeddingFingerprint.textHashOf(text)
    )

  private def unitsOf(text: String, policy: ChunkingPolicy): Vector[Unit] = {
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    val paragraphs = normalized
      .split("\n[ \t]*\n", -1)
      .toVector
      .map(_.trim)
      .filter(_.nonEmpty)
    val out = Vector.newBuilder[Unit]
    var firstUnit = true
    paragraphs.foreach { paragraph =>
      var firstSentence = true
      sentencesOf(paragraph).foreach { sentence =>
        var firstPiece = true
        splitWords(sentence, policy.maxChars).foreach { piece =>
          val separator =
            if (firstUnit) ""
            else if (firstSentence && firstPiece) "\n\n"
            else " "
          out.addOne(Unit(separator, piece))
          firstUnit = false
          firstPiece = false
        }
        firstSentence = false
      }
    }
    out.result()
  }

  private def sentencesOf(paragraph: String): Vector[String] = {
    val spans = Vector.newBuilder[String]
    var start = 0
    var offset = 0
    while (offset < paragraph.length) {
      val ch = paragraph.charAt(offset)
      if (ch == '\n') {
        spans.addOne(paragraph.substring(start, offset))
        start = offset + 1
      } else if (isSentenceEnd(paragraph, offset, ch)) {
        spans.addOne(paragraph.substring(start, offset + 1))
        start = offset + 1
      }
      offset += 1
    }
    spans.addOne(paragraph.substring(start))
    spans.result().map(_.trim).filter(_.nonEmpty)
  }

  private def isSentenceEnd(paragraph: String, offset: Int, ch: Char): Boolean =
    (ch == '.' || ch == '!' || ch == '?') && offset + 1 < paragraph.length &&
      paragraph.charAt(offset + 1).isWhitespace

  private def splitWords(sentence: String, maxChars: Int): Vector[String] = {
    val trimmed = sentence.trim
    if (trimmed.isEmpty) Vector.empty
    else if (trimmed.length <= maxChars) Vector(trimmed)
    else {
      val words = trimmed.split("\\s+").toVector.filter(_.nonEmpty)
      val out = Vector.newBuilder[String]
      val current = new StringBuilder
      words.foreach { word =>
        if (current.isEmpty) current.append(word)
        else if (current.length + 1 + word.length <= maxChars) {
          current.append(' ')
          current.append(word)
          ()
        } else {
          out.addOne(current.toString)
          current.clear()
          current.append(word)
          ()
        }
      }
      if (current.nonEmpty) {
        out.addOne(current.toString)
        ()
      }
      out.result()
    }
  }

  private def pack(units: Vector[Unit], policy: ChunkingPolicy): Vector[Packed] = {
    val out = Vector.newBuilder[Packed]
    var current = ""
    var overlapPrefix = 0
    units.foreach { unit =>
      if (current.isEmpty) {
        current = unit.text
        overlapPrefix = 0
      } else if (current.length + unit.separator.length + unit.text.length <= policy.maxChars) {
        current = current + unit.separator + unit.text
      } else {
        out.addOne(Packed(current, overlapPrefix))
        val tail = overlapTail(current, policy, unit.text.length)
        if (tail.isEmpty) {
          current = unit.text
          overlapPrefix = 0
        } else {
          current = tail + "\n" + unit.text
          overlapPrefix = tail.length + 1
        }
      }
    }
    if (current.nonEmpty) out.addOne(Packed(current, overlapPrefix))
    out.result()
  }

  private def overlapTail(previous: String, policy: ChunkingPolicy, nextLength: Int): String = {
    val budget = math.min(policy.overlapChars, policy.maxChars - nextLength - 1)
    if (budget <= 0 || budget >= previous.length) ""
    else {
      val slice = previous.substring(previous.length - budget)
      val boundary = slice.indexWhere(ch => ch == ' ' || ch == '\n')
      if (boundary < 0 || boundary == slice.length - 1) ""
      else slice.substring(boundary + 1).trim
    }
  }

  private def mergeShortTail(chunks: Vector[Packed], policy: ChunkingPolicy): Vector[Packed] =
    if (chunks.size < 2) chunks
    else {
      val last = chunks.last
      val previous = chunks(chunks.size - 2)
      val remainder =
        if (last.overlapPrefix <= last.text.length) last.text.drop(last.overlapPrefix)
        else last.text
      val fits = previous.text.length + 1 + remainder.length <= policy.maxChars
      if (last.text.length < policy.minChars && fits)
        chunks.dropRight(2) :+ Packed(previous.text + "\n" + remainder, previous.overlapPrefix)
      else chunks
    }
}
