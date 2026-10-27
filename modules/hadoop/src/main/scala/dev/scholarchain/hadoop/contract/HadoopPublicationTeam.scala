package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** The ordered author-mention set of one work, before identity resolution.
  *
  * `orderedAuthorMentionIds` is in printed author order, not sorted. `teamSize` is the number of
  * entries; it is stored explicitly so a downstream count check can detect a truncated or
  * de-duplicated vector instead of trusting the array length.
  *
  * The id is produced by [[dev.scholarchain.hadoop.ids.HadoopStableIds.publicationTeamId]].
  */
final case class HadoopPublicationTeam(
    teamId: String,
    workId: String,
    orderedAuthorMentionIds: Vector[String],
    teamSize: Int,
    year: Option[Int],
    source: SourceType,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object HadoopPublicationTeam {

  implicit val rw: ReadWriter[HadoopPublicationTeam] = macroRW
}
