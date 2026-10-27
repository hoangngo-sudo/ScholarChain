package dev.scholarchain.hadoop.dblp

import scala.collection.mutable.ArrayBuffer

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason

/** One complete record element found by [[DblpRecordScanner]]. */
final case class ScannedRecord(ordinal: Long, recordType: String, rawXml: String)

/** A boundary-level reject that never produced a complete record. */
final case class ScannedReject(ordinal: Long, reason: RejectReason)

/** A scanned boundary item: either a complete record or a typed reject. */
sealed trait ScannedItem {

  /** Zero-based position of the record element in the document. */
  def ordinal: Long
}

object ScannedItem {

  final case class Record(value: ScannedRecord) extends ScannedItem {
    override def ordinal: Long = value.ordinal
  }

  final case class Reject(value: ScannedReject) extends ScannedItem {
    override def ordinal: Long = value.ordinal
  }
}

/** A pure boundary scanner over an already-decoded DBLP document.
  *
  * This is the piece Order B2 wraps in an `InputFormat`. It is framework-free on purpose: it takes
  * a `String` and returns a lazy [[Iterator]], so a test can drive it directly.
  *
  * Guarantees:
  *
  *   - A record is never split. Scanning starts at a supported record start tag and tracks a stack
  *     of open element names until the matching close tag, so nested elements (including nested
  *     elements whose name equals a record name) are balanced correctly.
  *   - Text inside the element is never interpreted: the scan looks only for markup. A comment,
  *     CDATA section, processing instruction or DOCTYPE that contains `<article>` or `</article>`
  *     is skipped as a unit.
  *   - A mismatched close tag produces [[ReasonCodes.DblpMismatchedTags]] and the scan
  *     resynchronises after that tag; an unterminated record produces
  *     [[ReasonCodes.DblpTruncatedRecord]].
  *   - A record larger than `maxRecordChars` produces [[ReasonCodes.DblpRecordOversize]] and is
  *     never buffered: the scan continues to the end of the oversized element without keeping its
  *     text.
  *   - Everything outside a record (`<dblp>` wrapper, whitespace, comments, `person`/`data`
  *     elements that are not supported record types) is ignored.
  */
object DblpRecordScanner {

  /** One mebibyte of decoded characters. A DBLP record is a few kilobytes at most. */
  val DefaultMaxRecordChars: Int = 1024 * 1024

  private val KnownRecordTypes: Vector[String] =
    DblpRecordParser.SupportedTypes ++ Vector("person", "data")

  /** Scan a decoded document.
    *
    * `person` and `data` are recognised as boundaries so one record's text can never run into the
    * next, but they are emitted as [[ReasonCodes.DblpUnsupportedRecordType]] rejects because Phase
    * 4 does not parse them.
    */
  def scan(
      document: String,
      maxRecordChars: Int = DefaultMaxRecordChars
  ): Iterator[ScannedItem] = {
    val text = if (document == null) "" else document
    val limit = if (maxRecordChars > 0) maxRecordChars else DefaultMaxRecordChars
    new Scanner(text, limit)
  }

  private final class Scanner(text: String, limit: Int) extends Iterator[ScannedItem] {

    private val length = text.length
    private var position = 0
    private var nextOrdinal = 0L
    private var pending: Option[ScannedItem] = None

    override def hasNext: Boolean = {
      if (pending.isEmpty) pending = advance()
      pending.nonEmpty
    }

    override def next(): ScannedItem = {
      val item =
        if (pending.nonEmpty) pending.get
        else advance().getOrElse(throw new NoSuchElementException("DblpRecordScanner exhausted"))
      pending = None
      item
    }

    private def advance(): Option[ScannedItem] = {
      findStart(position) match {
        case None =>
          position = length
          None
        case Some((start, elementName)) =>
          val ordinal = nextOrdinal
          nextOrdinal += 1
          val item = scanRecord(start, elementName, ordinal)
          Some(item)
      }
    }

