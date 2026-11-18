package dev.scholarchain.spark

import org.apache.spark.sql.Row
import org.apache.spark.sql.functions.array
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.components.ConnectedComponents
import dev.scholarchain.spark.components.ConnectedComponentsBuilder
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.paths.BoundedPathSearch
import dev.scholarchain.spark.paths.ComponentDiameterEstimate
import dev.scholarchain.spark.paths.PathInvariants
import dev.scholarchain.spark.paths.PathOutcome
import dev.scholarchain.spark.paths.PathOutcomes
import dev.scholarchain.spark.paths.PathQueries
import dev.scholarchain.spark.paths.PathQueryBuilder
import dev.scholarchain.spark.paths.PathQueryResult
import dev.scholarchain.spark.paths.ScopedPaths
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the bounded path queries on a hand-checkable fixture.
  *
  * Every number asserted here is decidable by reading [[CoauthorshipFixture.createPaths]]:
  *
  *   - the diamond `d1-d2-d4`, `d1-d3-d4` plus the redundant `d2-d3` edge: `d1 -> d4` has exactly
  *     two shortest paths of length 2, and the tie-break rule must choose `[d1, d2, d4]`;
  *   - the chain `c1-c2-c3-c4`: `c1 -> c4` is length 3 and the path is the chain;
  *   - `q1` and `q2`: separate components in `resolved-only`, joined through `prov(Pat)` in
  *     `including-provisional`;
  *   - `zz`: an isolated node with no edge at all.
  *
  * The bounded read helpers use `take(64)`: the fixture has at most thirteen nodes, so 64 is a
  * sample bound, never a collection of a production path set.
  */
class BoundedPathSearchSpec extends SparkSuite {

  /** Harness budget only. No assertion, fixture or expected value changes here.
    *
    * MUnit's inherited default is 30 seconds per test, but the first test in this suite pays the
    * SparkSession startup and the fixture construction in `beforeAll`, and the suite measures
    * roughly 198-282 seconds for its 30 tests. On 2026-11-14 the repository gate, running under
    * parallel load, recorded a 37.239 second timeout on a test that passes in isolation, while no
    * assertion was ever shown to fail. 180 seconds is comfortably above the measured cost without
    * displacing the bound to a different suite.
    */
  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(180, scala.concurrent.duration.SECONDS)

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  private var components: ConnectedComponents = _

  private var including: PathQueryResult = _

  private var resolved: PathQueryResult = _

  private var widePartition: PathQueryResult = _

