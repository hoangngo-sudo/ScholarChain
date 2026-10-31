package dev.scholarchain.entityresolution.json

/** A parsed JSON value, kept structural so a schema decides what the shape means.
  *
  * The tree is deliberately minimal: it carries no implicit conversions, no path bookkeeping and no
  * permissive accessors. A schema rejects an unknown key, a wrong type or a duplicate key itself,
  * which is what "strict and closed" requires - a permissive accessor would silently drop exactly
  * the evidence that must not be dropped.
  *
  * The type is a `sealed abstract class` with `case class`/`case object` values rather than a Scala
  * 3 `enum` because `entityResolution` is cross-built for Scala 3.3.x and Scala 2.12.x.
  */
sealed abstract class JsonValue extends Product with Serializable

object JsonValue {

  /** A JSON object; fields keep their document order so a re-render is byte-stable. */
  final case class JObject(fields: Vector[(String, JsonValue)]) extends JsonValue

  /** A JSON array. */
  final case class JArray(values: Vector[JsonValue]) extends JsonValue

  /** A JSON string. */
  final case class JString(value: String) extends JsonValue

  /** A JSON number, keeping both the literal and its `Double` reading. */
  final case class JNumber(literal: String, value: Double) extends JsonValue

  /** A JSON boolean. */
  final case class JBool(value: Boolean) extends JsonValue

  /** A JSON `null`. */
  case object JNull extends JsonValue
}

/** A parse or shape failure, addressed by JSON path.
  *
  * The path uses `$` for the document root and `.name` / `[index]` segments, so an error message
  * names the exact field that was rejected.
  *
  * @param path
  *   the JSON path where the problem was found
  * @param detail
  *   what was wrong, in one sentence
  */
final case class JsonError(path: String, detail: String) {

  /** `path: detail`, the form used in reports and exception-free error channels. */
  def message: String = path + ": " + detail
}

/** A strict, dependency-free RFC 8259 JSON reader.
  *
  * Strictness is the point. Compared with a permissive reader this one rejects trailing content
  * after the document, duplicate object keys, leading `+` or leading zeros in numbers, unescaped
  * control characters in strings, comments and single quotes. Each of those is a way a hostile or
  * buggy payload could smuggle a second value past a schema that only inspects the first.
  *
  * The parser is iterative in structure but recursive in nesting, bounded by [[MaxDepth]] so a
  * deeply nested payload cannot exhaust the stack. Nothing here reads a clock, the environment or
  * shared mutable state, and every input, including `null` and the empty string, returns a
  * [[JsonError]] instead of raising.
  */
object StrictJson {

  /** The maximum nesting depth accepted; deeper documents are rejected, not flattened. */
  val MaxDepth: Int = 64

  /** Parse `text` into a [[JsonValue]]. */
  def parse(text: String): Either[JsonError, JsonValue] =
    if (text == null) Left(JsonError("$", "input is null"))
    else {
      val reader = new Reader(text)
      reader.skipWhitespace()
      if (reader.atEnd) Left(JsonError("$", "input is empty"))
      else {
        reader.readValue(0, "$") match {
          case Left(error) => Left(error)
          case Right(value) =>
            reader.skipWhitespace()
            if (!reader.atEnd) {
              Left(JsonError("$", "trailing content at offset " + reader.offset.toString))
            } else Right(value)
        }
      }
    }

  /** The structural helpers a schema needs, all total and all returning [[JsonError]]. */
  object Shape {

    /** The fields of a JSON object, in document order. */
    def asObject(value: JsonValue, path: String): Either[JsonError, Vector[(String, JsonValue)]] =
      value match {
        case null => Left(JsonError(path, "expected an object, found null"))
        case JsonValue.JObject(fields) => Right(fields)
        case _ => Left(JsonError(path, "expected an object"))
      }

    /** The elements of a JSON array. */
    def asArray(value: JsonValue, path: String): Either[JsonError, Vector[JsonValue]] =
      value match {
        case null => Left(JsonError(path, "expected an array, found null"))
        case JsonValue.JArray(values) => Right(values)
        case _ => Left(JsonError(path, "expected an array"))
      }

    /** A JSON string. */
    def asString(value: JsonValue, path: String): Either[JsonError, String] =
      value match {
        case null => Left(JsonError(path, "expected a string, found null"))
        case JsonValue.JString(text) => Right(text)
        case _ => Left(JsonError(path, "expected a string"))
      }

