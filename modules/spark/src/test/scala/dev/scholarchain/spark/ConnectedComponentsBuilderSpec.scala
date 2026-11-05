package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.components.ConnectedComponents
import dev.scholarchain.spark.components.ConnectedComponentsBuilder
import dev.scholarchain.spark.components.ComponentsInvariants
import dev.scholarchain.spark.components.ScopeComponents
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the connected components on a hand-checkable fixture.
  *
  * Every number asserted here is decidable by reading the scenario in
  * [[CoauthorshipFixture.createComponents]]: seven resolved researchers and one provisional node
  * over six works, two of which report the same resolved pair.
  *
  * The bounded read helper uses `take(64)`: the fixture has at most eight nodes, so 64 is a sample
  * bound, never a collection of a production component set.
  */
class ConnectedComponentsBuilderSpec extends SparkSuite {

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  private var components: ConnectedComponents = _

  private var widePartitionComponents: ConnectedComponents = _

  private var emptyTables: CanonicalTables = _

  private var emptyGraph: CoauthorshipGraph = _

  private var emptyComponents: ConnectedComponents = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createComponents("connected-components")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.ComponentsWindow)

    val graphConfig = CoauthorshipConfig(
      window = CoauthorshipFixture.ComponentsWindow,
      partitionCount = CoauthorshipFixture.ComponentsPartitionCount,
      evidenceWorkIdLimit = 4
    )
    graph = CoauthorshipGraphBuilder.build(session, tables, graphConfig)
    components = ConnectedComponentsBuilder.build(
      session,
      tables,
      graph,
      CoauthorshipFixture.ComponentsJobConfig
    )
    widePartitionComponents = ConnectedComponentsBuilder.build(
      session,
      tables,
      graph,
      CoauthorshipFixture.ComponentsWideJobConfig
    )

    val emptyRoots = CoauthorshipFixture.createEmpty("connected-components-empty")
    val emptyInputs =
      CanonicalInputs.fromExport(session, emptyRoots.phase4Export, emptyRoots.phase5Run)
    emptyTables =
      CanonicalTablesBuilder.build(session, emptyInputs, CoauthorshipFixture.ComponentsWindow)
    emptyGraph = CoauthorshipGraphBuilder.build(session, emptyTables, graphConfig)
    emptyComponents = ConnectedComponentsBuilder.build(
      session,
      emptyTables,
      emptyGraph,
      CoauthorshipFixture.ComponentsJobConfig
    )
  }

  // -------------------------------------------------------------------------
  // The scopes, exactly.
  // -------------------------------------------------------------------------

  test("the resolved-only scope has exact component ids, sizes and composition") {
    val resolved = components.resolvedOnly
    assertEquals(resolved.components.count(), 5L)
    assertEquals(
      componentsOf(resolved),
      Vector(
        (CoauthorshipFixture.CmpAA, 2L, 2L, 0L),
        (CoauthorshipFixture.CmpCC, 1L, 1L, 0L),
        (CoauthorshipFixture.CmpDD, 1L, 1L, 0L),
        (CoauthorshipFixture.CmpEE, 1L, 1L, 0L),
        (CoauthorshipFixture.CmpFF, 2L, 2L, 0L)
      )
    )
    assertEquals(resolved.counters.researcherNodes, 7L)
    assertEquals(resolved.counters.resolvedResearcherNodes, 7L)
    assertEquals(resolved.counters.provisionalResearcherNodes, 0L)
    assertEquals(resolved.counters.distinctUndirectedEdges, 2L)
    assertEquals(resolved.counters.edgeRowsExcludedByScope, 2L)
    assertEquals(resolved.counters.nodesWithEdges, 4L)
    assertEquals(resolved.counters.nodesWithoutEdges, 3L)
    assert(resolved.counters.reconciles, resolved.counters.render)
  }

  test("the including-provisional scope has exact component ids, sizes and composition") {
    val including = components.includingProvisional
    assertEquals(including.components.count(), 4L)
    assertEquals(
      componentsOf(including),
      Vector(
        (CoauthorshipFixture.CmpProvisional, 3L, 2L, 1L),
        (CoauthorshipFixture.CmpAA, 2L, 2L, 0L),
        (CoauthorshipFixture.CmpEE, 1L, 1L, 0L),
        (CoauthorshipFixture.CmpFF, 2L, 2L, 0L)
      )
    )
    assertEquals(including.counters.researcherNodes, 8L)
    assertEquals(including.counters.resolvedResearcherNodes, 7L)
    assertEquals(including.counters.provisionalResearcherNodes, 1L)
    assertEquals(including.counters.distinctUndirectedEdges, 4L)
    assertEquals(including.counters.edgeRowsExcludedByScope, 0L)
    assertEquals(including.counters.nodesWithEdges, 7L)
    assertEquals(including.counters.nodesWithoutEdges, 1L)
    assert(including.counters.reconciles, including.counters.render)
  }

  test("an isolated node is a singleton component in both scopes, not dropped") {
    val isolated = CoauthorshipFixture.CmpEE
    Vector(components.resolvedOnly, components.includingProvisional).foreach { scope =>
      val row = scope.membership.filter(col("researcherId") === isolated).take(1)
      assertEquals(row.length, 1, scope.scope + " dropped the isolated node")
      val membership = row.head
      assertEquals(membership.getAs[String]("componentId"), isolated)
      assertEquals(membership.getAs[Long]("componentSize"), 1L)
      assertEquals(membership.getAs[Boolean]("componentIsSingleton"), true)
      assertEquals(membership.getAs[Long]("componentResolvedMemberCount"), 1L)
      assertEquals(membership.getAs[Long]("componentProvisionalMemberCount"), 0L)
    }
    assertEquals(components.resolvedOnly.counters.singletonComponentCount, 3L)
    assertEquals(components.includingProvisional.counters.singletonComponentCount, 1L)
  }

  // -------------------------------------------------------------------------
  // The scopes are independent.
  // -------------------------------------------------------------------------

  test("a provisional bridge joins two resolved-only components in the including scope") {
    val resolved = components.resolvedOnly
    val including = components.includingProvisional
    val ccInResolved = componentIdOf(resolved, CoauthorshipFixture.CmpCC)
    val ddInResolved = componentIdOf(resolved, CoauthorshipFixture.CmpDD)
    val ccInIncluding = componentIdOf(including, CoauthorshipFixture.CmpCC)
    val ddInIncluding = componentIdOf(including, CoauthorshipFixture.CmpDD)

    // The scopes disagree: separate without the bridge, one component with it.
    assertEquals(ccInResolved, CoauthorshipFixture.CmpCC)
    assertEquals(ddInResolved, CoauthorshipFixture.CmpDD)
    assertEquals(ccInIncluding, ddInIncluding)
    // The component id is the smallest member id, and the provisional node is it.
    assertEquals(
      ccInIncluding,
      Vector(
        CoauthorshipFixture.CmpCC,
        CoauthorshipFixture.CmpProvisional,
        CoauthorshipFixture.CmpDD
      ).min
    )
    assertEquals(ccInIncluding, CoauthorshipFixture.CmpProvisional)
    // The size difference is the bridge itself, and the provisional node is a member of it.
    assertEquals(sizeOf(resolved, ccInResolved), 1L)
    assertEquals(sizeOf(resolved, ddInResolved), 1L)
    assertEquals(sizeOf(including, ccInIncluding), 3L)
    assertEquals(compositionOf(including, ccInIncluding), (3L, 2L, 1L))

    // The relationship that can be enforced holds; the equality relationship is the one that fails,
    // which is precisely why the scopes are computed separately.
    val report = ComponentsInvariants.check(components, tables, graph)
    assertEquals(report.violation("component-scope-refinement-violation"), Some(0L))
    assertEquals(report.violation("component-scope-label-order-violation"), Some(0L))
  }

  test("the node population is the full node table, not the resolved-only slice") {
    // The resolved-only slice is read here only to prove the difference; no production code reads it.
    assertEquals(tables.researcherNodes.count(), 8L)
    assertEquals(tables.researchers.count(), 7L)
    assertEquals(components.includingProvisional.membership.count(), 8L)
    assertEquals(components.resolvedOnly.membership.count(), 7L)
    val provisional = components.includingProvisional.membership
      .filter(col("researcherId") === CoauthorshipFixture.CmpProvisional)
      .take(1)
    assertEquals(provisional.length, 1)
    assertEquals(provisional.head.getAs[String]("identityStatus"), IdentityStatus.Provisional)
  }

  test("membership rows carry the node status and the component composition") {
    val bridge = components.includingProvisional.membership
      .filter(col("researcherId") === CoauthorshipFixture.CmpCC)
      .take(1)
      .head
    assertEquals(bridge.getAs[String]("identityStatus"), IdentityStatus.Resolved)
    assertEquals(bridge.getAs[String]("identityScope"), IdentityScope.IncludingProvisional)
    assertEquals(bridge.getAs[Long]("componentSize"), 3L)
    assertEquals(bridge.getAs[Long]("componentResolvedMemberCount"), 2L)
    assertEquals(bridge.getAs[Long]("componentProvisionalMemberCount"), 1L)
    assertEquals(bridge.getAs[Boolean]("componentIsSingleton"), false)

    val provisional = components.includingProvisional.membership
      .filter(col("researcherId") === CoauthorshipFixture.CmpProvisional)
      .take(1)
      .head
    assertEquals(provisional.getAs[String]("identityStatus"), IdentityStatus.Provisional)
    assertEquals(provisional.getAs[Long]("componentProvisionalMemberCount"), 1L)
  }

  // -------------------------------------------------------------------------
  // Duplicate edges.
  // -------------------------------------------------------------------------

  test("the same pair supplied by two works is one edge and does not change membership") {
    val pair = graph.edges
      .filter(
        col("researcherA") === CoauthorshipFixture.CmpAA &&
          col("researcherB") === CoauthorshipFixture.CmpBB
      )
      .take(1)
    assertEquals(pair.length, 1)
    assertEquals(pair.head.getAs[Long]("jointPublicationCount"), 2L)
    assertEquals(components.resolvedOnly.counters.distinctUndirectedEdges, 2L)
    assertEquals(
      componentIdOf(components.resolvedOnly, CoauthorshipFixture.CmpBB),
      CoauthorshipFixture.CmpAA
    )
    assertEquals(sizeOf(components.resolvedOnly, CoauthorshipFixture.CmpAA), 2L)
  }

  test("a literal duplicate edge row is counted and cannot change membership or size") {
    val duplicatedEdges = graph.edges.union(
      graph.edges.filter(
        col("researcherA") === CoauthorshipFixture.CmpAA &&
          col("researcherB") === CoauthorshipFixture.CmpBB
      )
    )
    val duplicatedGraph = CoauthorshipGraph(graph.window, duplicatedEdges, graph.counters)
    val duplicated = ConnectedComponentsBuilder.build(
      session,
      tables,
      duplicatedGraph,
      CoauthorshipFixture.ComponentsJobConfig
    )

    assertEquals(duplicated.includingProvisional.counters.edgeRowsInScope, 5L)
    assertEquals(duplicated.includingProvisional.counters.distinctUndirectedEdges, 4L)
    assertEquals(duplicated.includingProvisional.counters.edgeRowsDuplicate, 1L)
    assertEquals(duplicated.includingProvisional.counters.edgeRowsSelfLoop, 0L)
    assert(
      duplicated.includingProvisional.counters.reconciles,
      duplicated.includingProvisional.counters.render
    )
    assertEquals(
      membershipOf(duplicated.includingProvisional),
      membershipOf(components.includingProvisional)
    )
    assertEquals(
      componentsOf(duplicated.includingProvisional),
      componentsOf(components.includingProvisional)
    )
    assertEquals(componentsOf(duplicated.resolvedOnly), componentsOf(components.resolvedOnly))
  }

  // -------------------------------------------------------------------------
  // Empty graph.
  // -------------------------------------------------------------------------

  test("an empty graph yields zero components and defined counters, and does not crash") {
    Vector(emptyComponents.resolvedOnly, emptyComponents.includingProvisional).foreach { scope =>
      assertEquals(scope.membership.count(), 0L)
      assertEquals(scope.components.count(), 0L)
      assertEquals(scope.counters.researcherNodes, 0L)
      assertEquals(scope.counters.componentCount, 0L)
      assertEquals(scope.counters.singletonComponentCount, 0L)
      assertEquals(scope.counters.nonSingletonComponentCount, 0L)
      assertEquals(scope.counters.largestComponentSize, 0L)
      assertEquals(scope.counters.distinctUndirectedEdges, 0L)
      assertEquals(scope.largestComponentId, Option.empty[String])
      assertEquals(scope.largestComponentFraction, 0.0)
      assertEquals(scope.counters.iterations, 1)
      assert(scope.counters.reconciles, scope.counters.render)
    }
    val block = emptyComponents.coverage.take(1).head
    assertEquals(block.getAs[Long]("researcherNodes"), 0L)
    assertEquals(block.getAs[Long]("resolvedOnlyComponents"), 0L)
    assertEquals(block.getAs[Long]("includingProvisionalComponents"), 0L)
    assertEquals(ComponentsInvariants.check(emptyComponents, emptyTables, emptyGraph).ok, true)
  }

  // -------------------------------------------------------------------------
  // Determinism, ordering and layout.
  // -------------------------------------------------------------------------

  test("two builds with different partition counts produce the same ids and membership") {
    assertEquals(
      widePartitionComponents.includingProvisional.counters.requestedPartitionCount,
      CoauthorshipFixture.ComponentsWidePartitionCount
    )
    assert(
      widePartitionComponents.includingProvisional.membership.rdd.getNumPartitions <=
        CoauthorshipFixture.ComponentsWidePartitionCount
    )
    Vector(
      (components.includingProvisional, widePartitionComponents.includingProvisional),
      (components.resolvedOnly, widePartitionComponents.resolvedOnly)
    ).foreach { case (narrow, wide) =>
      assertEquals(membershipOf(wide), membershipOf(narrow))
      assertEquals(componentsOf(wide), componentsOf(narrow))
      assertEquals(wide.counters.iterations, narrow.counters.iterations)
      assertEquals(wide.largestComponentId, narrow.largestComponentId)
      assertEquals(wide.largestComponentFraction, narrow.largestComponentFraction)
    }
  }

  test("rows are globally ordered and the configured partition count is recorded") {
    Vector(components.resolvedOnly, components.includingProvisional).foreach { scope =>
      val membershipIds = membershipOf(scope).map(row => row._1)
      assertEquals(membershipIds, membershipIds.sorted)
      val componentIds = componentsOf(scope).map(row => row._1)
      assertEquals(componentIds, componentIds.sorted)
      assertEquals(
        scope.counters.requestedPartitionCount,
        CoauthorshipFixture.ComponentsPartitionCount
      )
      assert(
        scope.membership.rdd.getNumPartitions >= 1 &&
          scope.membership.rdd.getNumPartitions <= CoauthorshipFixture.ComponentsPartitionCount
      )
      assert(
        scope.components.rdd.getNumPartitions >= 1 &&
          scope.components.rdd.getNumPartitions <= CoauthorshipFixture.ComponentsPartitionCount
      )
      assertEquals(scope.counters.outputPartitionCount, scope.membership.rdd.getNumPartitions)
      assertEquals(
        scope.counters.componentsOutputPartitionCount,
        scope.components.rdd.getNumPartitions
      )
    }
  }

  test("the largest component and its share are deterministic, ties broken by smallest id") {
    assertEquals(components.resolvedOnly.largestComponentId, Option(CoauthorshipFixture.CmpAA))
    assertEqualsDouble(components.resolvedOnly.largestComponentFraction, 0.285714, 1.0e-9)
    assertEquals(
      components.includingProvisional.largestComponentId,
      Option(CoauthorshipFixture.CmpProvisional)
    )
    assertEqualsDouble(components.includingProvisional.largestComponentFraction, 0.375, 1.0e-9)
    val shares = components.includingProvisional.components
      .select("componentNodeShare")
      .take(SampleLimit)
      .map(row => row.getDouble(0))
      .toVector
    assertEqualsDouble(shares.sum, 1.0, 1.0e-6)
  }

  // -------------------------------------------------------------------------
  // Invariants fire.
  // -------------------------------------------------------------------------

  test("a corrupted component size makes the invariants fire") {
    val corrupted = components.includingProvisional.components
      .withColumn("componentSize", col("componentSize") + lit(1L))
    val report = ComponentsInvariants.checkScope(
      components.includingProvisional.copy(components = corrupted),
      tables,
      graph
    )
    assertEquals(report.ok, false)
    assert(report.violation("component-member-count-mismatch").exists(_ > 0L), report.render)
    assertEquals(report.violation("component-size-sum-mismatch"), Some(1L))
    // The control check stays silent: only the size was corrupted, not the id or the membership.
    assertEquals(report.violation("component-id-not-minimum-member"), Some(0L))
    assertEquals(report.violation("component-membership-row-duplicated"), Some(0L))
  }

  test("a component id that is not a member id makes the invariants fire") {
    val renamed = components.includingProvisional.components.withColumn(
      "componentId",
      when(
        col("componentId") === CoauthorshipFixture.CmpEE,
        lit("sch1:components-identity-00")
      ).otherwise(col("componentId"))
    )
    val report = ComponentsInvariants.checkScope(
      components.includingProvisional.copy(components = renamed),
      tables,
      graph
    )
    assertEquals(report.ok, false)
    assert(report.violation("component-id-not-minimum-member").exists(_ > 0L), report.render)
  }

  test("a corrupted counter breaks reconciliation and is refused loudly") {
    val counters = components.includingProvisional.counters
    assert(counters.reconciles, counters.render)
    val broken = counters.copy(componentCount = counters.componentCount + 1L)
    assertEquals(broken.reconciles, false)
    assert(
      broken.reconciliationFailures.exists(_.contains("components = singleton")),
      broken.reconciliationFailures.toString
    )
    val error = intercept[IllegalStateException](broken.requireReconciled())
    assert(error.getMessage.contains("do not reconcile"), error.getMessage)
  }

  test("the full invariant pass is clean on the fixture") {
    val report = ComponentsInvariants.check(components, tables, graph)
    assertEquals(report.violations.length, ComponentsInvariants.CheckNames.length)
    assertEquals(report.ok, true, report.render)
    val silent = ComponentsInvariants.CheckNames.filter(name => report.violation(name).contains(0L))
    assertEquals(silent, ComponentsInvariants.CheckNames)
  }

  // -------------------------------------------------------------------------
  // Coverage, naming and configuration.
  // -------------------------------------------------------------------------

  test("the coverage block carries the recorded figures, both scopes and the caveat") {
    assertEquals(components.coverage.count(), 1L)
    val block = components.coverage.take(1).head
    val figures = CoauthorshipFixture.ComponentsCoverageFigures
    assertEquals(block.getAs[String]("coverageSource"), figures.source)
    assertEquals(block.getAs[Long]("decidedPairRows"), figures.decidedPairRows)
    assertEquals(block.getAs[Long]("authorCandidatePairs"), figures.authorCandidatePairs)
    assertEquals(block.getAs[Long]("workCandidatePairs"), figures.workCandidatePairs)
    assertEquals(block.getAs[Long]("acceptedAuthorPairs"), figures.acceptedAuthorPairs)
    assertEquals(block.getAs[Long]("conflictedAuthorPairs"), figures.conflictedAuthorPairs)
    assertEquals(block.getAs[Long]("unresolvedAuthorPairs"), figures.unresolvedAuthorPairs)
    assertEquals(block.getAs[Double]("recordedAcceptedSharePercent"), 50.0)
    assertEquals(block.getAs[Long]("resolvedResearcherNodes"), 7L)
    assertEquals(block.getAs[Long]("provisionalResearcherNodes"), 1L)
    assertEquals(block.getAs[Long]("researcherNodes"), 8L)
    assertEquals(block.getAs[Long]("resolvedOnlyComponents"), 5L)
    assertEquals(block.getAs[Long]("includingProvisionalComponents"), 4L)
    assertEquals(block.getAs[Long]("resolvedOnlySingletonComponents"), 3L)
    assertEquals(block.getAs[Long]("includingProvisionalSingletonComponents"), 1L)
    val caveat = block.getAs[String]("caveat")
    assert(caveat.contains("disputed mention"), caveat)
    assert(caveat.contains("not an independently verified distinct researcher"), caveat)
    assert(caveat.contains("not a real-world research community"), caveat)
    assert(caveat.contains("not a matcher-quality measure"), caveat)
    assert(
      caveat.contains(figures.acceptedAuthorPairs.toString + " accepted"),
      "the run's recorded coverage figures are quoted verbatim: " + caveat
    )
  }

  test("the table names carry the window and the scope") {
    assertEquals(
      components.resolvedOnly.membershipTableName,
      "component-membership_w2000-2026_resolved-only"
    )
    assertEquals(
      components.includingProvisional.componentsTableName,
      "connected-components_w2000-2026_including-provisional"
    )
    assertEquals(components.coverageTableName, "connected-components-coverage_w2000-2026")
    assertEquals(components.scope(IdentityScope.ResolvedOnly), components.resolvedOnly)
    assertEquals(
      components.scope(IdentityScope.IncludingProvisional),
      components.includingProvisional
    )
    intercept[IllegalArgumentException](components.scope("all"))
  }

  test("an unusable configuration is refused before any job runs") {
    val valid = CoauthorshipFixture.ComponentsJobConfig
    assert(valid.problems.isEmpty, valid.problems.mkString("; "))
    assert(valid.copy(partitionCount = 0).problems.exists(_.contains("partition count")))
    assert(valid.copy(maxIterations = 0).problems.exists(_.contains("iteration limit")))
    assert(
      valid.copy(checkpointDirectory = "  ").problems.exists(_.contains("checkpoint directory"))
    )
    val blankCheckpoint = intercept[IllegalArgumentException] {
      ConnectedComponentsBuilder.build(
        session,
        tables,
        graph,
        valid.copy(checkpointDirectory = "  ")
      )
    }
    assert(blankCheckpoint.getMessage.contains("checkpoint directory"), blankCheckpoint.getMessage)
    val wrongWindow = intercept[IllegalArgumentException] {
      ConnectedComponentsBuilder.build(
        session,
        tables,
        graph,
        valid.copy(window = GraphWindow(1990, 1999))
      )
    }
    assert(wrongWindow.getMessage.contains("window"), wrongWindow.getMessage)
  }

  // -------------------------------------------------------------------------
  // Bounded read helpers.
  // -------------------------------------------------------------------------

  /** One row per component, in the table's global order, read with a bounded `take(64)`. */
  private def componentsOf(scope: ScopeComponents): Vector[(String, Long, Long, Long)] =
    scope.components
      .select("componentId", "componentSize", "resolvedMemberCount", "provisionalMemberCount")
      .take(SampleLimit)
      .map { row =>
        (row.getString(0), row.getLong(1), row.getLong(2), row.getLong(3))
      }
      .toVector

  /** One row per node, in the table's global order, read with a bounded `take(64)`. */
  private def membershipOf(scope: ScopeComponents): Vector[(String, String, String, String, Long)] =
    scope.membership
      .select("researcherId", "identityScope", "identityStatus", "componentId", "componentSize")
      .take(SampleLimit)
      .map { row =>
        (row.getString(0), row.getString(1), row.getString(2), row.getString(3), row.getLong(4))
      }
      .toVector

  private def componentIdOf(scope: ScopeComponents, researcherId: String): String =
    scope.membership
      .filter(col("researcherId") === researcherId)
      .select(col("componentId"))
      .take(1)
      .head
      .getString(0)

  private def sizeOf(scope: ScopeComponents, componentId: String): Long =
    scope.components
      .filter(col("componentId") === componentId)
      .select(col("componentSize"))
      .take(1)
      .head
      .getLong(0)

  private def compositionOf(
      scope: ScopeComponents,
      componentId: String
  ): (Long, Long, Long) = {
    val row = scope.components
      .filter(col("componentId") === componentId)
      .select("componentSize", "resolvedMemberCount", "provisionalMemberCount")
      .take(1)
      .head
    (row.getLong(0), row.getLong(1), row.getLong(2))
  }
}
