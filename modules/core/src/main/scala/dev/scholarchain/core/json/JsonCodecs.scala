package dev.scholarchain.core.json

import scala.util.control.NonFatal

import upickle.default.Reader
import upickle.default.Writer
import upickle.default.read
import upickle.default.write

import dev.scholarchain.core.validation.ValidationError

/** The single JSON entry point for every core contract.
  *
  * uPickle is the only JSON library in this repository. Records declare their `ReadWriter` in their
  * own companion object (using `macroRW` in declaration order), so encoding is deterministic:
  * object keys follow the case-class field order, never a hash order.
  *
  * Two records deliberately contain `Map`: `MatchDecision.features`, `GraphNode.properties` and
  * `GraphEdge.properties`. A `Map` has no wire-stable ordering, so:
  *
  *   - a frozen byte-exact example must not contain a `Map` with more than a deterministic number
  *     of entries, and
  *   - any equality assertion on such a record uses [[canonicalJson]] (recursively sorted object
  *     keys) plus `decodeEither(encode(x)) == Right(x)`, never raw string equality.
  */
object JsonCodecs {

  /** Encode a value to its uPickle JSON string. */
  def encode[A](value: A)(implicit writer: Writer[A]): String = write(value)

  /** Decode a JSON string, converting any non-fatal codec failure into a typed error. Unknown
    * vocabulary codes and unsupported schema versions surface here, because their readers reject
    * them instead of coercing.
    *
    * This is the ONLY decode entry point. A throwing variant is deliberately absent: an exception
    * raised by the codec must never cross a module boundary, so every caller already holds an
    * `Either` and cannot accidentally use exception handling as control flow.
    */
  def decodeEither[A](json: String)(implicit reader: Reader[A]): Either[ValidationError, A] = {
    if (json == null) {
      Left(ValidationError.MissingField("json"))
    } else {
      try {
        Right(read[A](json))
      } catch {
        case NonFatal(error) =>
          Left(ValidationError.MalformedJson(malformedDetail(error)))
      }
    }
  }

  /** Recursively sort every JSON object's keys and re-render. Arrays keep their element order,
    * because element order is data. Two JSON documents that differ only in `Map` key order
    * canonicalise to the same string.
    */
  def canonicalJson(json: String): Either[ValidationError, String] = {
    if (json == null) {
      Left(ValidationError.MissingField("json"))
    } else {
      try {
        Right(ujson.write(sortObjectKeys(ujson.read(json))))
      } catch {
        case NonFatal(error) =>
          Left(ValidationError.MalformedJson(malformedDetail(error)))
      }
    }
  }

  /** The only malformed-input detail reported across the boundary: the exception CLASS NAME.
    *
    * A codec message can quote the document it failed on, so it may echo caller payload text (and
    * whatever that payload contains). The class name is stable, bounded and carries no input.
    */
  private def malformedDetail(error: Throwable): String = error.getClass.getSimpleName

  private def sortObjectKeys(value: ujson.Value): ujson.Value = {
    value match {
      case obj: ujson.Obj =>
        val sorted = ujson.Obj()
        obj.value.toSeq.sortBy(entry => entry._1).foreach { case (key, entryValue) =>
          sorted(key) = sortObjectKeys(entryValue)
        }
        sorted
      case arr: ujson.Arr =>
        val sorted = ujson.Arr()
        arr.value.foreach(element => sorted.value.append(sortObjectKeys(element)))
        sorted
      case other => other
    }
  }
}
