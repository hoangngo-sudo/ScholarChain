package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** The join record between one author mention and the work it appeared on.
  *
  * `authorMentionId` is the deterministic id from
  * [[dev.scholarchain.hadoop.ids.HadoopStableIds.authorMentionId]]. `position` is zero-based and
  * `year` is the work's publication year when the source recorded one.
  */
final case class AuthorPaperRecord(
    authorMentionId: String,
    workId: String,
    position: Int,
    year: Option[Int],
    source: SourceType,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object AuthorPaperRecord {

  implicit val rw: ReadWriter[AuthorPaperRecord] = macroRW
}
