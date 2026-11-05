package dev.scholarchain.spark.io

import org.apache.spark.sql.SparkSession

/** Typed readers for the accepted Phase 5 entity-resolution outputs.
  *
  * The run layout is `<run>/<artefact>/part-*`. Phase 6 reads two artefacts here: the identity
  * clusters that alone may create a researcher node, and the decided pairs whose outcome
  * distribution a report may quote (never re-score, never re-threshold).
  */
final class Phase5DecisionReader(session: SparkSession, runRoot: String) {

  /** The glob for one Phase 5 artefact. */
  def artefactGlob(artefact: String): String = runRoot + "/" + artefact + "/part-*"

  /** Every `identity-cluster` record. */
  def identityClusters: ReadResult[Phase5IdentityCluster] =
    JsonLines.readDecoded(
      session,
      Phase5DecisionReader.ArtefactIdentityCluster,
      artefactGlob(Phase5DecisionReader.ArtefactIdentityCluster),
      Phase5Decoders.identityCluster
    )

  /** Every `decided-pairs` record. */
  def decidedPairs: ReadResult[Phase5DecidedPair] =
    JsonLines.readDecoded(
      session,
      Phase5DecisionReader.ArtefactDecidedPairs,
      artefactGlob(Phase5DecisionReader.ArtefactDecidedPairs),
      Phase5Decoders.decidedPair
    )
}

object Phase5DecisionReader {

  val ArtefactIdentityCluster: String = "identity-cluster"

  val ArtefactDecidedPairs: String = "decided-pairs"

  /** Build a reader over one Phase 5 run directory. */
  def apply(session: SparkSession, runRoot: String): Phase5DecisionReader =
    new Phase5DecisionReader(session, runRoot)
}
