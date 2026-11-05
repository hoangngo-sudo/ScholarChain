package dev.scholarchain.spark.community

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.abs
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.greatest
import org.apache.spark.sql.functions.least
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** Integrity checks over the community-detection output.
  *
  * Every check is one distributed count or one comparison of two measured values, and **it is a
  * real check**: no check compares a value with itself or with a constant it is known to equal
  * (that was review finding M-3 at S5). Each group below states what it can and cannot catch.
  *
  *   1. **Population** — one membership row per node of the scope, no duplicate, no stranger, no
  *      missing node, and each row's `identityStatus` is the node table's status. This makes
  *      condition C1 enforceable: a build that read the resolved-only slice would miss rows here.
  *   1. **Community identity** — the published `communityId` is the smallest member id; the
  *      community's size equals a fresh `countDistinct` over the membership rows; the provenance
  *      counts sum to the size; the sizes sum to the scope's node count; the published share equals
  *      the rounded size/node ratio.
  *   1. **Cross-community edges** — every cross-edge row is a real in-scope coauthorship edge whose
  *      endpoints are in different communities, ordered and naming those communities; the row count
  *      equals the number of bridging edges measured independently on the distinct pair set; per
  *      community, the published `crossEdgeCount` equals the number of cross-edge rows incident to
  *      it.
  *   1. **Partition structure** — no community spans two connected components of the scope's graph
  *      (measured by an independent min-label component labelling over the same edge set), an
  *      isolated node is alone in its community, and the resolved-only scope holds no provisional
  *      member and no edge touching a provisional endpoint.
  *   1. **Reconciliation** — the counters' ten identities, plus the S1 node count and the S2 edge
  *      count this scope must reproduce.
  *
  * **What the checks can and cannot catch.** They can catch a mis-joined or truncated membership, a
  * community id that is not the minimum member, a cross-edge table that disagrees with the graph, a
  * cross-community edge recorded inside one community, and a counter that disagrees with a
  * recomputation. They **cannot** certify the partition is "correct": label propagation has no
  * canonical partition, so nothing here can say that a different valid partition would be wrong.
  *
  * The only driver reads are `take(1)` over single-row aggregates and `count()` actions. No
  * community set is collected.
  */
object CommunityInvariants {

  /** The checks evaluated once per scope, in the order they are reported. */
  val ScopeCheckNames: Vector[String] = Vector(
    "community-membership-row-count-mismatch",
    "community-membership-row-missing",
    "community-membership-row-unknown-node",
    "community-membership-row-duplicated",
    "community-identity-status-invalid",
    "community-identity-status-node-mismatch",
    "community-scope-mismatch",
    "community-window-mismatch",
    "community-policy-version-mismatch",
    "community-id-not-minimum-member",
    "community-size-mismatch",
    "community-member-count-mismatch",
    "community-provenance-sum-mismatch",
    "community-size-sum-mismatch",
    "community-share-mismatch",
    "community-singleton-mismatch",
    "community-isolated-node-not-singleton",
    "community-graph-edge-endpoint-unknown",
    "community-cross-edge-not-an-edge",
    "community-cross-edge-endpoints-same-community",
    "community-cross-edge-order-violation",
    "community-cross-edge-row-count-mismatch",
    "community-cross-edge-community-count-mismatch",
    "community-provenance-inconsistency",
    "community-resolved-only-provisional-member",
    "community-resolved-only-provisional-edge",
    "community-spans-two-components",
    "community-s1-node-count-mismatch",
    "community-s2-edge-count-mismatch",
    "community-counter-reconciliation-failure"
  )

  /** The checks evaluated across both scopes, in the order they are reported. */
  val CrossCheckNames: Vector[String] = Vector(
    "community-scope-set-mismatch",
    "community-scope-partition-mismatch"
  )

  /** Every check of a full [[check]] pass, in report order. */
  val CheckNames: Vector[String] = ScopeCheckNames ++ CrossCheckNames

  /** The tolerance of the stated share rule: half a unit in the sixth decimal place plus a margin
    * far below the precision of a `Double` at these magnitudes.
    */
  val ShareTolerance: Double = 5.000001e-7

  /** The outcome of a validation pass: one violation count per check, in report order. */
  final case class Result(violations: Vector[(String, Long)]) {

    /** True when every check counted zero violations. */
    def ok: Boolean = violations.forall(entry => entry._2 == 0L)

    /** The violation count of one check. */
    def violation(name: String): Option[Long] =
      violations.find(entry => entry._1 == name).map(entry => entry._2)

    /** A deterministic, one-line summary. */
    def render: String =
      violations.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
  }

