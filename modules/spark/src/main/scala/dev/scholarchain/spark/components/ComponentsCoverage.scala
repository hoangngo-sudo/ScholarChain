package dev.scholarchain.spark.components

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The one-row coverage block carried next to both component scopes.
  *
  * Identity rule **9** says no report may state a person-level count without the measured coverage,
  * and condition **C1** says the caveat belongs **inside** the output, not only in a report. The
  * block therefore travels with the component tables: it carries the recorded coverage figures
  * ([[IdentityCoverage]], the same value S3 uses), the component counts **measured** in each scope,
  * and one caveat sentence that names every reading hazard of these tables.
  *
  * It is deliberately not the metrics block with a different title. The metrics caveat describes
  * per-node metric columns; this one must additionally say that a component is a connectivity claim
  * of a particular scope, that a provisional node is a disputed mention rather than an
  * independently verified distinct researcher, and that a component is not a research community.
  */
object ComponentsCoverage {

  /** The caveat that must accompany any figure taken from the component tables.
    *
    * It is assembled from the values of the run, never hard-coded, so a run cannot quote one run's
    * coverage next to another run's components.
    */
  def caveat(
      coverage: IdentityCoverage,
      resolvedNodes: Long,
      provisionalNodes: Long,
      totalNodes: Long,
      resolvedComponents: Long,
      includingComponents: Long,
      resolvedSingletons: Long,
      includingSingletons: Long
  ): String =
    "Identity coverage (RR3 figures as recorded, quoted not recomputed; not a matcher-quality " +
      "measure): " + coverage.acceptedAuthorPairs.toString + " accepted, " +
      coverage.conflictedAuthorPairs.toString + " conflicted, " +
      coverage.unresolvedAuthorPairs.toString + " unresolved author candidate pairs of " +
      coverage.authorCandidatePairs.toString + "; the decided-pairs output holds " +
      coverage.decidedPairRows.toString + " rows, of which " +
      coverage.workCandidatePairs.toString + " are work candidate pairs (RR4: no work merge " +
      "exists). Researcher nodes measured here: " + resolvedNodes.toString + " resolved + " +
      provisionalNodes.toString + " provisional = " + totalNodes.toString + ". A provisional " +
      "node is a disputed mention, not an independently verified distinct researcher, and a " +
      "component that contains one is connected through disputed mentions, never a verified " +
      "collaboration network. A resolved-only component states connectivity between Phase 5 " +
      "identity claims only (" + resolvedComponents.toString + " components, " +
      resolvedSingletons.toString + " of them singletons); the including-provisional scope " +
      "(" + includingComponents.toString + " components, " + includingSingletons.toString +
      " of them singletons) may join resolved nodes that the resolved-only scope keeps apart, " +
      "and its extra members are disputed mentions. A component is a maximal connected set in " +
      "this window's coauthorship graph, not a real-world research community, and every count is " +
      "per researcher node. A singleton is a node with no in-window coauthorship edge; it is not " +
      "evidence that the researcher has no collaborators outside this window."

  /** Build the one-row coverage frame.
    *
    * @param transitionCount
    *   `provisionalNodesSuppressedByResolvedClaim`, carried from the S1 counters: the conflicted
    *   members a non-conflicted cluster had already resolved, so one mention never became two
    *   nodes. It is copied, not recounted, because the canonical table layer has no cluster input
    */
  def frame(
      session: SparkSession,
      window: GraphWindow,
      coverage: IdentityCoverage,
      resolvedOnly: ScopeComponents,
      includingProvisional: ScopeComponents,
      transitionCount: Long
  ): DataFrame = {
    val resolved = resolvedOnly.counters
    val including = includingProvisional.counters
    val row = Row.fromSeq(
      Vector[Any](
        window.startYear,
        window.endYear,
        coverage.source,
        coverage.decidedPairRows,
        coverage.authorCandidatePairs,
        coverage.workCandidatePairs,
        coverage.acceptedAuthorPairs,
        coverage.conflictedAuthorPairs,
        coverage.unresolvedAuthorPairs,
        coverage.recordedAcceptedSharePercent,
        resolved.resolvedResearcherNodes,
        including.provisionalResearcherNodes,
        including.researcherNodes,
        transitionCount,
        resolved.componentCount,
        including.componentCount,
        resolved.singletonComponentCount,
        including.singletonComponentCount,
        resolved.researcherNodes,
        including.researcherNodes,
        caveat(
          coverage = coverage,
          resolvedNodes = resolved.resolvedResearcherNodes,
          provisionalNodes = including.provisionalResearcherNodes,
          totalNodes = including.researcherNodes,
          resolvedComponents = resolved.componentCount,
          includingComponents = including.componentCount,
          resolvedSingletons = resolved.singletonComponentCount,
          includingSingletons = including.singletonComponentCount
        )
      )
    )
    // One partition, one row: a constant block, never a collect of a component set.
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(row), 1),
      ComponentsSchemas.Coverage
    )
  }
}
