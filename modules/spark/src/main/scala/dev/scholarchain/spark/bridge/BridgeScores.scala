package dev.scholarchain.spark.bridge

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.community.ScopedCommunities
import dev.scholarchain.spark.graph.CoauthorshipGraph

/** Builds the bridge-detection tables of one community result, in both identity scopes.
  *
  * ## What it consumes, and what it never recomputes
  *
  * Every input is an S6 contract ([[CommunityDetection]]): the per-scope membership table, the
  * per-scope cross-community edge table, and the per-scope counters. The bridging edge set is
  * **reused**, never recomputed from the raw edge table, so the bridge layer and the community
  * layer cannot disagree about which edges bridge. The only table this object reads outside S6 is
  * the S2 coauthorship edge table, and only to obtain a node's neighbours — it is the same table S6
  * used, filtered by the same scope predicate.
  *
  * ## The scopes stay separate
  *
  * The two scopes are built independently and published as separate tables, each row carrying
  * `identityScope`. No table, counter or coverage figure mixes them (identity rule 1a).
  *
  * ## Distribution
  *
  * Every step is a `DataFrame` transformation or aggregation. The only driver reads are `count()`
  * actions and single-row `agg(...).take(1)` calls. No node, edge or score set is collected.
  * Checkpointing is delegated to S6's checkpoint root; the bridge layer adds no iterative job and
  * so needs no checkpoint of its own.
  */
object BridgeScores {

  /** Build both scopes' bridge tables, participation tables and community-pair tables. */
  def build(
      session: SparkSession,
      communities: CommunityDetection,
      graph: CoauthorshipGraph,
      config: BridgeConfig
  ): BridgeDetection = {
    config.requireValid()
    if (communities.window != config.window) {
      throw new IllegalArgumentException(
        "bridge window " + config.window.label + " must equal the community window " +
          communities.window.label + "; scoring one window's communities against another " +
          "window's edges would mix two claims"
      )
    }
    if (graph.window != config.window) {
      throw new IllegalArgumentException(
        "bridge window " + config.window.label + " must equal the coauthorship graph window " +
          graph.window.label
      )
    }

    val resolvedOnly = buildScope(session, communities.resolvedOnly, graph, config)
    val includingProvisional =
      buildScope(session, communities.includingProvisional, graph, config)

    val detection = BridgeDetection(
      window = config.window,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      coverage = coverageFrame(session, config, resolvedOnly, includingProvisional)
    )

    val report = BridgeInvariants.check(detection, communities, graph, config)
    if (!report.ok) {
      throw new IllegalStateException(
        "bridge detection failed integrity checks: " + report.render
      )
    }
    detection
  }

  /** One scope's tables, built from that scope's own membership and edge filter. */
  private def buildScope(
      session: SparkSession,
      scoped: ScopedCommunities,
      graph: CoauthorshipGraph,
      config: BridgeConfig
  ): ScopedBridges = {
    val scopeEdges = CommunityScopeEdges.of(graph, scoped.scope)
    val scored = ParticipationCoefficient.score(session, scoped, scopeEdges, config)

    val bridge = orderAndCache(scored, config.partitionCount, Vector("researcherId"))

    val participation = orderAndCache(
      participationFrame(session, scoped, bridge, config),
      config.partitionCount,
      Vector("communityId")
    )

    val pairs = orderAndCache(
      communityPairFrame(scoped, config),
      config.partitionCount,
      Vector("communityLow", "communityHigh")
    )

    val undefined = ParticipationCoefficient.undefinedDegreeZeroCount(bridge)

    ScopedBridges(
      window = config.window,
      scope = scoped.scope,
      bridge = bridge,
      participation = participation,
      communityPairs = pairs,
      scopeEdges = scopeEdges.cache(),
      counters = BridgeCounters(
        scope = scoped.scope,
        researcherNodes = bridge.count(),
        definedScoreNodes = bridge.filter(col("bridgeDefined")).count(),
        undefinedScoreNodes = undefined,
        highBridgeNodes = bridge.filter(col("isCommunityBoundaryNode")).count(),
        communityCount = participation.count(),
        communityPairCount = pairs.count(),
        bridgingEdgeCount = scoped.crossEdges.count(),
        // `sum()` over an empty frame is SQL null, not 0. A scope with no bridging edge — which is
        // the normal case when one community covers a whole component — has a genuine total of
        // zero, so the null is mapped to 0 rather than read as a missing measurement. Reading it
        // with `getLong` would throw, which is how this defect surfaced.
        totalBridgingEdgeCount = pairs
          .agg(sum(col("bridgingEdgeCount")).as("t"))
          .take(1)
          .head
          .getAs[java.lang.Long](0) match {
          case null => 0L
          case value => value.longValue()
        },
        policyVersion = BridgeConfig.PolicyVersion
      )
    )
  }

