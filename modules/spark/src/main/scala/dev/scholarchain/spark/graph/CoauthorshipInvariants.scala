package dev.scholarchain.spark.graph

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.size
import org.apache.spark.sql.functions.sum

import dev.scholarchain.spark.model.IdentityStatus

/** Referential-integrity and invariant checks over the coauthorship edge table.
  *
  * The graph rules of the phase require every job to emit counts and to assert integrity, so the
  * coauthorship builder's output is checked here rather than trusted: an edge endpoint must exist
  * in the node table (**resolved or provisional** - see [[CanonicalTables.researcherNodes]]), each
  * endpoint status must be the node table's status, the identity provenance must be the closed-set
  * value implied by those two statuses, a pair must be canonically ordered and not a self-loop, the
  * weight must be positive, the years must be ordered and inside the window, the evidence lists
  * must be non-empty and within the cap, the per-row observation counts must add up to the
  * in-window observations the builder measured, and every counter identity must hold.
  *
  * The provenance check is what keeps human decision D1(b) honest: an edge with a `provisional` or
  * `mixed` provenance may exist, but it may never be labelled `resolved`, and a `resolved` label is
  * only valid when both endpoints are Phase 5 identity claims.
  *
  * Every check is one distributed count or a comparison of two measured counters. The single
  * bounded driver read is `take(1)` over a one-row aggregate, stated here so no reader has to
  * guess: no node or edge set is collected.
  */
object CoauthorshipInvariants {

  /** The checks, in the order they are reported. */
  val CheckNames: Vector[String] = Vector(
    "pair-endpoint-missing",
    "pair-endpoint-status-invalid",
    "pair-endpoint-status-node-mismatch",
    "pair-identity-provenance-invalid",
    "pair-identity-provenance-mismatch",
    "pair-window-mismatch",
    "pair-not-canonically-ordered",
    "pair-self-loop",
    "pair-key-duplicated",
    "pair-non-positive-weight",
    "pair-year-order-inverted",
    "pair-year-outside-window",
    "pair-evidence-empty",
    "pair-evidence-over-limit",
    "pair-observation-count-non-positive",
    "pair-observation-total-mismatch",
    "pair-row-count-mismatch",
    "pair-counter-reconciliation-failure"
  )

  /** The outcome of a validation pass: one violation count per check, in [[CheckNames]] order. */
  final case class Result(violations: Vector[(String, Long)]) {

    /** True when every check counted zero violations. */
    def ok: Boolean = violations.forall(entry => entry._2 == 0L)

    /** The violation count of one check. */
    def violation(name: String): Option[Long] =
      violations.find(entry => entry._1 == name).map(entry => entry._2)

    /** A deterministic, one-line summary. */
    def render: String =
      violations.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
  }