    private def findStart(from: Int): Option[(Int, String)] = {
      var index = from
      var found: Option[(Int, String)] = None
      while (found.isEmpty && index < length) {
        if (text.charAt(index) != '<') {
          index += 1
        } else if (startsWith(index, "<!--")) {
          index = skipPast(index + 4, "-->")
        } else if (startsWith(index, "<![CDATA[")) {
          index = skipPast(index + 9, "]]>")
        } else if (startsWith(index, "<?")) {
          index = skipPast(index + 2, "?>")
        } else if (startsWith(index, "<!")) {
          index = skipMarkupDeclaration(index + 2)
        } else if (startsWith(index, "</")) {
          index = skipPast(index + 2, ">")
        } else {
          val nameEnd = readName(index + 1)
          if (nameEnd <= index + 1) {
            index += 1
          } else {
            val name = text.substring(index + 1, nameEnd)
            if (KnownRecordTypes.contains(name)) {
              found = Some((index, name))
            } else {
              index = skipStartTag(index, nameEnd)
            }
          }
        }
      }
      found
    }

    private def scanRecord(start: Int, elementName: String, ordinal: Long): ScannedItem = {
      val tagEnd = endOfTag(start)
      if (tagEnd < 0) {
        position = length
        ScannedItem.Reject(
          ScannedReject(
            ordinal,
            RejectReason.of(ReasonCodes.DblpTruncatedRecord, "start tag is unterminated")
          )
        )
      } else if (tagEnd > start && text.charAt(tagEnd - 1) == '/') {
        val end = tagEnd + 1
        position = end
        if (end - start > limit) {
          ScannedItem.Reject(
            ScannedReject(ordinal, oversizeReason(end - start))
          )
        } else {
          ScannedItem.Record(ScannedRecord(ordinal, elementName, text.substring(start, end)))
        }
      } else if (!DblpRecordParser.SupportedTypes.contains(elementName)) {
        position = afterElement(start, elementName)
        ScannedItem.Reject(
          ScannedReject(
            ordinal,
            RejectReason.of(
              ReasonCodes.DblpUnsupportedRecordType,
              "element '" + elementName + "' is not a supported Phase 4 record type"
            )
          )
        )
      } else {
        balance(start, elementName, ordinal)
      }
    }

    /** Walk the element, balancing open tags, and return a record or a typed reject. */
    private def balance(start: Int, elementName: String, ordinal: Long): ScannedItem = {
      val stack = new ArrayBuffer[String](8)
      stack += elementName
      var cursor = endOfTag(start) + 1
      var oversize = false
      var mismatched = false

      while (stack.nonEmpty && cursor < length) {
        val open = text.indexOf('<', cursor)
        if (open < 0) {
          cursor = length
        } else {
          if (!oversize && open - start > limit) oversize = true
          if (startsWith(open, "<!--")) {
            cursor = skipPast(open + 4, "-->")
          } else if (startsWith(open, "<![CDATA[")) {
            cursor = skipPast(open + 9, "]]>")
          } else if (startsWith(open, "<?")) {
            cursor = skipPast(open + 2, "?>")
          } else if (startsWith(open, "<!")) {
            cursor = skipMarkupDeclaration(open + 2)
          } else if (startsWith(open, "</")) {
            val nameEnd = readName(open + 2)
            val closeEnd = endOfTag(open)
            if (nameEnd <= open + 2 || closeEnd < 0) {
              cursor = length
            } else {
              val closeName = text.substring(open + 2, nameEnd)
              if (stack.last == closeName) {
                stack.dropRightInPlace(1)
              } else {
                mismatched = true
                stack.clear()
              }
              cursor = closeEnd + 1
            }
          } else {
            val nameEnd = readName(open + 1)
            val tagEnd = endOfTag(open)
            if (nameEnd <= open + 1 || tagEnd < 0) {
              cursor = length
            } else {
              if (!(tagEnd > open && text.charAt(tagEnd - 1) == '/')) {
                stack += text.substring(open + 1, nameEnd)
              }
              cursor = tagEnd + 1
            }
          }
        }
      }

      position = cursor
      if (mismatched) {
        ScannedItem.Reject(
          ScannedReject(
            ordinal,
            RejectReason.of(
              ReasonCodes.DblpMismatchedTags,
              "close tag did not match the open element"
            )
          )
        )
      } else if (stack.nonEmpty) {
        ScannedItem.Reject(
          ScannedReject(
            ordinal,
            RejectReason.of(ReasonCodes.DblpTruncatedRecord, "document ended inside the record")
          )
        )
      } else if (oversize || cursor - start > limit) {
        ScannedItem.Reject(ScannedReject(ordinal, oversizeReason(cursor - start)))
      } else {
        ScannedItem.Record(ScannedRecord(ordinal, elementName, text.substring(start, cursor)))
      }
    }

