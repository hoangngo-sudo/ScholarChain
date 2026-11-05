package dev.scholarchain.spark.model

/** One input artefact a run read, with the digest and row count observed for it.
  *
  * @param name
  *   the logical name, for example `phase4/entity=work`
  * @param path
  *   the exact path or glob that was read
  * @param rowCount
  *   the number of records decoded from it
  * @param rejectedRowCount
  *   the number of lines the decoder refused
  * @param contentDigest
  *   a content address of the bytes read, when the caller computed one
  */
final case class ManifestInput(
    name: String,
    path: String,
    rowCount: Option[Long],
    rejectedRowCount: Option[Long],
    contentDigest: Option[String]
)

/** One counter reported by a run. */
final case class ManifestCounter(name: String, value: Long)

/** The run manifest a Phase 6 artefact is reproduced from.
  *
  * This type is a carrier only: order S1 never writes one. It exists so that a job cannot invent a
  * timestamp of its own - `declaredAtUtc` is supplied by the caller from the run manifest, and
  * nothing in this module reads a clock.
  *
  * @param manifestVersion
  *   the manifest schema version
  * @param runId
  *   the Phase 6 run id
  * @param window
  *   the graph window every row of the run carries
  * @param identityPolicyVersion
  *   the Phase 5 policy version the identity claims came from
  * @param snapshotId
  *   the snapshot of the upstream artefacts
  * @param snapshotDate
  *   that snapshot's calendar date
  * @param upstreamPipelineRunId
  *   the Phase 4 run supplying the export
  * @param upstreamTransformVersion
  *   the Phase 4 transformation version
  * @param declaredAtUtc
  *   the run's declared timestamp, supplied by the caller, never read from a clock
  * @param inputs
  *   the artefacts read, in a fixed order
  * @param counters
  *   the counters reported by the run, in a fixed order
  */
final case class RunManifest(
    manifestVersion: String,
    runId: String,
    window: GraphWindow,
    identityPolicyVersion: String,
    snapshotId: String,
    snapshotDate: String,
    upstreamPipelineRunId: String,
    upstreamTransformVersion: String,
    declaredAtUtc: String,
    inputs: Seq[ManifestInput],
    counters: Seq[ManifestCounter]
) {

  /** Configuration problems, empty when the carrier is internally consistent. */
  def problems: Seq[String] = {
    val builder = Vector.newBuilder[String]
    window.problems.foreach(problem => { val _ = builder += problem })
    if (manifestVersion == null || manifestVersion.trim.isEmpty) {
      val _ = builder += "manifestVersion is blank"
    }
    if (runId == null || runId.trim.isEmpty) {
      val _ = builder += "runId is blank"
    }
    if (declaredAtUtc == null || declaredAtUtc.trim.isEmpty) {
      val _ = builder += "declaredAtUtc is blank"
    }
    builder.result()
  }
}
