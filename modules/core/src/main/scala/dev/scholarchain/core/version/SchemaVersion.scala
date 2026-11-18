package dev.scholarchain.core.version

import upickle.default.ReadWriter
import upickle.default.readwriter

import dev.scholarchain.core.validation.ValidationError

/** A semantic schema version shared by core records and the configuration document.
  *
  * Two closed sets share this type, and they are deliberately kept SEPARATE:
  * [[SchemaVersion.supported]] enumerates RECORD schema versions, and
  * [[SchemaVersion.configSupported]] enumerates CONFIGURATION-DOCUMENT schema versions. Raising one
  * contract must never widen the other, because a configuration change cannot make an otherwise
  * unknown record version valid, and a record change cannot make an old configuration document
  * load.
  *
  * Parsing never coerces and never falls back to a default: an unknown or malformed version is a
  * typed [[ValidationError]], because a record or document written by an unknown schema cannot be
  * interpreted safely.
  *
  * The constructor is private so the only ways to obtain an instance are the parsers,
  * [[SchemaVersion.unsafe]] (JSON decoding only) and the named constants. `equals`/`hashCode` are
  * the version string, so two independently created instances compare equal.
  */
final case class SchemaVersion private (version: String) extends Serializable {

  override def toString: String = version
}

object SchemaVersion {

  /** The only RECORD schema version this build supports today. */
  val V1_0_0: SchemaVersion = new SchemaVersion("1.0.0")

  /** The version new records must carry. Unaffected by configuration-contract changes. */
  val Current: SchemaVersion = V1_0_0

  /** The closed set of supported record schema versions, in ascending order. */
  val supported: Vector[SchemaVersion] = Vector(V1_0_0)

  /** Configuration-document schema version 1.1.0.
    *
    * 1.1.0 added the required `dataset.id` deployment key. It is retained as a named value so a
    * test can prove it is now rejected: a 1.1.0 document defines no `dataset.runId` or
    * `dataset.version`, so it can never satisfy the current loader.
    */
  val V1_1_0: SchemaVersion = new SchemaVersion("1.1.0")

  /** Configuration-document schema version 1.2.0.
    *
    * 1.2.0 adds the required `dataset.runId` and `dataset.version` deployment keys that locate the
    * immutable export prefix `<prefix>/<dataset>/run=<runId>/v=<version>/`. A 1.1.0 or 1.0.0
    * document does not define those keys and can never satisfy the current loader, so neither is a
    * supported configuration version.
    */
  val V1_2_0: SchemaVersion = new SchemaVersion("1.2.0")

  /** The version the bundled configuration document must declare. */
  val ConfigCurrent: SchemaVersion = V1_2_0

  /** The closed set of supported configuration-document schema versions, in ascending order.
    *
    * This set is NOT [[supported]]: the record contract and the configuration contract move
    * independently.
    */
  val configSupported: Vector[SchemaVersion] = Vector(V1_2_0)

  private val VersionPattern = "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$"

  /** Parse a RECORD schema version exactly. Rejects malformed strings and well-formed but
    * unsupported versions; never coerces and never defaults.
    */
  def parse(raw: String): Either[ValidationError, SchemaVersion] =
    parseAgainst(raw, supported)

  /** Parse a CONFIGURATION-DOCUMENT schema version exactly, against [[configSupported]]. */
  def parseConfig(raw: String): Either[ValidationError, SchemaVersion] =
    parseAgainst(raw, configSupported)

  private def parseAgainst(
      raw: String,
      accepted: Vector[SchemaVersion]
  ): Either[ValidationError, SchemaVersion] = {
    if (raw == null || raw.trim.isEmpty) {
      Left(ValidationError.MalformedSchemaVersion(String.valueOf(raw)))
    } else if (!VersionPattern.r.pattern.matcher(raw).matches()) {
      Left(ValidationError.MalformedSchemaVersion(raw))
    } else {
      accepted.find(_.version == raw) match {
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
