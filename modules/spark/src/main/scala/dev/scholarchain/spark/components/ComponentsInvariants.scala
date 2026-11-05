package dev.scholarchain.spark.components

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.abs
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.types.DoubleType

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** Integrity checks over the connected-components output.
  *
  * Every job must emit counts and assert integrity, so the component tables the builder returns are
  * checked here rather than trusted. The per-scope checks fall into five groups:
  *
  *   1. **Population** — one membership row per node of the scope, no duplicate, no stranger, no
  *      missing node, and each row's `identityStatus` is the node table's status. This makes
  *      condition C1 enforceable: a build that read the resolved-only slice would miss rows here.
  *   1. **Component identity** — every component id is the smallest member id, `componentSize`
  *      equals the number of distinct members carrying the id, `memberCount` equals the number of
  *      membership rows, the component's provenance counts sum to its size, and the sizes sum to
  *      the scope's node count.
  *   1. **Connectivity shape** — a singleton component's member has no in-scope edge, and a node
  *      with no in-scope edge is in a singleton component. Isolated nodes are therefore never
  *      dropped and never absorbed into a larger component.
  *   1. **Edges** — every edge's `identityProvenance` is the closed-set value implied by its two
  *      endpoint statuses, and every endpoint is a node whose status matches the edge's copy.
  *   1. **Reconciliation** — the counters' nine identities, plus the S1 node counts and the S2 edge
  *      counts this scope must reproduce.
  *
  * The cross-scope checks are the enforceable half of the relationship between the two scopes: the
  * resolved-only assignment must be a **refinement** of the including-provisional assignment on the
  * resolved nodes, and the resolved-only component id can never be smaller than the
  * including-provisional component id, because the resolved-only edge set is a subset of the full
  * edge set. Equality of the two partitions is **not** checked and must not be assumed: a
  * provisional node that appears on more than one work joins resolved nodes that no resolved edge
  * connects.
  *
  * Every check is one distributed count or one comparison of two measured values. The only driver
  * reads are `take(1)` over single-row aggregates. No component set is collected.
  */
object ComponentsInvariants {

  /** The checks that are evaluated once per scope, in the order they are reported. */
  val ScopeCheckNames: Vector[String] = Vector(
    "component-row-count-mismatch",
    "component-membership-row-count-mismatch",
    "component-membership-row-missing",
    "component-membership-row-unknown-node",
    "component-membership-row-duplicated",
    "component-identity-status-invalid",
    "component-identity-status-node-mismatch",
    "component-scope-mismatch",
    "component-window-mismatch",
    "component-policy-version-mismatch",
    "component-id-not-minimum-member",
    "component-size-mismatch",
    "component-member-count-mismatch",
    "component-membership-size-disagrees",
    "component-provenance-sum-mismatch",
    "component-size-sum-mismatch",
    "component-share-mismatch",
    "component-singleton-with-edges",
    "component-isolated-node-not-singleton",
    "component-edge-inconsistent-provenance",
    "component-edge-endpoint-unknown",
    "component-resolved-only-provisional-member",
    "component-resolved-only-edge-not-resolved",
    "component-s1-node-count-mismatch",
    "component-s2-edge-count-mismatch",
    "component-counter-reconciliation-failure"
  )

  /** The checks evaluated across both scopes, in the order they are reported. */
  val CrossCheckNames: Vector[String] = Vector(
    "component-scope-set-mismatch",
    "component-scope-refinement-violation",
    "component-scope-label-order-violation"
  )

  /** Every check of a full [[ComponentsInvariants.check]] pass, in report order. */
  val CheckNames: Vector[String] = ScopeCheckNames ++ CrossCheckNames