  /** Check both scopes and the relationship between them. */
  def check(
      result: CommunityDetection,
      tables: CanonicalTables,
      graph: CoauthorshipGraph
  ): Result = {
    val perScope = result.scopes.map(scope => checkScope(scope, tables, graph))
    val scopeSums = ScopeCheckNames.map { name =>
      name -> perScope.map(scope => scope.violation(name).getOrElse(0L)).sum
    }
    assemble(CheckNames, scopeSums ++ crossChecks(result).toVector)
  }

  /** Check one scope against the canonical tables and the graph it was built from. */
  def checkScope(
      scope: ScopedCommunities,
      tables: CanonicalTables,
      graph: CoauthorshipGraph
  ): Result = {
    val membership = scope.membership
    val communities = scope.communities
    val crossEdges = scope.crossEdges
    val scopeName = scope.scope
    val resolvedOnlyScope = scopeName == IdentityScope.ResolvedOnly
    val windowStart = scope.window.startYear
    val windowEnd = scope.window.endYear

    // -----------------------------------------------------------------------
    // Population.
    // -----------------------------------------------------------------------
    val nodeTable: DataFrame = tables.researcherNodes
      .select(col("identityId").as("nodeId"), col("identityStatus").as("nodeStatus"))
    val scopeNodes: DataFrame =
      if (resolvedOnlyScope) nodeTable.filter(col("nodeStatus") === lit(IdentityStatus.Resolved))
      else nodeTable
    val scopeNodeCount = scopeNodes.count()

    val membershipIds: DataFrame = membership.select(col("researcherId").as("memberId"))
    val membershipRows = membership.count()
    val distinctMembershipIds = membershipIds.distinct().count()

    val missingNodes = scopeNodes
      .select(col("nodeId"))
      .join(membershipIds, col("nodeId") === col("memberId"), "left_anti")
      .count()
    val strangerNodes = membershipIds
      .join(scopeNodes.select(col("nodeId")), col("memberId") === col("nodeId"), "left_anti")
      .count()
    val duplicatedRows = membershipRows - distinctMembershipIds

    val invalidStatus = membership
      .filter(!col("identityStatus").isin(IdentityStatus.values: _*))
      .count()
    val statusMismatch = membership
      .join(scopeNodes, col("researcherId") === col("nodeId"))
      .filter(col("identityStatus") =!= col("nodeStatus"))
      .count()
    val scopeMismatch = membership.filter(col("identityScope") =!= lit(scopeName)).count()
    val windowMismatch =
      membership
        .filter(
          (col("windowStartYear") =!= lit(windowStart)) ||
            (col("windowEndYear") =!= lit(windowEnd))
        )
        .count() +
        communities
          .filter(
            (col("windowStartYear") =!= lit(windowStart)) ||
              (col("windowEndYear") =!= lit(windowEnd))
          )
          .count() +
        crossEdges
          .filter(
            (col("windowStartYear") =!= lit(windowStart)) ||
              (col("windowEndYear") =!= lit(windowEnd))
          )
          .count()
    val policyMismatch = communities
      .filter(col("policyVersion") =!= lit(LabelPropagationBuilder.PolicyVersion))
      .count()

    // -----------------------------------------------------------------------
    // Community identity.
    // -----------------------------------------------------------------------
    val expectedMinimum: DataFrame = membership
      .groupBy(col("communityId"))
      .agg(min(col("researcherId")).as("minimumMember"))
    val notMinimum = communities
      .join(expectedMinimum, Seq("communityId"))
      .filter(col("communityId") =!= col("minimumMember"))
      .count()

    val measuredSizes: DataFrame = membership
      .groupBy(col("communityId"))
      .agg(
        countDistinct(col("researcherId")).as("measuredSize"),
        count(lit(1L)).as("measuredMemberCount")
      )
    val sizeMismatch = communities
      .join(measuredSizes, Seq("communityId"))
      .filter(col("communitySize") =!= col("measuredSize"))
      .count()
    val memberCountMismatch = communities
      .join(measuredSizes, Seq("communityId"))
      .filter(col("memberCount") =!= col("measuredMemberCount"))
      .count()
    val provenanceSumMismatch = communities
      .filter(col("resolvedMemberCount") + col("provisionalMemberCount") =!= col("communitySize"))
      .count()
    val sizeSum = singleLong(communities.agg(sum(col("communitySize")).as("v")))
    val sizeSumMismatch = if (sizeSum == scopeNodeCount) 0L else 1L

    val expectedShare: org.apache.spark.sql.Column =
      if (scopeNodeCount == 0L) lit(0.0)
      else round(col("communitySize").cast(DoubleType) / lit(scopeNodeCount.toDouble), 6)
    val shareMismatch = communities
      .filter(abs(col("communityNodeShare") - expectedShare) > lit(ShareTolerance))
      .count()
    val singletonMismatch = communities
      .filter(col("singletonCommunity") =!= (col("communitySize") === lit(1L)))
      .count()

    // -----------------------------------------------------------------------
    // Edges: the scope's distinct undirected pair set, independent of the builder's frames.
    // -----------------------------------------------------------------------
    val edgeFilter = LabelPropagation.inScopeEdgeFilter(scopeName)
    val scopeEdgePairs: DataFrame = graph.edges
      .filter(edgeFilter)
      .select(
        least(col("researcherA"), col("researcherB")).as("edgeLeft"),
        greatest(col("researcherA"), col("researcherB")).as("edgeRight")
      )
      .distinct()

    val edgeEndpointIds: DataFrame = scopeEdgePairs
      .select(col("edgeLeft").as("edgeNode"))
      .union(scopeEdgePairs.select(col("edgeRight").as("edgeNode")))
      .distinct()
    // Every isolated node of the scope must sit in a singleton community. Measured directly on the
    // violating rows: the previous version compared this count against the **number of isolated
    // nodes**, which are different quantities and only ever agreed when the scope had none.
    val isolatedNotSingletonViolation = membership
      .join(edgeEndpointIds, col("researcherId") === col("edgeNode"), "left_anti")
      .filter(col("communitySize") =!= lit(1L))
      .count()

    val memberCommunity: DataFrame =
      membership.select(
        col("researcherId").as("memberNode"),
        col("communityId").as("memberCommunity")
      )
    val edgesWithCommunities: DataFrame = scopeEdgePairs
      .join(
        memberCommunity.select(
          col("memberNode").as("leftNode"),
          col("memberCommunity").as("leftCommunity")
        ),
        col("edgeLeft") === col("leftNode")
      )
      .join(
        memberCommunity.select(
          col("memberNode").as("rightNode"),
          col("memberCommunity").as("rightCommunity")
        ),
        col("edgeRight") === col("rightNode")
      )
      .select(col("edgeLeft"), col("edgeRight"), col("leftCommunity"), col("rightCommunity"))

    val unknownEdgeEndpoint = scopeEdgePairs.count() - edgesWithCommunities.count()

    val bridgingEdges: DataFrame = edgesWithCommunities
      .filter(col("leftCommunity") =!= col("rightCommunity"))
    val bridgingEdgeCount = bridgingEdges.count()

    // A cross-edge row must name a real edge, and the two endpoints must be in exactly the two
    // communities the row names.
    val crossEdgeRows = crossEdges
      .select(
        col("researcherA").as("crossA"),
        col("researcherB").as("crossB"),
        col("communityLow").as("crossLow"),
        col("communityHigh").as("crossHigh")
      )
      .withColumn("normalisedLow", least(col("crossA"), col("crossB")))
      .withColumn("normalisedHigh", greatest(col("crossA"), col("crossB")))
    val crossNotAnEdge = crossEdgeRows
      .join(
        scopeEdgePairs.select(
          col("edgeLeft").as("pairLeft"),
          col("edgeRight").as("pairRight")
        ),
        col("normalisedLow") === col("pairLeft") && col("normalisedHigh") === col("pairRight"),
        "left_anti"
      )
      .count()
    val crossOrderViolation = crossEdges
      .filter(
        (col("researcherA") > col("researcherB")) ||
          (col("communityLow") > col("communityHigh"))
      )
      .count()
    val crossSameCommunity = crossEdgeRows
      .join(
        memberCommunity.select(
          col("memberNode").as("aNode"),
          col("memberCommunity").as("aCommunity")
        ),
        col("crossA") === col("aNode")
      )
      .join(
        memberCommunity.select(
          col("memberNode").as("bNode"),
          col("memberCommunity").as("bCommunity")
        ),
        col("crossB") === col("bNode")
      )
      .filter(
        (col("aCommunity") === col("bCommunity")) ||
          !col("aCommunity").isin(col("crossLow"), col("crossHigh")) ||
          !col("bCommunity").isin(col("crossLow"), col("crossHigh"))
      )
      .count()

    val crossRowCount = crossEdges.count()
    val crossEdgeRowCountViolation = if (crossRowCount == bridgingEdgeCount) 0L else 1L

    val publishedCross: DataFrame = communities.select(
      col("communityId").as("publishedId"),
      col("crossEdgeCount").as("publishedCross")
    )
    val measuredCross: DataFrame = crossEdges
      .select(col("communityLow").as("incidentCommunity"))
      .union(crossEdges.select(col("communityHigh").as("incidentCommunity")))
      .groupBy(col("incidentCommunity"))
      .agg(count(lit(1L)).as("measuredCross"))
    val crossCommunityCountMismatch = publishedCross
      .join(measuredCross, col("publishedId") === col("incidentCommunity"), "left")
      .withColumn(
        "measuredCross",
        when(col("measuredCross").isNull, lit(0L)).otherwise(col("measuredCross"))
      )
      .filter(col("publishedCross") =!= col("measuredCross"))
      .count()

    val expectedProvenance =
      IdentityProvenance.columnOf(col("researcherAStatus"), col("researcherBStatus"))
    val provenanceMismatch = graph.edges
      .filter(edgeFilter)
      .filter(expectedProvenance.isNull || col("identityProvenance") =!= expectedProvenance)
      .count()

    val resolvedOnlyProvisionalMember =
      if (resolvedOnlyScope) {
        membership.filter(col("identityStatus") === lit(IdentityStatus.Provisional)).count()
      } else 0L
    val resolvedOnlyProvisionalEdge =
      if (resolvedOnlyScope) {
        // Scoped to the resolved-only edge set. Counting every non-resolved row of `graph.edges`
        // would count the including-provisional edges as well and could never be zero on a graph
        // that has any provisional edge, whatever the resolved-only scope did.
        graph.edges
          .filter(edgeFilter)
          .filter(
            (col("researcherAStatus") =!= lit(IdentityStatus.Resolved)) ||
              (col("researcherBStatus") =!= lit(IdentityStatus.Resolved))
          )
          .count()
      } else 0L

    // -----------------------------------------------------------------------
    // Partition structure: a community never spans two connected components.
    // -----------------------------------------------------------------------
    val componentLabels: DataFrame = minLabelComponents(scopeNodes, scopeEdgePairs)
    val spansTwoComponents = membership
      .join(
        componentLabels.select(
          col("compNode").as("joinNode"),
          col("componentLabel").as("componentLabel")
        ),
        col("researcherId") === col("joinNode")
      )
      .groupBy(col("communityId"))
      .agg(countDistinct(col("componentLabel")).as("componentsInCommunity"))
      .filter(col("componentsInCommunity") > lit(1L))
      .count()

    val s1NodeMismatch =
      if (scopeName == IdentityScope.IncludingProvisional) {
        if (scopeNodeCount != tables.counters.researcherNodes) 1L else 0L
      } else {
        if (scopeNodeCount != tables.counters.resolvedResearcherNodes) 1L else 0L
      }
    val s2EdgeMismatch =
      if (scopeEdgePairs.count() != scope.counters.distinctUndirectedEdges) 1L else 0L
    val reconciliationFailure = if (scope.counters.reconciles) 0L else 1L

    assemble(
      ScopeCheckNames,
      Vector(
        "community-membership-row-count-mismatch" ->
          (if (membershipRows == scopeNodeCount) 0L else 1L),
        "community-membership-row-missing" -> missingNodes,
        "community-membership-row-unknown-node" -> strangerNodes,
        "community-membership-row-duplicated" -> duplicatedRows,
        "community-identity-status-invalid" -> invalidStatus,
        "community-identity-status-node-mismatch" -> statusMismatch,
        "community-scope-mismatch" -> scopeMismatch,
        "community-window-mismatch" -> windowMismatch,
        "community-policy-version-mismatch" -> policyMismatch,
        "community-id-not-minimum-member" -> notMinimum,
        "community-size-mismatch" -> sizeMismatch,
        "community-member-count-mismatch" -> memberCountMismatch,
        "community-provenance-sum-mismatch" -> provenanceSumMismatch,
        "community-size-sum-mismatch" -> sizeSumMismatch,
        "community-share-mismatch" -> shareMismatch,
        "community-singleton-mismatch" -> singletonMismatch,
        "community-isolated-node-not-singleton" -> isolatedNotSingletonViolation,
        "community-graph-edge-endpoint-unknown" -> unknownEdgeEndpoint,
        "community-cross-edge-not-an-edge" -> crossNotAnEdge,
        "community-cross-edge-endpoints-same-community" -> crossSameCommunity,
        "community-cross-edge-order-violation" -> crossOrderViolation,
        "community-cross-edge-row-count-mismatch" -> crossEdgeRowCountViolation,
        "community-cross-edge-community-count-mismatch" -> crossCommunityCountMismatch,
        "community-provenance-inconsistency" -> provenanceMismatch,
        "community-resolved-only-provisional-member" -> resolvedOnlyProvisionalMember,
        "community-resolved-only-provisional-edge" -> resolvedOnlyProvisionalEdge,
        "community-spans-two-components" -> spansTwoComponents,
        "community-s1-node-count-mismatch" -> s1NodeMismatch,
        "community-s2-edge-count-mismatch" -> s2EdgeMismatch,
        "community-counter-reconciliation-failure" -> reconciliationFailure
      )
    )
  }

