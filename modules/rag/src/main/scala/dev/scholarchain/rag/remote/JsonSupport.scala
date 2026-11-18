package dev.scholarchain.rag.remote

import scala.util.control.NonFatal

/** Total JSON accessors shared by the remote model clients.
  *
  * uPickle is already on the module classpath through `core`, so no new dependency is introduced.
  * Every accessor returns `Option` rather than throwing: a missing field, a null and a malformed
  * document are all `None`, and the caller decides which typed failure that means.
  */
private[rag] object JsonSupport {

  /** Parse `raw` as a JSON object, or `None` when it is blank, malformed or not an object. */
  def parseObject(raw: String): Option[ujson.Obj] =
    if (raw == null || raw.trim.isEmpty) None
    else
      try
        ujson.read(raw) match {
          case obj: ujson.Obj => Some(obj)
          case _ => None
        }
      catch {
        case NonFatal(_) => None
      }

  /** A field by name, treating JSON `null` as absent. */
  def field(obj: ujson.Obj, name: String): Option[ujson.Value] =
    if (obj == null) None
    else obj.value.get(name).filter(value => value != ujson.Null)

  /** A string field. A non-string value is absent rather than coerced. */
  def string(obj: ujson.Obj, name: String): Option[String] =
    field(obj, name).collect { case value: ujson.Str => value.value }

  /** An array field, as a vector. A non-array value is absent rather than coerced. */
  def array(obj: ujson.Obj, name: String): Option[Vector[ujson.Value]] =
    field(obj, name).collect { case value: ujson.Arr => value.value.toVector }
}
