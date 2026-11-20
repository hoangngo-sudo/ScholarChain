package dev.scholarchain.spark.community

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.desc
import org.apache.spark.sql.functions.greatest
import org.apache.spark.sql.functions.least
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.StructType
import org.apache.spark.storage.StorageLevel

import scala.util.Try

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** Computes label-propagation communities of the researcher coauthorship graph, **independently for
  * two identity scopes**.
  *
  * **Population.** Both scopes read [[CanonicalTables.researcherNodes]] — every resolved **and**
  * provisional node — and never [[CanonicalTables.researchers]], the resolved-only slice that
  * condition C1 exists to keep out of production reads. A node with no in-scope edge keeps its seed
  * and forms a singleton community; it is never dropped, because the label frame is seeded from the
  * node table and every round left-joins the chosen label onto it.
  *
  * **The two scopes.**
  *
  *   - [[IdentityScope.ResolvedOnly]] — the population is the `resolved` nodes and the edge set is
  *     the coauthorship edges whose **both** endpoint statuses are `resolved`.
  *   - [[IdentityScope.IncludingProvisional]] — the population is every node and the edge set is
  *     every coauthorship edge, including `provisional` and `mixed` edges.
  *
  * Each scope is computed from its own inputs in its own call to [[computeScope]]; neither result
  * is a filter or a renumbering of the other. The relationship the build **can** enforce is that a
  * community never spans two connected components: a label only moves along an edge, so the
  * including-provisional partition refines (is at least as fine as) the connected-component
  * partition of the same scope. The relationship it **cannot** enforce, and does not assume, is
  * that communities coincide with components: label propagation splits a component when a
  * neighbourhood support tie leaves a node outside the majority neighbour community, and that is
  * expected, not an error. [[CommunityCounters.disconnectedPairComponents]] measures how often it
  * happened.
  *
  * **Cross-community edges are counted, not invented.** An edge is bridging when its two endpoints
  * carry different published community ids. Bridging edges are counted on the **distinct undirected
  * pair set**, and the cross-edge table has exactly one row per bridging pair, so the counter and
  * the table cannot disagree.
  *
  * **Distribution.** Every step is a Spark transformation or aggregation. The only driver reads are
  * `count()` actions, one-row `agg(...).take(1)`, and one `take(1)` over the community frame
  * ordered by size and id. No node, edge, membership or community set is collected. No wall clock
  * is read.
  *
  * **Checkpointing.** The propagation checkpoints every round under
  * [[CommunityConfig.checkpointDirectory]] scoped per identity scope, and each round releases the
  * frames it replaced. The directory must live under a build output root such as
  * `target/phase-06-spark/<run-id>/community-checkpoints`; it is never a version-controlled path.
  */
object LabelPropagationBuilder {

  /** The community policy this phase implements. */
  val PolicyVersion: String = "phase-06-s6-label-propagation-1"

