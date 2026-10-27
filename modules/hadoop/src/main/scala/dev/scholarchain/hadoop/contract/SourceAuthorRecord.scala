package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** One author observation exactly as a source published it, before identity resolution.
  *
  * This is a Phase 4 pre-resolution observation and NOT an identity claim. It is separated from
  * [[dev.scholarchain.core.domain.AuthorMention]] because it also carries the source record that
  * the observation was read from and the normalised name used for blocking.
  *
  * Every source-specific identifier is preserved: `sourceRecordId` is the source's own record key,
  * and each optional external id field is populated when the source supplied one. Nothing is
  * inferred from a name.
  */
final case class SourceAuthorRecord(
    workId: String,
    position: Int,
    displayName: String,
    normalizedName: String,
    sourceRecordId: String,
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    affiliationInstitutionIds: Vector[String],
    source: SourceType,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object SourceAuthorRecord {

  implicit val rw: ReadWriter[SourceAuthorRecord] = macroRW
}