    /** Consume an unsupported element so its text cannot be mistaken for a record boundary. */
    private def afterElement(start: Int, elementName: String): Int = {
      val tagEnd = endOfTag(start)
      if (tagEnd < 0) length
      else if (tagEnd > start && text.charAt(tagEnd - 1) == '/') tagEnd + 1
      else {
        val stack = new ArrayBuffer[String](8)
        stack += elementName
        var cursor = tagEnd + 1
        while (stack.nonEmpty && cursor < length) {
          val open = text.indexOf('<', cursor)
          if (open < 0) cursor = length
          else if (startsWith(open, "<!--")) cursor = skipPast(open + 4, "-->")
          else if (startsWith(open, "<![CDATA[")) cursor = skipPast(open + 9, "]]>")
          else if (startsWith(open, "<?")) cursor = skipPast(open + 2, "?>")
          else if (startsWith(open, "<!")) cursor = skipMarkupDeclaration(open + 2)
          else if (startsWith(open, "</")) {
            val nameEnd = readName(open + 2)
            val closeEnd = endOfTag(open)
            if (nameEnd <= open + 2 || closeEnd < 0) cursor = length
            else {
              if (stack.last == text.substring(open + 2, nameEnd)) {
                stack.dropRightInPlace(1)
              } else {
                stack.clear()
              }
              cursor = closeEnd + 1
            }
          } else {
            val nameEnd = readName(open + 1)
            val closeEnd = endOfTag(open)
            if (nameEnd <= open + 1 || closeEnd < 0) cursor = length
            else {
              if (!(closeEnd > open && text.charAt(closeEnd - 1) == '/')) {
                stack += text.substring(open + 1, nameEnd)
              }
              cursor = closeEnd + 1
            }
          }
        }
        cursor
      }
    }

    private def oversizeReason(size: Int): RejectReason =
      RejectReason.of(
        ReasonCodes.DblpRecordOversize,
        "record exceeds " + limit + " characters (observed at least " + size + ")"
      )

    private def startsWith(index: Int, prefix: String): Boolean =
      index >= 0 && index + prefix.length <= length && text.regionMatches(
        index,
        prefix,
        0,
        prefix.length
      )

    private def skipPast(from: Int, terminator: String): Int = {
      val found = text.indexOf(terminator, math.max(from, 0))
      if (found < 0) length else found + terminator.length
    }

    private def readName(from: Int): Int = {
      var index = from
      var done = false
      while (!done && index < length) {
        val character = text.charAt(index)
        val allowed =
          (character >= 'a' && character <= 'z') ||
            (character >= 'A' && character <= 'Z') ||
            (character >= '0' && character <= '9') ||
            character == '_' || character == '-' || character == '.' || character == ':'
        if (allowed) index += 1 else done = true
      }
      index
    }

    /** Index of the `>` that closes a start or end tag, ignoring quoted attribute text. */
    private def endOfTag(from: Int): Int = {
      var index = from
      var quote: Char = 0
      var found = -1
      while (found < 0 && index < length) {
        val character = text.charAt(index)
        if (quote != 0) {
          if (character == quote) quote = 0
        } else if (character == '"' || character == '\'') {
          quote = character
        } else if (character == '>') {
          found = index
        }
        index += 1
      }
      found
    }

    private def skipStartTag(from: Int, nameEnd: Int): Int = {
      val tagEnd = endOfTag(math.max(nameEnd, from))
      if (tagEnd < 0) length else tagEnd + 1
    }

    /** Skip `<!...>` including a bracketed internal subset and quoted literals. */
    private def skipMarkupDeclaration(from: Int): Int = {
      var index = from
      var depth = 0
      var quote: Char = 0
      var found = -1
      while (found < 0 && index < length) {
        val character = text.charAt(index)
        if (quote != 0) {
          if (character == quote) quote = 0
        } else if (character == '"' || character == '\'') {
          quote = character
        } else if (character == '[') {
          depth += 1
        } else if (character == ']') {
          if (depth > 0) depth -= 1
        } else if (character == '>' && depth == 0) {
          found = index
        }
        index += 1
      }
      if (found < 0) length else found + 1
    }
  }
}