  /** The two scopes must both be present, and the resolved-only node set must be exactly the
    * resolved rows of the including-provisional node set.
    *
    * That is the **enforceable** relationship. The community *assignment* must not be assumed equal
    * or nested: the two scopes propagate over different edge sets, so `r` and `s` can be in one
    * community in one scope and two in the other. The check therefore compares node sets, not
    * community ids, which is what makes it a real check rather than an identity.
    */
  private def crossChecks(result: CommunityDetection): Vector[(String, Long)] = {
    val scopesOk =
      result.scopes.map(_.scope).distinct.sorted == IdentityScope.values.sorted
    val resolvedNodes = result.resolvedOnly.membership
      .select(col("researcherId").as("rId"))
    val includingMembers = result.includingProvisional.membership.select(
      col("researcherId").as("iId"),
      col("identityStatus").as("iStatus")
    )
    val resolvedNotInIncluding = resolvedNodes
      .join(includingMembers, col("rId") === col("iId"), "left_anti")
      .count()
    val resolvedWithProvisionalRow = resolvedNodes
      .join(includingMembers, col("rId") === col("iId"))
      .filter(col("iStatus") =!= lit(IdentityStatus.Resolved))
      .count()
    Vector(
      "community-scope-set-mismatch" -> (if (scopesOk) 0L else 1L),
      "community-scope-partition-mismatch" -> (resolvedNotInIncluding + resolvedWithProvisionalRow)
    )
  }

