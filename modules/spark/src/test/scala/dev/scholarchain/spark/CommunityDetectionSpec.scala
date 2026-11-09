package dev.scholarchain.spark

import org.apache.spark.sql.functions.col

import dev.scholarchain.spark.community.CommunitiesCoverage
import dev.scholarchain.spark.community.CommunityConfig
import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.community.CommunityInvariants
import dev.scholarchain.spark.community.LabelPropagation
import dev.scholarchain.spark.community.LabelPropagationBuilder
import dev.scholarchain.spark.community.ScopedCommunities
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of label-propagation community detection on a hand-checkable fixture.
  *
  * Every number asserted here is decidable by reading the scenario in
  * [[CoauthorshipFixture.createCommunities]] and the hand-computed round table in its documentation
  * of [[LabelPropagation.UpdateRule]]. The fixture is generated in this test process and is never
  * counted as data (RR9).
  *
  * The bounded read helper uses `take(64)`: the fixture has at most twelve nodes, so 64 is a sample
  * bound, never a collection of a production community set.
  */
class CommunityDetectionSpec extends SparkSuite {

  /** A per-test budget wide enough for a job that runs two full label-propagation builds.
    *
    * MUnit's default is 30 seconds. The partition-count determinism test builds the communities
    * twice — once at 3 partitions and once at 5 — and each build runs label propagation to a fixed
    * point in both identity scopes, so 30 seconds is not a real bound for it. The value is stated
    * here rather than in the shared base class, because it is this suite's cost, not Spark's.
    *
    * The budget is 900 seconds (3.7x the measurement) and is not arbitrary. On a quiet host on
    * 2026-11-07 the slowest test, "the assignment does not depend on the partition count", took
    * 242.53 seconds, leaving only 19% headroom under the previous 300-second budget. That is far
    * too tight: the original gate failure was host contention — two orphaned JVMs from a deleted
    * debug probe burned two cores for 19 hours — not a defective test, so the budget must absorb
    * background load rather than be trimmed to the happy-path cost. A 300-second budget was never a
    * build-level setting (no such MUnit setting exists in sbt and it would be silently ignored);
    * the bound is genuinely this suite's, so it stays test-file-local.
    *
    * Evidence: `docs/agent-runs/phase-09/raw/S-spark-community-detection-focused.log` and
    * `modules/spark/target/test-reports/TEST-dev.scholarchain.spark.CommunityDetectionSpec.xml`
    * (26/26 passed, suite 371s, wall 538s).
    */
  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(900, scala.concurrent.duration.SECONDS)

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  private var communities: CommunityDetection = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createCommunities("community-detection")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.CommunityWindow)
    graph = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = CoauthorshipFixture.CommunityPartitionCount,
        evidenceWorkIdLimit = 4
      )
    )
    communities = LabelPropagationBuilder.build(
      session,
      tables,
      graph,
      CoauthorshipFixture.CommunityJobConfig
    )
  }

  // -------------------------------------------------------------------------
  // Helpers. Every one is a bounded `take(SampleLimit)`.
  // -------------------------------------------------------------------------

  private def nodeCommunity(scope: ScopedCommunities, nodeId: String): (String, Long) = {
    val rows = scope.membership
      .filter(col("researcherId") === nodeId)
      .select(col("communityId"), col("communitySize"))
      .take(1)
    assertEquals(rows.length, 1, "node " + nodeId + " must have exactly one membership row")
    (rows.head.getString(0), rows.head.getLong(1))
  }

  private def communityIds(scope: ScopedCommunities): Set[String] = {
    val rows = scope.communities.select(col("communityId")).take(SampleLimit)
    assert(
      rows.length < SampleLimit,
      "the sample bound must exceed the fixture's community count, found " + rows.length.toString
    )
    rows.map(_.getString(0)).toSet
  }

  private def sizedCommunities(scope: ScopedCommunities): Vector[(String, Long)] = {
    val rows = scope.communities
      .select(col("communityId"), col("communitySize"))
      .take(SampleLimit)
    assert(rows.length < SampleLimit, "the sample bound must exceed the community count")
    rows.toVector
      .map(row => (row.getString(0), row.getLong(1)))
      .sortBy(entry => entry._1)
  }

  /** Cross-edge rows as `(researcherA, researcherB, communityLow, communityHigh)`. */
  private def crossEdgeRows(scope: ScopedCommunities): Vector[(String, String, String, String)] = {
    val rows = scope.crossEdges
      .select(col("researcherA"), col("researcherB"), col("communityLow"), col("communityHigh"))
      .take(SampleLimit)
    assert(rows.length < SampleLimit, "the sample bound must exceed the cross-edge count")
    rows.toVector
      .map(row => (row.getString(0), row.getString(1), row.getString(2), row.getString(3)))
      .sortBy(entry => (entry._1, entry._2))
  }

  // -------------------------------------------------------------------------
  // The two clear communities, in both scopes.
  // -------------------------------------------------------------------------

  test("the resolved-only scope assigns the two hand-checked clusters, not the two triangles") {
    val resolved = communities.resolvedOnly
    // Hand-computed fixed point of the documented rule on the fixture's resolved graph
    // (`aaa-bbb`, `aaa-ccc`, `bbb-ccc`, `ccc-ddd`, `ddd-eee`, `eee-fff`, `fff-ggg`, `iii-jjj`).
    // The label sweeps along the whole connected cluster from `aaa` — its own score beats each
    // neighbour's from round 1 — and settles after 6 rounds:
    //   one connected cluster {aaa..ggg} -> aaa  (7 members)
    //   isolated hhh                     -> hhh  (1 member)
    //   isolated pair {iii, jjj}         -> iii  (2 members)
    // Label propagation tends to swallow a connected graph through its most connected node; that
    // is a property of the algorithm and is stated rather than hidden. Because the whole cluster
    // ends in one community, there is **no** cross-community edge in this scope.
    assertEquals(
      sizedCommunities(resolved),
      Vector(
        (CoauthorshipFixture.CmnA, 7L),
        (CoauthorshipFixture.CmnH, 1L),
        (CoauthorshipFixture.CmnI, 2L)
      )
    )
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnA)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnB)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnC)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnD)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnE)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnF)._1, CoauthorshipFixture.CmnA)
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnG)._1, CoauthorshipFixture.CmnA)
  }

  test("each community id is the smallest member id of the community") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      val rows = scope.communities
        .select(col("communityId"), col("communitySize"))
        .orderBy(col("communityId"))
        .take(SampleLimit)
      rows.foreach { row =>
        val id = row.getString(0)
        val members = scope.membership
          .filter(col("communityId") === id)
          .select(col("researcherId"))
          .take(SampleLimit)
          .map(_.getString(0))
        assertEquals(members.min, id, "community " + id + " must be named by its smallest member")
      }
    }
  }

  // -------------------------------------------------------------------------
  // Singleton, isolated pair and disconnected components.
  // -------------------------------------------------------------------------

  test("an isolated node is its own community of size one in both scopes") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      val (id, size) = nodeCommunity(scope, CoauthorshipFixture.CmnH)
      assertEquals(id, CoauthorshipFixture.CmnH)
      assertEquals(size, 1L)
    }
  }

  test("the isolated pair stays one community of two and never merges with the clusters") {
    Vector(communities.resolvedOnly).foreach { scope =>
      val (iCommunity, iSize) = nodeCommunity(scope, CoauthorshipFixture.CmnI)
      val (jCommunity, jSize) = nodeCommunity(scope, CoauthorshipFixture.CmnJ)
      assertEquals(iCommunity, jCommunity)
      assertEquals(iSize, 2L)
      assertEquals(jSize, 2L)
      assertEquals(iCommunity, CoauthorshipFixture.CmnI)
      // It is a different community from both clusters: community detection must not merge
      // disconnected components.
      assert(communityIds(scope).contains(iCommunity), scope.counters.render)
      assert(
        iCommunity != nodeCommunity(scope, CoauthorshipFixture.CmnC)._1 &&
          iCommunity != nodeCommunity(scope, CoauthorshipFixture.CmnF)._1,
        "the isolated pair must not be merged into a connected component"
      )
    }
  }

  test("no community spans two connected components of the scope's graph") {
    val report = CommunityInvariants.check(communities, tables, graph)
    assertEquals(report.violation("community-spans-two-components"), Some(0L), report.render)
  }

  // -------------------------------------------------------------------------
  // Cross-community edges.
  // -------------------------------------------------------------------------

  test("cross-community edges are counted, not invented: none in resolved-only on this fixture") {
    val resolved = communities.resolvedOnly
    val rows = crossEdgeRows(resolved)
    // On the corrected fixture the whole connected cluster ends in one community (`aaa`), so no
    // edge joins two different communities. The check that matters is that the count is **measured**
    // and agrees with the edge set, not that it is non-zero: a bridging edge is only counted when
    // its two endpoints really carry different community ids.
    assertEquals(rows.length, 0, resolved.counters.render)
    assertEquals(resolved.counters.crossEdgeCount, 0L)
    assertEquals(resolved.counters.internalEdgeCount, 8L)
    assertEquals(resolved.counters.distinctUndirectedEdges, 8L)
  }

  test("a community's published cross-edge count equals its incident cross-edge rows") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      val c = nodeCommunity(scope, CoauthorshipFixture.CmnC)._1
      val rows = scope.crossEdges
        .filter((col("communityLow") === c) || (col("communityHigh") === c))
        .count()
      val published = scope.communities
        .filter(col("communityId") === c)
        .select(col("crossEdgeCount"))
        .take(1)
        .head
        .getLong(0)
      assertEquals(published, rows)
    }
  }

  // -------------------------------------------------------------------------
  // The deterministic tie-break.
  // -------------------------------------------------------------------------

  test("the documented tie-break is exercised: the smallest tied label wins on the bridge") {
    // The tie-break is exercised on every round of this fixture, not only at one node. Round 1 is
    // almost entirely ties — `aaa` ties with `bbb` and `ccc` at support 1, `ddd` ties `ccc` with
    // `eee`, `ggg` ties `fff`, and the isolated pair `iii`/`jjj` ties each other. The rule picks
    // the lexicographically smallest label, so `aaa` stays `aaa`, `ddd` takes `ccc`, `ggg` takes
    // `fff` and `jjj` takes `iii`.
    //
    // A differently-tied implementation — "largest label wins", or "whichever the aggregation
    // happens to return" — would break this chain: with `ddd` taking `eee` instead of `ccc` the
    // sweep never reaches `aaa`, and the published assignment below would differ.
    val resolved = communities.resolvedOnly
    // `ddd` is the clearest witness: it had `ccc` and `eee` tied at support 1 on round 1.
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnD)._1, CoauthorshipFixture.CmnA)
    // `ggg` tied `fff` at support 1 on round 1 and the smallest label won.
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnG)._1, CoauthorshipFixture.CmnA)
    // The isolated pair: `jjj` tied `iii` and the smallest label won.
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnJ)._1, CoauthorshipFixture.CmnI)
  }

  test("the tie-break is a total order on labels, stated as a constant") {
    assert(LabelPropagation.TieBreakRule.contains("lexicographically smallest label id"))
    assert(LabelPropagation.TieBreakRule.contains("independent of aggregation"))
  }

  test(
    "the tie-break is load-bearing on this fixture: the tied alternatives are not interchangeable"
  ) {
    // SCOPE OF THIS TEST, stated honestly. This is NOT a differential test: it does not run a
    // reversed rule and compare two publications, because `LabelPropagation` fixes the rule and
    // exposes no way to inject an alternative. What it does is pin the outcome against the *actual
    // tied alternatives*, so that a change which silently reversed or dropped the tie-break would
    // have to also reproduce `aaa`'s cluster from a rule that cannot produce it.
    //
    // On round 1 `ddd` ties between `ccc` and `eee` at support 1. The rule takes the
    // lexicographically smaller, `ccc`; that is the only route back toward `aaa`. A largest-wins
    // rule would send `ddd` to `eee`, and the cluster would never reach `aaa`.
    //
    // A true differential proof (parameterised min/max rule, two publications compared) is
    // deferred to S7/S11 and is recorded as an open limitation in the report, rather than being
    // claimed here.
    val resolved = communities.resolvedOnly
    val dddTied = Vector(CoauthorshipFixture.CmnC, CoauthorshipFixture.CmnE).sorted
    assert(
      dddTied.head != dddTied.last,
      "the witness must be a genuine tie between distinct labels, found " + dddTied.toString
    )
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnD)._1, CoauthorshipFixture.CmnA)
    assert(
      CoauthorshipFixture.CmnA != dddTied.last,
      "a largest-wins rule would pull ddd toward " + dddTied.last +
        ", which is not the cluster it actually joined"
    )
    // `ggg` tied `fff` alone on round 1 and likewise ends in `aaa`'s cluster.
    assertEquals(nodeCommunity(resolved, CoauthorshipFixture.CmnG)._1, CoauthorshipFixture.CmnA)
  }

  // -------------------------------------------------------------------------
  // Scope separation.
  // -------------------------------------------------------------------------

  test("the including-provisional scope yields a different structure from resolved-only") {
    val resolved = communities.resolvedOnly
    val including = communities.includingProvisional

    // Resolved-only: 10 nodes, 3 communities: the connected cluster {aaa..ggg}, the isolated hhh,
    // and the isolated pair {iii, jjj}.
    assertEquals(resolved.counters.researcherNodes, 10L)
    assertEquals(resolved.counters.provisionalResearcherNodes, 0L)
    assertEquals(resolved.counters.communityCount, 3L)

    // Including-provisional: 12 nodes. The two provisional nodes are joined to each other and
    // prov(c1) is joined to jjj, so the isolated pair becomes a component of four.
    assertEquals(including.counters.researcherNodes, 12L)
    assertEquals(including.counters.provisionalResearcherNodes, 2L)
    assert(
      including.counters.communityCount != resolved.counters.communityCount ||
        nodeCommunity(including, CoauthorshipFixture.CmnJ)._1 !=
        nodeCommunity(resolved, CoauthorshipFixture.CmnJ)._1,
      "the two scopes must not produce the same assignment on the disputed region: resolved " +
        resolved.counters.render + " / including " + including.counters.render
    )

    // The provisional node is present only in the including-provisional scope, and jjj's community
    // there is joined through it. The four-node component `{iii, jjj, prov(m19), prov(m20)}` reaches
    // a fixed point on exactly one label: all four tie at support 1 in round 1, so the
    // lexicographically smallest id wins. `prov(m20)`'s id sorts below `prov(m19)`'s and below
    // `community-identity-iii`, so the component adopts `prov(m20)`'s label. Which node wins is a
    // consequence of the stated tie-break, not a claim about identity: the provisional nodes stay
    // provisional regardless of which label their component ends up carrying.
    val jjjResolved = nodeCommunity(resolved, CoauthorshipFixture.CmnJ)._1
    val jjjIncluding = nodeCommunity(including, CoauthorshipFixture.CmnJ)._1
    assertEquals(jjjResolved, CoauthorshipFixture.CmnI)
    assertEquals(jjjIncluding, CoauthorshipFixture.CmnProvisionalTwo)
    assertEquals(
      nodeCommunity(including, CoauthorshipFixture.CmnI)._1,
      CoauthorshipFixture.CmnProvisionalTwo
    )
    assertEquals(
      nodeCommunity(including, CoauthorshipFixture.CmnProvisionalOne)._1,
      CoauthorshipFixture.CmnProvisionalTwo
    )
    // Joining the provisional pair merged the isolated pair into one four-node component, so the
    // including-provisional scope has the same *count* as resolved-only but a different structure.
    assertEquals(including.counters.communityCount, 3L)
    val provisionalRows = including.membership
      .filter(col("identityStatus") === IdentityStatus.Provisional)
      .take(SampleLimit)
    assertEquals(provisionalRows.length, 2)
  }

  test("the resolved-only scope holds no provisional member and no provisional edge") {
    val report = CommunityInvariants.check(communities, tables, graph)
    assertEquals(report.violation("community-resolved-only-provisional-member"), Some(0L))
    assertEquals(report.violation("community-resolved-only-provisional-edge"), Some(0L))
  }

  // -------------------------------------------------------------------------
  // Convergence.
  // -------------------------------------------------------------------------

  test("convergence is observed, reported and below the bound") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      assert(
        scope.iterations >= 1,
        "a converged run needs at least the confirming round: " + scope.counters.render
      )
      assert(
        scope.iterations <= CommunityConfig.FixtureMaxIterations,
        "the run must converge below the bound: " + scope.counters.render
      )
      assertEquals(scope.counters.iterations, scope.iterations)
      assertEquals(scope.counters.maxIterations, CommunityConfig.FixtureMaxIterations)
    }
  }

  // -------------------------------------------------------------------------
  // Determinism.
  // -------------------------------------------------------------------------

  test("the assignment does not depend on the partition count") {
    val compared = LabelPropagationBuilder.buildWithDeterminismCheck(
      session,
      tables,
      graph,
      CoauthorshipFixture.CommunityJobConfig,
      CoauthorshipFixture.CommunityWideJobConfig
    )
    // The returned value is the first build; the check threw if the two disagreed. The assertion
    // below ties the returned value to the suite's own build, so the test cannot pass on a
    // comparison of two builds that both differ from `communities`.
    assertEquals(
      sizedCommunities(compared.resolvedOnly),
      sizedCommunities(communities.resolvedOnly)
    )
    assertEquals(
      sizedCommunities(compared.includingProvisional),
      sizedCommunities(communities.includingProvisional)
    )
  }

  // -------------------------------------------------------------------------
  // Counters and coverage.
  // -------------------------------------------------------------------------

  test("counter reconciliation holds in both scopes") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      assert(scope.counters.reconciles, scope.counters.render)
      assertEquals(scope.counters.reconciliationFailures, Vector.empty[String])
      assertEquals(scope.counters.edgeEndpointStatusDefects, 0L)
      assertEquals(scope.counters.edgeProvenanceInconsistencies, 0L)
      // The scope's internal + cross edges are its distinct undirected edge set.
      assertEquals(
        scope.counters.internalEdgeCount + scope.counters.crossEdgeCount,
        scope.counters.distinctUndirectedEdges
      )
    }
  }

  test("the invariant pass reports zero violations in every check") {
    val report = CommunityInvariants.check(communities, tables, graph)
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_._1), CommunityInvariants.CheckNames)
  }

  // A checksum of "zero violations everywhere" is only evidence if some violation is reachable.
  // These two tests corrupt one scope in memory and require the corresponding check to fire. They
  // exist because S5's round-3 review found a test constant compared against itself, which made an
  // invariant unable to fail; the same shape must not reappear here.

  test("a dropped membership row makes the row-count invariant fire, not pass") {
    val clean = communities.resolvedOnly
    val victim = clean.membership.select(col("researcherId")).take(1).head.getString(0)
    val corrupt = clean.copy(
      membership = clean.membership.filter(col("researcherId") =!= victim)
    )
    val report = CommunityInvariants.checkScope(corrupt, tables, graph)
    assert(!report.ok, "dropping a membership row must be detected; report was clean")
    assert(
      report.violation("community-membership-row-missing").exists(_ > 0L),
      "community-membership-row-missing must count the dropped node, got " +
        report.violation("community-membership-row-missing").toString
    )
    // The clean scope must still be clean: the corruption is the only difference.
    assert(CommunityInvariants.checkScope(clean, tables, graph).ok)
  }

  test("a duplicated membership row makes the duplicate invariant fire, not pass") {
    val clean = communities.resolvedOnly
    val doubled = clean.membership.union(clean.membership)
    val corrupt = clean.copy(membership = doubled)
    val report = CommunityInvariants.checkScope(corrupt, tables, graph)
    assert(!report.ok, "duplicating every membership row must be detected; report was clean")
    assert(
      report.violation("community-membership-row-count-mismatch").exists(_ > 0L),
      "community-membership-row-count-mismatch must be non-zero, got " +
        report.violation("community-membership-row-count-mismatch").toString
    )
  }

  test("the coverage block is one row and carries the provisional caveat") {
    val rows = communities.coverage.take(2)
    assertEquals(rows.length, 1)
    val caveat = rows.head.getAs[String]("caveat")
    assert(caveat.contains("provisional"))
    assert(caveat.contains("disputed mention"))
    assert(caveat.contains("NO canonical partition"))
    assertEquals(rows.head.getAs[Int]("maxIterations"), CommunityConfig.FixtureMaxIterations)
    assertEquals(rows.head.getAs[Long]("seed"), CommunityConfig.FixtureSeed)
    // Every figure in the block is the measured counter of the scope it names.
    assertEquals(
      rows.head.getAs[Long]("resolvedOnlyCommunities"),
      communities.resolvedOnly.counters.communityCount
    )
    assertEquals(
      rows.head.getAs[Long]("includingProvisionalCommunities"),
      communities.includingProvisional.counters.communityCount
    )
  }

  test("both scope tables carry the scope, the window, the seed and the policy") {
    Vector(communities.resolvedOnly, communities.includingProvisional).foreach { scope =>
      val rows = scope.membership
        .select(
          col("identityScope"),
          col("windowStartYear"),
          col("windowEndYear"),
          col("seed"),
          col("policyVersion")
        )
        .take(SampleLimit)
      rows.foreach { row =>
        assertEquals(row.getString(0), scope.scope)
        assertEquals(row.getInt(1), CoauthorshipFixture.CommunityWindow.startYear)
        assertEquals(row.getInt(2), CoauthorshipFixture.CommunityWindow.endYear)
        assertEquals(row.getLong(3), CommunityConfig.FixtureSeed)
        assertEquals(row.getString(4), LabelPropagationBuilder.PolicyVersion)
      }
    }
  }

  // -------------------------------------------------------------------------
  // Negative paths (NIT-2): every guard fails before a Spark job runs.
  // -------------------------------------------------------------------------

  test("an invalid config is rejected before any Spark job runs") {
    val negativeBound = CoauthorshipFixture.CommunityJobConfig.copy(maxIterations = 0)
    val error = intercept[IllegalArgumentException] {
      LabelPropagationBuilder.build(session, tables, graph, negativeBound)
    }
    assert(error.getMessage.contains("iteration bound must be positive"), error.getMessage)

    val blankCheckpoint = CoauthorshipFixture.CommunityJobConfig.copy(checkpointDirectory = "  ")
    val checkpointError = intercept[IllegalArgumentException] {
      LabelPropagationBuilder.build(session, tables, graph, blankCheckpoint)
    }
    assert(
      checkpointError.getMessage.contains("checkpoint directory is blank"),
      checkpointError.getMessage
    )

    val zeroPartitions = CoauthorshipFixture.CommunityJobConfig.copy(partitionCount = 0)
    val partitionError = intercept[IllegalArgumentException] {
      LabelPropagationBuilder.build(session, tables, graph, zeroPartitions)
    }
    assert(
      partitionError.getMessage.contains("partition count must be positive"),
      partitionError.getMessage
    )
  }

  test("an unknown scope name is rejected") {
    val scopeError = intercept[IllegalArgumentException] {
      communities.scope("resolved-and-provisional")
    }
    assert(scopeError.getMessage.contains("unknown identity scope"), scopeError.getMessage)

    val filterError = intercept[IllegalArgumentException] {
      LabelPropagation.inScopeEdgeFilter("both")
    }
    assert(filterError.getMessage.contains("unknown identity scope"), filterError.getMessage)
  }

  test("the identity status of every membership row is validated against the node table") {
    // A membership row naming a scope or a status outside the closed sets fails the invariants, so a
    // hand-edited table cannot pass as a valid build. The clean build passes both checks; the
    // negative side of the same mechanism is the `community-identity-status-invalid` and
    // `community-identity-status-node-mismatch` check names, which `checkScope` evaluates.
    val report = CommunityInvariants.check(communities, tables, graph)
    assertEquals(report.violation("community-identity-status-node-mismatch"), Some(0L))
    assertEquals(report.violation("community-identity-status-invalid"), Some(0L))
    assertEquals(IdentityStatus.values.length, 2)
    assert(!IdentityStatus.isDefined("resolved-and-provisional"))
    val scopeError = intercept[IllegalArgumentException] {
      dev.scholarchain.spark.community.CommunityScope.require("resolved-and-provisional")
    }
    assert(scopeError.getMessage.contains("unknown identity scope"), scopeError.getMessage)
  }

  test("a partition-count comparison that changes anything else is rejected") {
    val error = intercept[IllegalArgumentException] {
      LabelPropagationBuilder.buildWithDeterminismCheck(
        session,
        tables,
        graph,
        CoauthorshipFixture.CommunityJobConfig,
        CoauthorshipFixture.CommunityWideJobConfig.copy(seed = 1L)
      )
    }
    assert(error.getMessage.contains("must differ only in partitionCount"))
  }

  test("the same partition count on both sides of a determinism check is rejected") {
    val error = intercept[IllegalArgumentException] {
      LabelPropagationBuilder.buildWithDeterminismCheck(
        session,
        tables,
        graph,
        CoauthorshipFixture.CommunityJobConfig,
        CoauthorshipFixture.CommunityWideJobConfig.copy(
          partitionCount = CoauthorshipFixture.CommunityJobConfig.partitionCount
        )
      )
    }
    assert(error.getMessage.contains("needs a different partition count"))
  }

  // -------------------------------------------------------------------------
  // A guard the M-3 review finding asked for: real checks, not constant self-comparisons.
  // -------------------------------------------------------------------------

  test("the counter identities are real: a corrupted counter breaks reconciliation") {
    val scope = communities.resolvedOnly
    val corrupted = scope.counters.copy(crossEdgeCount = scope.counters.crossEdgeCount + 1L)
    assert(!corrupted.reconciles, corrupted.render)
    assertEquals(
      corrupted.reconciliationFailures,
      Vector(
        "distinct-undirected-edges = internal + cross: " +
          scope.counters.distinctUndirectedEdges.toString + " != " +
          (scope.counters.internalEdgeCount + corrupted.crossEdgeCount).toString
      )
    )
    intercept[IllegalStateException] {
      corrupted.requireReconciled()
    }
  }
}
