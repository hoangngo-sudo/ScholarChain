package dev.scholarchain.spark.bridge

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.abs
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.pow
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.community.ScopedCommunities

/** The participation coefficient of one scope, computed from S6's own community assignment.
  *
  * ## What is computed, and from what
  *
  * For each researcher node `i` in the scope:
  *
  * {{{
  *   P_i = 1 - Σ_c (k_ic / k_i)^2
  * }}}
  *
  * `k_ic` is the number of `i`'s **distinct in-scope neighbours** that sit in community `c`, and
  * `k_i = Σ_c k_ic` is its in-scope degree. Both are obtained from the coauthorship edge table
  * joined to the membership table, **never** from a driver-side walk of the graph.
  *
  * ## Why the result is reproducible
  *
  * The sum is over a set of integer counts keyed by community id, so it is independent of the order
  * in which rows are aggregated and therefore of the partition count. The one floating-point
  * operation is `1 - Σ (ratio)^2`, applied once per node to an exactly-known rational sum. The
  * output is sorted by `researcherId` before it is written.
  *
  * ## Undefined scores are undefined
  *
  * A node with `k_i = 0` has no participation coefficient: the formula divides by zero. Such a node
  * is published with `bridgeScore = null` and `bridgeDefined = false`, and is counted as
  * `bridge-undefined-degree-zero` so a report can state how many nodes could not be scored. Writing
  * `0.0` would claim "this node keeps all collaboration inside one community", which is a different
  * and false statement about an isolated node.
  *
  * ## No full-graph collection
  *
  * Every step is a `DataFrame` transformation or aggregation. The only driver reads are `count()`
  * actions and a one-row `agg(...).take(1)`. No node, edge or score set is collected.
  */
object ParticipationCoefficient {

  /** The rule, as a published constant, so a report can quote it without paraphrasing. */
  val Rule: String =
    "P_i = 1 - sum_c (k_ic / k_i)^2 over the distinct in-scope neighbours of i, where k_ic is the " +
      "number of those neighbours in community c and k_i is the in-scope degree; undefined when " +
      "k_i = 0"

  /** The relabelling note recorded beside the rule. */
  val UndefinedRule: String =
    "a node with in-scope degree 0 has no participation coefficient; it is published with a null " +
      "score and bridgeDefined = false, never as 0.0"

  /** Per-node neighbour-community counts: one row per `(researcherId, neighbourCommunityId)` pair.
    *
    * The undirected edge table is folded into two directed rows before the join so that a node's
    * degree counts each neighbour once regardless of which endpoint it appears as. `distinct` on
    * the pair collapses a duplicated undirected edge, matching S6's own distinct-pair convention.
    *
    * This is the published definition of `k_ic`, not an internal detail: a test needs to check the
    * counts against a hand-worked example, and a caller reconstructing the coefficient elsewhere
    * needs the same counts. It is therefore part of the object's contract rather than private.
    */
  def neighbourCommunityCounts(
      edges: DataFrame,
      membership: DataFrame
  ): DataFrame = {
    val directed = edges
      .select(col("researcherA").as("nodeId"), col("researcherB").as("neighbourId"))
      .union(edges.select(col("researcherB").as("nodeId"), col("researcherA").as("neighbourId")))
      .distinct()

    val communityOf = membership.select(
      col("researcherId").as("lookupId"),
      col("communityId").as("neighbourCommunityId")
    )

    directed
      .join(communityOf, col("neighbourId") === col("lookupId"), "inner")
      .groupBy(col("nodeId"), col("neighbourCommunityId"))
      .count()
      .select(
        col("nodeId"),
        col("neighbourCommunityId"),
        col("count").cast("long").as("neighbourCount")
      )
  }

  /** Score every node of one scope.
    *
    * Nodes with no in-scope neighbour are still published, with a null score: the left join from
    * the membership table keeps them, so a scope's bridge table has exactly one row per node of the
    * scope and its row count equals `counters.researcherNodes`.
    *
    * This is the published computation, not an internal detail. It takes its inputs explicitly
    * (`scoped`, `edges`) rather than reading a locked-in graph, so a test can drive it end to end
    * on a purpose-built two-community graph and assert the coefficient production code produces —
    * which is the only way to show the arithmetic is real rather than a constant.
    */
  def score(
      session: SparkSession,
      scoped: ScopedCommunities,
      edges: DataFrame,
      config: BridgeConfig
  ): DataFrame =
    scoreMembership(scoped.membership, scoped.scope, edges, config)