  /** Check one graph against the canonical tables it was built from. */
  def check(graph: CoauthorshipGraph, tables: CanonicalTables): Result = {
    val edges = graph.edges
    val identityIds = tables.researcherNodes.select(col("identityId").as("knownResearcherId"))

    val missingA = edges
      .select(col("pairKey"), col("researcherA"))
      .join(identityIds, col("researcherA") === col("knownResearcherId"), "left_anti")
      .count()
    val missingB = edges
      .select(col("pairKey"), col("researcherB"))
      .join(identityIds, col("researcherB") === col("knownResearcherId"), "left_anti")
      .count()

    val statusesValid =
      col("researcherAStatus").isin(IdentityStatus.values: _*) &&
        col("researcherBStatus").isin(IdentityStatus.values: _*)
    val invalidStatus = edges.filter(!statusesValid).count()

    // The status a row states must be the status the node table gives that endpoint. An endpoint
    // that is absent is left to `pair-endpoint-missing`, so one defect is never reported twice.
    val nodeStatuses = tables.researcherNodes
      .select(col("identityId").as("knownNodeId"), col("identityStatus").as("knownNodeStatus"))
    val joinedA = edges.join(nodeStatuses, col("researcherA") === col("knownNodeId"), "left")
    val statusAMismatch = joinedA
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherAStatus") =!= col("knownNodeStatus")
      )
      .count()
    val joinedB = edges.join(nodeStatuses, col("researcherB") === col("knownNodeId"), "left")
    val statusBMismatch = joinedB
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherBStatus") =!= col("knownNodeStatus")
      )
      .count()

    val invalidProvenance =
      edges.filter(!col("identityProvenance").isin(IdentityProvenance.values: _*)).count()
    // The expected value comes from the same derivation the builder writes, not from a restatement
    // of the rule (review finding MINOR-2).
    val provenanceMismatch = edges
      .filter(
        statusesValid &&
          col("identityProvenance") =!=
          IdentityProvenance.columnOf(col("researcherAStatus"), col("researcherBStatus"))
      )
      .count()

    val windowMismatch = edges
      .filter(
        col("windowStartYear") =!= lit(graph.window.startYear) ||
          col("windowEndYear") =!= lit(graph.window.endYear)
      )
      .count()

    val notCanonical = edges.filter(col("researcherA") >= col("researcherB")).count()
    val selfLoop = edges.filter(col("researcherA") === col("researcherB")).count()
    val duplicateKey = edges
      .groupBy(col("pairKey"))
      .count()
      .filter(col("count") > lit(1L))
      .count()
    val nonPositiveWeight =
      edges.filter(col("jointPublicationCount") < lit(1L)).count()
    val invertedYears =
      edges.filter(col("firstCollaborationYear") > col("lastCollaborationYear")).count()
    val outsideWindow = edges
      .filter(
        col("firstCollaborationYear") < graph.window.startYear ||
          col("lastCollaborationYear") > graph.window.endYear
      )
      .count()
    val emptyEvidence = edges.filter(size(col("evidenceWorkIds")) < lit(1)).count()
    val overLimit = edges
      .filter(
        size(col("evidenceWorkIds")) > lit(graph.counters.evidenceWorkIdLimit) ||
          size(col("evidenceSnapshotIds")) > lit(graph.counters.evidenceWorkIdLimit)
      )
      .count()
    val nonPositiveObservations =
      edges.filter(col("observationCount") < lit(1L)).count()

    // One aggregated row, read with `take(1)`: bounded and stated, never a collect of the edge set.
    val observationTotal = edges
      .agg(sum(col("observationCount")).as("total"))
      .take(1)
      .head
      .getAs[Long]("total")
    val inWindowObservations = graph.counters.inWindowPairObservations
    val observationTotalMismatch =
      if (observationTotal == inWindowObservations) 0L else 1L

    val rowCountMismatch =
      if (edges.count() == graph.counters.pairsEmitted) 0L else 1L

    val reconciliationFailure = if (graph.counters.reconciles) 0L else 1L

    Result(
      Vector(
        "pair-endpoint-missing" -> (missingA + missingB),
        "pair-endpoint-status-invalid" -> invalidStatus,
        "pair-endpoint-status-node-mismatch" -> (statusAMismatch + statusBMismatch),
        "pair-identity-provenance-invalid" -> invalidProvenance,
        "pair-identity-provenance-mismatch" -> provenanceMismatch,
        "pair-window-mismatch" -> windowMismatch,
        "pair-not-canonically-ordered" -> notCanonical,
        "pair-self-loop" -> selfLoop,
        "pair-key-duplicated" -> duplicateKey,
        "pair-non-positive-weight" -> nonPositiveWeight,
        "pair-year-order-inverted" -> invertedYears,
        "pair-year-outside-window" -> outsideWindow,
        "pair-evidence-empty" -> emptyEvidence,
        "pair-evidence-over-limit" -> overLimit,
        "pair-observation-count-non-positive" -> nonPositiveObservations,
        "pair-observation-total-mismatch" -> observationTotalMismatch,
        "pair-row-count-mismatch" -> rowCountMismatch,
        "pair-counter-reconciliation-failure" -> reconciliationFailure
      )
    )
  }

}
