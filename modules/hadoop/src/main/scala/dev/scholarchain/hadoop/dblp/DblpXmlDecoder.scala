package dev.scholarchain.hadoop.dblp

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason

/** Byte-to-text decoding that honours the XML declaration encoding.
  *
  * Rules, in order:
  *
  *   1. A UTF-8 byte-order mark forces UTF-8 and is stripped. A UTF-16 byte-order mark is rejected:
  *      Phase 4 supports UTF-8 and single-byte encodings only.
  *   2. Otherwise the `encoding` pseudo-attribute of an `<?xml ...?>` declaration in the first 512
  *      bytes selects the charset. No declaration, or a declaration without `encoding`, means
  *      UTF-8, which is the XML default.
  *   3. The supported names are UTF-8, ISO-8859-1 (and its aliases), US-ASCII and windows-1252. Any
  *      other name is a [[ReasonCodes.DblpDecodeUnknownEncoding]] reject; this matters because the
  *      DBLP schema note records that the dump's encoding was never verified, so an unexpected
  *      declaration must fail loudly instead of being mis-decoded.
  *   4. Decoding is strict (`REPORT` on malformed input and unmappable characters), so an invalid
  *      UTF-8 sequence is a [[ReasonCodes.DblpDecodeInvalidBytes]] reject rather than a silent
  *      replacement character.
  */
object DblpXmlDecoder {

  /** Encoding assumed when the declaration does not name one. */
  val DefaultEncoding: String = "UTF-8"

  /** Encoding names (lower-case) this phase accepts. */
  val SupportedEncodings: Vector[String] =
    Vector(
      "utf-8",
      "utf8",
      "iso-8859-1",
      "iso8859-1",
      "latin1",
      "latin-1",
      "us-ascii",
      "ascii",
      "windows-1252",
      "cp1252"
    )

  private val HeaderScanLimit = 512

  private val DeclarationPattern =
    "(?s)^\\s*<\\?xml\\b[^?]*?encoding\\s*=\\s*[\"']([A-Za-z0-9._:-]+)[\"']".r

  private val Utf8Bom: Array[Byte] = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte)

  /** Decode DBLP bytes into a `String`. */
  def decode(bytes: Array[Byte]): Either[RejectReason, String] = {
    if (bytes == null || bytes.isEmpty) {
      Left(RejectReason.of(ReasonCodes.DblpDecodeEmptyInput, "input is null or empty"))
    } else if (
      startsWith(bytes, Array(0xff.toByte, 0xfe.toByte)) ||
      startsWith(bytes, Array(0xfe.toByte, 0xff.toByte))
    ) {
      Left(
        RejectReason.of(
          ReasonCodes.DblpDecodeUnknownEncoding,
          "UTF-16 byte-order mark is not supported in Phase 4"
        )
      )
    } else {
      val hasUtf8Bom = startsWith(bytes, Utf8Bom)
      val body = if (hasUtf8Bom) bytes.drop(3) else bytes
      val declared = declaredEncoding(body)
      declared match {
        case Left(reason) => Left(reason)
        case Right(name) =>
          val effective = if (hasUtf8Bom) DefaultEncoding else name
          charset(effective) match {
            case Left(reason) => Left(reason)
            case Right(charset) => decodeStrict(body, charset)
          }
      }
    }
  }

  /** Read the declared encoding without decoding the whole document.
    *
    * The header window is read as ISO-8859-1, which maps every byte to the same code point, so the
    * scan is total and cannot fail.
    */
  def declaredEncoding(bytes: Array[Byte]): Either[RejectReason, String] = {
    if (bytes == null || bytes.isEmpty) {
      Left(RejectReason.of(ReasonCodes.DblpDecodeEmptyInput, "input is null or empty"))
    } else {
      val windowLength = math.min(bytes.length, HeaderScanLimit)
      val header = new String(bytes, 0, windowLength, StandardCharsets.ISO_8859_1)
      DeclarationPattern.findFirstMatchIn(header) match {
        case Some(found) => Right(found.group(1))
        case None => Right(DefaultEncoding)
      }
    }
  }

  /** Map a declared name to a supported charset, or reject it. */
  def charset(name: String): Either[RejectReason, Charset] = {
    val normalised = if (name == null) "" else name.trim.toLowerCase(Locale.ROOT)
    if (!SupportedEncodings.contains(normalised)) {
      Left(
        RejectReason.of(
          ReasonCodes.DblpDecodeUnknownEncoding,
          "declared encoding is not supported: " + normalised
        )
      )
    } else if (normalised == "utf-8" || normalised == "utf8") {
      Right(StandardCharsets.UTF_8)
    } else if (normalised == "us-ascii" || normalised == "ascii") {
      Right(StandardCharsets.US_ASCII)
    } else if (normalised == "windows-1252" || normalised == "cp1252") {
      Right(Charset.forName("windows-1252"))
    } else {
      Right(StandardCharsets.ISO_8859_1)
    }
  }

  private def decodeStrict(bytes: Array[Byte], charset: Charset): Either[RejectReason, String] = {
    val decoder = charset
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    try Right(decoder.decode(ByteBuffer.wrap(bytes)).toString)
    catch {
      case _: CharacterCodingException =>
        Left(
          RejectReason.of(
            ReasonCodes.DblpDecodeInvalidBytes,
            "input is not valid " + charset.name()
          )
        )
    }
  }

  private def startsWith(bytes: Array[Byte], prefix: Array[Byte]): Boolean =
    bytes.length >= prefix.length && {
      var index = 0
      var matches = true
      while (index < prefix.length && matches) {
        if (bytes(index) != prefix(index)) matches = false
        index += 1
      }
      matches
    }
}