  /** The tolerance of the stated share rule: half a unit in the sixth decimal place, plus a margin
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

  /** Check both scopes of one build and the relationship between them. */
  def check(
      result: ConnectedComponents,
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
      scope: ScopeComponents,
      tables: CanonicalTables,
      graph: CoauthorshipGraph
  ): Result = {
    val membership = scope.membership
    val components = scope.components
    val scopeName = scope.scope
    val resolvedOnlyScope = scopeName == IdentityScope.ResolvedOnly

    // Population. The node table is the authority for both the ids and the statuses.
    val nodeTable: DataFrame = tables.researcherNodes
      .select(col("identityId").as("nodeId"), col("identityStatus").as("nodeStatus"))
    val scopeNodes: DataFrame =
      if (resolvedOnlyScope) nodeTable.filter(col("nodeStatus") === lit(IdentityStatus.Resolved))
      else nodeTable
    val nodeCount = scopeNodes.count()

    val membershipCount = membership.count()
    val missingRows = scopeNodes
      .select(col("nodeId"))
      .join(
        membership.select(col("researcherId")),
        col("nodeId") === col("researcherId"),
        "left_anti"
      )
      .count()
    val unknownRows = membership
      .select(col("researcherId"))
      .join(nodeTable, col("researcherId") === col("nodeId"), "left_anti")
      .count()
    val duplicatedRows = membership
      .groupBy(col("researcherId"))
      .count()
      .filter(col("count") > lit(1L))
      .count()
    val invalidStatus =
      membership.filter(!col("identityStatus").isin(IdentityStatus.values: _*)).count()
    val statusMismatch = membership
      .join(nodeTable, col("researcherId") === col("nodeId"), "inner")
      .filter(col("identityStatus") =!= col("nodeStatus"))
      .count()

    // Stamp checks, on both tables.
    val scopeMismatch =
      membership.filter(col("identityScope") =!= lit(scopeName)).count() +
        components.filter(col("identityScope") =!= lit(scopeName)).count()
    val windowMismatch =
      windowMismatches(membership, scope) + windowMismatches(components, scope)
    val policyMismatch =
      membership
        .filter(col("policyVersion") =!= lit(ConnectedComponentsBuilder.PolicyVersion))
        .count() +
        components
          .filter(col("policyVersion") =!= lit(ConnectedComponentsBuilder.PolicyVersion))
          .count()

    // Component identity and size.
    val membershipGroups: DataFrame = membership
      .groupBy(col("componentId"))
      .agg(
        countDistinct(col("researcherId")).as("distinctMembers"),
        count(lit(1L)).as("memberRows"),
        min(col("researcherId")).as("minMemberId")
      )
    val componentRowCount = components.count()
    val idNotMinimum = components
      .join(
        membershipGroups
          .select(col("componentId").as("groupId"), col("minMemberId")),
        col("componentId") === col("groupId"),
        "left"
      )
      .filter(col("minMemberId").isNull || col("componentId") =!= col("minMemberId"))
      .count()
    val sizeMismatch = components
      .join(
        membershipGroups
          .select(col("componentId").as("sizeGroupId"), col("distinctMembers")),
        col("componentId") === col("sizeGroupId"),
        "left"
      )
      .filter(col("distinctMembers").isNull || col("componentSize") =!= col("distinctMembers"))
      .count()
    val memberCountMismatch =
      components.filter(col("componentSize") =!= col("memberCount")).count()
    val membershipSizeDisagrees = membership
      .join(
        components.select(
          col("componentId").as("tableComponentId"),
          col("componentSize").as("tableComponentSize")
        ),
        col("componentId") === col("tableComponentId"),
        "left"
      )
      .filter(
        col("tableComponentSize").isNull || col("componentSize") =!= col("tableComponentSize")
      )
      .count()
    val provenanceSumMismatch = components
      .filter(col("resolvedMemberCount") + col("provisionalMemberCount") =!= col("componentSize"))
      .count()
    val sizeSumMismatch =
      if (measuredSum(components, "componentSize") == nodeCount) 0L else 1L
    val shareMismatch =
      if (nodeCount == 0L) {
        components.filter(col("componentNodeShare") =!= lit(0.0)).count()
      } else {
        components
          .filter(
            abs(
              col("componentNodeShare") -
                col("componentSize").cast(DoubleType) / lit(nodeCount.toDouble)
            ) > lit(ShareTolerance)
          )
          .count()
      }

    // Connectivity shape.
    val scopeEdges: DataFrame = graph.edges.filter(
      ConnectedComponentsBuilder.inScopeEdgeFilter(
        scopeName
      )
    )
    val endpointIds: DataFrame = scopeEdges
      .select(col("researcherA").as("endpoint"))
      .union(scopeEdges.select(col("researcherB").as("endpoint")))
      .distinct()
    val singletonWithEdges = components
      .filter(col("componentSize") === lit(1L))
      .select(col("componentId"))
      .join(endpointIds, col("componentId") === col("endpoint"))
      .count()
    val isolatedNodes = scopeNodes
      .select(col("nodeId"))
      .join(endpointIds, col("nodeId") === col("endpoint"), "left_anti")
    val isolatedNotSingleton = isolatedNodes
      .join(
        membership.select(col("researcherId"), col("componentIsSingleton")),
        col("nodeId") === col("researcherId")
      )
      .filter(!col("componentIsSingleton"))
      .count()

    // Edge integrity. The edge table is one input shared by both scopes, so these two checks are
    // evaluated once, in the including-provisional pass, and reported as zero here for the other
    // scope; otherwise the same defect would be counted twice in the aggregate result.
    val provenanceInconsistent =
      if (resolvedOnlyScope) 0L else edgeProvenanceInconsistencies(graph)
    val endpointUnknown =
      if (resolvedOnlyScope) 0L else edgeEndpointDefects(graph, nodeTable)

    // Scope purity.
    val resolvedOnlyProvisionalMember =
      if (resolvedOnlyScope)
        membership.filter(col("identityStatus") === lit(IdentityStatus.Provisional)).count()
      else 0L
    val resolvedOnlyEdgeNotResolved =
      if (resolvedOnlyScope)
        scopeEdges.filter(col("identityProvenance") =!= lit(IdentityProvenance.Resolved)).count()
      else 0L

    // Counter cross-checks.
    val expectedResolvedNodes = tables.counters.resolvedResearcherNodes
    val expectedProvisionalNodes =
      if (resolvedOnlyScope) 0L else tables.counters.provisionalNodesCreated
    val expectedNodes =
      if (resolvedOnlyScope) tables.counters.resolvedResearcherNodes
      else tables.counters.researcherNodes
    val s1Mismatch = Vector(
      scope.counters.resolvedResearcherNodes -> expectedResolvedNodes,
      scope.counters.provisionalResearcherNodes -> expectedProvisionalNodes,
      scope.counters.researcherNodes -> expectedNodes
    ).count(entry => entry._1 != entry._2)
    val expectedEdges =
      if (resolvedOnlyScope) graph.counters.pairsEmittedResolvedOnly
      else graph.counters.pairsEmitted
    val s2Mismatch =
      if (scope.counters.distinctUndirectedEdges == expectedEdges) 0L else 1L
    val reconciliation = if (scope.counters.reconciles) 0L else 1L

    assemble(
      ScopeCheckNames,
      Vector(
        "component-row-count-mismatch" ->
          (if (componentRowCount == scope.counters.componentCount) 0L else 1L),
        "component-membership-row-count-mismatch" ->
          (if (membershipCount == nodeCount) 0L else 1L),
        "component-membership-row-missing" -> missingRows,
        "component-membership-row-unknown-node" -> unknownRows,
        "component-membership-row-duplicated" -> duplicatedRows,
        "component-identity-status-invalid" -> invalidStatus,
        "component-identity-status-node-mismatch" -> statusMismatch,
        "component-scope-mismatch" -> scopeMismatch,
        "component-window-mismatch" -> windowMismatch,
        "component-policy-version-mismatch" -> policyMismatch,
        "component-id-not-minimum-member" -> idNotMinimum,
        "component-size-mismatch" -> sizeMismatch,
        "component-member-count-mismatch" -> memberCountMismatch,
        "component-membership-size-disagrees" -> membershipSizeDisagrees,
        "component-provenance-sum-mismatch" -> provenanceSumMismatch,
        "component-size-sum-mismatch" -> sizeSumMismatch,
        "component-share-mismatch" -> shareMismatch,
        "component-singleton-with-edges" -> singletonWithEdges,
        "component-isolated-node-not-singleton" -> isolatedNotSingleton,
        "component-edge-inconsistent-provenance" -> provenanceInconsistent,
        "component-edge-endpoint-unknown" -> endpointUnknown,
        "component-resolved-only-provisional-member" -> resolvedOnlyProvisionalMember,
        "component-resolved-only-edge-not-resolved" -> resolvedOnlyEdgeNotResolved,
        "component-s1-node-count-mismatch" -> s1Mismatch.toLong,
        "component-s2-edge-count-mismatch" -> s2Mismatch,
        "component-counter-reconciliation-failure" -> reconciliation
      )
    )
  }