    /** A JSON number, read as a `Double`; a literal that does not fit is rejected, not rounded to
      * infinity.
      */
    def asNumber(value: JsonValue, path: String): Either[JsonError, Double] =
      value match {
        case null => Left(JsonError(path, "expected a number, found null"))
        case JsonValue.JNumber(_, number) =>
          if (number.isNaN || number.isInfinity) Left(JsonError(path, "number is not finite"))
          else Right(number)
        case _ => Left(JsonError(path, "expected a number"))
      }

    /** The value of `name` within `fields`, or `None`. Duplicates are impossible after parsing. */
    def field(fields: Vector[(String, JsonValue)], name: String): Option[JsonValue] =
      if (fields == null || name == null) None
      else {
        var index = 0
        var found: Option[JsonValue] = None
        while (index < fields.length && found.isEmpty) {
          val entry = fields(index)
          if (entry != null && entry._1 == name) {
            found = Some(entry._2)
          }
          index += 1
        }
        found
      }

    /** Reject every key outside `allowed`, naming the first offender.
      *
      * The check is the closed-schema rule: a payload may not carry an extra field, because an
      * extra field is an attempt to say something the contract does not permit.
      */
    def rejectUnknownKeys(
        fields: Vector[(String, JsonValue)],
        allowed: Vector[String],
        path: String
    ): Either[JsonError, Unit] =
      if (fields == null) Right(())
      else {
        var index = 0
        var failure: Option[JsonError] = None
        while (index < fields.length && failure.isEmpty) {
          val entry = fields(index)
          val name = if (entry == null) "" else entry._1
          if (!allowed.contains(name)) {
            failure = Some(JsonError(path, "unknown field '" + name + "'"))
          }
          index += 1
        }
        failure match {
          case Some(error) => Left(error)
          case None => Right(())
        }
      }
  }

  /** Canonical, whitespace-free rendering used for cache keys and test fixtures. */
  object Render {

    /** `text` as a JSON string literal, including the surrounding quotes. */
    def quote(text: String): String = {
      val out = new StringBuilder("\"")
      if (text != null) {
        var index = 0
        while (index < text.length) {
          val character = text.charAt(index)
          character match {
            case '"' => out.append("\\\"")
            case '\\' => out.append("\\\\")
            case '\b' => out.append("\\b")
            case '\f' => out.append("\\f")
            case '\n' => out.append("\\n")
            case '\r' => out.append("\\r")
            case '\t' => out.append("\\t")
            case other =>
              if (other < ' ' || other > '~') {
                out.append("\\u")
                out.append(pad4(Integer.toHexString(other.toInt).toLowerCase))
              } else {
                out.append(other)
              }
          }
          index += 1
        }
      }
      out.append("\"").toString
    }

    /** `value` rendered with no insignificant whitespace, fields in the order given. */
    def render(value: JsonValue): String = {
      val out = new StringBuilder
      append(value, out)
      out.toString
    }

    private def append(value: JsonValue, out: StringBuilder): Unit =
      value match {
        case null => out.append("null")
        case JsonValue.JObject(fields) =>
          out.append("{")
          var index = 0
          while (index < fields.length) {
            if (index > 0) out.append(",")
            out.append(quote(fields(index)._1))
            out.append(":")
            append(fields(index)._2, out)
            index += 1
          }
          out.append("}")
        case JsonValue.JArray(values) =>
          out.append("[")
          var index = 0
          while (index < values.length) {
            if (index > 0) out.append(",")
            append(values(index), out)
            index += 1
          }
          out.append("]")
        case JsonValue.JString(text) => out.append(quote(text))
        case JsonValue.JNumber(literal, _) => out.append(literal)
        case JsonValue.JBool(flag) => out.append(if (flag) "true" else "false")
        case JsonValue.JNull => out.append("null")
      }

    private def pad4(hex: String): String = {
      val missing = 4 - hex.length
      var index = 0
      val out = new StringBuilder
      while (index < missing) {
        out.append('0')
        index += 1
      }
      out.append(hex).toString
    }
  }

  /** A cursor over the input text. Mutable by design and confined to one `parse` call. */
  private final class Reader(text: String) {

    var offset: Int = 0

    def atEnd: Boolean = offset >= text.length

    def skipWhitespace(): Unit =
      while (!atEnd && isWhitespace(text.charAt(offset))) {
        offset += 1
      }

