package dev.scholarchain.spark.components

/** Everything one identity scope's connected-components build counted, with the identities it must
  * satisfy.
  *
  * **Every counter is measured.** No counter is the subtraction of two others: the node classes are
  * counted by their own predicate, the component aggregates are measured on the component frame,
  * the edge classes are measured by their own aggregate, and the numbers they are compared with are
  * counted on the node table and on the coauthorship edge table. A mis-joined or double-counted row
  * therefore breaks one of [[identities]] instead of being absorbed into a report.
  *
  * The two identity scopes are counted separately and side by side, never only as a total (identity
  * rule 1a): every counter belongs to exactly one `scope`, and [[asMap]] renders that scope name
  * with the values.
  *
  * Counts are **researcher nodes**, not people: a provisional node is a disputed mention, and no
  * figure here may be read as a count of verified distinct researchers ([[ComponentsCoverage]]).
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
  *   `Σ (occurrences − 1)` over the pair groups. S2 emits one row per pair, so this is `0` on a
  *   valid graph; a duplicated row is tolerated and cannot change membership, which is why it is
  *   counted instead of fatal
  * @param distinctUndirectedEdges
  *   distinct undirected pairs in scope: the edge set the propagation actually reads
  * @param nodesWithEdges
  *   distinct nodes that are an endpoint of at least one in-scope edge
  * @param nodesWithoutEdges
  *   nodes of the scope that are an endpoint of none, measured by an anti-join rather than by
  *   subtraction. Each of them is a singleton component
  * @param componentCount
  *   component rows written
  * @param singletonComponentCount
  *   components with exactly one member
  * @param nonSingletonComponentCount
  *   components with two or more members
  * @param singletonMemberTotal
  *   `Σ componentSize` over the singleton components; equal to [[singletonComponentCount]] by
  *   definition, and measured separately so a size bug surfaces
  * @param largestComponentSize
  *   the size of the largest component, `0` when the scope has no nodes
  * @param sumComponentSizes
  *   `Σ componentSize` over every component; must equal [[researcherNodes]]
  * @param sumResolvedMembers
  *   `Σ resolvedMemberCount`; must equal [[resolvedResearcherNodes]]
  * @param sumProvisionalMembers
  *   `Σ provisionalMemberCount`; must equal [[provisionalResearcherNodes]]
  * @param edgeEndpointStatusDefects
  *   edge rows whose endpoint id is absent from the node table, or whose stated endpoint status is
  *   not the node table's status. Must be `0`
  * @param edgeProvenanceInconsistencies
  *   edge rows whose `identityProvenance` is not the closed-set value implied by their two endpoint
  *   statuses. Must be `0`
  * @param iterations
  *   label-propagation rounds executed, including the final round that changed nothing
  * @param maxIterations
  *   the configured safety bound on [[iterations]]
  * @param windowStartYear
  *   inclusive lower bound actually used
  * @param windowEndYear
  *   inclusive upper bound actually used
  * @param outputPartitionCount
  *   partitions of the membership table, measured on the frame rather than assumed from the
  *   configuration
  * @param componentsOutputPartitionCount
  *   partitions of the component table, measured on the frame. It can differ from
  *   [[outputPartitionCount]] because Spark's range partitioner collapses partitions whose bounds
  *   coincide, which happens when a table has fewer distinct keys than the requested count; the
  *   order of the concatenated partitions is unaffected
  * @param requestedPartitionCount
  *   the configured count both tables were asked for
  * @param shufflePartitions
  *   the session's `spark.sql.shuffle.partitions` at build time
  * @param policyVersion
  *   the components policy that produced the rows
  */