  /** Min-label component labelling of the scope's graph, used only to prove that a community cannot
    * span two components. It reads the edge set, never a community id.
    */
  private def minLabelComponents(
      scopeNodes: DataFrame,
      scopeEdgePairs: DataFrame
  ): DataFrame =
    LabelPropagation
      .propagate(
        nodes = scopeNodes.select(col("nodeId"), col("nodeStatus").as("identityStatus")),
        adjacency = scopeEdgePairs
          .select(col("edgeLeft").as("nodeId"), col("edgeRight").as("neighbour"))
          .union(
            scopeEdgePairs.select(col("edgeRight").as("nodeId"), col("edgeLeft").as("neighbour"))
          ),
        maxIterations = ComponentIterationBound,
        scope = IdentityScope.IncludingProvisional
      )
      .labels
      .select(col("nodeId").as("compNode"), col("label").as("componentLabel"))

  /** The bound of the component labelling used by the structure check.
    *
    * The bound is a **safety stop**, not a convergence estimate. Convergence and periodicity are
    * detected independently, by comparing successive label frames, so a bound that is too large
    * costs time rather than correctness. The fixture's resolved component `{aaa … ggg}` is a chain
    * that reaches its fixed point in **6** rounds, per the hand-computed table in
    * `CoauthorshipFixture.createCommunities`; `64` is retained as a bound proportional to the node
    * count, which is enough for any hand-checkable graph while keeping the number of recorded
    * states — and therefore the number of comparisons in the cycle search — small.
    *
    * No diameter argument is offered here. An earlier revision justified the bound by a claimed
    * component diameter, which was wrong for this fixture; the measured round count is stated
    * instead because it is the quantity the bound actually has to clear.
    *
    * The previous value of 1000 let a non-converging check record 1000 checkpointed frames and
    * replay all of them, which turned one assertion into an unbounded quadratic scan and hung the
    * suite. Exceeding this bound still fails loudly.
    */
  private val ComponentIterationBound: Int = 64

  private def singleLong(frame: DataFrame): Long = {
    val rows = frame.take(1)
    if (rows.isEmpty) 0L
    else
      rows.head.get(0) match {
        case null => 0L
        case number: java.lang.Number => number.longValue()
        case other =>
          throw new IllegalStateException("aggregate is not numeric: " + other.getClass.getName)
      }
  }

  private def assemble(names: Vector[String], values: Vector[(String, Long)]): Result = {
    val mapped = values.toMap
    Result(names.map(name => name -> mapped.getOrElse(name, 0L)))
  }
}