    def readValue(depth: Int, path: String): Either[JsonError, JsonValue] =
      if (depth > MaxDepth) Left(JsonError(path, "nesting deeper than " + MaxDepth.toString))
      else if (atEnd) Left(JsonError(path, "unexpected end of input"))
      else {
        text.charAt(offset) match {
          case '{' => readObject(depth, path)
          case '[' => readArray(depth, path)
          case '"' => readString(path).map(value => JsonValue.JString(value))
          case 't' => readLiteral("true", JsonValue.JBool(true), path)
          case 'f' => readLiteral("false", JsonValue.JBool(false), path)
          case 'n' => readLiteral("null", JsonValue.JNull, path)
          case character =>
            if (character == '-' || isDigit(character)) readNumber(path)
            else Left(JsonError(path, "unexpected character '" + character.toString + "'"))
        }
      }

    private def readObject(depth: Int, path: String): Either[JsonError, JsonValue] = {
      offset += 1
      val fields = Vector.newBuilder[(String, JsonValue)]
      val seen = scala.collection.mutable.HashSet.empty[String]
      skipWhitespace()
      if (!atEnd && text.charAt(offset) == '}') {
        offset += 1
        Right(JsonValue.JObject(fields.result()))
      } else {
        var done = false
        var failure: Option[JsonError] = None
        while (!done && failure.isEmpty) {
          skipWhitespace()
          if (atEnd) {
            failure = Some(JsonError(path, "unexpected end of input in object"))
          } else if (text.charAt(offset) != '"') {
            failure = Some(JsonError(path, "expected a field name"))
          } else {
            readString(path) match {
              case Left(error) => failure = Some(error)
              case Right(name) =>
                if (seen.contains(name)) {
                  failure = Some(JsonError(path, "duplicate field '" + name + "'"))
                } else {
                  val _ = seen.add(name)
                  skipWhitespace()
                  if (atEnd || text.charAt(offset) != ':') {
                    failure = Some(JsonError(path, "expected ':' after the field name"))
                  } else {
                    offset += 1
                    skipWhitespace()
                    readValue(depth + 1, path + "." + name) match {
                      case Left(error) => failure = Some(error)
                      case Right(value) =>
                        val _ = fields += ((name, value))
                        skipWhitespace()
                        if (atEnd) {
                          failure = Some(JsonError(path, "unexpected end of input in object"))
                        } else if (text.charAt(offset) == ',') {
                          offset += 1
                        } else if (text.charAt(offset) == '}') {
                          offset += 1
                          done = true
                        } else {
                          failure = Some(JsonError(path, "expected ',' or '}'"))
                        }
                    }
                  }
                }
            }
          }
        }
        failure match {
          case Some(error) => Left(error)
          case None => Right(JsonValue.JObject(fields.result()))
        }
      }
    }

    private def readArray(depth: Int, path: String): Either[JsonError, JsonValue] = {
      offset += 1
      val values = Vector.newBuilder[JsonValue]
      skipWhitespace()
      if (!atEnd && text.charAt(offset) == ']') {
        offset += 1
        Right(JsonValue.JArray(values.result()))
      } else {
        var done = false
        var failure: Option[JsonError] = None
        var index = 0
        while (!done && failure.isEmpty) {
          skipWhitespace()
          readValue(depth + 1, path + "[" + index.toString + "]") match {
            case Left(error) => failure = Some(error)
            case Right(value) =>
              val _ = values += value
              skipWhitespace()
              if (atEnd) {
                failure = Some(JsonError(path, "unexpected end of input in array"))
              } else if (text.charAt(offset) == ',') {
                offset += 1
                index += 1
              } else if (text.charAt(offset) == ']') {
                offset += 1
                done = true
              } else {
                failure = Some(JsonError(path, "expected ',' or ']'"))
              }
          }
        }
        failure match {
          case Some(error) => Left(error)
          case None => Right(JsonValue.JArray(values.result()))
        }
      }
    }

