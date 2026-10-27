package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** One unordered coauthorship observation on one work, before identity resolution.
  *
  * `mentionAId` is strictly less than `mentionBId` lexicographically; use
  * [[dev.scholarchain.hadoop.ids.HadoopStableIds.canonicalPair]] or
  * [[dev.scholarchain.hadoop.pair.PairGenerator]] to obtain that ordering. The pair is logically
  * undirected, so argument order never changes the record.
  *
  * `positionA` is the printed position of `mentionAId` and `positionB` the printed position of
  * `mentionBId`; the two positions are not ordered by id.
  */
final case class CoauthorPairObservation(
    pairObservationId: String,
    mentionAId: String,
    mentionBId: String,
    workId: String,
    year: Option[Int],
    positionA: Int,
    positionB: Int,
    source: SourceType,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object CoauthorPairObservation {

  implicit val rw: ReadWriter[CoauthorPairObservation] = macroRW
}