  /** Every scenario below answers the **same** pair set in both scopes, which is what proves the
    * scopes are not mixed.
    */
  private val pairSpecs: Seq[(String, String, String)] = Seq(
    ("d1-d4", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD4),
    ("d1-d2", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2),
    ("c1-c4", CoauthorshipFixture.PathC1, CoauthorshipFixture.PathC4),
    ("c1-c3", CoauthorshipFixture.PathC1, CoauthorshipFixture.PathC3),
    ("d4-d1", CoauthorshipFixture.PathD4, CoauthorshipFixture.PathD1),
    ("q1-q2", CoauthorshipFixture.PathQ1, CoauthorshipFixture.PathQ2),
    ("c1-d1", CoauthorshipFixture.PathC1, CoauthorshipFixture.PathD1),
    ("zz-self", CoauthorshipFixture.PathZZ, CoauthorshipFixture.PathZZ),
    ("d1-self", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD1),
    ("missing", "sch1:paths-identity-does-not-exist", CoauthorshipFixture.PathD1),
    ("missing-both", "sch1:absent-a", "sch1:absent-b")
  )

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createPaths("bounded-paths")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.PathsWindow)

    val graphConfig = CoauthorshipConfig(
      window = CoauthorshipFixture.PathsWindow,
      partitionCount = CoauthorshipFixture.PathsPartitionCount,
      evidenceWorkIdLimit = 4
    )
    graph = CoauthorshipGraphBuilder.build(session, tables, graphConfig)
    components = ConnectedComponentsBuilder.build(
      session,
      tables,
      graph,
      CoauthorshipFixture.pathsComponentsConfig
    )

    val includingConfig = CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
    including = PathQueryBuilder.build(
      session,
      tables,
      graph,
      components,
      PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, pairSpecs),
      includingConfig
    )

    val resolvedConfig = includingConfig.copy(scope = IdentityScope.ResolvedOnly)
    resolved = PathQueryBuilder.build(
      session,
      tables,
      graph,
      components,
      PathQueries.fromPairs(session, IdentityScope.ResolvedOnly, pairSpecs),
      resolvedConfig
    )

    widePartition = PathQueryBuilder.build(
      session,
      tables,
      graph,
      components,
      PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, pairSpecs),
      CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsWidePartitionCount)
    )
  }

  // -------------------------------------------------------------------------
  // Single edge and chain.
  // -------------------------------------------------------------------------

  test("a single coauthorship edge is distance 1 with the exact two-node path") {
    assertPath(
      including,
      "d1-d2",
      1,
      Vector(CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2)
    )
  }

  test("a chain of length 3 reports the exact distance and the exact path") {
    assertPath(
      including,
      "c1-c4",
      3,
      Vector(
        CoauthorshipFixture.PathC1,
        CoauthorshipFixture.PathC2,
        CoauthorshipFixture.PathC3,
        CoauthorshipFixture.PathC4
      )
    )
  }

  test("an intermediate distance inside the chain is exact") {
    assertPath(
      including,
      "c1-c3",
      2,
      Vector(CoauthorshipFixture.PathC1, CoauthorshipFixture.PathC2, CoauthorshipFixture.PathC3)
    )
  }

  test("the path is symmetric: the reverse query returns the reversed sequence") {
    val forward = row(including, "d1-d4")
    val backward = row(including, "d4-d1")
    assertEquals(backward.getAs[String]("outcome"), PathOutcome.Found)
    assertEquals(backward.getAs[Int]("pathLength"), forward.getAs[Int]("pathLength"))
    assertEquals(pathOf(backward).reverse, pathOf(forward))
  }

  // -------------------------------------------------------------------------
  // Multiple equal-length shortest paths and the tie-break rule.
  // -------------------------------------------------------------------------

  test(
    "among two equal-length shortest paths the lexicographically smallest sequence is returned"
  ) {
    // Fixture: d1-d2-d4 (W1, W4) and d1-d3-d4 (W2, W5), both length 2. The redundant d2-d3 edge of
    // W3 shortens neither route. "sch1:paths-identity-d2" < "sch1:paths-identity-d3", so the rule
    // selects [d1, d2, d4].
    val expected = Vector(
      CoauthorshipFixture.PathD1,
      CoauthorshipFixture.PathD2,
      CoauthorshipFixture.PathD4
    )
    assertPath(including, "d1-d4", 2, expected)

    // Prove the tie is real, not vacuous: both routes exist in the edge table.
    val orderedEdges = graph.edges
      .select(col("researcherA"), col("researcherB"))
      .take(SampleLimit)
      .map(row => (row.getString(0), row.getString(1)))
      .toSet
    assert(containsEdge(orderedEdges, CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2))
    assert(containsEdge(orderedEdges, CoauthorshipFixture.PathD2, CoauthorshipFixture.PathD4))
    assert(containsEdge(orderedEdges, CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD3))
    assert(containsEdge(orderedEdges, CoauthorshipFixture.PathD3, CoauthorshipFixture.PathD4))
    // ... and the losing route is not returned.
    assert(
      !pathOf(row(including, "d1-d4")).contains(CoauthorshipFixture.PathD3),
      "the tie-break must exclude the lexicographically larger route"
    )
  }

  test("the tie-break result is identical under a different partition count") {
    val narrow = row(including, "d1-d4")
    val wide = row(widePartition, "d1-d4")
    assertEquals(wide.getAs[String]("outcome"), narrow.getAs[String]("outcome"))
    assertEquals(wide.getAs[Int]("pathLength"), narrow.getAs[Int]("pathLength"))
    assertEquals(pathOf(wide), pathOf(narrow))
    assertEquals(
      pathOf(wide),
      Vector(CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2, CoauthorshipFixture.PathD4)
    )
    assertEquals(
      widePartition.scope(IdentityScope.IncludingProvisional).counters.partitionCount,
      CoauthorshipFixture.PathsWidePartitionCount
    )
    assertEquals(narrow.getAs[String]("policyVersion"), PathQueryBuilder.PolicyVersion)
  }

  test("two builds with different partition counts produce identical results") {
    assertEquals(orderedResults(including), orderedResults(widePartition))
  }

  // -------------------------------------------------------------------------
  // Disconnected, isolated and unknown endpoints.
  // -------------------------------------------------------------------------

  test("two nodes in different components are UNREACHABLE and carry no path") {
    val unreachable = row(including, "c1-d1")
    assertEquals(unreachable.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(unreachable.getAs[Any]("pathLength"), null)
    assertEquals(unreachable.getAs[Any]("path"), null)
    assert(!unreachable.getAs[Boolean]("depthLimitReached"))
  }

  test(
    "an isolated node as source and as target: SELF is reachable, a cross query is UNREACHABLE"
  ) {
    val self = row(including, "zz-self")
    assertEquals(self.getAs[String]("outcome"), PathOutcome.Self)
    assertEquals(self.getAs[Int]("pathLength"), 0)
    assertEquals(pathOf(self), Vector(CoauthorshipFixture.PathZZ))

    // The isolated node against a connected node: UNREACHABLE, not UNKNOWN_ENDPOINT, because the
    // node IS in the population.
    val isolatedPairs = Vector(
      ("zz->d1", CoauthorshipFixture.PathZZ, CoauthorshipFixture.PathD1),
      ("d1->zz", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathZZ)
    )
    val scope = PathQueryBuilder
      .build(
        session,
        tables,
        graph,
        components,
        PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, isolatedPairs),
        CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
      )
      .scope(IdentityScope.IncludingProvisional)
    isolatedPairs.foreach { case (key, _, _) =>
      val r = row(scope, key)
      assertEquals(r.getAs[String]("outcome"), PathOutcome.Unreachable, key)
      assertEquals(r.getAs[Any]("path"), null, key)
    }
  }

  test("a non-existent endpoint is UNKNOWN_ENDPOINT in both scopes") {
    Vector(including, resolved).foreach { result =>
      val scope = result.scoped.head
      val one = row(scope, "missing")
      assertEquals(one.getAs[String]("outcome"), PathOutcome.UnknownEndpoint, scope.scope)
      assertEquals(one.getAs[Any]("path"), null, scope.scope)
      val two = row(scope, "missing-both")
      assertEquals(two.getAs[String]("outcome"), PathOutcome.UnknownEndpoint, scope.scope)
    }
  }

  test("the closed outcome set is exhaustive and no submitted pair is dropped") {
    Vector(including, resolved).foreach { result =>
      val scope = result.scoped.head
      val rows = allRows(scope)
      assertEquals(rows.length, pairSpecs.length, scope.scope)
      assertEquals(rows.map(_.getAs[String]("queryKey")).toSet, pairSpecs.map(_._1).toSet)
      rows.foreach { r =>
        assert(
          PathOutcomes.isDefined(r.getAs[String]("outcome")),
          "outcome outside the closed set: " + r.getAs[String]("outcome")
        )
      }
      assertEquals(scope.counters.queriesAnswered, pairSpecs.length.toLong)
      assertEquals(scope.counters.queriesSubmitted, pairSpecs.length.toLong)
      assert(scope.counters.reconciles, scope.counters.render)
    }
    // Every annotated outcome value appears at least once across the two scopes.
    val observed = Vector(including, resolved)
      .flatMap(result => allRows(result.scoped.head))
      .map(_.getAs[String]("outcome"))
      .toSet
    assertEquals(
      observed,
      Set(PathOutcome.Found, PathOutcome.Self, PathOutcome.Unreachable, PathOutcome.UnknownEndpoint)
    )
  }

  // -------------------------------------------------------------------------
  // Scope separation — the test that proves the scopes are not mixed.
  // -------------------------------------------------------------------------

  test(
    "a path that exists only through a provisional node is FOUND including-provisional and UNREACHABLE resolved-only"
  ) {
    val includingRow = row(including.scope(IdentityScope.IncludingProvisional), "q1-q2")
    assertEquals(includingRow.getAs[String]("outcome"), PathOutcome.Found)
    assertEquals(includingRow.getAs[Int]("pathLength"), 2)
    assertEquals(
      pathOf(includingRow),
      Vector(
        CoauthorshipFixture.PathQ1,
        CoauthorshipFixture.PathBridge,
        CoauthorshipFixture.PathQ2
      )
    )
    assert(
      pathOf(includingRow).contains(CoauthorshipFixture.PathBridge),
      "the provisional node must be named in the path"
    )
    assert(includingRow.getAs[Boolean]("pathProvisionallyConnected"))
    assertEquals(includingRow.getAs[Int]("pathProvisionalNodeCount"), 1)
    assertEquals(includingRow.getAs[Int]("pathResolvedNodeCount"), 2)

    val resolvedRow = row(resolved.scope(IdentityScope.ResolvedOnly), "q1-q2")
    assertEquals(resolvedRow.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(resolvedRow.getAs[Any]("path"), null)
    assertEquals(resolvedRow.getAs[Int]("pathProvisionalNodeCount"), 0)
  }

  test("the resolved-only scope never names a provisional node and counts no provisional path") {
    val scope = resolved.scope(IdentityScope.ResolvedOnly)
    assertEquals(scope.counters.provisionalPathCount, 0L)
    val allPathNodes = allRows(scope).flatMap(pathOf)
    assert(!allPathNodes.contains(CoauthorshipFixture.PathBridge), allPathNodes.mkString(", "))
    assert(scope.counters.reconciles, scope.counters.render)
  }

  test("the including-provisional build labels every path that visits a provisional node") {
    val scope = including.scope(IdentityScope.IncludingProvisional)
    assertEquals(scope.counters.provisionalPathCount, 1L)
    val flagged = allRows(scope).filter(_.getAs[Boolean]("pathProvisionallyConnected"))
    assertEquals(flagged.map(_.getAs[String]("queryKey")).toSet, Set("q1-q2"))
  }

  // -------------------------------------------------------------------------
  // Diameter estimate.
  // -------------------------------------------------------------------------

  test("the diameter estimate is a per-component sample, exact where it is exhaustive") {
    val scope = including.scope(IdentityScope.IncludingProvisional)
    val diameters = scope.diameters.take(SampleLimit)
    assert(diameters.nonEmpty, "the estimate must produce rows when sampling is enabled")
    diameters.foreach { d =>
      assertEquals(d.getAs[String]("identityScope"), IdentityScope.IncludingProvisional)
      assertEquals(d.getAs[Int]("sampleSizeRequested"), CoauthorshipFixture.PathsDiameterSampleSize)
      assertEquals(d.getAs[Long]("sampleSeed"), CoauthorshipFixture.PathsDiameterSeed)
      assert(d.getAs[Long]("sampleSizeUsed") <= d.getAs[Long]("componentSize"))
      assertEquals(
        d.getAs[Boolean]("exhaustive"),
        d.getAs[Long]("sampleSizeUsed") >= d.getAs[Long]("componentSize")
      )
      assert(d.getAs[Int]("diameterEstimate") <= d.getAs[Long]("componentSize") - 1L)
      assert(!d.getAs[Boolean]("depthLimitReached"))
    }
    val isolated = diameters.find(_.getAs[String]("componentId") == CoauthorshipFixture.PathZZ)
    assert(isolated.nonEmpty, "the isolated node must be an estimated component")
    assertEquals(isolated.get.getAs[Long]("componentSize"), 1L)
    assertEquals(isolated.get.getAs[Int]("diameterEstimate"), 0)
    assertEquals(isolated.get.getAs[Boolean]("exhaustive"), true)
    assertEquals(scope.counters.diameterComponentsEstimated, diameters.length.toLong)
    assert(scope.counters.diameterEstimatedComponents > 0L, scope.counters.render)
  }

  test("disabling the diameter estimate yields an empty table and says so") {
    val config =
      CoauthorshipFixture
        .pathsConfig(CoauthorshipFixture.PathsPartitionCount)
        .copy(
          diameterSampleSize = 0
        )
    val scope = PathQueryBuilder
      .build(
        session,
        tables,
        graph,
        components,
        PathQueries
          .fromPairs(
            session,
            IdentityScope.IncludingProvisional,
            Seq(("d1-d2", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2))
          ),
        config
      )
      .scope(IdentityScope.IncludingProvisional)
    assertEquals(scope.diameters.count(), 0L)
    assertEquals(scope.counters.diameterSampleSize, 0)
    assertEquals(scope.counters.diameterComponentsEstimated, 0L)
    val block = scope.coverage.take(1).head
    assert(
      block.getAs[String]("caveat").contains("disabled in this run"),
      block.getAs[String]("caveat")
    )
  }

  test("the diameter sample selection is deterministic for a fixed seed") {
    val membership = components.scope(IdentityScope.IncludingProvisional).membership
    val first = ComponentDiameterEstimate.sampleQueries(
      session,
      membership,
      CoauthorshipFixture.PathsDiameterSampleSize,
      CoauthorshipFixture.PathsDiameterSeed
    )
    val second = ComponentDiameterEstimate.sampleQueries(
      session,
      membership,
      CoauthorshipFixture.PathsDiameterSampleSize,
      CoauthorshipFixture.PathsDiameterSeed
    )
    assertEquals(sampleRows(first), sampleRows(second))
    val sampled = sampleRows(first)
    val perComponent = sampled.groupBy(entry => entry._1)
    perComponent.foreach { case (componentId, entries) =>
      val size = membership.filter(col("componentId") === componentId).count()
      assertEquals(
        entries.size.toLong,
        math.min(CoauthorshipFixture.PathsDiameterSampleSize.toLong, size)
      )
    }
  }

  // -------------------------------------------------------------------------
  // Empty graph.
  // -------------------------------------------------------------------------

  test("an empty graph yields zero results with defined counters and no crash") {
    val emptyRoots = CoauthorshipFixture.createEmpty("bounded-paths-empty")
    val emptyInputs =
      CanonicalInputs.fromExport(session, emptyRoots.phase4Export, emptyRoots.phase5Run)
    val emptyTables =
      CanonicalTablesBuilder.build(session, emptyInputs, CoauthorshipFixture.PathsWindow)
    val emptyGraph = CoauthorshipGraphBuilder.build(
      session,
      emptyTables,
      CoauthorshipConfig(CoauthorshipFixture.PathsWindow, 2, 4)
    )
    val emptyComponents = ConnectedComponentsBuilder.build(
      session,
      emptyTables,
      emptyGraph,
      CoauthorshipFixture.pathsComponentsConfig
    )
    val emptyPairs = Seq(("none", "sch1:absent-a", "sch1:absent-b"))
    val scope = PathQueryBuilder
      .build(
        session,
        emptyTables,
        emptyGraph,
        emptyComponents,
        PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, emptyPairs),
        CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
      )
      .scope(IdentityScope.IncludingProvisional)

    assertEquals(scope.results.count(), 1L)
    assertEquals(scope.counters.unknownEndpointCount, 1L)
    assertEquals(scope.counters.foundCount, 0L)
    assertEquals(scope.counters.nodesInScope, 0L)
    assertEquals(scope.counters.adjacencyRows, 0L)
    assertEquals(scope.counters.diameterComponentsEstimated, 0L)
    assertEquals(scope.diameters.count(), 0L)
    assert(scope.counters.reconciles, scope.counters.render)
    val block = scope.coverage.take(1).head
    assertEquals(block.getAs[Long]("researcherNodes"), 0L)
    assertEquals(block.getAs[Long]("unknownEndpointCount"), 1L)
    val emptySubmitted = PathQueries
      .fromPairs(session, IdentityScope.IncludingProvisional, emptyPairs)
      .pairs
    val report = PathInvariants.check(scope, emptyTables, emptyGraph, emptySubmitted)
    assertEquals(report.ok, true, report.render)
  }

  // -------------------------------------------------------------------------
  // Invariants and configuration.
  // -------------------------------------------------------------------------

  test("the full invariant pass is clean on the fixture in both scopes") {
    Vector(including, resolved).foreach { result =>
      val scope = result.scoped.head
      val report = PathInvariants.check(scope, tables, graph, submittedQueries(scope.scope))
      assertEquals(report.violations.length, PathInvariants.CheckNames.length)
      assertEquals(report.ok, true, scope.scope + ": " + report.render)
    }
  }

  test("an outcome outside the closed set makes the invariants fire") {
    val scope = including.scope(IdentityScope.IncludingProvisional)
    val corrupted = scope.results.withColumn(
      "outcome",
      when(col("queryKey") === "d1-d2", lit("MAYBE")).otherwise(col("outcome"))
    )
    val report = PathInvariants.check(
      scope.copy(results = corrupted),
      tables,
      graph,
      submittedQueries(scope.scope)
    )
    assertEquals(report.ok, false)
    assert(report.violation("path-outcome-invalid").exists(_ > 0L), report.render)
    // The control check stays silent: only the outcome label was corrupted.
    assertEquals(report.violation("path-self-shape-mismatch"), Some(0L))
  }

  test("a path attached to a refusal makes the invariants fire") {
    val scope = including.scope(IdentityScope.IncludingProvisional)
    val corrupted = scope.results.withColumn(
      "path",
      when(col("queryKey") === "missing", array(lit(CoauthorshipFixture.PathD1)))
        .otherwise(col("path"))
    )
    val report = PathInvariants.check(
      scope.copy(results = corrupted),
      tables,
      graph,
      submittedQueries(scope.scope)
    )
    assertEquals(report.ok, false)
    assert(report.violation("path-refusal-with-path").exists(_ > 0L), report.render)
  }

  test("a broken counter identity is refused loudly") {
    val counters = including.scope(IdentityScope.IncludingProvisional).counters
    assert(counters.reconciles, counters.render)
    val broken = counters.copy(foundCount = counters.foundCount + 3L)
    assertEquals(broken.reconciles, false)
    val error = intercept[IllegalStateException](broken.requireReconciled())
    assert(error.getMessage.contains("do not reconcile"), error.getMessage)
  }

  test("an unusable configuration is refused before any job runs") {
    val valid = CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
    assert(valid.problems.isEmpty, valid.problems.mkString("; "))
    assert(valid.copy(partitionCount = 0).problems.exists(_.contains("partition count")))
    assert(valid.copy(maxSearchDepth = 0).problems.exists(_.contains("depth bound")))
    assert(valid.copy(scope = "all").problems.exists(_.contains("scope")))
    assert(valid.copy(coverageSource = " ").problems.exists(_.contains("coverage source")))
    assert(valid.copy(diameterSampleSize = -1).problems.exists(_.contains("sample size")))
  }

  test("a query set in one scope cannot be answered in the other") {
    val error = intercept[IllegalArgumentException] {
      PathQueryBuilder.build(
        session,
        tables,
        graph,
        components,
        PathQueries.fromPairs(session, IdentityScope.ResolvedOnly, pairSpecs),
        CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
      )
    }
    assert(error.getMessage.contains("exactly one scope"), error.getMessage)
  }

  test("a depth bound that cannot reach the target is reported as a cut-off, never as proof") {
    val config =
      CoauthorshipFixture
        .pathsConfig(CoauthorshipFixture.PathsPartitionCount)
        .copy(maxSearchDepth = 1)
    val scope = PathQueryBuilder
      .build(
        session,
        tables,
        graph,
        components,
        PathQueries.fromPairs(
          session,
          IdentityScope.IncludingProvisional,
          Seq(("c1-c4", CoauthorshipFixture.PathC1, CoauthorshipFixture.PathC4))
        ),
        config
      )
      .scope(IdentityScope.IncludingProvisional)
    val r = row(scope, "c1-c4")
    assertEquals(r.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(r.getAs[Boolean]("depthLimitReached"), true)
    assertEquals(scope.counters.depthLimitReachedCount, 1L)
    assert(scope.counters.reconciles, scope.counters.render)
    // `searchDepth` is a plan-level stamp on every row, not `-1`: the contract is "every row
    // carries the depths the plan executed", and the cut-off is stated by `depthLimitReached`.
    assertEquals(r.getAs[Int]("searchDepth"), 1)
  }

  test(
    "a query exhausted while a co-present query still expands is not reported as cut off (B-2)"
  ) {
    // The historical B-2 defect: `q1-q2` in including-provisional needs depth 2 through the
    // provisional bridge, and `d1-d4` is in a different component forever. At depth 1 `q1-q2`
    // still produces a candidate (`prov(Pat)`, then `q2`), so a plan-level "did any query produce
    // candidates" test keeps `d1-d4` live; with the bound firing at that depth it would be stamped
    // `depthLimitReached = true` even though `d1`'s component is exhausted.
    //
    // `d1`'s component is the diamond d1-d2-d3-d4: depth 0 expands d1, depth 1 reaches d2 and d3,
    // and d4 is not the target, so depth 2 reaches d4 — not exhausted. `zz` is the real one-depth
    // component (isolated), so the co-present exhausted query is `zz-d1`: exhausted at depth 1,
    // while `q1-q2` is still expanding. The defect left `zz-d1` live into the bound.
    val config =
      CoauthorshipFixture
        .pathsConfig(CoauthorshipFixture.PathsPartitionCount)
        .copy(maxSearchDepth = 2)
    val pairs = Seq(
      ("q1-q2", CoauthorshipFixture.PathQ1, CoauthorshipFixture.PathQ2),
      ("zz-d1", CoauthorshipFixture.PathZZ, CoauthorshipFixture.PathD1)
    )
    val scope = PathQueryBuilder
      .build(
        session,
        tables,
        graph,
        components,
        PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, pairs),
        config
      )
      .scope(IdentityScope.IncludingProvisional)

    val found = row(scope, "q1-q2")
    assertEquals(found.getAs[String]("outcome"), PathOutcome.Found)
    assertEquals(found.getAs[Int]("pathLength"), 2)

    val exhausted = row(scope, "zz-d1")
    assertEquals(exhausted.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(exhausted.getAs[Boolean]("depthLimitReached"), false)
    assertEquals(scope.counters.depthLimitReachedCount, 0L)
    assertEquals(scope.counters.searchDepthsExecuted, 2)

    assert(scope.counters.reconciles, scope.counters.render)
  }

  test(
    "a query exhausted in the same round as a cut-off is not reported as cut off (B-2)"
  ) {
    // The sharper case: a cut-off query and an exhausted query in one batch, where the cut-off is
    // the one that keeps producing candidates. `c1-c4` has true distance 3; `zz-d1` is an isolated
    // node, exhausted at depth 1. With maxSearchDepth = 2, `c1-c4` is genuinely cut off (still
    // live with an unexpanded frontier) while `zz-d1` is provably disconnected at depth 1.
    val config =
      CoauthorshipFixture
        .pathsConfig(CoauthorshipFixture.PathsPartitionCount)
        .copy(maxSearchDepth = 2)
    val pairs = Seq(
      ("c1-c4", CoauthorshipFixture.PathC1, CoauthorshipFixture.PathC4),
      ("zz-d1", CoauthorshipFixture.PathZZ, CoauthorshipFixture.PathD1)
    )
    val scope = PathQueryBuilder
      .build(
        session,
        tables,
        graph,
        components,
        PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, pairs),
        config
      )
      .scope(IdentityScope.IncludingProvisional)

    val cutOff = row(scope, "c1-c4")
    assertEquals(cutOff.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(cutOff.getAs[Boolean]("depthLimitReached"), true)

    val exhausted = row(scope, "zz-d1")
    assertEquals(exhausted.getAs[String]("outcome"), PathOutcome.Unreachable)
    assertEquals(exhausted.getAs[Boolean]("depthLimitReached"), false)

    assertEquals(scope.counters.depthLimitReachedCount, 1L)
    assert(scope.counters.reconciles, scope.counters.render)
  }

  // -------------------------------------------------------------------------
  // AMBIGUOUS_ENDPOINT — a doubly-assigned id, and its precedence.
  //
  // This is the one place in the suite that constructs a node population directly instead of
  // building it from fixture records. `CanonicalTablesBuilder` cannot write two rows with one
  // `identityId` (provisional ids are derived, so they cannot collide), so a doubly-assigned id has
  // to be introduced by hand. S4's identity `sum(component-size) = scope-nodes`
  // (`ComponentCounters.scala:224`) would then disagree: the left side sums
  // `countDistinct(researcherId)` per component (`ConnectedComponentsBuilder.scala:399`) while the
  // right side counts node rows (`ComponentCounters.scala:221`, `researcherNodes`), so one duplicated
  // id makes the right side larger by one. That is a reading of those two expressions, not a
  // measurement — no run of S4 on a doubled table is recorded anywhere in this repository.
  // `AMBIGUOUS_ENDPOINT` is nevertheless a state the path readers must handle, because
  // `PathPopulations` counts `occurrences` and refuses to resolve a doubly-assigned id; the only way
  // to exercise that branch is to hand the builder the population it names. The graph, components
  // and empty scope are the real fixture's, so every other join is real.
  //
  // Note: an earlier revision of this comment cited `s5-local-002/spec-run-01.log` as a measurement
  // of that non-reconciliation. No such directory or log exists, and no retained log in
  // `s5-local-001/` records it. The citation was fabricated and has been removed. A later revision
  // attributed the mismatch to a `countDistinct`-based comparison of a cardinality-sensitive node
  // count; the actual disagreement is `countDistinct` on the left against a raw row count on the
  // right, as stated above.
  // -------------------------------------------------------------------------

  test("an id assigned twice in one scope is AMBIGUOUS_ENDPOINT, not resolved arbitrarily") {
    val healthyNodes = tables.researcherNodes
    val duplicateRow = healthyNodes.filter(col("identityId") === CoauthorshipFixture.PathD1)
    val doubledTables = tables.copy(researcherNodes = healthyNodes.union(duplicateRow))
    assertEquals(
      doubledTables.researcherNodes
        .filter(col("identityId") === CoauthorshipFixture.PathD1)
        .count(),
      2L
    )
    // The duplication is the only difference: every other id still occurs exactly once.
    assertEquals(
      doubledTables.researcherNodes
        .filter(col("identityId") === CoauthorshipFixture.PathD2)
        .count(),
      1L
    )

    val pairs = Seq(
      ("ambiguous-self", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD1),
      (
        "ambiguous-unknown",
        CoauthorshipFixture.PathD1,
        "sch1:paths-ambiguous-does-not-exist"
      ),
      ("ambiguous-peer", CoauthorshipFixture.PathD1, CoauthorshipFixture.PathD2),
      ("peer-self", CoauthorshipFixture.PathD2, CoauthorshipFixture.PathD2)
    )
    val scope = PathQueryBuilder
      .build(
        session,
        doubledTables,
        graph,
        components,
        PathQueries.fromPairs(session, IdentityScope.IncludingProvisional, pairs),
        CoauthorshipFixture.pathsConfig(CoauthorshipFixture.PathsPartitionCount)
      )
      .scope(IdentityScope.IncludingProvisional)

    // The outcome itself.
    val both = row(scope, "ambiguous-self")
    assertEquals(both.getAs[String]("outcome"), PathOutcome.AmbiguousEndpoint)
    assertEquals(both.getAs[Any]("path"), null)
    assertEquals(both.getAs[Any]("pathLength"), null)
    assertEquals(scope.counters.ambiguousEndpointCount, 3L)

    // Precedence over SELF: the same id on both sides would be SELF, but it is ambiguous first.
    assertEquals(both.getAs[String]("outcome"), PathOutcome.AmbiguousEndpoint)
    // Precedence over UNKNOWN_ENDPOINT: one endpoint absent (UNKNOWN) and one doubly assigned
    // (AMBIGUOUS) on the same pair; the row must be AMBIGUOUS.
    assertEquals(
      row(scope, "ambiguous-unknown").getAs[String]("outcome"),
      PathOutcome.AmbiguousEndpoint
    )
    // Precedence over FOUND/UNREACHABLE: any pair naming the id is AMBIGUOUS, so it is never
    // resolved to one of the two nodes and never reports a path between them.
    assertEquals(
      row(scope, "ambiguous-peer").getAs[String]("outcome"),
      PathOutcome.AmbiguousEndpoint
    )
    // The control: the healthy pair on its own still classifies normally, so AMBIGUOUS is not a
    // blanket refusal of the whole build.
    assertEquals(row(scope, "peer-self").getAs[String]("outcome"), PathOutcome.Self)

    assert(scope.counters.reconciles, scope.counters.render)
    val submitted = PathQueries
      .fromPairs(session, IdentityScope.IncludingProvisional, pairs)
      .pairs
    val report = PathInvariants.check(scope, doubledTables, graph, submitted)
    assertEquals(report.ok, true, report.render)
  }

  test("the coverage block carries the scope, the outcome counts and the caveat") {
    val scope = including.scope(IdentityScope.IncludingProvisional)
    val block = scope.coverage.take(1).head
    assertEquals(block.getAs[String]("scope"), IdentityScope.IncludingProvisional)
    assertEquals(block.getAs[Long]("queryCount"), pairSpecs.length.toLong)
    assertEquals(block.getAs[Long]("foundCount"), scope.counters.foundCount)
    assertEquals(block.getAs[Long]("unknownEndpointCount"), scope.counters.unknownEndpointCount)
    assertEquals(block.getAs[Long]("provisionalPathCount"), 1L)
    val caveat = block.getAs[String]("caveat")
    assert(caveat.contains("disputed mention"), caveat)
    assert(caveat.contains("never a verified researcher-level connection"), caveat)
    assert(caveat.contains("cut-off is not a proof"), caveat)

    val resolvedCaveat =
      resolved.scope(IdentityScope.ResolvedOnly).coverage.take(1).head.getAs[String]("caveat")
    assert(
      resolvedCaveat.contains("Every node on a found path is a Phase 5 identity claim"),
      resolvedCaveat
    )
  }

  test("the tie-break rule and the outcome rule are stated, not implied") {
    assert(BoundedPathSearch.TieBreakRule.contains("lexicographically smallest"))
    assert(BoundedPathSearch.TieBreakRule.contains("independent of partition count"))
    assert(PathOutcomes.Rule.contains("AMBIGUOUS_ENDPOINT"))
    assertEquals(PathOutcomes.values.length, 5)
    assertEquals(
      including.scope(IdentityScope.IncludingProvisional).counters.tieBreakRule,
      BoundedPathSearch.TieBreakRule
    )
  }

  // -------------------------------------------------------------------------
  // Bounded read helpers.
  // -------------------------------------------------------------------------

  private def allRows(scope: ScopedPaths): Vector[Row] =
    scope.results.take(SampleLimit).toVector

  private def row(scope: ScopedPaths, queryKey: String): Row =
    scope.results.filter(col("queryKey") === queryKey).take(1).head

  private def row(result: PathQueryResult, queryKey: String): Row =
    row(result.scoped.head, queryKey)

  private def pathOf(row: Row): Vector[String] = {
    val value = row.getAs[Seq[String]]("path")
    if (value == null) Vector.empty else value.toVector
  }

  private def assertPath(
      result: PathQueryResult,
      queryKey: String,
      distance: Int,
      expected: Vector[String]
  ): Unit = {
    val r = row(result, queryKey)
    assertEquals(r.getAs[String]("outcome"), PathOutcome.Found, queryKey)
    assertEquals(r.getAs[Int]("pathLength"), distance, queryKey)
    assertEquals(pathOf(r), expected, queryKey)
  }

  private def containsEdge(edges: Set[(String, String)], a: String, b: String): Boolean = {
    val ordered = if (a.compareTo(b) <= 0) (a, b) else (b, a)
    edges.contains(ordered)
  }

  private def submittedQueries(scope: String): org.apache.spark.sql.DataFrame =
    session.createDataFrame(
      session.sparkContext.parallelize(
        pairSpecs.map { case (key, source, target) =>
          Row(key, source, target)
        },
        1
      ),
      dev.scholarchain.spark.paths.PathSchemas.Query
    )

  /** The diameter sample as `(componentId, sourceId)` pairs, sorted. Bounded by the fixture size.
    */
  private def sampleRows(frame: org.apache.spark.sql.DataFrame): Vector[(String, String)] =
    frame
      .select(col("componentId"), col("sourceId"))
      .take(SampleLimit)
      .map(row => (row.getString(0), row.getString(1)))
      .toVector
      .sorted

  /** Every result row as a comparable string, so two builds can be compared row for row. */
  private def orderedResults(result: PathQueryResult): Vector[String] =
    result.scoped.head.results
      .select(
        "queryKey",
        "sourceId",
        "targetId",
        "outcome",
        "pathLength",
        "path",
        "pathProvisionalNodeCount",
        "pathResolvedNodeCount",
        "pathProvisionallyConnected",
        "depthLimitReached",
        "identityScope",
        "policyVersion"
      )
      .take(SampleLimit)
      .map(row => row.toSeq.map(value => String.valueOf(value)).mkString("|"))
      .toVector
      .sorted
}
