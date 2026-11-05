package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue

/** A vertex label and the row columns that populate it. */
final case class VertexSpec(
    label: String,
    idColumn: String,
    properties: Vector[String],
    requiredNonEmpty: Vector[String] = Vector.empty
)

/** An edge type and the row columns that populate it.
  *
  * `stableIdListProperties` name list-valued columns (for example an edge's supporting work ids)
  * whose every element must be a ScholarChain stable id. That is how a `COAUTHORED_WITH` edge is
  * kept traceable to the works that support it: an evidence pointer that is not a real id rejects
  * the row, rather than becoming a silent empty string.
  *
  * `opaqueEndpointColumns` is the only way to exempt an endpoint from stable-id validation. It must
  * name a column that genuinely holds a source reference (for example a raw `sourceRecordId`), not
  * an identifier that ought to be stable. The default is empty, so a new relationship type is
  * validated fail-closed and must declare any opaque endpoint explicitly.
  */
final case class EdgeSpec(
    relType: String,
    idColumn: String,
    fromColumn: String,
    toColumn: String,
    properties: Vector[String],
    requiredNonEmpty: Vector[String] = Vector.empty,
    stableIdListProperties: Vector[String] = Vector.empty,
    stableIdColumns: Vector[String] = Vector.empty,
    opaqueEndpointColumns: Vector[String] = Vector.empty
)

/** The outcome of submitting one vertex or edge label to a graph store.
  *
  * `rowsOffered = accepted + rejected.size`. A rejected row is recorded with its reason; it is
  * never silently dropped. `artifactKey` is where the CSV the loader will read was written, or the
  * empty string when nothing was written (every row was rejected). A consumer must treat an empty
  * `artifactKey` as "no artefact", never as a manifest entry.
  */
final case class GraphLoadOutcome(
    label: String,
    rowsOffered: Long,
    accepted: Long,
    rejected: Vector[RejectedRecord],
    artifactKey: String,
    updateStrategy: String
) {

  /** Whether `rowsOffered = accepted + rejected`. */
  def isReconciled: Boolean = rowsOffered == accepted + rejected.size.toLong
}

object GraphLoadOutcome {

  /** The default upsert strategy, recorded in every outcome. */
  val DefaultUpdateStrategy: String = "merge"
}

/** A graph store (Neptune).
  *
  * The store consumes **rows**, not a pre-built file, so the adapter can validate identifiers,
  * endpoints and evidence before any bytes leave the process. There is deliberately no delete, no
  * drop and no arbitrary mutation method: destructive operations are Phase 7's explicit non-goal.
  * `readOnly` reports the capability the runtime credentials must have.
  */
trait GraphStore {

  /** Build the vertex CSV for `spec.label`, upload it at `artifactKey`, and start the load. */
  def loadVertices(
      spec: VertexSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome]

  /** Build the edge CSV for `spec.relType`, upload it at `artifactKey`, and start the load. */
  def loadEdges(
      spec: EdgeSpec,
      rows: Vector[Row],
      artifactKey: String
  ): Either[StorageError, GraphLoadOutcome]

  /** Run a parameterised openCypher query. Parameters are bound, never interpolated. */
  def query(cypher: String, params: Map[String, StorageValue]): Either[StorageError, Vector[Row]]

  /** True when this instance is restricted to read-only operations. */
  def readOnly: Boolean
}
