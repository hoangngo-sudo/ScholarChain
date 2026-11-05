package dev.scholarchain.spark.metrics

/** Everything a researcher-metrics build counted, with the identities it must satisfy.
  *
  * **Every counter is measured.** No counter is the subtraction of two others: the node totals are
  * measured per class, the publication and occurrence totals are summed from the metrics rows, and
  * the numbers they are compared with are counted on the work-fact frame and the coauthorship edge
  * table respectively. A mis-joined or double-counted row therefore breaks one of [[identities]]
  * instead of being absorbed into a report.
  *
  * Both identity scopes are counted separately and side by side, never only as a total (identity
  * rule 1a): `resolvedResearcherNodes` and `provisionalResearcherNodes` are measured by their own
  * predicate, and every metric total exists twice.
  *
  * Counts are in **work records**, not merged publications (RR4): one publication supplied by two
  * sources is two work nodes and contributes twice to `P_r`, `T_r` and `W_r`. The coverage block
  * carries that caveat, and no counter here may be read as a bibliographic publication count.
  *
  * @param researcherNodes
  *   rows of the metrics table, i.e. every row of `CanonicalTables.researcherNodes`
  * @param resolvedResearcherNodes
  *   metrics rows with `identityStatus = resolved`
  * @param provisionalResearcherNodes
  *   metrics rows with `identityStatus = provisional`; a provisional node is a disputed mention,
  *   never a distinct real-world researcher
  * @param nodesWithInWindowPublications
  *   metrics rows with `P_r >= 1` in the including-provisional scope
  * @param nodesWithoutInWindowPublications
  *   metrics rows with `P_r = 0`; they still have a row, so an absent publication cannot be
  *   mistaken for an absent node
  * @param distinctNodesWithInWindowFacts
  *   distinct nodes on the derived node/work fact frame, measured there rather than on the metrics
  *   rows
  * @param inWindowNodeWorkFacts
  *   distinct `(node, work)` facts inside the window, both scopes
  * @param inWindowNodeWorkFactsResolvedOnly
  *   the part of [[inWindowNodeWorkFacts]] whose node is resolved
  * @param inWindowWorks
  *   distinct works with at least one in-window authorship fact
  * @param inWindowWorksWithProvisionalAuthors
  *   distinct works with at least one provisional author; the works whose coauthor counts can only
  *   be read in the including-provisional scope
  * @param authoredFactsWithoutEndpointNode
  *   `AUTHORED` rows with no endpoint node (an unresolved mention no conflicted cluster named)
  * @param authoredFactsWithoutWorkNode
  *   `AUTHORED` rows whose work has no work node, so no year
  * @param authoredFactsWithUnknownNode
  *   `AUTHORED` rows whose endpoint is absent from the node table; must be `0`
  * @param publicationTotalIncludingProvisional
  *   `Σ P_r` over every metrics row
  * @param publicationTotalResolvedOnly
  *   `Σ P_r` over resolved metrics rows
  * @param occurrencesTotalIncludingProvisional
  *   `Σ T_r` over every metrics row
  * @param occurrencesTotalResolvedOnly
  *   `Σ T_r` over resolved metrics rows
  * @param weightedDegreeTotalIncludingProvisional
  *   `Σ W_r` over every metrics row
  * @param weightedDegreeTotalResolvedOnly
  *   `Σ W_r` over resolved metrics rows
  * @param edgeWeightTotal
  *   `Σ jointPublicationCount` over the coauthorship edge table
  * @param edgeWeightTotalResolvedOnly
  *   the same sum over edges with `identityProvenance = resolved`
  * @param edgesConsidered
  *   rows of the coauthorship edge table
  * @param edgesResolvedOnly
  *   edges with `identityProvenance = resolved` (two Phase 5 identity claims)
  * @param edgesWithProvisional
  *   edges with `identityProvenance = provisional` or `mixed`; never verified researcher-level
  *   matches
  * @param distinctCoauthorPeakIncludingProvisional
  *   `max C_r` over every metrics row: a distribution summary, not a ranking
  * @param distinctCoauthorPeakResolvedOnly
  *   `max C_r` over resolved metrics rows
  * @param maxCoauthorsPeakIncludingProvisional
  *   `max M_r` over every metrics row
  * @param maxCoauthorsPeakResolvedOnly
  *   `max M_r` over resolved metrics rows
  * @param windowStartYear
  *   inclusive lower bound actually used
  * @param windowEndYear
  *   inclusive upper bound actually used
  * @param outputPartitionCount
  *   partitions of the metrics table, measured on the frame rather than assumed
  * @param shufflePartitions
  *   the session's `spark.sql.shuffle.partitions` at build time
  * @param maxWorkIdLimit
  *   the cap applied to the `M_r` work-id lists
  * @param policyVersion
  *   the metrics policy that produced the rows
  */
