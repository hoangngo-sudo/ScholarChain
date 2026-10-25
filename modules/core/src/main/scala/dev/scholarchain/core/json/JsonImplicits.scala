package dev.scholarchain.core.json

import java.time.Instant
import java.time.format.DateTimeParseException

import upickle.default.ReadWriter
import upickle.default.readwriter

/** Shared uPickle codecs for types that cannot declare their own companion codec.
  *
  * `java.time.Instant` is a JDK type, so its codec cannot live in an implicit scope owned by this
  * project. Every record companion imports this object before expanding `macroRW`. The wire form is
  * the ISO-8601 instant string produced by `Instant.toString`, which is UTC (`Z`-suffixed) for
  * every instant this system creates.
  */
object JsonImplicits {

  /** ISO-8601 string <-> `Instant` bimap. `null` is rejected, not coerced to "now". */
  implicit val instantReadWriter: ReadWriter[Instant] =
    readwriter[String].bimap[Instant](
      instant => instant.toString,
      raw =>
        if (raw == null) {
          throw new IllegalArgumentException("instant must not be null")
        } else {
          try {
            Instant.parse(raw)
          } catch {
            case _: DateTimeParseException =>
              throw new IllegalArgumentException("instant is not ISO-8601: " + raw)
          }
        }
    )
}
