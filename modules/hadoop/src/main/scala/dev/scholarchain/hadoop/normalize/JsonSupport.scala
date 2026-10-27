package dev.scholarchain.hadoop.normalize

import scala.util.control.NonFatal

import dev.scholarchain.hadoop.contract.RejectReason

/** Small, total JSON accessors shared by the JSON-source normalizers.
  *
  * Every accessor returns `Option`/`Vector` and never throws on a missing key, a wrong JSON type or
  * a null. A caller that needs a typed reject builds one from the absent value.
  */
private[normalize] object JsonSupport {

  /** Parse a JSON document, converting a parse failure into the supplied reason code. */
  def parse(raw: String, malformedCode: String): Either[RejectReason, ujson.Value] = {
    if (raw == null || raw.trim.isEmpty) {
      Left(RejectReason.of(malformedCode, "input is null or blank"))
    } else {
      try Right(ujson.read(raw))
      catch {
        case NonFatal(error) =>
          Left(RejectReason.of(malformedCode, error.getClass.getSimpleName))
      }
    }
  }

  def asObject(value: ujson.Value): Option[ujson.Obj] =
    value match {
      case obj: ujson.Obj => Some(obj)
      case _ => None
    }

  /** A field that is present and is not JSON `null`. */
  def field(obj: ujson.Obj, name: String): Option[ujson.Value] =
    obj.value.get(name).filter(_ != ujson.Null)

  def string(obj: ujson.Obj, name: String): Option[String] =
    field(obj, name).collect { case ujson.Str(value) if value.trim.nonEmpty => value.trim }

  /** A JSON string value, or `None` for any other JSON type. */
  def asString(value: ujson.Value): Option[String] =
    value match {
      case ujson.Str(text) if text.trim.nonEmpty => Some(text.trim)
      case _ => None
    }

  def firstString(obj: ujson.Obj, names: Vector[String]): Option[String] =
    names.iterator.flatMap(name => string(obj, name)).toSeq.headOption

  def array(obj: ujson.Obj, name: String): Vector[ujson.Value] =
    field(obj, name) match {
      case Some(ujson.Arr(values)) => values.toVector
      case _ => Vector.empty
    }

  def int(value: ujson.Value): Option[Int] =
    value match {
      case ujson.Num(number)
          if number.isWhole && number >= Int.MinValue && number <= Int.MaxValue =>
        Some(number.toInt)
      case ujson.Str(text) if text.trim.matches("^-?[0-9]{1,6}$") => Some(text.trim.toInt)
      case _ => None
    }

  /** A nested object lookup that never throws. */
  def nested(value: ujson.Value, path: Vector[String]): Option[ujson.Value] = {
    var current: Option[ujson.Value] = Some(value)
    var index = 0
    while (current.nonEmpty && index < path.length) {
      current = current.flatMap(asObject).flatMap(obj => field(obj, path(index)))
      index += 1
    }
    current
  }

  /** Registry-style supported type check that treats a missing type as unsupported. */
  def requireSupportedType(
      obj: ujson.Obj,
      supported: Set[String],
      malformedCode: String
  ): Either[RejectReason, String] =
    string(obj, "type") match {
      case Some(value) if supported.contains(value) => Right(value)
      case Some(value) => Left(RejectReason.of(malformedCode, "type=" + bounded(value)))
      case None => Left(RejectReason.of(malformedCode, "type is absent"))
    }

  def bounded(value: String): String =
    if (value == null) "" else if (value.length <= 120) value else value.substring(0, 120) + "..."
}