    private def readString(path: String): Either[JsonError, String] = {
      offset += 1
      val out = new StringBuilder
      var failure: Option[JsonError] = None
      while (failure.isEmpty) {
        if (atEnd) {
          failure = Some(JsonError(path, "unterminated string"))
        } else {
          val character = text.charAt(offset)
          offset += 1
          if (character == '"') {
            return Right(out.toString)
          } else if (character == '\\') {
            if (atEnd) {
              failure = Some(JsonError(path, "unterminated escape"))
            } else {
              val escape = text.charAt(offset)
              offset += 1
              escape match {
                case '"' => out.append('"')
                case '\\' => out.append('\\')
                case '/' => out.append('/')
                case 'b' => out.append('\b')
                case 'f' => out.append('\f')
                case 'n' => out.append('\n')
                case 'r' => out.append('\r')
                case 't' => out.append('\t')
                case 'u' =>
                  if (offset + 4 > text.length) {
                    failure = Some(JsonError(path, "truncated \\u escape"))
                  } else {
                    val hex = text.substring(offset, offset + 4)
                    val decoded = readHex4(hex)
                    decoded match {
                      case Some(code) =>
                        out.append(code.toChar)
                        offset += 4
                      case None => failure = Some(JsonError(path, "invalid \\u escape"))
                    }
                  }
                case other =>
                  failure = Some(JsonError(path, "invalid escape '\\" + other.toString + "'"))
              }
            }
          } else if (character < ' ') {
            failure = Some(JsonError(path, "unescaped control character"))
          } else {
            out.append(character)
          }
        }
      }
      failure match {
        case Some(error) => Left(error)
        case None => Left(JsonError(path, "unterminated string"))
      }
    }

    private def readNumber(path: String): Either[JsonError, JsonValue] = {
      val start = offset
      if (!atEnd && text.charAt(offset) == '-') {
        offset += 1
      }
      // Integer part: '0' alone, or a non-zero digit followed by digits.
      if (atEnd || !isDigit(text.charAt(offset))) {
        Left(JsonError(path, "invalid number"))
      } else if (text.charAt(offset) == '0') {
        offset += 1
        if (!atEnd && isDigit(text.charAt(offset))) {
          Left(JsonError(path, "leading zeros are not allowed"))
        } else {
          readNumberTail(start, path)
        }
      } else {
        while (!atEnd && isDigit(text.charAt(offset))) {
          offset += 1
        }
        readNumberTail(start, path)
      }
    }

    private def readNumberTail(start: Int, path: String): Either[JsonError, JsonValue] = {
      if (!atEnd && text.charAt(offset) == '.') {
        offset += 1
        if (atEnd || !isDigit(text.charAt(offset))) {
          return Left(JsonError(path, "invalid fraction"))
        }
        while (!atEnd && isDigit(text.charAt(offset))) {
          offset += 1
        }
      }
      if (!atEnd && (text.charAt(offset) == 'e' || text.charAt(offset) == 'E')) {
        offset += 1
        if (!atEnd && (text.charAt(offset) == '+' || text.charAt(offset) == '-')) {
          offset += 1
        }
        if (atEnd || !isDigit(text.charAt(offset))) {
          return Left(JsonError(path, "invalid exponent"))
        }
        while (!atEnd && isDigit(text.charAt(offset))) {
          offset += 1
        }
      }
      val literal = text.substring(start, offset)
      val parsed = java.lang.Double.parseDouble(literal)
      if (parsed.isNaN || parsed.isInfinity) Left(JsonError(path, "number is not finite"))
      else Right(JsonValue.JNumber(literal, parsed))
    }

    private def readLiteral(
        literal: String,
        value: JsonValue,
        path: String
    ): Either[JsonError, JsonValue] =
      if (offset + literal.length > text.length) {
        Left(JsonError(path, "unexpected end of input"))
      } else if (text.substring(offset, offset + literal.length) != literal) {
        Left(JsonError(path, "unexpected literal"))
      } else {
        offset += literal.length
        Right(value)
      }

    private def readHex4(hex: String): Option[Int] = {
      var value = 0
      var index = 0
      var ok = true
      while (index < 4 && ok) {
        value = value * 16 + hexDigit(hex.charAt(index))
        if (value < 0) ok = false
        index += 1
      }
      if (ok) Some(value) else None
    }

    private def hexDigit(character: Char): Int =
      if (character >= '0' && character <= '9') character - '0'
      else if (character >= 'a' && character <= 'f') character - 'a' + 10
      else if (character >= 'A' && character <= 'F') character - 'A' + 10
      else -1
  }

  private def isWhitespace(character: Char): Boolean =
    character == ' ' || character == '\t' || character == '\n' || character == '\r'

  private def isDigit(character: Char): Boolean =
    character >= '0' && character <= '9'
}
