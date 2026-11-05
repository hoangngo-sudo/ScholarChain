package dev.scholarchain.spark.model

/** Provenance copied verbatim from a source record, in an encoder-safe shape.
  *
  * [[dev.scholarchain.core.domain.Provenance]] carries `retrievedAtUtc` as a `java.time.Instant`.
  * Spark has no built-in encoder for that type, and converting it would introduce a second, lossy
  * representation of a value that is already a string on the wire. This record therefore keeps the
  * exact wire text of the timestamp: no time zone is applied, no clock is read and no precision is
  * lost.
  *
  * @param sourceName
  *   the catalogue the record came from, as the source stated it
  * @param sourceRecordId
  *   that catalogue's own identifier for the record
  * @param snapshotId
  *   the immutable snapshot the record was read from
  * @param snapshotDate
  *   the snapshot's calendar date, `YYYY-MM-DD`
  * @param pipelineRunId
  *   the upstream run that produced the export
  * @param retrievedAtUtc
  *   the wire's retrieval timestamp, kept verbatim
  * @param transformVersion
  *   the upstream transformation version
  * @param checksum
  *   the content checksum when the export carried one
  */
final case class ProvenanceRef(
    sourceName: String,
    sourceRecordId: String,
    snapshotId: String,
    snapshotDate: String,
    pipelineRunId: String,
    retrievedAtUtc: String,
    transformVersion: String,
    checksum: Option[String]
) {

  /** A one-line description used in failure details and evidence paths. */
  def describe: String =
    sourceName + ":" + sourceRecordId + "@" + snapshotId + "/" + pipelineRunId
}