final case class ResearcherMetricsCounters(
    researcherNodes: Long,
    resolvedResearcherNodes: Long,
    provisionalResearcherNodes: Long,
    nodesWithInWindowPublications: Long,
    nodesWithoutInWindowPublications: Long,
    distinctNodesWithInWindowFacts: Long,
    inWindowNodeWorkFacts: Long,
    inWindowNodeWorkFactsResolvedOnly: Long,
    inWindowWorks: Long,
    inWindowWorksWithProvisionalAuthors: Long,
    authoredFactsWithoutEndpointNode: Long,
    authoredFactsWithoutWorkNode: Long,
    authoredFactsWithUnknownNode: Long,
    publicationTotalIncludingProvisional: Long,
    publicationTotalResolvedOnly: Long,
    occurrencesTotalIncludingProvisional: Long,
    occurrencesTotalResolvedOnly: Long,
    weightedDegreeTotalIncludingProvisional: Long,
    weightedDegreeTotalResolvedOnly: Long,
    edgeWeightTotal: Long,
    edgeWeightTotalResolvedOnly: Long,
    edgesConsidered: Long,
    edgesResolvedOnly: Long,
    edgesWithProvisional: Long,
    distinctCoauthorPeakIncludingProvisional: Long,
    distinctCoauthorPeakResolvedOnly: Long,
    maxCoauthorsPeakIncludingProvisional: Long,
    maxCoauthorsPeakResolvedOnly: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    outputPartitionCount: Int,
    shufflePartitions: Int,
    maxWorkIdLimit: Int,
    policyVersion: String
) {

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "authored-facts-with-unknown-node" -> authoredFactsWithUnknownNode,
      "authored-facts-without-endpoint-node" -> authoredFactsWithoutEndpointNode,
      "authored-facts-without-work-node" -> authoredFactsWithoutWorkNode,
      "distinct-coauthor-peak-including-provisional" -> distinctCoauthorPeakIncludingProvisional,
      "distinct-coauthor-peak-resolved-only" -> distinctCoauthorPeakResolvedOnly,
      "distinct-nodes-with-in-window-facts" -> distinctNodesWithInWindowFacts,
      "edge-weight-total" -> edgeWeightTotal,
      "edge-weight-total-resolved-only" -> edgeWeightTotalResolvedOnly,
      "edges-considered" -> edgesConsidered,
      "edges-resolved-only" -> edgesResolvedOnly,
      "edges-with-provisional" -> edgesWithProvisional,
      "in-window-node-work-facts" -> inWindowNodeWorkFacts,
      "in-window-node-work-facts-resolved-only" -> inWindowNodeWorkFactsResolvedOnly,
      "in-window-works" -> inWindowWorks,
      "in-window-works-with-provisional-authors" -> inWindowWorksWithProvisionalAuthors,
      "max-coauthors-peak-including-provisional" -> maxCoauthorsPeakIncludingProvisional,
      "max-coauthors-peak-resolved-only" -> maxCoauthorsPeakResolvedOnly,
      "max-work-id-limit" -> maxWorkIdLimit.toLong,
      "nodes-with-in-window-publications" -> nodesWithInWindowPublications,
      "nodes-without-in-window-publications" -> nodesWithoutInWindowPublications,
      "occurrences-total-including-provisional" -> occurrencesTotalIncludingProvisional,
      "occurrences-total-resolved-only" -> occurrencesTotalResolvedOnly,
      "output-partitions" -> outputPartitionCount.toLong,
      "provisional-researcher-nodes" -> provisionalResearcherNodes,
      "publication-total-including-provisional" -> publicationTotalIncludingProvisional,
      "publication-total-resolved-only" -> publicationTotalResolvedOnly,
      "researcher-nodes" -> researcherNodes,
      "resolved-researcher-nodes" -> resolvedResearcherNodes,
      "shuffle-partitions" -> shufflePartitions.toLong,
      "weighted-degree-total-including-provisional" -> weightedDegreeTotalIncludingProvisional,
      "weighted-degree-total-resolved-only" -> weightedDegreeTotalResolvedOnly,
      "window-end-year" -> windowEndYear.toLong,
      "window-start-year" -> windowStartYear.toLong
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs plus the policy version, for evidence files. */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ") +
      " metric-policy-version=\"" + policyVersion + "\""

  /** The identities, each as `(name, left, right)`.
    *
    * **What each identity is, and what it is not.** No identity here is a second, independent
    * measurement of the same quantity. The earlier wording — "each side is a different measurement
    * over a different frame" — was false for several of them and is withdrawn (Phase 6 review round
    * 3, condition E4; review round 1, finding M1). Each identity is one of:
    *
    *   - **(a) complementary partition of one frame.** `researcher-nodes = resolved + provisional`
    *     and `researcher-nodes = with-publications + without-publications` count the same metrics
    *     rows under mutually exclusive, exhaustive predicates. They break only if a row carries an
    *     impossible status or publication value, or if the same node is counted twice.
    *   - **(b) theorem-derived but cross-frame.** The other five:
    *     `nodes-with-in-window-publications = distinct-nodes-with-in-window-facts`,
    *     `publication-total-including-provisional = in-window-node-work-facts`,
    *     `publication-total-resolved-only = in-window-node-work-facts-resolved-only`,
    *     `weighted-degree-total-including-provisional = 2 x edge-weight-total` and
    *     `weighted-degree-total-resolved-only = 2 x edge-weight-total-resolved-only`. Their sides
    *     are computed on different frames — the metrics rows against the derived fact frame, or the
    *     per-endpoint sum against the S2 edge table — but the equality is **true by the
    *     definitions**: `P_r` counts in-window `(node, work)` facts, so summing it over nodes must
    *     reproduce the fact count, and every edge has exactly two distinct researcher endpoints (S2
    *     drops self-pairs and S3 checks endpoint existence), so the two endpoint sums must be twice
    *     the edge total. A disagreement therefore means a frame was mis-joined, mis-scoped or
    *     truncated — it is evidence, not an arithmetic impossibility.
    *   - **(c) genuinely independent measurement.** None. No identity in this object compares two
    *     different actions over two different inputs.
    *
    * **Checks that re-run the same derivation.** `MetricsInvariants.check` calls
    * `NodeWorkFacts.derive` — the builder's own derivation — and the edge checks
    * (`metric-distinct-coauthors-differ-from-edge-table`,
    * `metric-weighted-degree-differs-from-edge-table`) repeat the builder's endpoint-doubling
    * aggregation expressions. Those checks share any defect in the derivation or in that
    * expression: a mis-mapped endpoint is wrong on both sides in the same way, and
    * `metric-counter-reconciliation-failure` cannot see it either, because these identities are
    * theorems that both sides satisfy consistently.
    *
    * What such checks **can** still catch: a corrupted or truncated input row, a metric column
    * overwritten after aggregation, a scope or window filter applied on one side only, a node
    * dropped or duplicated by a join, and a counter that disagrees with a recomputation. What they
    * **cannot** catch: a wrong derivation, or a wrong aggregation expression, that the builder and
    * the checker share.
    *
    * `Σ W_r = 2 × Σ edge weight` holds because each endpoint's weighted degree adds that edge's
    * weight once.
    */
  def identities: Vector[(String, Long, Long)] =
    Vector(
      (
        "researcher-nodes = resolved + provisional",
        researcherNodes,
        resolvedResearcherNodes + provisionalResearcherNodes
      ),
      (
        "researcher-nodes = with-publications + without-publications",
        researcherNodes,
        nodesWithInWindowPublications + nodesWithoutInWindowPublications
      ),
      (
        "nodes-with-in-window-publications = distinct-nodes-with-in-window-facts",
        nodesWithInWindowPublications,
        distinctNodesWithInWindowFacts
      ),
      (
        "publication-total-including-provisional = in-window-node-work-facts",
        publicationTotalIncludingProvisional,
        inWindowNodeWorkFacts
      ),
      (
        "publication-total-resolved-only = in-window-node-work-facts-resolved-only",
        publicationTotalResolvedOnly,
        inWindowNodeWorkFactsResolvedOnly
      ),
      (
        "weighted-degree-total-including-provisional = 2 x edge-weight-total",
        weightedDegreeTotalIncludingProvisional,
        edgeWeightTotal * 2L
      ),
      (
        "weighted-degree-total-resolved-only = 2 x edge-weight-total-resolved-only",
        weightedDegreeTotalResolvedOnly,
        edgeWeightTotalResolvedOnly * 2L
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
    * `ResearcherMetricsBuilder.build` calls this before it returns, and `MetricsInvariants.check`
    * re-runs the same identities on the object it is given, so a broken metric frame can never be
    * reported as a successful build.
    */
  def requireReconciled(): Unit =
    if (!reconciles) {
      throw new IllegalStateException(
        "researcher metrics counters do not reconcile: " +
          reconciliationFailures.mkString("; ") + " [" + render + "]"
      )
    }
}
