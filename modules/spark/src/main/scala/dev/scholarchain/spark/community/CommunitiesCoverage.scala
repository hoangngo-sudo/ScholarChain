package dev.scholarchain.spark.community

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The one-row coverage block carried next to both community scopes.
  *
  * Identity rule **9** says no report may state a person-level count without the measured coverage,
  * and condition **C1** says the caveat belongs **inside** the output, not only in a report. The
  * block therefore travels with the community tables: it carries the recorded coverage figures
  * ([[IdentityCoverage]], the same value S3 and S4 use), the community counts and rounds
  * **measured** in each scope, the configured bound and seed, and one caveat sentence that names
  * every reading hazard of these tables.
  *
  * It is deliberately not the components caveat with a different title. A community is **not** a
  * connected component and **not** a research community: label propagation starts from every node's
  * own id, so a neighbourhood-support tie can leave a node outside the majority neighbour community
  * inside a connected component, and a label can only move along an edge, so two disconnected
  * components are never merged. The caveat says both things, plus the point that label propagation
  * has no canonical partition and that the ids are a relabelling of the member sets.
  */
object CommunitiesCoverage {

  /** The caveat that must accompany any figure taken from the community tables.
    *
    * It is assembled from the values of the run, never hard-coded, so a run cannot quote one run's
    * coverage next to another run's communities.
    */
  def caveat(
      coverage: IdentityCoverage,
      resolvedNodes: Long,
      provisionalNodes: Long,
      totalNodes: Long,
      resolvedCommunities: Long,
      includingCommunities: Long,
      resolvedSingletons: Long,
      includingSingletons: Long,
      resolvedIterations: Int,
      includingIterations: Int,
      resolvedConvergence: String,
      includingConvergence: String,
      maxIterations: Int,
      seed: Long,
      resolvedCrossEdges: Long,
      includingCrossEdges: Long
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
      "community that contains one is joined through disputed mentions, never a verified " +
      "collaboration network. Label propagation has NO canonical partition: the assignment is one " +
      "valid partition produced by the documented synchronous rule with the smallest-label " +
      "tie-break, seeded with label(v) = v (seed " + seed.toString + "), and a published community " +
      "id is the smallest member id of its community, not an authoritative label. A community is " +
      "NOT a connected component and NOT a real-world research community: it can split a connected " +
      "component along a weak edge, and it never merges two disconnected components. The " +
      "resolved-only scope reports " + resolvedCommunities.toString + " communities (" +
      resolvedSingletons.toString + " singletons, " + resolvedCrossEdges.toString +
      " cross-community edges) after " + resolvedIterations.toString + " round(s) with outcome " +
      resolvedConvergence + "; the including-provisional scope reports " +
      includingCommunities.toString + " communities (" + includingSingletons.toString +
      " singletons, " + includingCrossEdges.toString + " cross-community edges) after " +
      includingIterations.toString + " round(s) with outcome " + includingConvergence + ". " +
      "The configured iteration bound is " + maxIterations.toString + ". A fixed-point " +
      "outcome means a round changed no label; a cycle outcome means the states repeated " +
      "and the published state is the smallest state of the detected cycle, so the result " +
      "is ONE member of an oscillation, not a converged partition, and must be reported " +
      "that way. A scope that reached neither outcome would have failed the job. Every " +
      "count is per researcher node."

  /** Build the one-row coverage frame. */
  def frame(
      session: SparkSession,
      window: GraphWindow,
      coverage: IdentityCoverage,
      resolvedOnly: ScopedCommunities,
      includingProvisional: ScopedCommunities,
      transitionCount: Long,
      maxIterations: Int,
      seed: Long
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
        resolved.communityCount,
        including.communityCount,
        resolved.singletonCommunityCount,
        including.singletonCommunityCount,
        resolved.iterations,
        including.iterations,
        resolved.convergenceKind,
        including.convergenceKind,
        maxIterations,
        seed,
        caveat(
          coverage = coverage,
          resolvedNodes = resolved.resolvedResearcherNodes,
          provisionalNodes = including.provisionalResearcherNodes,
          totalNodes = including.researcherNodes,
          resolvedCommunities = resolved.communityCount,
          includingCommunities = including.communityCount,
          resolvedSingletons = resolved.singletonCommunityCount,
          includingSingletons = including.singletonCommunityCount,
          resolvedIterations = resolved.iterations,
          includingIterations = including.iterations,
          resolvedConvergence = resolved.convergenceKind,
          includingConvergence = including.convergenceKind,
          maxIterations = maxIterations,
          seed = seed,
          resolvedCrossEdges = resolved.crossEdgeCount,
          includingCrossEdges = including.crossEdgeCount
        )
      )
    )
    // One partition, one row: a constant block, never a collect of a community set.
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(row), 1),
      CommunitySchemas.Coverage
    )
  }
}
