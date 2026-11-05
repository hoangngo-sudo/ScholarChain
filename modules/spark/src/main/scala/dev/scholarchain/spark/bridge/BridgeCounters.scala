package dev.scholarchain.spark.bridge

/** Everything one identity scope's bridge build counted, with the identities it must satisfy.
  *
  * **Every counter is measured.** No counter is the subtraction of two others. The node classes are
  * counted by their own predicate on the bridge frame, the community classes on the participation
  * frame, and the bridging-edge total is summed from the pair frame rather than assumed equal to
  * the scope's cross-edge row count — the two are compared instead, so a dropped or duplicated pair
  * row breaks an identity rather than passing unnoticed.
  *
  * Counts are **researcher nodes**, not people (identity rule 9): a provisional node is a disputed
  * mention, and [[undefinedScoreNodes]] records how many nodes could not be scored at all.
  *
  * @param scope
  *   `resolved-only` or `including-provisional`
  * @param researcherNodes
  *   rows of the scope's bridge table; equals the scope's node population
  * @param definedScoreNodes
  *   nodes with in-scope degree greater than zero, and therefore a participation coefficient
  * @param undefinedScoreNodes
  *   nodes with in-scope degree zero. Their coefficient does not exist, so it is published as null
  *   rather than as `0.0`, and they are counted here so a report can state the figure
  * @param highBridgeNodes
  *   nodes at or above the configured threshold
  * @param communityCount
  *   rows of the participation table; equals the scope's community count
  * @param communityPairCount
  *   distinct community pairs joined by at least one bridging edge
  * @param bridgingEdgeCount
  *   rows of the scope's S6 cross-edge table
  * @param totalBridgingEdgeCount
  *   the sum of `bridgingEdgeCount` over the pair frame. Equal to [[bridgingEdgeCount]] by
  *   construction; measured separately so the identity is checked rather than assumed
  * @param policyVersion
  *   the bridge policy that produced the rows
  */
final case class BridgeCounters(
    scope: String,
    researcherNodes: Long,
    definedScoreNodes: Long,
    undefinedScoreNodes: Long,
    highBridgeNodes: Long,
    communityCount: Long,
    communityPairCount: Long,
    bridgingEdgeCount: Long,
    totalBridgingEdgeCount: Long,
    policyVersion: String
) {

  /** The identities this counter set must satisfy, as `name -> (left, right)`.
    *
    * A non-empty result is a defect, not a warning: it means two ways of counting the same thing
    * disagree.
    */
  def identities: Vector[(String, (Long, Long))] =
    Vector(
      "defined-plus-undefined-equals-nodes" ->
        ((definedScoreNodes + undefinedScoreNodes, researcherNodes)),
      "pair-sum-equals-bridging-edges" ->
        ((totalBridgingEdgeCount, bridgingEdgeCount))
    )

  /** The identities that do **not** hold. Empty means the counter set is consistent. */
  def failures: Vector[String] =
    identities.collect {
      case (name, (left, right)) if left != right =>
        name + ": " + left.toString + " != " + right.toString
    }

  /** True when every identity holds. */
  def ok: Boolean = failures.isEmpty

  /** The counters as sorted `name=value` pairs, for a byte-stable manifest. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "bridging-edge-count" -> bridgingEdgeCount,
      "bridging-edge-count-from-pairs" -> totalBridgingEdgeCount,
      "bridge-defined-nodes" -> definedScoreNodes,
      "bridge-high-nodes" -> highBridgeNodes,
      "bridge-undefined-degree-zero" -> undefinedScoreNodes,
      "community-count" -> communityCount,
      "community-pair-count" -> communityPairCount,
      "researcher-nodes" -> researcherNodes
    ).sortBy(entry => entry._1)

  /** The counters as one line, for evidence files. */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
}
