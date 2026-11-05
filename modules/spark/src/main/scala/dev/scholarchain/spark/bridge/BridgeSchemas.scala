package dev.scholarchain.spark.bridge

import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the bridge-detection output.
  *
  * Nothing is inferred. As in every earlier layer, a column that appears, disappears or changes
  * type is a compile-time-visible edit here rather than a silent difference between two runs.
  *
  * **Two tables per identity scope, never mixed.** Bridge scores and the participation coefficient
  * are properties of a *node in a partition*, and the partition differs between the resolved-only
  * and including-provisional scopes. Each scope therefore publishes its own bridge table, its own
  * participation table and its own community-pair table, and every row carries `identityScope`. A
  * consumer cannot obtain a bridge figure without having chosen a scope (identity rule 1a).
  */
object BridgeSchemas {

  /** One bridge row: a node scored on how much of its collaboration crosses community boundaries.
    *
    * **What the score is.** `bridgeScore` is the *participation coefficient* of Guimerà and Amaral
    * (2005), `P_i = 1 - Σ_c (k_ic / k_i)^2`, where `k_ic` is the number of node `i`'s neighbours in
    * community `c` and `k_i` is its in-scope degree. It is **1.0 for a node whose neighbours are
    * spread evenly over many communities** and **0.0 for a node whose neighbours all sit in one
    * community**. A node with no neighbours is reported as `null` and counted as
    * `bridge-undefined-degree-zero`, because a coefficient with a zero denominator does not exist;
    * it is never fabricated as `0.0`.
    *
    * **This is an approximation of a bridge in the structural sense**, and it is recorded as one:
    * the coefficient measures *diversity of community membership among neighbours*, not "removal
    * disconnects the graph". A true structural bridge test would be a per-edge edge-connectivity
    * computation, which is not done here (see [[BridgeConfig]] for the stated limitation). A node
    * may score high and still not be an articulation point, and vice versa.
    *
    * The sum `Σ_c (k_ic/k_i)^2` is computed from integer counts, so the result is reproducible: no
    * accumulation order can change it because the aggregation is a sum over a sorted key set.
    */
  val Bridge: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("communityId", StringType, nullable = false),
      StructField("degree", LongType, nullable = false),
      StructField("distinctNeighbourCommunities", LongType, nullable = false),
      StructField("communityNeighbourShareSquaredSum", DoubleType, nullable = false),
      StructField("bridgeScore", DoubleType, nullable = true),
      StructField("bridgeDefined", BooleanType, nullable = false),
      StructField("crossCommunityDegree", LongType, nullable = false),
      StructField("isCommunityBoundaryNode", BooleanType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The bridge column names, in schema order. */
  val BridgeColumns: Vector[String] = Bridge.fieldNames.toVector

  /** One participation row: the per-community aggregation of [[Bridge]].
    *
    * `meanBridgeScore`, `maxBridgeScore` and `highBridgeMemberCount` are `null`/`0` when no member
    * of the community has a defined score, and `definedMemberCount` says how many did. A community
    * of isolated nodes therefore reports "no defined score" rather than a fabricated zero mean.
    */
  val Participation: StructType = StructType(
    Seq(
      StructField("communityId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("memberCount", LongType, nullable = false),
      StructField("definedMemberCount", LongType, nullable = false),
      StructField("meanBridgeScore", DoubleType, nullable = true),
      StructField("maxBridgeScore", DoubleType, nullable = true),
      StructField("highBridgeMemberCount", LongType, nullable = false),
      StructField("crossEdgeCount", LongType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The participation column names, in schema order. */
  val ParticipationColumns: Vector[String] = Participation.fieldNames.toVector

  /** One community-pair row: how many distinct bridging edges join two communities.
    *
    * `communityLow` is the smaller id, so a pair has one identity under either reading. This is the
    * community-level view of the same bridging edges S6 already counted; it is derived from
    * [[dev.scholarchain.spark.community.ScopedCommunities.crossEdges]] and never recomputed from
    * the raw edge table, so the two layers cannot disagree.
    */
  val CommunityPair: StructType = StructType(
    Seq(
      StructField("communityLow", StringType, nullable = false),
      StructField("communityHigh", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("bridgingEdgeCount", LongType, nullable = false),
      StructField("jointPublicationCount", LongType, nullable = false),
      StructField("earliestCollaborationYear", IntegerType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The community-pair column names, in schema order. */
  val CommunityPairColumns: Vector[String] = CommunityPair.fieldNames.toVector

  /** The one-row coverage block carried next to the bridge output.
    *
    * It states the limitation of the measure in words as well as the counts, so a consumer that
    * reads only the coverage still learns that this is a participation coefficient and not a
    * structural bridge test.
    */
  val Coverage: StructType = StructType(
    Seq(
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("highBridgeThreshold", DoubleType, nullable = false),
      StructField("resolvedOnlyNodeCount", LongType, nullable = false),
      StructField("resolvedOnlyDefinedNodeCount", LongType, nullable = false),
      StructField("includingProvisionalNodeCount", LongType, nullable = false),
      StructField("includingProvisionalDefinedNodeCount", LongType, nullable = false),
      StructField("measureName", StringType, nullable = false),
      StructField("measureLimitation", StringType, nullable = false)
    )
  )

  /** The coverage column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