  /** The relationship between the two scopes that the build can enforce.
    *
    * `refinement` counts resolved-only components whose resolved members fall into more than one
    * including-provisional component. That would mean an edge of the full graph was ignored by the
    * resolved-only propagation, which cannot happen when resolved-only edges are a subset of the
    * full edge set. `labelOrder` counts resolved nodes whose resolved-only component id is
    * **smaller** than the including-provisional component id, which would contradict the subset
    * relation because a subset's minimum cannot be smaller than the superset's.
    *
    * The converse — that a full component restricted to resolved nodes is one resolved-only
    * component — is deliberately **not** checked: a provisional node with edges to two otherwise
    * separate resolved groups merges them, and the scopes are independent precisely so that this is
    * observed rather than hidden.
    */
  private def crossChecks(result: ConnectedComponents): Map[String, Long] = {
    val scopeSetMismatch =
      if (result.scopes.map(_.scope) == IdentityScope.values) 0L else 1L
    val resolvedMembers = result.resolvedOnly.membership.select(
      col("researcherId").as("resolvedResearcherId"),
      col("componentId").as("resolvedComponentId")
    )
    val includingMembers = result.includingProvisional.membership.select(
      col("researcherId").as("includingResearcherId"),
      col("componentId").as("includingComponentId")
    )
    val joined = resolvedMembers.join(
      includingMembers,
      col("resolvedResearcherId") === col("includingResearcherId")
    )
    val refinement = joined
      .groupBy(col("resolvedComponentId"))
      .agg(countDistinct(col("includingComponentId")).as("includingComponents"))
      .filter(col("includingComponents") > lit(1L))
      .count()
    val labelOrder =
      joined.filter(col("resolvedComponentId") < col("includingComponentId")).count()
    Map(
      "component-scope-set-mismatch" -> scopeSetMismatch,
      "component-scope-refinement-violation" -> refinement,
      "component-scope-label-order-violation" -> labelOrder
    )
  }