  /** Build the communities of one window in both identity scopes. */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: CommunityConfig
  ): CommunityDetection = {
    config.requireValid()
    if (graph.window != config.window) {
      throw new IllegalArgumentException(
        "community window " + config.window.label + " must equal the coauthorship graph window " +
          graph.window.label + "; communities over one window and edges from another cannot be " +
          "read together"
      )
    }
    if (tables.window != config.window) {
      throw new IllegalArgumentException(
        "community window " + config.window.label + " must equal the canonical table window " +
          tables.window.label + "; the node population carries the window it was built for"
      )
    }

    val resolvedOnly =
      computeScope(session, tables, graph, config, IdentityScope.ResolvedOnly)
    val includingProvisional =
      computeScope(session, tables, graph, config, IdentityScope.IncludingProvisional)

    buildResult(
      session,
      tables,
      graph,
      config,
      resolvedOnly,
      includingProvisional
    )
  }

  /** Build the communities and prove the assignment does not depend on the partition count.
    *
    * The second build uses `comparison`, which must carry the **same** window, iteration bound,
    * seed and coverage and a **different** partition count and checkpoint directory. The two
    * assignments are compared node by node before either result is returned: for every node, the
    * community id and the community size must be identical. The published id is the smallest member
    * id of the community, a function of the member set and not of the internal label, so identical
    * ids means identical groups. The comparison also proves the relabelling is the one the scaladoc
    * claims: a build whose ids moved with the partition count would fail here.
    *
    * @throws IllegalArgumentException
    *   when the two configurations differ in anything other than the partition count and the
    *   checkpoint directory, or when the partition counts are equal
    * @throws IllegalStateException
    *   when the two assignments disagree
    */
  def buildWithDeterminismCheck(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: CommunityConfig,
      comparison: CommunityConfig
  ): CommunityDetection = {
    if (
      comparison.window != config.window ||
      comparison.maxIterations != config.maxIterations ||
      comparison.seed != config.seed ||
      comparison.coverage != config.coverage
    ) {
      throw new IllegalArgumentException(
        "a partition-count comparison must differ only in partitionCount and " +
          "checkpointDirectory; got " + comparison.toString + " vs " + config.toString
      )
    }
    if (comparison.partitionCount == config.partitionCount) {
      throw new IllegalArgumentException(
        "a partition-count comparison needs a different partition count, both are " +
          config.partitionCount.toString
      )
    }
    val first = build(session, tables, graph, config)
    val second = build(session, tables, graph, comparison)
    IdentityScope.values.foreach { scopeName =>
      val left = first.scope(scopeName).membership
      val right = second.scope(scopeName).membership
      val disagreeing = left
        .select(
          col("researcherId").as("leftResearcher"),
          col("communityId").as("leftCommunity"),
          col("communitySize").as("leftSize")
        )
        .join(
          right.select(
            col("researcherId").as("rightResearcher"),
            col("communityId").as("rightCommunity"),
            col("communitySize").as("rightSize")
          ),
          col("leftResearcher") === col("rightResearcher"),
          "inner"
        )
        .filter(
          (col("leftCommunity") =!= col("rightCommunity")) ||
            (col("leftSize") =!= col("rightSize"))
        )
        .count()
      val leftRows = left.count()
      val rightRows = right.count()
      if (disagreeing != 0L || leftRows != rightRows) {
        throw new IllegalStateException(
          "community assignment in scope " + scopeName + " depends on the partition count: " +
            disagreeing.toString + " node(s) disagree and " + leftRows.toString + " row(s) " +
            "vs " + rightRows.toString
        )
      }
    }
    first
  }

  private def buildResult(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: CommunityConfig,
      resolvedOnly: ScopedCommunities,
      includingProvisional: ScopedCommunities
  ): CommunityDetection = {

    val coverage = CommunitiesCoverage.frame(
      session = session,
      window = config.window,
      coverage = config.coverage,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      transitionCount = tables.counters.provisionalNodesSuppressedByResolvedClaim,
      maxIterations = config.maxIterations,
      seed = config.seed
    )

    val result = CommunityDetection(
      window = config.window,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      coverage = coverage,
      checkpointDirectory = config.checkpointDirectory
    )

    // Integrity, not only reconciliation: the full invariant pass runs inside the job, so a table
    // that violates a definition can never be returned as a successful build.
    val report = CommunityInvariants.check(result, tables, graph)
    if (!report.ok) {
      throw new IllegalStateException(
        "community detection failed integrity checks: " + report.render + " [" +
          result.renderCounters + "]"
      )
    }

    result
  }

  /** Compute one scope's communities from its own node population and edge set. */
  private def computeScope(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: CommunityConfig,
      scope: String
  ): ScopedCommunities = {
    CommunityScope.require(scope)
    val window = config.window
    val resolvedOnlyScope = scope == IdentityScope.ResolvedOnly

    // 1. Node population. The full node table, filtered by status only for the resolved-only scope;
    //    never the resolved-only slice table (condition C1).
    val nodeTable: DataFrame = tables.researcherNodes
      .select(col("identityId").as("researcherId"), col("identityStatus"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val nodes: DataFrame =
      (if (resolvedOnlyScope) {
         nodeTable.filter(col("identityStatus") === lit(IdentityStatus.Resolved))
       } else {
         nodeTable
       }).persist(StorageLevel.MEMORY_AND_DISK)

    // 2. Edge rows, read once, then validated against the node statuses.
    val edgeRows: DataFrame = graph.edges
      .select(
        col("researcherA"),
        col("researcherB"),
        col("researcherAStatus"),
        col("researcherBStatus"),
        col("identityProvenance"),
        col("jointPublicationCount"),
        col("firstCollaborationYear")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeRowsConsidered = edgeRows.count()

    val expectedProvenance: Column =
      IdentityProvenance.columnOf(col("researcherAStatus"), col("researcherBStatus"))
    val edgeProvenanceInconsistencies = edgeRows
      .filter(expectedProvenance.isNull || col("identityProvenance") =!= expectedProvenance)
      .count()

    val statusById: DataFrame = nodeTable
      .select(col("researcherId").as("knownNodeId"), col("identityStatus").as("knownNodeStatus"))
    val joinedA = edgeRows.join(statusById, col("researcherA") === col("knownNodeId"), "left")
    val unknownA = joinedA.filter(col("knownNodeStatus").isNull).count()
    val mismatchedA = joinedA
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherAStatus") =!= col("knownNodeStatus")
      )
      .count()
    val joinedB = edgeRows.join(statusById, col("researcherB") === col("knownNodeId"), "left")
    val unknownB = joinedB.filter(col("knownNodeStatus").isNull).count()
    val mismatchedB = joinedB
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherBStatus") =!= col("knownNodeStatus")
      )
      .count()
    val edgeEndpointStatusDefects = unknownA + unknownB + mismatchedA + mismatchedB

    // 3. The scope's edge set: filter, canonicalise the undirected pair and collapse duplicates.
    val inScope: Column = LabelPropagation.inScopeEdgeFilter(scope)
    val scopeEdges: DataFrame = edgeRows.filter(inScope).persist(StorageLevel.MEMORY_AND_DISK)
    val edgeRowsInScope = scopeEdges.count()
    val edgeRowsExcludedByScope = edgeRows.filter(!inScope).count()

    val endpoints: DataFrame = scopeEdges
      .select(
        least(col("researcherA"), col("researcherB")).as("pairLeft"),
        greatest(col("researcherA"), col("researcherB")).as("pairRight")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeRowsSelfLoop = endpoints.filter(col("pairLeft") === col("pairRight")).count()

    val pairGroups: DataFrame = endpoints
      .filter(col("pairLeft") =!= col("pairRight"))
      .groupBy(col("pairLeft"), col("pairRight"))
      .agg(count(lit(1L)).as("multiplicity"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    // The pair set with the evidence of the S2 edge it came from, so a bridging edge keeps the
    // joint publication count and first year of the edge rather than a re-derived placeholder. S2
    // emits one row per canonical pair, so the evidence columns are well defined; a duplicate is
    // tolerated (and counted) and collapsed deterministically by `max`.
    val pairEvidence: DataFrame = scopeEdges
      .select(
        least(col("researcherA"), col("researcherB")).as("evidenceLeft"),
        greatest(col("researcherA"), col("researcherB")).as("evidenceRight"),
        col("jointPublicationCount").as("evidenceJointCount"),
        col("firstCollaborationYear").as("evidenceFirstYear")
      )
      .groupBy(col("evidenceLeft"), col("evidenceRight"))
      .agg(
        max(col("evidenceJointCount")).as("evidenceJointCount"),
        min(col("evidenceFirstYear")).as("evidenceFirstYear")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val distinctUndirectedEdges = pairGroups.count()
    val edgeRowsDuplicate = aggregateCount(
      pairGroups.agg(sum(col("multiplicity") - lit(1L)).as("d"))
    )

    val adjacency: DataFrame = pairGroups
      .select(col("pairLeft").as("nodeId"), col("pairRight").as("neighbour"))
      .union(pairGroups.select(col("pairRight").as("nodeId"), col("pairLeft").as("neighbour")))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeEndpointIds: DataFrame = adjacency
      .select(col("nodeId"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)

    val nodesWithEdges = edgeEndpointIds.count()
    val nodesWithoutEdges = nodes
      .select(col("researcherId"))
      .join(edgeEndpointIds, col("researcherId") === col("nodeId"), "left_anti")
      .count()

    // 4. Label propagation, checkpointed under the scope's own directory.
    session.sparkContext.setCheckpointDir(config.scopeCheckpointDirectory(scope))
    val nodeIds: DataFrame = nodes
      .select(col("researcherId").as("nodeId"), col("identityStatus"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val propagation = LabelPropagation.propagate(
      nodes = nodeIds,
      adjacency = adjacency,
      maxIterations = config.maxIterations,
      scope = scope
    )

    // 5. Relabelling. The internal label is never published: the community id is the smallest member
    //    id of the community, a bijective function of the member set.
    val relabelled: DataFrame = propagation.labels
      .groupBy(col("label"))
      .agg(min(col("nodeId")).as("communityId"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val membershipBase: DataFrame = propagation.labels
      .join(relabelled, Seq("label"))
      .join(nodeIds.select(col("nodeId"), col("identityStatus")), Seq("nodeId"))
      .select(
        col("nodeId").as("researcherId"),
        col("identityStatus").as("identityStatus"),
        col("communityId").as("communityId")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    // 6. Community aggregates: size, composition, internal edges, cross edges.
    val communityAgg: DataFrame = membershipBase
      .groupBy(col("communityId"))
      .agg(
        countDistinct(col("researcherId")).as("communitySize"),
        count(lit(1L)).as("memberCount"),
        sum(
          when(col("identityStatus") === lit(IdentityStatus.Resolved), lit(1L)).otherwise(lit(0L))
        )
          .as("resolvedMemberCount"),
        sum(
          when(col("identityStatus") === lit(IdentityStatus.Provisional), lit(1L))
            .otherwise(lit(0L))
        ).as("provisionalMemberCount")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    // The distinct undirected pair set, joined to both endpoint community ids. This is the single
    // place an edge is classified as internal or bridging.
    val membershipByNode: DataFrame = membershipBase.select(
      col("researcherId").as("memberId"),
      col("communityId").as("memberCommunityId"),
      col("identityStatus").as("memberStatus")
    )
    val edgesWithCommunities: DataFrame = pairGroups
      .join(
        membershipByNode.select(
          col("memberId").as("leftMemberId"),
          col("memberCommunityId").as("leftCommunity"),
          col("memberStatus").as("leftStatus")
        ),
        col("pairLeft") === col("leftMemberId")
      )
      .select(
        col("pairLeft"),
        col("pairRight"),
        col("leftCommunity"),
        col("leftStatus")
      )
      .join(
        membershipByNode.select(
          col("memberId").as("rightMemberId"),
          col("memberCommunityId").as("rightCommunity"),
          col("memberStatus").as("rightStatus")
        ),
        col("pairRight") === col("rightMemberId")
      )
      .select(
        col("pairLeft"),
        col("pairRight"),
        col("leftCommunity"),
        col("rightCommunity"),
        col("leftStatus"),
        col("rightStatus")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeClassification = aggregateCounts(
      edgesWithCommunities,
      Vector(
        "internal" -> sum(
          when(col("leftCommunity") === col("rightCommunity"), lit(1L)).otherwise(lit(0L))
        ),
        "cross" -> sum(
          when(col("leftCommunity") =!= col("rightCommunity"), lit(1L)).otherwise(lit(0L))
        )
      )
    )
    val internalEdgeCount = edgeClassification("internal")
    val crossEdgeCount = edgeClassification("cross")

    val internalPerCommunity: DataFrame = edgesWithCommunities
      .filter(col("leftCommunity") === col("rightCommunity"))
      .select(col("leftCommunity").as("communityId"), col("pairLeft"), col("pairRight"))

    val crossEdgesBase: DataFrame = edgesWithCommunities
      .filter(col("leftCommunity") =!= col("rightCommunity"))
      .join(
        pairEvidence,
        col("pairLeft") === col("evidenceLeft") && col("pairRight") === col("evidenceRight")
      )
      .select(
        col("pairLeft").as("researcherA"),
        col("pairRight").as("researcherB"),
        least(col("leftCommunity"), col("rightCommunity")).as("communityLow"),
        greatest(col("leftCommunity"), col("rightCommunity")).as("communityHigh"),
        col("leftStatus"),
        col("rightStatus"),
        col("evidenceJointCount"),
        col("evidenceFirstYear")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val bridgingPairCounts: DataFrame = crossEdgesBase
      .groupBy(col("communityLow"), col("communityHigh"))
      .agg(count(lit(1L)).as("bridgingEdges"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val maxCrossEdgeCountPerBridgingPair =
      aggregateCount(bridgingPairCounts.agg(max(col("bridgingEdges")).as("m")))

    val edgeBearingCommunityCount = internalPerCommunity
      .select(col("communityId"))
      .distinct()
      .count()
    val communitiesCrossingEdges = crossEdgesBase
      .select(col("communityLow").as("communityId"))
      .distinct()
      .union(crossEdgesBase.select(col("communityHigh").as("communityId")).distinct())
      .distinct()
      .count()

    val nodeCount = nodes.count()
    val resolvedNodeCount =
      nodes.filter(col("identityStatus") === lit(IdentityStatus.Resolved)).count()
    val provisionalNodeCount =
      nodes.filter(col("identityStatus") === lit(IdentityStatus.Provisional)).count()

    val communityTotals = aggregateCounts(
      communityAgg,
      Vector(
        "communityCount" -> sum(lit(1L)),
        "singletonCommunityCount" -> sum(
          when(col("communitySize") === lit(1L), lit(1L)).otherwise(lit(0L))
        ),
        "nonSingletonCommunityCount" -> sum(
          when(col("communitySize") > lit(1L), lit(1L)).otherwise(lit(0L))
        ),
        "singletonMemberTotal" -> sum(
          when(col("communitySize") === lit(1L), col("communitySize")).otherwise(lit(0L))
        ),
        "sumCommunitySizes" -> sum(col("communitySize")),
        "sumResolvedMembers" -> sum(col("resolvedMemberCount")),
        "sumProvisionalMembers" -> sum(col("provisionalMemberCount"))
      )
    )

    // One row, bounded `take(1)` over a total order (size, then id): never a community set.
    val largest: Array[Row] =
      communityAgg.orderBy(desc("communitySize"), asc("communityId")).take(1)
    val largestCommunitySize = largest.headOption.map(_.getAs[Long]("communitySize")).getOrElse(0L)

    // Split components: connected components of the scope's graph that hold more than one community.
    val disconnectedPairComponents = countSplitComponents(adjacency, membershipBase)

    // 7. Shape and lay out the three tables with their explicit schemas.
    val crossEdgeTotals: DataFrame = crossEdgesBase
      .groupBy(col("communityLow"), col("communityHigh"))
      .agg(count(lit(1L)).as("crossEdgeCount"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val communityShaped: DataFrame = communityAgg
      .join(
        internalPerCommunity
          .groupBy(col("communityId"))
          .agg(count(lit(1L)).as("internalEdgeCount")),
        Seq("communityId"),
        "left"
      )
      .join(
        crossEdgeTotals
          .select(col("communityLow").as("lowId"), col("crossEdgeCount").as("crossLow"))
          .union(
            crossEdgeTotals.select(
              col("communityHigh").as("lowId"),
              col("crossEdgeCount").as("crossLow")
            )
          )
          .groupBy(col("lowId"))
          .agg(sum(col("crossLow")).as("crossEdgeCount")),
        col("communityId") === col("lowId"),
        "left"
      )
      .withColumn(
        "internalEdgeCount",
        when(col("internalEdgeCount").isNull, lit(0L)).otherwise(col("internalEdgeCount"))
      )
      .withColumn(
        "crossEdgeCount",
        when(col("crossEdgeCount").isNull, lit(0L)).otherwise(col("crossEdgeCount"))
      )
      .withColumn("totalDegree", col("internalEdgeCount") * lit(2L) + col("crossEdgeCount"))
      .withColumn("identityScope", lit(scope))
      .withColumn("singletonCommunity", col("communitySize") === lit(1L))
      .withColumn("communityNodeShare", shareColumn(nodeCount))
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("seed", lit(config.seed))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .select(CommunitySchemas.CommunityColumns.map(name => col(name)): _*)

    val communities: DataFrame = orderAndCache(
      session,
      communityShaped,
      CommunitySchemas.Community,
      config.partitionCount,
      Vector("communityId")
    )

    val communitySizes: DataFrame = communities
      .select(
        col("communityId").as("sizeCommunityId"),
        col("communitySize").as("sizeCommunitySize")
      )

    val nodeDegree: DataFrame = adjacency
      .groupBy(col("nodeId"))
      .agg(count(lit(1L)).as("nodeDegree"))

    val membershipWithDegrees: DataFrame = membershipBase
      .join(communitySizes, col("communityId") === col("sizeCommunityId"))
      .join(nodeDegree, col("researcherId") === col("nodeId"), "left")
      .withColumn(
        "nodeDegree",
        when(col("nodeDegree").isNull, lit(0L)).otherwise(col("nodeDegree"))
      )

    val crossDegree: DataFrame = adjacency
      .join(
        membershipWithDegrees.select(
          col("researcherId").as("selfId"),
          col("communityId").as("selfCommunityId")
        ),
        col("nodeId") === col("selfId")
      )
      .join(
        membershipWithDegrees.select(
          col("researcherId").as("otherId"),
          col("communityId").as("otherCommunityId")
        ),
        col("neighbour") === col("otherId")
      )
      .filter(col("selfCommunityId") =!= col("otherCommunityId"))
      .groupBy(col("selfId"))
      .agg(countDistinct(col("neighbour")).as("crossCommunityDegrees"))

    val membershipShaped: DataFrame = membershipWithDegrees
      .join(
        crossDegree.select(
          col("selfId").as("crossNodeId"),
          col("crossCommunityDegrees").as("crossCommunityDegrees")
        ),
        col("researcherId") === col("crossNodeId"),
        "left"
      )
      .join(
        communities.select(
          col("communityId").as("joinedCommunityId"),
          col("resolvedMemberCount").as("communityResolvedMemberCount"),
          col("provisionalMemberCount").as("communityProvisionalMemberCount"),
          col("communitySize").as("communityJoinedSize"),
          col("communitySize").as("communitySizeRename"),
          col("internalEdgeCount").as("communityInternal"),
          col("crossEdgeCount").as("communityCross"),
          col("singletonCommunity").as("communitySingleton")
        ),
        col("communityId") === col("joinedCommunityId")
      )
      .withColumn(
        "crossCommunityDegrees",
        when(col("crossCommunityDegrees").isNull, lit(0L)).otherwise(col("crossCommunityDegrees"))
      )
      .withColumn("identityScope", lit(scope))
      .withColumn("communitySize", col("communitySizeRename"))
      .withColumn("communityEdgeCount", col("communityInternal"))
      .withColumn("communityCrossEdgeCount", col("communityCross"))
      .withColumn("communityIsSingleton", col("communitySingleton"))
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("seed", lit(config.seed))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .select(CommunitySchemas.MembershipColumns.map(name => col(name)): _*)

    val membership: DataFrame = orderAndCache(
      session,
      membershipShaped,
      CommunitySchemas.Membership,
      config.partitionCount,
      Vector("researcherId")
    )

    val crossEdgesShaped: DataFrame = crossEdgesBase
      .withColumn("identityScope", lit(scope))
      .withColumn("provenanceLow", col("leftStatus"))
      .withColumn("provenanceHigh", col("rightStatus"))
      // The published cross-edge cites the evidence of the S2 edge it came from. S2 guarantees a
      // non-null count and year for every edge, and the schema declares both non-null, so these
      // coalesces never fire on valid input. They are here so that a future change to S2's
      // aggregation surfaces as a wrong-but-typed row that the invariants can catch, rather than as
      // a null written into a non-null column or a silently dropped row.
      .withColumn("jointPublicationCount", coalesce(col("evidenceJointCount"), lit(0L)))
      .withColumn(
        "firstCollaborationYear",
        coalesce(col("evidenceFirstYear"), lit(window.startYear))
      )
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .select(CommunitySchemas.CrossEdgeColumns.map(name => col(name)): _*)

    val crossEdges: DataFrame = orderAndCache(
      session,
      crossEdgesShaped,
      CommunitySchemas.CrossEdge,
      config.partitionCount,
      Vector("communityLow", "communityHigh", "researcherA", "researcherB")
    )

    // 8. Materialise every table before releasing the frames they were derived from.
    val membershipRowCount = membership.count()
    val communityRowCount = communities.count()
    val crossEdgeRowCount = crossEdges.count()
    if (membershipRowCount != nodeCount) {
      throw new IllegalStateException(
        "scope " + scope + " wrote " + membershipRowCount.toString + " membership row(s) for " +
          nodeCount.toString + " node(s)"
      )
    }
    if (communityRowCount != communityTotals("communityCount")) {
      throw new IllegalStateException(
        "scope " + scope + " wrote " + communityRowCount.toString + " community row(s) but " +
          "measured " + communityTotals("communityCount").toString
      )
    }
    if (crossEdgeRowCount != crossEdgeCount) {
      throw new IllegalStateException(
        "scope " + scope + " wrote " + crossEdgeRowCount.toString + " cross-edge row(s) but " +
          "measured " + crossEdgeCount.toString
      )
    }

    val membershipPartitions = membership.rdd.getNumPartitions
    val communityPartitions = communities.rdd.getNumPartitions
    val crossEdgePartitions = crossEdges.rdd.getNumPartitions
    if (
      membershipPartitions < 1 || membershipPartitions > config.partitionCount ||
      communityPartitions < 1 || communityPartitions > config.partitionCount ||
      crossEdgePartitions < 1 || crossEdgePartitions > config.partitionCount
    ) {
      throw new IllegalStateException(
        "scope " + scope + " asked for at most " + config.partitionCount.toString +
          " partition(s) but the membership, community and cross-edge tables have " +
          membershipPartitions.toString + ", " + communityPartitions.toString + " and " +
          crossEdgePartitions.toString
      )
    }

    val counters = CommunityCounters(
      scope = scope,
      researcherNodes = nodeCount,
      resolvedResearcherNodes = resolvedNodeCount,
      provisionalResearcherNodes = provisionalNodeCount,
      edgeRowsConsidered = edgeRowsConsidered,
      edgeRowsExcludedByScope = edgeRowsExcludedByScope,
      edgeRowsInScope = edgeRowsInScope,
      edgeRowsSelfLoop = edgeRowsSelfLoop,
      edgeRowsDuplicate = edgeRowsDuplicate,
      distinctUndirectedEdges = distinctUndirectedEdges,
      nodesWithEdges = nodesWithEdges,
      nodesWithoutEdges = nodesWithoutEdges,
      communityCount = communityTotals("communityCount"),
      singletonCommunityCount = communityTotals("singletonCommunityCount"),
      nonSingletonCommunityCount = communityTotals("nonSingletonCommunityCount"),
      singletonMemberTotal = communityTotals("singletonMemberTotal"),
      largestCommunitySize = largestCommunitySize,
      sumCommunitySizes = communityTotals("sumCommunitySizes"),
      sumResolvedMembers = communityTotals("sumResolvedMembers"),
      sumProvisionalMembers = communityTotals("sumProvisionalMembers"),
      internalEdgeCount = internalEdgeCount,
      crossEdgeCount = crossEdgeCount,
      edgeBearingCommunityCount = edgeBearingCommunityCount,
      communitiesCrossingEdges = communitiesCrossingEdges,
      maxCrossEdgeCountPerBridgingPair = maxCrossEdgeCountPerBridgingPair,
      edgeEndpointStatusDefects = edgeEndpointStatusDefects,
      edgeProvenanceInconsistencies = edgeProvenanceInconsistencies,
      iterations = propagation.iterations,
      convergenceKind = propagation.convergenceKind,
      maxIterations = config.maxIterations,
      seed = config.seed,
      disconnectedPairComponents = disconnectedPairComponents,
      windowStartYear = window.startYear,
      windowEndYear = window.endYear,
      outputPartitionCount = membershipPartitions,
      communitiesOutputPartitionCount = communityPartitions,
      crossEdgesOutputPartitionCount = crossEdgePartitions,
      requestedPartitionCount = config.partitionCount,
      shufflePartitions = shufflePartitionsOf(session),
      updateRule = LabelPropagation.UpdateRule,
      tieBreakRule = LabelPropagation.TieBreakRule,
      idRelabellingRule = LabelPropagation.IdRelabellingRule,
      policyVersion = PolicyVersion
    )

    counters.requireReconciled()

    release(relabelled)
    release(propagation.labels)
    release(membershipBase)
    release(communityAgg)
    release(edgesWithCommunities)
    release(crossEdgesBase)
    release(bridgingPairCounts)
    release(pairEvidence)
    release(crossEdgeTotals)
    release(internalPerCommunity)
    release(nodeIds)
    release(scopeEdges)
    release(endpoints)
    release(pairGroups)
    release(adjacency)
    release(edgeEndpointIds)
    release(edgeRows)
    release(nodes)
    release(nodeTable)

    ScopedCommunities(
      window = window,
      scope = scope,
      membership = membership,
      communities = communities,
      crossEdges = crossEdges,
      counters = counters,
      iterations = propagation.iterations
    )
  }

  /** The number of connected components of the scope's graph that hold more than one community.
    *
    * Min-label propagation is the component labelling here, because it is exact for components and
    * needs no library. A component is **split** by label propagation when its nodes carry more than
    * one community id. That is a measured property of the run, not an error: a support tie can
    * leave a node outside the majority community of a connected component.
    */
  private def countSplitComponents(adjacency: DataFrame, membership: DataFrame): Long = {
    val labelling = splitComponentLabels(adjacency, membership)
    val labels = labelling.labels
    val split = membership
      .join(
        labels.select(col("nodeId").as("componentNode"), col("componentLabel")),
        col("researcherId") === col("componentNode")
      )
      .groupBy(col("componentLabel"))
      .agg(countDistinct(col("communityId")).as("communitiesInComponent"))
      .filter(col("communitiesInComponent") > lit(1L))
      .count()
    val _ = labels.unpersist()
    split
  }

  /** The min-label component labelling behind [[countSplitComponents]]: one row per member,
    * `(nodeId, componentLabel)`, plus the number of rounds it took.
    *
    * **Lineage is cut every round.** Each round's frame is eagerly checkpointed into the session's
    * checkpoint directory (set to the scope's directory by the caller), so it stands on its own.
    * Without the checkpoint each round's frame was persisted on top of the previous round's, which
    * it reads **twice** (its own labels and the neighbour join). The plan therefore doubled every
    * round: Spark's string description of the nested cached plans (`CachedRDDBuilder.toString`)
    * grew as `2^rounds` and exhausted a 16 GB driver heap on the 10.5k-work DBLP slice (run
    * `p15-dblp10500-002`, Phase 15). The checkpoint changes no value: a round is a pure function of
    * the previous round's labels and the adjacency.
    *
    * Package-visible only so a regression test can assert that the plan stays bounded; the caller
    * owns the returned frame and must `unpersist` it.
    */
  private[spark] def splitComponentLabels(
      adjacency: DataFrame,
      membership: DataFrame
  ): SplitComponentLabelling = {
    var labels: DataFrame = membership
      .select(col("researcherId").as("nodeId"), col("researcherId").as("componentLabel"))
      .checkpoint(eager = true)
    var changed = 1L
    var rounds = 0
    while (changed > 0L && rounds < ComponentIterationCap) {
      val previous: DataFrame = labels
      val fromSelf: DataFrame = previous
        .select(col("nodeId").as("nextNode"), col("componentLabel").as("ownLabel"))
      val fromNeighbours: DataFrame = adjacency
        .join(previous, adjacency.col("neighbour") === previous.col("nodeId"))
        .select(
          adjacency.col("nodeId").as("nextNode"),
          previous.col("componentLabel").as("ownLabel")
        )
      val next: DataFrame = fromSelf
        .union(fromNeighbours)
        .groupBy(col("nextNode"))
        .agg(min(col("ownLabel")).as("componentLabel"))
        .select(col("nextNode").as("nodeId"), col("componentLabel"))
        .checkpoint(eager = true)
      changed = previous
        .select(col("nodeId").as("changeNode"), col("componentLabel").as("beforeLabel"))
        .join(
          next.select(col("nodeId").as("afterNode"), col("componentLabel").as("afterLabel")),
          col("changeNode") === col("afterNode"),
          "inner"
        )
        .filter(col("beforeLabel") =!= col("afterLabel"))
        .count()
      previous.unpersist()
      labels = next
      rounds += 1
    }
    if (changed != 0L) {
      throw new IllegalStateException(
        "split-component measurement did not converge within its own bound of " +
          ComponentIterationCap.toString + " rounds"
      )
    }
    SplitComponentLabelling(labels = labels, rounds = rounds)
  }

  /** The internal bound of the component labelling used only to measure split components. It is not
    * the propagation bound: min-label convergence needs at most `diameter + 1` rounds, so a
    * generous fixed bound is enough and exceeding it fails loudly.
    */
  private val ComponentIterationCap: Int = 1000

  /** The community's share of the scope's nodes as a column, rounded half-up to six decimals. */
  private def shareColumn(nodeCount: Long): Column =
    if (nodeCount == 0L) lit(0.0)
    else round(col("communitySize").cast(DoubleType) / lit(nodeCount.toDouble), 6)

  /** Enforce the explicit schema and a deterministic physical layout: range partitions on the
    * stable key and a sort inside each partition. No global sort, no collection.
    */
  private def orderAndCache(
      session: SparkSession,
      frame: DataFrame,
      schema: StructType,
      partitionCount: Int,
      keys: Vector[String]
  ): DataFrame = {
    val rows: RDD[Row] = frame.rdd.map(row => Row.fromSeq(row.toSeq))
    val unordered: DataFrame = session.createDataFrame(rows, schema)
    unordered
      .repartitionByRange(partitionCount, keys.map(name => col(name)): _*)
      .sortWithinPartitions(keys.map(name => col(name)): _*)
      .persist(StorageLevel.MEMORY_AND_DISK)
  }

  /** Evaluate several single-row aggregates in one action and read the result with a bounded
    * `take(1)`. A null aggregate (an empty frame) reads as `0`.
    */
  private def aggregateCounts(
      frame: DataFrame,
      expressions: Vector[(String, Column)]
  ): Map[String, Long] = {
    require(expressions.nonEmpty, "aggregateCounts needs at least one expression")
    val aliased = expressions.zipWithIndex.map { case (entry, index) =>
      entry._2.as("a" + index.toString)
    }
    val result = frame.agg(aliased.head, aliased.tail: _*).take(1)
    if (result.isEmpty) expressions.map(entry => entry._1 -> 0L).toMap
    else {
      expressions.zipWithIndex.map { case (entry, index) =>
        entry._1 -> numeric(result.head.get(index), entry._1)
      }.toMap
    }
  }

  /** Read one single-row aggregate with a bounded `take(1)`; `null` reads as `0`. */
  private def aggregateCount(frame: DataFrame): Long = {
    val result = frame.take(1)
    if (result.isEmpty) 0L else numeric(result.head.get(0), "aggregate")
  }

  private def numeric(value: Any, name: String): Long = value match {
    case null => 0L
    case number: java.lang.Number => number.longValue()
    case other =>
      throw new IllegalStateException(
        "aggregate " + name + " is not numeric: " + other.getClass.getName
      )
  }

  /** The session's shuffle width, recorded because it decides the width of every intermediate
    * shuffle.
    */
  private def shufflePartitionsOf(session: SparkSession): Int =
    Try(session.conf.get("spark.sql.shuffle.partitions", "200").toInt).getOrElse(-1)

  /** Drop one cache: `unpersist` returns the frame, so the result is bound rather than discarded.
    */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }
}

/** The split-component labelling of one scope: `(nodeId, componentLabel)` per member and the number
  * of min-label rounds that produced it. Internal to the community build; see
  * [[LabelPropagationBuilder.splitComponentLabels]].
  */
private[spark] final case class SplitComponentLabelling(labels: DataFrame, rounds: Int)
