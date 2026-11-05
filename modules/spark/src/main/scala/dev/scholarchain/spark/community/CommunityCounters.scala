package dev.scholarchain.spark.community

/** Everything one identity scope's community build counted, with the identities it must satisfy.
  *
  * **Every counter is measured.** No counter is the subtraction of two others: the node classes are
  * counted by their own predicate, the community aggregates are measured on the community frame,
  * the edge classes are measured by their own predicate over the distinct undirected pairs, and the
  * numbers they are compared with are counted on the node table and on the coauthorship edge table.
  * A mis-joined or double-counted row therefore breaks one of [[identities]] instead of being
  * absorbed into a report.
  *
  * The two identity scopes are counted separately and side by side, never only as a total (identity
  * rule 1a): every counter belongs to exactly one `scope`, and [[asMap]] renders that scope name
  * with the values.
  *
  * Counts are **researcher nodes**, not people: a provisional node is a disputed mention, and no
  * figure here may be read as a count of verified distinct researchers ([[CommunitiesCoverage]]).
  *
  * @param scope
  *   `resolved-only` or `including-provisional`
  * @param researcherNodes
  *   rows of the scope's node population
  * @param resolvedResearcherNodes
  *   of those, nodes with `identityStatus = resolved`
  * @param provisionalResearcherNodes
  *   of those, nodes with `identityStatus = provisional`; zero in the resolved-only scope
  * @param edgeRowsConsidered
  *   rows of the S2 coauthorship edge table presented to this scope
  * @param edgeRowsExcludedByScope
  *   rows the scope's own filter removed: the `provisional` and `mixed` edges in the resolved-only
  *   scope, nothing in the including-provisional scope
  * @param edgeRowsInScope
  *   rows that passed the filter
  * @param edgeRowsSelfLoop
  *   in-scope rows whose two endpoints are one node. S2 drops self-pairs, so this is `0` on a valid
  *   graph; it is counted rather than assumed
  * @param edgeRowsDuplicate
  *   in-scope rows that repeat an undirected pair already present, measured as
  *   `Σ (occurrences − 1)` over the pair groups
  * @param distinctUndirectedEdges
  *   distinct undirected pairs in scope: the edge set the propagation actually reads
  * @param nodesWithEdges
  *   distinct nodes that are an endpoint of at least one in-scope edge
  * @param nodesWithoutEdges
  *   nodes of the scope that are an endpoint of none, measured by an anti-join rather than by
  *   subtraction. Each of them is a singleton community
  * @param communityCount
  *   distinct community ids written
  * @param singletonCommunityCount
  *   communities with exactly one member
  * @param nonSingletonCommunityCount
  *   communities with two or more members
  * @param singletonMemberTotal
  *   `Σ communitySize` over the singleton communities; equal to [[singletonCommunityCount]] by
  *   definition, and measured separately so a size bug surfaces
  * @param largestCommunitySize
  *   the size of the largest community, `0` when the scope has no nodes; ties broken by the
  *   smallest community id
  * @param sumCommunitySizes
  *   `Σ communitySize` over every community; must equal [[researcherNodes]]
  * @param sumResolvedMembers
  *   `Σ resolvedMemberCount`; must equal [[resolvedResearcherNodes]]
  * @param sumProvisionalMembers
  *   `Σ provisionalMemberCount`; must equal [[provisionalResearcherNodes]]
  * @param internalEdgeCount
  *   distinct in-scope undirected edges whose two endpoints share a community, measured by its own
  *   predicate on the distinct pair set
  * @param crossEdgeCount
  *   distinct in-scope undirected edges whose two endpoints are in different communities, measured
  *   by its own predicate on the distinct pair set. This is the number the cross-edge table must
  *   have one row per
  * @param edgeBearingCommunityCount
  *   communities that carry at least one internal edge
  * @param communitiesCrossingEdges
  *   communities with at least one cross-community edge
  * @param maxCrossEdgeCountPerBridgingPair
  *   the largest number of bridging edges observed between one ordered pair of communities, so a
  *   report can state the worst bridge without collecting the pair set
  * @param edgeEndpointStatusDefects
  *   edge rows whose endpoint id is absent from the node table, or whose stated endpoint status is
  *   not the node table's status. Must be `0`
  * @param edgeProvenanceInconsistencies
  *   edge rows whose `identityProvenance` is not the closed-set value implied by their two endpoint
  *   statuses. Must be `0`
  * @param iterations
  *   label-propagation rounds executed: for a fixed point, the index of the confirming round; for a
  *   cycle, the round at which a repeated state was detected
  * @param convergenceKind
  *   `fixed-point` or `cycle` ([[LabelPropagation.convergenceKinds]]): which stop rule fired. A
  *   `cycle` result is published from one recorded state of the cycle and must be reported as a
  *   cycle, never as a converged partition
  * @param maxIterations
  *   the configured safety bound on [[iterations]]
  * @param seed
  *   the recorded seed; the run draws no random number, so the seed documents `label(v) = v`
  * @param disconnectedPairComponents
  *   the number of connected components of the scope's graph that label propagation **split** into
  *   more than one community, measured by comparing the community count per connected component
  *   with the distinct community ids inside it. Label propagation can split a connected component
  *   (it never merges two), so this is a measured property of the run, not an error
  * @param windowStartYear
  *   inclusive lower bound actually used
  * @param windowEndYear
  *   inclusive upper bound actually used
  * @param outputPartitionCount
  *   partitions of the membership table, measured on the frame rather than assumed
  * @param communitiesOutputPartitionCount
  *   partitions of the community table, measured on the frame
  * @param crossEdgesOutputPartitionCount
  *   partitions of the cross-edge table, measured on the frame
  * @param requestedPartitionCount
  *   the configured count the three tables were asked for
  * @param shufflePartitions
  *   the session's `spark.sql.shuffle.partitions` at build time
  * @param updateRule
  *   [[LabelPropagation.UpdateRule]], copied so the counters state the rule they were measured
  *   under
  * @param tieBreakRule
  *   [[LabelPropagation.TieBreakRule]], copied for the same reason
  * @param idRelabellingRule
  *   [[LabelPropagation.IdRelabellingRule]], copied for the same reason
  * @param policyVersion
  *   the community policy that produced the rows
  */
