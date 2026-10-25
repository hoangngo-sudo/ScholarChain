package dev.scholarchain.core.version

import upickle.default.ReadWriter
import upickle.default.readwriter

import dev.scholarchain.core.validation.ValidationError

/** A semantic schema version for a core record.
  *
  * The set of supported versions is closed and explicit in [[SchemaVersion.supported]]. Parsing
  * never coerces and never falls back to a default: an unknown or malformed version is a typed
  * [[ValidationError]], because a record written by an unknown schema cannot be interpreted safely.
  *
  * The constructor is private so the only ways to obtain an instance are [[SchemaVersion.parse]],
  * [[SchemaVersion.unsafe]] (JSON decoding only) and the named constants. `equals`/`hashCode` are
  * the version string, so two independently created instances compare equal.
  */
final case class SchemaVersion private (version: String) extends Serializable {

  override def toString: String = version
}

object SchemaVersion {

  /** The only schema version this build supports today. */
  val V1_0_0: SchemaVersion = new SchemaVersion("1.0.0")

  /** The version new records must carry. */
  val Current: SchemaVersion = V1_0_0

  /** The closed set of supported versions, in ascending order. */
  val supported: Vector[SchemaVersion] = Vector(V1_0_0)

  private val VersionPattern = "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$"

  /** Parse a version string exactly. Rejects malformed strings and well-formed but unsupported
    * versions; never coerces and never defaults.
    */
  def parse(raw: String): Either[ValidationError, SchemaVersion] = {
    if (raw == null || raw.trim.isEmpty) {
      Left(ValidationError.MalformedSchemaVersion(String.valueOf(raw)))
    } else if (!VersionPattern.r.pattern.matcher(raw).matches()) {
      Left(ValidationError.MalformedSchemaVersion(raw))
    } else {
      supported.find(_.version == raw) match {
        case Some(found) => Right(found)
        case None => Left(ValidationError.UnsupportedSchemaVersion(raw))
      }
    }
  }

  /** Total-looking but throwing variant used only inside the JSON codec, where uPickle's decoder
    * must raise an abort. Application code must call [[parse]].
    */
  def unsafe(raw: String): SchemaVersion =
    parse(raw) match {
      case Right(value) => value
      case Left(error) => throw new IllegalArgumentException(error.message)
    }

  /** uPickle codec: a JSON string holding the exact version, decoded through [[parse]]. */
  implicit val rw: ReadWriter[SchemaVersion] =
    readwriter[String].bimap[SchemaVersion](
      _.version,
      raw => unsafe(raw)
    )
}