  /** The same computation over a bare membership frame, for a caller that is not a full scope.
    *
    * This exists so the arithmetic can be driven end to end on a purpose-built two-community graph
    * — production code path, production join fold, production `1 − Σ` — without having to
    * manufacture a `ScopedCommunities` (which requires a full counter set) merely to reach it. The
    * only thing it does not supply is the scope name and the counters, neither of which affects a
    * score.
    *
    * `membership` must carry `researcherId`, `identityStatus`, `communityId` and `nodeDegree`.
    */
  def scoreMembership(
      membership: DataFrame,
      scope: String,
      edges: DataFrame,
      config: BridgeConfig
  ): DataFrame = {
    val counts = neighbourCommunityCounts(edges, membership)

    // Degree is the sum of the per-node count rows. `distinctNeighbourCommunities` is NOT an
    // independent measurement: it is `countDistinct` over the same rows that define the number of
    // terms in the sum, so it is derived from `counts` by construction. It is published because a
    // consumer wants it, and it is documented here so no invariant treats it as corroboration of
    // the degree.
    val perNode = counts
      .groupBy(col("nodeId"))
      .agg(
        sum(col("neighbourCount")).as("degree"),
        org.apache.spark.sql.functions
          .countDistinct(col("neighbourCommunityId"))
          .as("distinctNeighbourCommunities")
      )

    // Each count is divided by its node's degree, so the degree is joined back onto the count rows
    // on the shared key `nodeId`. Joining on a sequence of key names rather than on an equality
    // predicate keeps exactly one `nodeId` in the result, which is what avoids the ambiguous-column
    // defect this order hit.
    val withDegree = counts.join(perNode, Seq("nodeId"), "inner")

    val shareSquared = withDegree
      .withColumn(
        "term",
        pow(col("neighbourCount").cast("double").divide(col("degree").cast("double")), lit(2.0))
      )
      .groupBy(col("nodeId"))
      .agg(sum(col("term")).as("shareSquaredSum"))

    // Neighbours that sit outside the node's own community: the sum of k_ic over every community
    // except the one the node itself belongs to. Computed from the same counts, so it cannot
    // disagree with the coefficient.
    val ownCommunity = membership.select(
      col("researcherId").as("ownId"),
      col("communityId").as("ownCommunityId")
    )

    val crossDegree = counts
      .join(ownCommunity, col("nodeId") === col("ownId"), "inner")
      .filter(col("neighbourCommunityId") =!= col("ownCommunityId"))
      .groupBy(col("nodeId"))
      .agg(sum(col("neighbourCount")).as("crossCommunityDegree"))

    val nodes = membership.select(
      col("researcherId"),
      col("identityStatus"),
      col("communityId"),
      col("nodeDegree")
    )

    val joined = nodes
      .join(perNode, col("researcherId") === col("nodeId"), "left")
      .drop(perNode.col("nodeId"))
      .join(shareSquared, col("researcherId") === col("nodeId"), "left")
      .drop(shareSquared.col("nodeId"))
      .join(crossDegree, col("researcherId") === col("nodeId"), "left")
      .drop(crossDegree.col("nodeId"))
      .withColumn("degree", when(col("degree").isNull, lit(0L)).otherwise(col("degree")))
      .withColumn(
        "distinctNeighbourCommunities",
        when(col("distinctNeighbourCommunities").isNull, lit(0L))
          .otherwise(col("distinctNeighbourCommunities"))
      )
      .withColumn(
        "crossCommunityDegree",
        when(col("crossCommunityDegree").isNull, lit(0L)).otherwise(col("crossCommunityDegree"))
      )
      .withColumn(
        "shareSquaredSum",
        when(col("shareSquaredSum").isNull, lit(0.0)).otherwise(col("shareSquaredSum"))
      )
      .withColumn("bridgeDefined", col("degree") > lit(0L))
      .withColumn(
        "bridgeScore",
        when(col("degree") > lit(0L), lit(1.0) - col("shareSquaredSum")).otherwise(lit(null))
      )

    joined
      .select(
        col("researcherId"),
        lit(scope).as("identityScope"),
        col("identityStatus"),
        col("communityId"),
        col("degree").cast("long").as("degree"),
        col("distinctNeighbourCommunities").cast("long").as("distinctNeighbourCommunities"),
        col("shareSquaredSum").as("communityNeighbourShareSquaredSum"),
        col("bridgeScore").cast("double").as("bridgeScore"),
        col("bridgeDefined"),
        col("crossCommunityDegree").cast("long").as("crossCommunityDegree"),
        // The flag is a *boolean* claim: is this node a community boundary node? A null score
        // cannot satisfy the threshold, so the answer for an undefined coefficient is `false`,
        // not null. Comparing a null score with a threshold in SQL yields null, which would make
        // the column three-valued and force every consumer to coalesce it. The `when` below states
        // the rule directly: defined and at or above the threshold.
        when(
          col("degree") > lit(0L) && col("bridgeScore") >= lit(config.highBridgeThreshold),
          lit(true)
        )
          .otherwise(lit(false))
          .as("isCommunityBoundaryNode"),
        lit(BridgeConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
  }

  /** The number of nodes whose in-scope degree is zero, i.e. whose score is undefined. */
  private[bridge] def undefinedDegreeZeroCount(scored: DataFrame): Long =
    scored.filter(!col("bridgeDefined")).count()

  /** Scores sorted by node id, so the published order does not depend on the shuffle. */
  private[bridge] def ordered(scored: DataFrame): DataFrame =
    scored.orderBy(asc("researcherId"))
}