  /** Per-community aggregation of the scored nodes. */
  private def participationFrame(
      session: SparkSession,
      scoped: ScopedCommunities,
      bridge: DataFrame,
      config: BridgeConfig
  ): DataFrame = {
    val scored = bridge.filter(col("bridgeDefined"))

    val aggregates = scored
      .groupBy(col("communityId"))
      .agg(
        org.apache.spark.sql.functions
          .avg(col("bridgeScore"))
          .as("meanBridgeScore"),
        max(col("bridgeScore")).as("maxBridgeScore"),
        count(lit(1)).as("definedMemberCount")
      )

    val members = bridge
      .groupBy(col("communityId"))
      .agg(
        count(lit(1)).as("memberCount"),
        sum(when(col("isCommunityBoundaryNode"), lit(1L)).otherwise(lit(0L)))
          .as("highBridgeMemberCount")
      )

    val crossCounts = scoped.crossEdges
      .select(col("communityLow"))
      .union(scoped.crossEdges.select(col("communityHigh")))
      .groupBy(col("communityLow").as("crossCommunityId"))
      .agg(count(lit(1)).as("crossEdgeCount"))

    members
      .join(aggregates, Seq("communityId"), "left")
      .join(
        crossCounts,
        col("communityId") === col("crossCommunityId"),
        "left"
      )
      .drop(col("crossCommunityId"))
      .withColumn(
        "crossEdgeCount",
        when(col("crossEdgeCount").isNull, lit(0L)).otherwise(col("crossEdgeCount"))
      )
      .withColumn(
        "definedMemberCount",
        when(col("definedMemberCount").isNull, lit(0L)).otherwise(col("definedMemberCount"))
      )
      .withColumn(
        "highBridgeMemberCount",
        when(col("highBridgeMemberCount").isNull, lit(0L))
          .otherwise(col("highBridgeMemberCount"))
      )
      .select(
        col("communityId"),
        lit(scoped.scope).as("identityScope"),
        col("memberCount").cast("long").as("memberCount"),
        col("definedMemberCount").cast("long").as("definedMemberCount"),
        col("meanBridgeScore").cast("double").as("meanBridgeScore"),
        col("maxBridgeScore").cast("double").as("maxBridgeScore"),
        col("highBridgeMemberCount").cast("long").as("highBridgeMemberCount"),
        col("crossEdgeCount").cast("long").as("crossEdgeCount"),
        lit(BridgeConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
  }

  /** The community-pair view of the bridging edges S6 already computed. */
  private def communityPairFrame(
      scoped: ScopedCommunities,
      config: BridgeConfig
  ): DataFrame =
    scoped.crossEdges
      .groupBy(col("communityLow"), col("communityHigh"))
      .agg(
        count(lit(1)).as("bridgingEdgeCount"),
        sum(col("jointPublicationCount")).as("jointPublicationCount"),
        min(col("firstCollaborationYear")).as("earliestCollaborationYear")
      )
      .select(
        col("communityLow"),
        col("communityHigh"),
        lit(scoped.scope).as("identityScope"),
        col("bridgingEdgeCount").cast("long").as("bridgingEdgeCount"),
        col("jointPublicationCount").cast("long").as("jointPublicationCount"),
        col("earliestCollaborationYear").cast("int").as("earliestCollaborationYear"),
        lit(BridgeConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )

  /** The one-row coverage block: counts per scope plus the measure's name and limitation. */
  private def coverageFrame(
      session: SparkSession,
      config: BridgeConfig,
      resolvedOnly: ScopedBridges,
      includingProvisional: ScopedBridges
  ): DataFrame = {
    val rows = Vector(
      (
        BridgeConfig.PolicyVersion,
        config.window.startYear,
        config.window.endYear,
        config.highBridgeThreshold,
        resolvedOnly.counters.researcherNodes,
        resolvedOnly.counters.definedScoreNodes,
        includingProvisional.counters.researcherNodes,
        includingProvisional.counters.definedScoreNodes,
        BridgeConfig.MeasureName,
        BridgeConfig.MeasureLimitation
      )
    )
    session
      .createDataFrame(rows)
      .toDF(
        BridgeSchemas.CoverageColumns: _*
      )
  }

  /** Cache and repartition an output table, ordering it by a stable key. */
  private def orderAndCache(
      frame: DataFrame,
      partitionCount: Int,
      keys: Vector[String]
  ): DataFrame =
    frame
      .repartition(partitionCount)
      .orderBy(keys.map(asc): _*)
      .cache()
}