  /** Edges whose provenance label is not the value implied by their two endpoint statuses. */
  private def edgeProvenanceInconsistencies(graph: CoauthorshipGraph): Long = {
    val expected = IdentityProvenance.columnOf(
      col("researcherAStatus"),
      col("researcherBStatus")
    )
    graph.edges
      .filter(expected.isNull || col("identityProvenance") =!= expected)
      .count()
  }

  /** Edges whose endpoint is not a node, or whose stated endpoint status is not the node's. */
  private def edgeEndpointDefects(graph: CoauthorshipGraph, nodeTable: DataFrame): Long = {
    val known =
      nodeTable.select(col("nodeId").as("knownNodeId"), col("nodeStatus").as("knownNodeStatus"))
    val joinedA = graph.edges.join(known, col("researcherA") === col("knownNodeId"), "left")
    val defectA = joinedA
      .filter(col("knownNodeId").isNull || col("researcherAStatus") =!= col("knownNodeStatus"))
      .count()
    val joinedB = graph.edges.join(known, col("researcherB") === col("knownNodeId"), "left")
    val defectB = joinedB
      .filter(col("knownNodeId").isNull || col("researcherBStatus") =!= col("knownNodeStatus"))
      .count()
    defectA + defectB
  }

  private def windowMismatches(frame: DataFrame, scope: ScopeComponents): Long =
    frame
      .filter(
        col("windowStartYear") =!= lit(scope.window.startYear) ||
          col("windowEndYear") =!= lit(scope.window.endYear)
      )
      .count()

  /** `Σ column` over a frame, read with a bounded `take(1)` over a one-row aggregate. */
  private def measuredSum(frame: DataFrame, column: String): Long = {
    val result = frame.agg(sum(col(column)).as("total")).take(1)
    if (result.isEmpty) 0L
    else {
      result.head.get(0) match {
        case null => 0L
        case number: java.lang.Number => number.longValue()
        case other =>
          throw new IllegalStateException(
            "aggregate " + column + " is not numeric: " + other.getClass.getName
          )
      }
    }
  }

  /** Build a result and refuse to return one whose check set is not the declared closed set. */
  private def assemble(names: Vector[String], computed: Vector[(String, Long)]): Result = {
    val byName = computed.toMap
    val unnamed = byName.keySet.diff(names.toSet)
    if (unnamed.nonEmpty) {
      throw new IllegalStateException(
        "component checks without a declared name: " + unnamed.toVector.sorted.mkString(", ")
      )
    }
    val uncomputed = names.toSet.diff(byName.keySet)
    if (uncomputed.nonEmpty) {
      throw new IllegalStateException(
        "declared component checks that are never computed: " +
          uncomputed.toVector.sorted.mkString(", ")
      )
    }
    Result(names.map(name => name -> byName.getOrElse(name, 0L)))
  }
}
