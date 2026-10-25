package dev.scholarchain.core.ids

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import dev.scholarchain.core.validation.ValidationError

/** The one stable-identifier encoding used by this project.
  *
  * Every stable id is:
  *
  * {{{
  *   "sch1:" + lowercaseHex( SHA-256( payload ) )
  * }}}
  *
  * where `payload` is the concatenation of length-prefixed UTF-8 fields:
  *
  * {{{
  *   field(f) = decimalAscii(byteLengthOf(f)) + ":" + utf8(f)
  *   payload  = field(kind) + 0x1F + field(f1) + 0x1F + ... + 0x1F + field(fn)
  * }}}
  *
  * The first field is always the id kind (`work`, `researcher`, `coauthor-edge`, ...), so two
  * different id kinds can never collide even on identical field content. Byte-length prefixing plus
  * the U+001F separator makes concatenation unambiguous: no arrangement of two field lists can
  * produce the same byte string unless the kind and every field are identical.
  *
  * `sch1` is the algorithm version. Any change to the encoding rules must introduce `sch2` and keep
  * `sch1` parseable, because existing ids are stored in the graph, in evidence records and in
  * configuration files.
  */
object StableId {

  /** Algorithm version prefix, including the trailing colon. */
  val Prefix: String = "sch1:"

  /** Field separator: U+001F (Unit Separator). Not a legal character in any accepted field. */
  val Separator: Char = '\u001f'

  private val HexDigits = "0123456789abcdef"
  private val Sha256HexLength = 64

  /** True when `value` has the exact `sch1:` + 64 lowercase-hex shape. */
  def isValid(value: String): Boolean =
    validate("id", value).isRight

  /** Validate a stable id, returning a typed error instead of throwing. */
  def validate(field: String, value: String): Either[ValidationError, Unit] = {
    if (value == null) {
      Left(ValidationError.MissingField(field))
    } else if (value.trim.isEmpty) {
      Left(ValidationError.BlankField(field))
    } else if (!value.startsWith(Prefix)) {
      Left(ValidationError.MalformedStableId(field, value, "missing sch1: prefix"))
    } else {
      val hex = value.substring(Prefix.length)
      if (hex.length != Sha256HexLength) {
        Left(
          ValidationError.MalformedStableId(
            field,
            value,
            "expected " + Sha256HexLength + " hex characters, found " + hex.length
          )
        )
      } else {
        var index = 0
        var ok = true
        while (index < hex.length && ok) {
          if (!isLowerHex(hex.charAt(index))) ok = false
          index += 1
        }
        if (ok) Right(())
        else Left(ValidationError.MalformedStableId(field, value, "non-hex digit"))
      }
    }
  }

  /** Build the payload bytes exactly as documented on this object. */
  def payload(kind: String, fields: Vector[String]): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    writeField(out, kind)
    var index = 0
    while (index < fields.size) {
      out.write(Separator.toInt)
      writeField(out, fields(index))
      index += 1
    }
    out.toByteArray
  }

  /** Build a stable id over `kind` and `fields`. Inputs must already be validated by the caller;
    * this primitive never trims, lowercases, or reorders, so the caller owns canonicalisation.
    */
  def of(kind: String, fields: Vector[String]): String =
    Prefix + sha256Hex(payload(kind, fields))

  /** Lowercase hex SHA-256 of arbitrary bytes. */
  def sha256Hex(bytes: Array[Byte]): String = {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val builder = new StringBuilder(digest.length * 2)
    var index = 0
    while (index < digest.length) {
      val value = digest(index) & 0xff
      builder.append(HexDigits.charAt(value / 16))
      builder.append(HexDigits.charAt(value % 16))
      index += 1
    }
    builder.toString()
  }

  /** Lowercase hex SHA-256 of the UTF-8 encoding of `text`. */
  def sha256Hex(text: String): String =
    sha256Hex(text.getBytes(StandardCharsets.UTF_8))

  /** Validate a caller-supplied SHA-256 hex digest (64 lowercase hex characters). */
  def validateSha256Hex(field: String, value: String): Either[ValidationError, Unit] = {
    if (value == null) {
      Left(ValidationError.MissingField(field))
    } else if (value.length != Sha256HexLength) {
      Left(ValidationError.MalformedStableId(field, value, "expected a 64-character sha256"))
    } else {
      var index = 0
      var ok = true
      while (index < value.length && ok) {
        if (!isLowerHex(value.charAt(index))) ok = false
        index += 1
      }
      if (ok) Right(()) else Left(ValidationError.MalformedStableId(field, value, "non-hex digit"))
    }
  }

  private def isLowerHex(ch: Char): Boolean =
    (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f')

  private def writeField(out: ByteArrayOutputStream, value: String): Unit = {
    val bytes = value.getBytes(StandardCharsets.UTF_8)
    val length = Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII)
    out.write(length, 0, length.length)
    out.write(':'.toInt)
    out.write(bytes, 0, bytes.length)
  }
}