final case class CommunityCounters(
    scope: String,
    researcherNodes: Long,
    resolvedResearcherNodes: Long,
    provisionalResearcherNodes: Long,
    edgeRowsConsidered: Long,
    edgeRowsExcludedByScope: Long,
    edgeRowsInScope: Long,
    edgeRowsSelfLoop: Long,
    edgeRowsDuplicate: Long,
    distinctUndirectedEdges: Long,
    nodesWithEdges: Long,
    nodesWithoutEdges: Long,
    communityCount: Long,
    singletonCommunityCount: Long,
    nonSingletonCommunityCount: Long,
    singletonMemberTotal: Long,
    largestCommunitySize: Long,
    sumCommunitySizes: Long,
    sumResolvedMembers: Long,
    sumProvisionalMembers: Long,
    internalEdgeCount: Long,
    crossEdgeCount: Long,
    edgeBearingCommunityCount: Long,
    communitiesCrossingEdges: Long,
    maxCrossEdgeCountPerBridgingPair: Long,
    edgeEndpointStatusDefects: Long,
    edgeProvenanceInconsistencies: Long,
    iterations: Int,
    convergenceKind: String,
    maxIterations: Int,
    seed: Long,
    disconnectedPairComponents: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    outputPartitionCount: Int,
    communitiesOutputPartitionCount: Int,
    crossEdgesOutputPartitionCount: Int,
    requestedPartitionCount: Int,
    shufflePartitions: Int,
    updateRule: String,
    tieBreakRule: String,
    idRelabellingRule: String,
    policyVersion: String
) {

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "communities-crossing-edges" -> communitiesCrossingEdges,
      "community-count" -> communityCount,
      "community-output-partitions" -> communitiesOutputPartitionCount.toLong,
      "convergence-cycle" -> (if (convergenceKind == LabelPropagation.Cycle) 1L else 0L),
      "convergence-fixed-point" -> (if (convergenceKind == LabelPropagation.FixedPoint) 1L else 0L),
      "cross-edge-count" -> crossEdgeCount,
      "cross-edge-output-partitions" -> crossEdgesOutputPartitionCount.toLong,
      "disconnected-pair-components" -> disconnectedPairComponents,
      "distinct-undirected-edges" -> distinctUndirectedEdges,
      "edge-bearing-community-count" -> edgeBearingCommunityCount,
      "edge-endpoint-status-defects" -> edgeEndpointStatusDefects,
      "edge-provenance-inconsistencies" -> edgeProvenanceInconsistencies,
      "edge-rows-considered" -> edgeRowsConsidered,
      "edge-rows-duplicate" -> edgeRowsDuplicate,
      "edge-rows-excluded-by-scope" -> edgeRowsExcludedByScope,
      "edge-rows-in-scope" -> edgeRowsInScope,
      "edge-rows-self-loop" -> edgeRowsSelfLoop,
      "internal-edge-count" -> internalEdgeCount,
      "iterations" -> iterations.toLong,
      "largest-community-size" -> largestCommunitySize,
      "max-cross-edge-count-per-bridging-pair" -> maxCrossEdgeCountPerBridgingPair,
      "max-iterations" -> maxIterations.toLong,
      "nodes-with-edges" -> nodesWithEdges,
      "nodes-without-edges" -> nodesWithoutEdges,
      "non-singleton-community-count" -> nonSingletonCommunityCount,
      "output-partitions" -> outputPartitionCount.toLong,
      "provisional-researcher-nodes" -> provisionalResearcherNodes,
      "requested-partitions" -> requestedPartitionCount.toLong,
      "researcher-nodes" -> researcherNodes,
      "resolved-researcher-nodes" -> resolvedResearcherNodes,
      "seed" -> seed,
      "shuffle-partitions" -> shufflePartitions.toLong,
      "singleton-community-count" -> singletonCommunityCount,
      "singleton-member-total" -> singletonMemberTotal,
      "sum-provisional-members" -> sumProvisionalMembers,
      "sum-resolved-members" -> sumResolvedMembers,
      "sum-community-sizes" -> sumCommunitySizes,
      "window-end-year" -> windowEndYear.toLong,
      "window-start-year" -> windowStartYear.toLong
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs plus the scope, the policy and the three rules, for
    * evidence files.
    */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ") +
      " scope=\"" + scope + "\" community-policy-version=\"" + policyVersion + "\"" +
      " convergence-kind=\"" + convergenceKind + "\"" +
      " update-rule=\"" + updateRule + "\" tie-break-rule=\"" + tieBreakRule + "\"" +
      " id-relabelling-rule=\"" + idRelabellingRule + "\""

  /** The identities, each as `(name, left, right)`.
    *
    * **What each identity is, and what it is not.** No identity here is a second, independent
    * measurement of the same quantity; the S4 ruling stands — **no identity is class (c)**. Each is
    * one of:
    *
    *   - **(a) complementary partition of one frame.** `scope-nodes = resolved + provisional`,
    *     `scope-nodes = with-edges + without-edges`, `communities = singleton + non-singleton`,
    *     `edge-rows-considered = in-scope + excluded` and
    *     `distinct-undirected-edges = internal + cross`. Each pair is measured by its own predicate
    *     over one frame, so one mis-specified predicate that overlaps or leaves a gap breaks the
    *     identity.
    *   - **(b) theorem-derived, cross-frame.** `sum(community-size) = scope-nodes`,
    *     `singleton-members = singleton-communities`, `sum(resolved-members) = resolved-nodes`,
    *     `sum(provisional-members) = provisional-nodes` and
    *     `edge-rows-in-scope = distinct + duplicate + self-loop`. Their sides are computed on
    *     different frames but the equality is true by the definitions: every scope node carries
    *     exactly one membership row and exactly one community, and every in-scope row is either a
    *     self-loop or belongs to exactly one undirected pair group. A disagreement therefore means
    *     a frame was mis-joined, mis-grouped or truncated.
    *   - **(c) genuinely independent.** None.
    *
    * **What these can and cannot catch.** They **can** catch a membership row missing, duplicated
    * or unknown, a community row whose size disagrees with a fresh `countDistinct`, a cross-edge
    * table whose row count disagrees with the cross-community predicate on the distinct pair set,
    * an edge whose provenance or endpoint status is contradictory, and any counter that disagrees
    * with a recomputation. They **cannot** catch a wrong *partition*: label propagation has no
    * canonical partition (see the [[LabelPropagation]] scaladoc), so no invariant of these counters
    * can say "this community is correct". What the invariants object does instead is check
    * structural properties of the partition — every internal edge joins two members, every cross
    * edge joins two different communities, every node has exactly one community, and no community
    * is split from a neighbour it should have absorbed under the stated rule in a way the seed rule
    * forbids.
    */
  def identities: Vector[(String, Long, Long)] =
    Vector(
      (
        "scope-nodes = resolved + provisional",
        researcherNodes,
        resolvedResearcherNodes + provisionalResearcherNodes
      ),
      (
        "scope-nodes = with-edges + without-edges",
        researcherNodes,
        nodesWithEdges + nodesWithoutEdges
      ),
      (
        "sum(community-size) = scope-nodes",
        sumCommunitySizes,
        researcherNodes
      ),
      (
        "communities = singleton + non-singleton",
        communityCount,
        singletonCommunityCount + nonSingletonCommunityCount
      ),
      (
        "singleton-members = singleton-communities",
        singletonMemberTotal,
        singletonCommunityCount
      ),
      (
        "sum(resolved-members) = resolved-nodes",
        sumResolvedMembers,
        resolvedResearcherNodes
      ),
      (
        "sum(provisional-members) = provisional-nodes",
        sumProvisionalMembers,
        provisionalResearcherNodes
      ),
      (
        "edge-rows-in-scope = distinct + duplicate + self-loop",
        edgeRowsInScope,
        distinctUndirectedEdges + edgeRowsDuplicate + edgeRowsSelfLoop
      ),
      (
        "edge-rows-considered = in-scope + excluded",
        edgeRowsConsidered,
        edgeRowsInScope + edgeRowsExcludedByScope
      ),
      (
        "distinct-undirected-edges = internal + cross",
        distinctUndirectedEdges,
        internalEdgeCount + crossEdgeCount
      )
    )

  /** One line per identity that does not hold. Empty when every identity holds. */
  def reconciliationFailures: Vector[String] =
    identities.collect {
      case (name, left, right) if left != right =>
        name + ": " + left.toString + " != " + right.toString
    }

  /** True when every identity holds on the measured values. */
  def reconciles: Boolean = reconciliationFailures.isEmpty

  /** Fail loudly when an identity does not hold.
    *
    * [[LabelPropagationBuilder.build]] calls this inside each scope's computation, and
    * [[CommunityInvariants.checkScope]] re-runs [[reconciles]] on the value it is given, so a
    * broken counter can never be reported as a successful build.
    */
  def requireReconciled(): Unit =
    if (!reconciles) {
      throw new IllegalStateException(
        "community counters do not reconcile for scope " + scope + ": " +
          reconciliationFailures.mkString("; ") + " [" + render + "]"
      )
    }
}