final case class ComponentCounters(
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
    componentCount: Long,
    singletonComponentCount: Long,
    nonSingletonComponentCount: Long,
    singletonMemberTotal: Long,
    largestComponentSize: Long,
    sumComponentSizes: Long,
    sumResolvedMembers: Long,
    sumProvisionalMembers: Long,
    edgeEndpointStatusDefects: Long,
    edgeProvenanceInconsistencies: Long,
    iterations: Int,
    maxIterations: Int,
    windowStartYear: Int,
    windowEndYear: Int,
    outputPartitionCount: Int,
    componentsOutputPartitionCount: Int,
    requestedPartitionCount: Int,
    shufflePartitions: Int,
    policyVersion: String
) {

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "component-count" -> componentCount,
      "component-output-partitions" -> componentsOutputPartitionCount.toLong,
      "distinct-undirected-edges" -> distinctUndirectedEdges,
      "edge-endpoint-status-defects" -> edgeEndpointStatusDefects,
      "edge-provenance-inconsistencies" -> edgeProvenanceInconsistencies,
      "edge-rows-considered" -> edgeRowsConsidered,
      "edge-rows-duplicate" -> edgeRowsDuplicate,
      "edge-rows-excluded-by-scope" -> edgeRowsExcludedByScope,
      "edge-rows-in-scope" -> edgeRowsInScope,
      "edge-rows-self-loop" -> edgeRowsSelfLoop,
      "iterations" -> iterations.toLong,
      "largest-component-size" -> largestComponentSize,
      "max-iterations" -> maxIterations.toLong,
      "nodes-with-edges" -> nodesWithEdges,
      "nodes-without-edges" -> nodesWithoutEdges,
      "non-singleton-component-count" -> nonSingletonComponentCount,
      "output-partitions" -> outputPartitionCount.toLong,
      "provisional-researcher-nodes" -> provisionalResearcherNodes,
      "requested-partitions" -> requestedPartitionCount.toLong,
      "researcher-nodes" -> researcherNodes,
      "resolved-researcher-nodes" -> resolvedResearcherNodes,
      "shuffle-partitions" -> shufflePartitions.toLong,
      "singleton-component-count" -> singletonComponentCount,
      "singleton-member-total" -> singletonMemberTotal,
      "sum-component-sizes" -> sumComponentSizes,
      "sum-provisional-members" -> sumProvisionalMembers,
      "sum-resolved-members" -> sumResolvedMembers,
      "window-end-year" -> windowEndYear.toLong,
      "window-start-year" -> windowStartYear.toLong
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs plus the scope and policy, for evidence files. */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ") +
      " scope=\"" + scope + "\" component-policy-version=\"" + policyVersion + "\""

  /** The identities, each as `(name, left, right)`.
    *
    * **What each identity is, and what it is not.** No identity here is a second, independent
    * measurement of the same quantity. The earlier wording — "each side is a different measurement
    * over a different frame" — was false for several of them and is withdrawn (Phase 6 review round
    * 3, condition E4; review round 1, finding M1). Each identity is one of:
    *
    *   - **(a) complementary partition of one frame.** `scope-nodes = resolved + provisional`,
    *     `scope-nodes = with-edges + without-edges` (each node either has an in-scope edge or was
    *     found by the anti-join), `components = singleton + non-singleton` and
    *     `edge-rows-considered = in-scope + excluded` (the scope filter either keeps a row or
    *     removes it). They break only if one row satisfies both predicates or neither.
    *   - **(b) theorem-derived but cross-frame.** The other five:
    *     `sum(component-size) = scope-nodes`, `singleton-members = singleton-components`,
    *     `sum(resolved-members) = resolved-nodes`, `sum(provisional-members) = provisional-nodes`
    *     and `edge-rows-in-scope = distinct + duplicate + self-loop`. Their sides are computed on
    *     different frames — the component and membership frames against the node table, or the
    *     in-scope row count against the pair groups — but the equality is **true by the
    *     definitions**: each scope node carries exactly one membership row, hence belongs to
    *     exactly one component and contributes exactly once to that component's size and to the
    *     resolved or provisional member sum; a singleton component has exactly one member; and
    *     every in-scope row is either a self-loop or belongs to exactly one undirected pair group
    *     whose members are one distinct row plus its duplicates. A disagreement therefore means a
    *     frame was mis-joined, mis-grouped or truncated — evidence, not an arithmetic
    *     impossibility.
    *   - **(c) genuinely independent measurement.** None. No identity in this object compares two
    *     different actions over two different inputs.
    *
    * **Checks that re-run the same result.** `ComponentsInvariants.checkScope` recomputes several
    * of these quantities from the membership frame and calls `counters.reconciles` on this same
    * object (`component-counter-reconciliation-failure`). Because these identities are theorems,
    * re-running them on counters derived from the same assignment cannot detect a wrong assignment,
    * a wrong scope filter or a wrong pair grouping that the builder and the checker share.
    *
    * What the checks **can** still catch: a component row whose size disagrees with a fresh
    * `countDistinct` over the membership rows, a membership row missing, duplicated or unknown, a
    * node or edge count that disagrees with the S1 node table or the S2 edge table, an edge whose
    * provenance or endpoint status is contradictory, and any counter that disagrees with a
    * recomputation. What they **cannot** catch: a wrong derivation shared by both sides.
    *
    * `edge-rows-in-scope = distinct + duplicate + self-loop` holds because the three right-hand
    * counts are measured by their own predicates or aggregates, not by subtraction.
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
        "sum(component-size) = scope-nodes",
        sumComponentSizes,
        researcherNodes
      ),
      (
        "components = singleton + non-singleton",
        componentCount,
        singletonComponentCount + nonSingletonComponentCount
      ),
      (
        "singleton-members = singleton-components",
        singletonMemberTotal,
        singletonComponentCount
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
    * [[ConnectedComponentsBuilder.build]] calls this inside each scope's computation, and
    * [[ComponentsInvariants.checkScope]] re-runs [[reconciles]] on the value it is given, so a
    * broken counter can never be reported as a successful build.
    */
  def requireReconciled(): Unit =
    if (!reconciles) {
      throw new IllegalStateException(
        "connected-components counters do not reconcile for scope " + scope + ": " +
          reconciliationFailures.mkString("; ") + " [" + render + "]"
      )
    }
}
