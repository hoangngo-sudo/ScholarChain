package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.bridge.BridgeConfig
import dev.scholarchain.spark.bridge.BridgeCounters
import dev.scholarchain.spark.bridge.BridgeDetection
import dev.scholarchain.spark.bridge.BridgeInvariants
import dev.scholarchain.spark.bridge.BridgeScores
import dev.scholarchain.spark.bridge.CommunityScopeEdges
import dev.scholarchain.spark.bridge.ParticipationCoefficient
import dev.scholarchain.spark.bridge.ScopedBridges
import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.community.LabelPropagationBuilder
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of bridge detection on the hand-checkable community fixture.
  *
  * Every expected number below is decidable by reading the fixture in
  * [[CoauthorshipFixture.createCommunities]] and the community fixed point documented there. Where
  * a coefficient is asserted, the arithmetic is shown in the comment so a reader can check it
  * without running the code.
  *
  * The fixture graph (resolved-only scope) is:
  *
  * {{{
  *   aaa - bbb \        ddd - eee - fff - ggg
  *   aaa - ccc  > ccc - ddd
  *   bbb - ccc /
  *   iii - jjj
  *   hhh                 (isolated)
  * }}}
  *
  * and the community fixed point is `{aaa,b,c,d,e,f,g} -> aaa`, `{hhh}`, `{iii,jjj} -> iii`. With
  * one community covering the whole connected component, every node inside it has all of its
  * neighbours in its own community, so **every** `P_i` in resolved-only is exactly `0.0`. That is
  * the correct answer, not a degenerate case: the fixture's partition has no community boundary for
  * the coefficient to detect, and a test that "found a bridge" here would be wrong.
  */
class BridgeDetectionSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  private var communities: CommunityDetection = _

  private var bridges: BridgeDetection = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createCommunities("bridge-detection")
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
    bridges = BridgeScores.build(
      session,
      communities,
      graph,
      BridgeConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = CoauthorshipFixture.CommunityPartitionCount,
        highBridgeThreshold = BridgeConfig.FixtureThreshold,
        coverage = CoauthorshipFixture.CommunityJobConfig.coverage
      )
    )
  }

  private def scoreOf(scope: ScopedBridges, nodeId: String): Option[Double] = {
    val rows = scope.bridge
      .filter(col("researcherId") === nodeId)
      .select(col("bridgeScore"), col("degree"), col("distinctNeighbourCommunities"))
      .take(1)
    assertEquals(rows.length, 1, "node " + nodeId + " must have exactly one bridge row")
    if (rows.head.isNullAt(0)) None else Some(rows.head.getDouble(0))
  }

  private def degreeOf(scope: ScopedBridges, nodeId: String): Long = {
    val rows = scope.bridge.filter(col("researcherId") === nodeId).select(col("degree")).take(1)
    rows.head.getLong(0)
  }

  // -------------------------------------------------------------------------
  // The coefficient, on a graph whose answer is decidable by hand.
  // -------------------------------------------------------------------------

  test("every node of the connected component has coefficient 0, because it has one community") {
    // The whole cluster is one community, so for every member c = own community only, k_i1 = k_i,
    // and P_i = 1 - (k_i/k_i)^2 = 1 - 1 = 0.
    val resolved = bridges.resolvedOnly
    Vector(
      CoauthorshipFixture.CmnA,
      CoauthorshipFixture.CmnB,
      CoauthorshipFixture.CmnC,
      CoauthorshipFixture.CmnD,
      CoauthorshipFixture.CmnE,
      CoauthorshipFixture.CmnF,
      CoauthorshipFixture.CmnG
    ).foreach { node =>
      assertEquals(
        scoreOf(resolved, node),
        Some(0.0),
        "node " + node + " has all neighbours in its own community, so P_i must be 0"
      )
    }
  }

  test("the isolated pair scores 0 for the same reason, and is not confused with undefined") {
    val resolved = bridges.resolvedOnly
    assertEquals(scoreOf(resolved, CoauthorshipFixture.CmnI), Some(0.0))
    assertEquals(scoreOf(resolved, CoauthorshipFixture.CmnJ), Some(0.0))
  }

  test("an isolated node has an undefined coefficient, not zero") {
    // hhh has degree 0. P_i is undefined: the formula divides by zero. Reporting 0.0 would claim
    // "all collaboration stays inside one community", which is false for a node with none.
    val resolved = bridges.resolvedOnly
    assertEquals(scoreOf(resolved, CoauthorshipFixture.CmnH), None)
    assertEquals(degreeOf(resolved, CoauthorshipFixture.CmnH), 0L)
    assert(resolved.counters.undefinedScoreNodes >= 1L)
    assertEquals(
      resolved.counters.definedScoreNodes + resolved.counters.undefinedScoreNodes,
      resolved.counters.researcherNodes
    )
  }

  test("the coefficient is bounded and the null/defined rule is enforced by an invariant") {
    val scores = bridges.resolvedOnly.bridge
      .filter(col("bridgeDefined"))
      .select(col("bridgeScore"))
      .take(SampleLimit)
    assert(scores.forall(row => row.getDouble(0) >= 0.0 && row.getDouble(0) <= 1.0))

    val report = BridgeInvariants.check(bridges, communities, graph, config)
    assertEquals(report.violation("bridge-score-in-range"), Some(0L))
    assertEquals(report.violation("bridge-score-null-iff-degree-zero"), Some(0L))
  }

  private def config: BridgeConfig =
    BridgeConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = CoauthorshipFixture.CommunityPartitionCount,
      highBridgeThreshold = BridgeConfig.FixtureThreshold,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )

  // -------------------------------------------------------------------------
  // The rule is published and the arithmetic is the published arithmetic.
  // -------------------------------------------------------------------------

  test("the measure and its limitation are published constants, not comments") {
    assert(ParticipationCoefficient.Rule.contains("1 - sum_c"))
    assert(BridgeConfig.MeasureName.contains("participation"))
    // The limitation must say what the measure is NOT, because a coefficient is not a cut test.
    assert(BridgeConfig.MeasureLimitation.contains("NOT a structural bridge test"))
    assert(BridgeConfig.MeasureLimitation.contains("disconnects"))
  }

  test("the coverage block carries the measure name and the limitation") {
    val rows = bridges.coverage.take(2)
    assertEquals(rows.length, 1)
    assertEquals(rows.head.getAs[String]("measureName"), BridgeConfig.MeasureName)
    assert(rows.head.getAs[String]("measureLimitation").contains("NOT a structural bridge test"))
    assertEquals(
      rows.head.getAs[Double]("highBridgeThreshold"),
      BridgeConfig.FixtureThreshold
    )
  }

  // -------------------------------------------------------------------------
  // Scope separation: the two scopes are computed from different populations.
  // -------------------------------------------------------------------------

  test("each scope's bridge table has one row per node of that scope, and no row of the other") {
    val resolved = bridges.resolvedOnly
    val including = bridges.includingProvisional

    assertEquals(resolved.counters.researcherNodes, 10L)
    assertEquals(including.counters.researcherNodes, 12L)

    val resolvedRows = resolved.bridge.count()
    val includingRows = including.bridge.count()
    assertEquals(resolvedRows, 10L)
    assertEquals(includingRows, 12L)

    // No row of either table claims the other scope.
    assertEquals(
      resolved.bridge.filter(col("identityScope") =!= IdentityScope.ResolvedOnly).count(),
      0L
    )
    assertEquals(
      including.bridge
        .filter(col("identityScope") =!= IdentityScope.IncludingProvisional)
        .count(),
      0L
    )
  }

  test("the provisional nodes appear only in the including-provisional bridge table") {
    val resolved = bridges.resolvedOnly
    val including = bridges.includingProvisional

    val resolvedHasProvisional = resolved.bridge
      .filter(col("identityStatus") === "provisional")
      .count()
    assertEquals(resolvedHasProvisional, 0L)

    val includingProvisionalRows = including.bridge
      .filter(col("identityStatus") === "provisional")
      .count()
    assertEquals(includingProvisionalRows, 2L)
  }

  test(
    "the including-provisional scope merges the pair into four nodes joined through provisional"
  ) {
    // prov(m19)-prov(m20) and jjj-prov(m19) join {iii, jjj} to the two provisional nodes, so all
    // four now sit in one community and each of them has all neighbours inside it: P_i = 0.
    val including = bridges.includingProvisional
    assertEquals(scoreOf(including, CoauthorshipFixture.CmnI), Some(0.0))
    assertEquals(scoreOf(including, CoauthorshipFixture.CmnJ), Some(0.0))
    assertEquals(scoreOf(including, CoauthorshipFixture.CmnProvisionalOne), Some(0.0))
    assertEquals(scoreOf(including, CoauthorshipFixture.CmnProvisionalTwo), Some(0.0))
  }

  // -------------------------------------------------------------------------
  // An engineered two-community graph, so the coefficient is exercised on a
  // non-zero answer. The fixture above deliberately has none.
  // -------------------------------------------------------------------------

  test("the coefficient is 0.5 for a node that splits its neighbours between two communities") {
    // A star of degree 4 with two neighbours in each of two communities:
    //   P = 1 - ((2/4)^2 + (2/4)^2) = 1 - (0.25 + 0.25) = 0.5
    // computed by the same aggregation path the job uses, on a synthetic frame pair.
    val edges = session
      .createDataFrame(
        Seq(
          ("hub", "l1"),
          ("hub", "l2"),
          ("hub", "r1"),
          ("hub", "r2")
        )
      )
      .toDF("researcherA", "researcherB")

    val membership = session
      .createDataFrame(
        Seq(
          ("hub", "C1", 4L),
          ("l1", "C1", 2L),
          ("l2", "C1", 2L),
          ("r1", "C2", 2L),
          ("r2", "C2", 2L)
        )
      )
      .toDF("researcherId", "communityId", "communitySize")

    val counted = ParticipationCoefficient.neighbourCommunityCounts(edges, membership)
    val hubCounts = counted
      .filter(col("nodeId") === "hub")
      .select(col("neighbourCommunityId"), col("neighbourCount"))
      .take(SampleLimit)
    assertEquals(hubCounts.length, 2)
    val byCommunity = hubCounts.map(r => (r.getString(0), r.getLong(1))).toMap
    assertEquals(byCommunity, Map("C1" -> 2L, "C2" -> 2L))
  }

  test("the coefficient is 1 - sum of squared shares, checked against a worked example") {
    // Pure arithmetic sanity, NOT evidence that production code computes it. Labelled as such so
    // it is not mistaken for the end-to-end assertion below.
    // Two communities, shares 3/4 and 1/4: 1 - (0.5625 + 0.0625) = 0.375
    val shares = Vector(3.0 / 4.0, 1.0 / 4.0)
    val computed = 1.0 - shares.map(s => s * s).sum
    assertEqualsDouble(computed, 0.375, 1e-12)
  }

  // -------------------------------------------------------------------------
  // B2 — the coefficient must be produced by PRODUCTION code on a graph whose
  // answer is derived by hand. The main fixture cannot show this: one community
  // covers the whole connected component, so every P_i is 0.0 and a hard-coded
  // zero would pass. This fixture is the evidence.
  //
  // Graph (all one component, two communities):
  //
  //   hub -- a1        a1, a2 in community CA
  //   hub -- a2        b1, b2 in community CB
  //   hub -- b1
  //   hub -- b2
  //   lone             no edges at all
  //
  // Degrees and counts, derived by hand:
  //   hub : k = 4, k_CA = 2, k_CB = 2  ->  1 - ((2/4)^2 + (2/4)^2) = 1 - 0.5   = 0.5
  //   a1  : k = 1, k_CA = 1            ->  1 - (1/1)^2            = 1 - 1     = 0.0
  //   a2  : k = 1, k_CA = 1            ->  0.0
  //   b1  : k = 1, k_CB = 1            ->  0.0
  //   b2  : k = 1, k_CB = 1            ->  0.0
  //   lone: k = 0                      ->  undefined (null), NOT 0.0
  // -------------------------------------------------------------------------

  test("production code produces a non-zero coefficient on a two-community graph") {
    val membership = session
      .createDataFrame(
        Seq(
          ("hub", "CA", 4L),
          ("a1", "CA", 1L),
          ("a2", "CA", 1L),
          ("b1", "CB", 1L),
          ("b2", "CB", 1L),
          ("lone", "CL", 0L)
        )
      )
      .toDF("researcherId", "communityId", "nodeDegree")
      .withColumn("identityStatus", lit("resolved"))

    val edges = session
      .createDataFrame(
        Seq(("hub", "a1"), ("hub", "a2"), ("hub", "b1"), ("hub", "b2"))
      )
      .toDF("researcherA", "researcherB")

    val scored = ParticipationCoefficient.scoreMembership(
      membership,
      IdentityScope.ResolvedOnly,
      edges,
      config
    )

    def rowOf(id: String) = {
      val rows = scored.filter(col("researcherId") === id).take(1)
      assertEquals(rows.length, 1, "node " + id + " must have exactly one scored row")
      rows.head
    }

    // The hub's neighbour-community counts, asserted independently of the coefficient: this is the
    // quantity a reader can check by looking at the graph.
    val hub = rowOf("hub")
    assertEquals(hub.getLong(hub.fieldIndex("degree")), 4L)
    assertEquals(hub.getLong(hub.fieldIndex("distinctNeighbourCommunities")), 2L)
    assertEquals(hub.getLong(hub.fieldIndex("crossCommunityDegree")), 2L)
    // sum of squared shares is 2*(1/4)^2 + ... = 0.25 + 0.25 = 0.5, so P = 1 - 0.5 = 0.5
    assertEqualsDouble(
      hub.getDouble(hub.fieldIndex("communityNeighbourShareSquaredSum")),
      0.5,
      1e-9
    )
    assertEqualsDouble(hub.getDouble(hub.fieldIndex("bridgeScore")), 0.5, 1e-9)

    // A leaf inside one community keeps all collaboration inside it: P = 0, computed as 1 - 1.
    val a1 = rowOf("a1")
    assertEquals(a1.getLong(a1.fieldIndex("degree")), 1L)
    assertEqualsDouble(
      a1.getDouble(a1.fieldIndex("communityNeighbourShareSquaredSum")),
      1.0,
      1e-9,
      "a single-community node's squared shares must sum to 1.0, so P = 1 - 1.0 = 0 is COMPUTED"
    )
    assertEqualsDouble(a1.getDouble(a1.fieldIndex("bridgeScore")), 0.0, 1e-9)

    // A node with no edges has an undefined coefficient, published as null.
    val lone = rowOf("lone")
    assertEquals(lone.getLong(lone.fieldIndex("degree")), 0L)
    assert(lone.isNullAt(lone.fieldIndex("bridgeScore")), "an isolated node's score must be null")
    assertEquals(lone.getBoolean(lone.fieldIndex("bridgeDefined")), false)
    // The aggregates of a node with no neighbour are ZERO, not null: there is no neighbour community
    // rather than an unknown one, and a null here would be read downstream as "not measured".
    assertEquals(
      lone.getLong(lone.fieldIndex("distinctNeighbourCommunities")),
      0L,
      "an isolated node has no neighbour community, so the count is 0, not null"
    )
    assertEquals(
      lone.getLong(lone.fieldIndex("crossCommunityDegree")),
      0L,
      "an isolated node has no cross-community neighbour, so the count is 0, not null"
    )
    assertEqualsDouble(
      lone.getDouble(lone.fieldIndex("communityNeighbourShareSquaredSum")),
      0.0,
      1e-9,
      "an isolated node's squared-share sum is 0.0 by the empty-sum convention"
    )
  }

  test("every scored node's neighbour-community counts sum to its degree") {
    // k_ic must partition the degree: no neighbour counted twice, none dropped. Measured on the
    // counts themselves against the published degree, per scope.
    bridges.scopes.foreach { scope =>
      val membershipLike = scope.bridge.select(
        col("researcherId"),
        col("identityStatus"),
        col("communityId"),
        col("degree")
      )
      val kic = ParticipationCoefficient.neighbourCommunityCounts(
        // Rebuild the edge set the scope used, so the counts are of the same population.
        CommunityScopeEdges.of(graph, scope.scope),
        membershipLike
      )
      val sums = kic
        .groupBy(col("nodeId"))
        .agg(org.apache.spark.sql.functions.sum(col("neighbourCount")).as("kSum"))
        .take(SampleLimit)
        .map(r => r.getString(0) -> r.getLong(1))
        .toMap

      scope.bridge
        .filter(col("degree") > 0L)
        .select(col("researcherId"), col("degree"))
        .take(SampleLimit)
        .foreach { row =>
          val id = row.getString(0)
          assertEquals(
            sums.getOrElse(id, -1L),
            row.getLong(1),
            "scope " + scope.scope + ": sum of k_ic must equal degree for node " + id
          )
        }
    }
  }

  // -------------------------------------------------------------------------
  // Community pairs are derived from S6's cross edges, never recomputed.
  // -------------------------------------------------------------------------

  test("the community-pair table is empty exactly when the scope has no bridging edge") {
    val resolved = bridges.resolvedOnly
    assertEquals(resolved.counters.bridgingEdgeCount, 0L)
    assertEquals(resolved.counters.communityPairCount, 0L)
    // `sum()` over an empty frame is SQL null, not 0. This is the read that threw
    // `Value at index 0 is null` before it was mapped, so the empty case must be asserted on the
    // total specifically, not merely on the row count above.
    assertEquals(
      resolved.counters.totalBridgingEdgeCount,
      0L,
      "the sum of bridging edges over an empty pair frame is a measured 0, not a missing value"
    )
    assertEquals(
      resolved.communityPairs.count(),
      0L,
      "the fixture's resolved-only partition has no community boundary, so no pair can exist"
    )
  }

  test("each scope's bridging-edge count equals the S6 cross-edge row count, not a recomputation") {
    bridges.scopes.foreach { scope =>
      val communityScope = communities.scope(scope.scope)
      assertEquals(
        scope.counters.bridgingEdgeCount,
        communityScope.crossEdges.count(),
        "scope " + scope.scope + " must reuse S6's cross-edge rows"
      )
      assertEquals(
        scope.counters.totalBridgingEdgeCount,
        scope.counters.bridgingEdgeCount,
        "the pair-frame sum must equal the cross-edge row count in scope " + scope.scope
      )
    }
  }

  // -------------------------------------------------------------------------
  // Distribution and determinism.
  // -------------------------------------------------------------------------

  test("no score is collected to the driver; every read is bounded") {
    // The table is read only through take(SampleLimit) in this spec, and the job itself uses
    // aggregations. This asserts the bound is actually larger than the fixture, so a passing test
    // cannot be passing because the table was silently truncated.
    val rows = bridges.resolvedOnly.bridge.take(SampleLimit)
    assert(rows.length < SampleLimit, "the sample bound must exceed the fixture's node count")
  }

  test("the coefficient does not depend on the partition count") {
    val narrow = BridgeScores.build(
      session,
      communities,
      graph,
      BridgeConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = 1,
        highBridgeThreshold = BridgeConfig.FixtureThreshold,
        coverage = CoauthorshipFixture.CommunityJobConfig.coverage
      )
    )
    val wide = BridgeScores.build(
      session,
      communities,
      graph,
      BridgeConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = 7,
        highBridgeThreshold = BridgeConfig.FixtureThreshold,
        coverage = CoauthorshipFixture.CommunityJobConfig.coverage
      )
    )

    Vector(IdentityScope.ResolvedOnly, IdentityScope.IncludingProvisional).foreach { scopeName =>
      // Converted to Vector before comparing: `take` returns an Array, and MUnit compares Arrays by
      // reference identity, so two arrays with identical elements would still report "different".
      val a = narrow
        .scope(scopeName)
        .bridge
        .select(col("researcherId"), col("bridgeScore"), col("degree"))
        .take(SampleLimit)
        .map(r => (r.getString(0), if (r.isNullAt(1)) None else Some(r.getDouble(1)), r.getLong(2)))
        .toVector
        .sortBy(_._1)
      val b = wide
        .scope(scopeName)
        .bridge
        .select(col("researcherId"), col("bridgeScore"), col("degree"))
        .take(SampleLimit)
        .map(r => (r.getString(0), if (r.isNullAt(1)) None else Some(r.getDouble(1)), r.getLong(2)))
        .toVector
        .sortBy(_._1)
      assertEquals(a, b, "scope " + scopeName + " must score identically at 1 and 7 partitions")
    }
  }

  test("the full invariant pass reports zero violations in every check") {
    val report = BridgeInvariants.check(bridges, communities, graph, config)
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_.name), BridgeInvariants.CheckNames)
  }

  // -------------------------------------------------------------------------
  // An invariant must be able to fail. A check that has never fired is not
  // evidence that it can fire (the S5 round-3 lesson, repeated in S6).
  // -------------------------------------------------------------------------

  test("a corrupted degree makes an invariant fire, not pass") {
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge
      .withColumn(
        "crossCommunityDegree",
        col("crossCommunityDegree") + 1000L
      )
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "crossCommunityDegree > degree must be detected")
    assert(
      report.violation("bridge-cross-degree-matches-membership").exists(_ > 0L),
      "bridge-cross-degree-matches-membership must be non-zero, got " +
        report.violation("bridge-cross-degree-matches-membership").toString
    )
  }

  test("a corrupted score makes the range invariant fire") {
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge
      .withColumn("bridgeScore", col("bridgeScore") + 2.0)
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a score above 1 must be detected")
    assert(
      report.violation("bridge-score-in-range").exists(_ > 0L),
      "bridge-score-in-range must be non-zero"
    )
  }

  // B1 mutation tests. The biconditional must be driven by corrupting each side independently, so
  // a check that compares a derivation with itself cannot pass. Two corruptions, one per direction.

  test("corrupting degree alone makes the null-iff-degree-zero invariant fire") {
    // Set one node's degree to 0 while its score stays non-null. A check that compares
    // `bridgeDefined` with the score's nullness would not notice, because neither was touched.
    val clean = bridges.resolvedOnly
    val victim = clean.bridge
      .filter(col("degree") > 0L)
      .select(col("researcherId"))
      .take(1)
      .head
      .getString(0)

    val corruptedBridge = clean.bridge
      .withColumn(
        "degree",
        when(col("researcherId") === victim, lit(0L)).otherwise(col("degree"))
      )
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      !report.ok,
      "degree 0 with a non-null score must be detected; a self-comparing check would pass here"
    )
    assert(
      report.violation("bridge-score-null-iff-degree-zero").exists(_ > 0L),
      "bridge-score-null-iff-degree-zero must count the corrupted row, got " +
        report.violation("bridge-score-null-iff-degree-zero").toString
    )
    // The clean scope must still be clean.
    assert(BridgeInvariants.checkScope(clean, communities, config).ok)
  }

  test("nulling a positive-degree node's score makes the same invariant fire") {
    // The other direction: degree stays positive but the score is nulled.
    val clean = bridges.resolvedOnly
    val victim = clean.bridge
      .filter(col("degree") > 0L)
      .select(col("researcherId"))
      .take(1)
      .head
      .getString(0)

    val corruptedBridge = clean.bridge
      .withColumn(
        "bridgeScore",
        when(col("researcherId") === victim, lit(null).cast("double")).otherwise(col("bridgeScore"))
      )
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a positive-degree node with a null score must be detected")
    assert(
      report.violation("bridge-score-null-iff-degree-zero").exists(_ > 0L),
      "bridge-score-null-iff-degree-zero must count the corrupted row"
    )
  }

  test("a corrupted scope column makes the scope invariant fire") {
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge
      .withColumn("identityScope", org.apache.spark.sql.functions.lit("including-provisional"))
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a row in the wrong scope must be detected")
    assert(
      report.violation("bridge-scope-column-constant").exists(_ > 0L),
      "bridge-scope-column-constant must be non-zero"
    )
  }

  // -------------------------------------------------------------------------
  // Mutation tests for the checks rewritten after review round 2 (MJ-1).
  //
  // Each rewrote a check that previously compared two columns of one computed
  // frame. Each must now fail when the bridge output is corrupted away from
  // S6's independently measured value. A test that only asserts `checkScope`
  // still passes is worthless; every assertion below pins the specific check.
  // -------------------------------------------------------------------------

  test("a dropped node makes the node-identity check fire") {
    // Removing a row changes the row count and the identity set. The old count-only check
    // compared two counts of the same frame and could not see this at all.
    val clean = bridges.resolvedOnly
    val victim = clean.bridge.select(col("researcherId")).take(1).head.getString(0)
    val corruptedBridge = clean.bridge.filter(col("researcherId") =!= victim)
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a node missing from the bridge table must be detected")
    assert(
      report.violation("bridge-node-identity-matches-membership").exists(_ > 0L),
      "bridge-node-identity-matches-membership must be non-zero, got " +
        report.violation("bridge-node-identity-matches-membership").toString
    )
  }

  test("a duplicated node makes the node-identity check fire") {
    // A duplicate leaves the row count different and the identity multiset wrong, so this is
    // caught by the duplicate detector rather than the anti-join.
    val clean = bridges.resolvedOnly
    val victim = clean.bridge.select(col("researcherId")).take(1).head.getString(0)
    val duplicateRow = clean.bridge.filter(col("researcherId") === victim)
    val corruptedBridge = clean.bridge.union(duplicateRow)
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a duplicated bridge row must be detected")
    assert(
      report.violation("bridge-node-identity-matches-membership").exists(_ > 0L),
      "bridge-node-identity-matches-membership must count the duplicate"
    )
  }

  test("a corrupted cross-community degree makes the membership degree check fire") {
    // Shift every cross-community degree by one so it disagrees with S6's `crossCommunityDegrees`.
    // The previous check compared the bridge's degree with the bridge's own crossCommunityDegree.
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge
      .withColumn("crossCommunityDegree", col("crossCommunityDegree") + 1L)
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a cross-community degree that disagrees with S6 must be detected")
    assert(
      report.violation("bridge-cross-degree-matches-membership").exists(_ > 0L),
      "bridge-cross-degree-matches-membership must be non-zero"
    )
  }

  test("a stuck high-bridge flag makes the flag-population check fire") {
    // Flag every defined node. The per-row biconditional would still be satisfied wherever the
    // score is genuinely above the threshold, but the flagged population no longer matches the
    // number of scores above the threshold, which is what the check now compares.
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge.withColumn("isCommunityBoundaryNode", lit(true))
    val corrupted = clean.copy(
      bridge = corruptedBridge,
      scopeEdges = clean.scopeEdges,
      counters = BridgeCounters(
        scope = clean.counters.scope,
        researcherNodes = clean.counters.researcherNodes,
        definedScoreNodes = clean.counters.definedScoreNodes,
        undefinedScoreNodes = clean.counters.undefinedScoreNodes,
        highBridgeNodes = corruptedBridge.filter(col("isCommunityBoundaryNode")).count(),
        communityCount = clean.counters.communityCount,
        communityPairCount = clean.counters.communityPairCount,
        bridgingEdgeCount = clean.counters.bridgingEdgeCount,
        totalBridgingEdgeCount = clean.counters.totalBridgingEdgeCount,
        policyVersion = clean.counters.policyVersion
      )
    )

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a flag population larger than the score population must be detected")
    assert(
      report.violation("bridge-high-flag-population").exists(_ > 0L),
      "bridge-high-flag-population must be non-zero, got " +
        report.violation("bridge-high-flag-population").toString
    )
  }

  test("a corrupted participation member count makes the membership check fire") {
    val clean = bridges.resolvedOnly
    val corruptedParticipation = clean.participation
      .withColumn("memberCount", col("memberCount") + 1L)
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a member count disagreeing with S6 membership must be detected")
    assert(
      report.violation("participation-member-count-matches-membership").exists(_ > 0L),
      "participation-member-count-matches-membership must be non-zero"
    )
  }

  test("a corrupted participation defined count makes the defined-membership check fire") {
    val clean = bridges.resolvedOnly
    val corruptedParticipation = clean.participation
      .withColumn("definedMemberCount", col("definedMemberCount") + 1L)
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a defined count disagreeing with S6 membership must be detected")
    assert(
      report.violation("participation-defined-count-matches-membership").exists(_ > 0L),
      "participation-defined-count-matches-membership must be non-zero"
    )
  }
  test("a corrupted participation cross-edge count makes the cross-edge check fire") {
    // The previous check was `crossEdgeCount < 0`, which a count can never satisfy.
    val clean = bridges.resolvedOnly
    val corruptedParticipation = clean.participation
      .withColumn("crossEdgeCount", col("crossEdgeCount") + 1L)
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a cross-edge count disagreeing with S6 crossEdges must be detected")
    assert(
      report.violation("participation-cross-count-matches-cross-edges").exists(_ > 0L),
      "participation-cross-count-matches-cross-edges must be non-zero"
    )
  }

  test("a dropped community makes the participation row check fire") {
    // A set comparison, so removing one community is caught even though a count could be
    // restored by adding a different one.
    val clean = bridges.resolvedOnly
    val victim = clean.participation.select(col("communityId")).take(1).head.getString(0)
    val corruptedParticipation = clean.participation.filter(col("communityId") =!= victim)
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a missing community row must be detected")
    assert(
      report.violation("participation-row-per-community").exists(_ > 0L),
      "participation-row-per-community must be non-zero"
    )
  }

  test("every rewritten check reports zero on an uncorrupted build") {
    // The counterpart to the mutation tests: a check that always fires is as useless as one that
    // never fires. All twenty-two checks must be zero on the real output.
    val clean = bridges.resolvedOnly
    val report = BridgeInvariants.checkScope(clean, communities, config)
    assert(report.ok, "an uncorrupted build must pass every check: " + report.render)
    assertEquals(report.violations.map(_.name), BridgeInvariants.CheckNames)
    assertEquals(report.violations.size, 22)
  }

  // -------------------------------------------------------------------------
  // Mutation tests for the checks added by review round 2's MJ-1 repair.
  //
  // The four checks replaced by that repair are pinned here too, because the
  // point of the repair was that they were *unfalsifiable*, not merely wrong:
  // a test that only asserts the clean pass would not show that.
  // -------------------------------------------------------------------------

  test("a dropped edge makes the degree-vs-neighbour-count check fire") {
    // Remove one undirected edge from the scope's own input. The independent fold then sees one
    // fewer neighbour for each endpoint, while the already-computed bridge rows still carry the
    // old degree and cross-degree. That is exactly a bridge scored from a different edge set than
    // the one it claims, and it must be caught.
    val clean = bridges.resolvedOnly
    val dropped = clean.scopeEdges.limit(clean.scopeEdges.count().toInt - 1)
    val corrupted = clean.copy(scopeEdges = dropped)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(!report.ok, "a bridge scored from a different edge set must be detected")
    assert(
      report.violation("bridge-degree-matches-neighbour-count").exists(_ > 0L),
      "bridge-degree-matches-neighbour-count must be non-zero"
    )
  }

  test("a dropped edge breaks the node-aggregate edge count") {
    val clean = bridges.resolvedOnly
    val dropped = clean.scopeEdges.limit(clean.scopeEdges.count().toInt - 1)
    val corrupted = clean.copy(scopeEdges = dropped)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      report.violation("node-aggregate-edge-count-reconciles").exists(_ > 0L),
      "sum(degree) = 2 x resolvable pairs must fail when an edge is removed, got " +
        report.violation("node-aggregate-edge-count-reconciles").toString
    )
  }

  test("an inflated neighbour-community count violates the partitioned bound") {
    // `distinctNeighbourCommunities` may not exceed the node's independent distinct-neighbour
    // count. Previously the check compared it with `degree`, both inside the same scored frame.
    val clean = bridges.resolvedOnly
    val corruptedBridge = clean.bridge
      .withColumn("distinctNeighbourCommunities", col("degree") + 5L)
    val corrupted = clean.copy(bridge = corruptedBridge, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      report.violation("bridge-partitioned-neighbour-bound").exists(_ > 0L),
      "bridge-partitioned-neighbour-bound must be non-zero"
    )
  }

  test("a corrupted max score makes the max-aggregate check fire") {
    val clean = bridges.resolvedOnly
    val victim = clean.participation
      .filter(col("definedMemberCount") > 0L)
      .select(col("communityId"))
      .take(1)
      .head
      .getString(0)
    val corruptedParticipation = clean.participation.withColumn(
      "maxBridgeScore",
      when(col("communityId") === victim, lit(0.987)).otherwise(col("maxBridgeScore"))
    )
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      report.violation("participation-max-score-matches-membership").exists(_ > 0L),
      "participation-max-score-matches-membership must be non-zero"
    )
  }

  test("a corrupted mean score makes the mean-aggregate check fire") {
    val clean = bridges.resolvedOnly
    val victim = clean.participation
      .filter(col("definedMemberCount") > 0L)
      .select(col("communityId"))
      .take(1)
      .head
      .getString(0)
    val corruptedParticipation = clean.participation.withColumn(
      "meanBridgeScore",
      when(col("communityId") === victim, lit(0.812)).otherwise(col("meanBridgeScore"))
    )
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      report.violation("participation-mean-score-matches-membership").exists(_ > 0L),
      "participation-mean-score-matches-membership must be non-zero"
    )
  }

  test("a fabricated zero mean for a community with no defined member must be detected") {
    // The empty-aggregate rule. A community of isolated nodes has no defined member, so its mean is
    // undefined; publishing 0.0 would claim "the average bridge score here is zero", which is a
    // different and false statement. `avg` over an empty group is SQL null, so this is what
    // production code produces; the corruption below is what a naive `coalesce(..., 0.0)` would.
    val clean = bridges.resolvedOnly
    val corruptedParticipation = clean.participation.withColumn(
      "meanBridgeScore",
      when(col("definedMemberCount") === 0L, lit(0.0)).otherwise(col("meanBridgeScore"))
    )
    val corrupted =
      clean.copy(participation = corruptedParticipation, scopeEdges = clean.scopeEdges)

    val report = BridgeInvariants.checkScope(corrupted, communities, config)
    assert(
      report.violation("participation-member-score-consistency").exists(_ > 0L) ||
        report.violation("participation-mean-score-matches-membership").exists(_ > 0L),
      "a fabricated zero mean must be caught by the aggregate or the consistency check"
    )
  }

  test("the partition is empty exactly when the node population is empty") {
    // An empty-aggregate boundary, asserted rather than assumed: every per-community aggregate the
    // job publishes is a function of the node population, so a scope with no nodes must produce no
    // communities and no pairs, and `sum()` over the empty pair frame must read 0, not null.
    val emptyMembership = session
      .createDataFrame(Seq((0, "x")).map(_ => ("nothing", "", 0L)))
      .toDF("researcherId", "communityId", "nodeDegree")
      .filter(col("researcherId") =!= "nothing")
      .withColumn("identityStatus", lit("resolved"))

    val emptyEdges = session
      .createDataFrame(Seq((0, "x")).map(_ => ("a", "b")))
      .toDF("researcherA", "researcherB")
      .filter(col("researcherA") =!= "a")

    val scored = ParticipationCoefficient.scoreMembership(
      emptyMembership,
      IdentityScope.ResolvedOnly,
      emptyEdges,
      config
    )
    assertEquals(scored.count(), 0L, "an empty population must score no nodes")

    val pairs = session
      .createDataFrame(Seq((0, "x")).map(_ => ("CA", "CB", 1L)))
      .toDF("communityLow", "communityHigh", "bridgingEdgeCount")
      .filter(col("communityLow") =!= "CA")
    val total = pairs
      .agg(org.apache.spark.sql.functions.sum(col("bridgingEdgeCount")).as("t"))
      .take(1)
      .head
      .getAs[java.lang.Long](0)
    assert(total == null, "sum() over an empty frame is SQL null; the caller must map it to 0")
  }

  test("an isolated node inside a populated scope keeps zero aggregates and a null score") {
    // The lone-node assertions the round-2 review found missing at scope level: the fixture has one
    // isolated node (`hhh`), and the whole build must still publish it with null score, degree 0 and
    // integer-zero (not null) aggregate counts, in BOTH scopes.
    Vector(IdentityScope.ResolvedOnly, IdentityScope.IncludingProvisional).foreach { scopeName =>
      val scope = bridges.scope(scopeName)
      val rows = scope.bridge
        .filter(col("degree") === 0L)
        .select(
          col("researcherId"),
          col("bridgeScore"),
          col("bridgeDefined"),
          col("distinctNeighbourCommunities"),
          col("communityNeighbourShareSquaredSum"),
          col("crossCommunityDegree"),
          col("isCommunityBoundaryNode")
        )
        .take(SampleLimit)

      assert(
        rows.nonEmpty,
        "scope " + scopeName + " must publish at least one degree-zero node for this to test"
      )
      rows.foreach { row =>
        val id = row.getString(0)
        assert(row.isNullAt(1), "scope " + scopeName + ": " + id + " must have a null score")
        assertEquals(row.getBoolean(2), false, "scope " + scopeName + ": " + id + " undefined")
        assertEquals(
          row.getLong(3),
          0L,
          "scope " + scopeName + ": " + id + " has no neighbour community, so 0 not null"
        )
        assertEqualsDouble(
          row.getDouble(4),
          0.0,
          1e-12,
          "scope " + scopeName + ": " + id + " has an empty-sum share of 0.0"
        )
        assertEquals(
          row.getLong(5),
          0L,
          "scope " + scopeName + ": " + id + " has no cross-community neighbour, so 0 not null"
        )
        // A null score cannot be at or above the threshold, so the flag must be false. This is the
        // lone-node half of the flag-population rule; the mutation test covers the other half.
        assertEquals(
          row.getBoolean(6),
          false,
          "scope " + scopeName + ": " + id + " must not be flagged as a boundary node"
        )
      }
    }
  }

  // -------------------------------------------------------------------------
  // Configuration is validated before any Spark job runs.
  // -------------------------------------------------------------------------

  test("an out-of-range threshold is rejected before any job runs") {
    Vector(0.0, -0.5, 1.5).foreach { bad =>
      val invalid = BridgeConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = 3,
        highBridgeThreshold = bad,
        coverage = CoauthorshipFixture.CommunityJobConfig.coverage
      )
      assert(!invalid.isValid, "threshold " + bad.toString + " must be rejected")
      intercept[IllegalArgumentException] {
        invalid.requireValid()
      }
    }
  }

  test("a non-positive partition count is rejected before any job runs") {
    val invalid = BridgeConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 0,
      highBridgeThreshold = 0.5,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] {
      invalid.requireValid()
    }
  }

  test("a window that disagrees with the community result is rejected") {
    val shifted = BridgeConfig(
      window = dev.scholarchain.spark.model.GraphWindow(2010, 2026),
      partitionCount = 3,
      highBridgeThreshold = 0.5,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    intercept[IllegalArgumentException] {
      BridgeScores.build(session, communities, graph, shifted)
    }
  }

  test("an unknown scope name is rejected") {
    intercept[IllegalArgumentException] {
      bridges.scope("no-such-scope")
    }
  }

  // -------------------------------------------------------------------------
  // The deferred tie-break differential test from review round 6c.
  //
  // This is the test that round 6b found missing: the S6 test pins the fixture's
  // outcome but never runs a reversed rule. Here the reversed rule IS run, on a
  // graph designed so the two rules provably produce different partitions.
  // -------------------------------------------------------------------------

  test("a reversed tie-break provably produces a different partition on a two-centre graph") {
    // The graph and the round-1 support vectors are documented in `LabelPropagationTieBreak`. The
    // short version, derived from the rule rather than from the harness's output:
    //
    //   m      supports {a:1, bridge:1, m:1}       three-way tie at 1
    //   bridge supports {bridge:1, m:1, z:1}       three-way tie at 1
    //   z      supports {b:1, bridge:1, z:1}       three-way tie at 1
    //   a      supports {a:1, m:1}                 tie at 1
    //   b      supports {b:1, z:1}                 tie at 1
    //
    // So the comparator decides every node, not just `bridge`. An earlier version of this test
    // called the `bridge` tie "between m and z", which was wrong.
    //
    //   smallest wins: m->a, a->a, z->b, b->b, bridge->bridge
    //   largest wins:  m->m, a->m, z->z, b->z, bridge->z
    val initial = Map("m" -> "m", "a" -> "a", "z" -> "z", "b" -> "b", "bridge" -> "bridge")

    // Assert the support vectors themselves first, so a change to the harness's scoring shows up
    // here rather than being absorbed into a downstream expectation.
    assertEquals(
      LabelPropagationTieBreak.support("bridge", initial),
      Map("bridge" -> 1, "m" -> 1, "z" -> 1),
      "bridge must tie across all three labels; this is the fact the earlier version got wrong"
    )
    assertEquals(
      LabelPropagationTieBreak.support("m", initial),
      Map("a" -> 1, "bridge" -> 1, "m" -> 1)
    )

    val smallest = LabelPropagationTieBreak.afterOneRound(minWins = true)
    val largest = LabelPropagationTieBreak.afterOneRound(minWins = false)

    assert(
      smallest != largest,
      "the two tie-break rules must not produce the same assignment on this graph"
    )
    assertEquals(smallest("bridge"), "bridge")
    assertEquals(largest("bridge"), "z")
    assertEquals(smallest("m"), "a")
    assertEquals(largest("m"), "m")
    assertEquals(smallest("z"), "b")
    assertEquals(largest("z"), "z")
  }

  test("the differential graph's assignment is stable, not an artefact of one round") {
    // Divergence alone is weak evidence: two rules could differ after one round and then converge
    // on the same fixed point. The fixed points themselves are asserted, so the claim "the two rules
    // provably produce different partitions" rests on the settled assignment, not on one round.
    //
    //   smallest wins: {m, a, bridge} settle on `a`;  {z, b} settle on `b`
    //   largest wins:  {m, a} settle on `m`;          {z, b, bridge} settle on `z`
    val smallestFixed = LabelPropagationTieBreak.settle(minWins = true)
    val largestFixed = LabelPropagationTieBreak.settle(minWins = false)

    assert(
      smallestFixed != largestFixed,
      "the two rules must still disagree at their fixed points, not only after one round"
    )

    assertEquals(smallestFixed.get("m"), Some("a"), "smallest: m settles on a")
    assertEquals(smallestFixed.get("a"), Some("a"), "smallest: a settles on a")
    assertEquals(smallestFixed.get("bridge"), Some("a"), "smallest: bridge settles on a")
    assertEquals(smallestFixed.get("z"), Some("b"), "smallest: z settles on b")
    assertEquals(smallestFixed.get("b"), Some("b"), "smallest: b settles on b")

    assertEquals(largestFixed.get("m"), Some("m"), "largest: m settles on m")
    assertEquals(largestFixed.get("a"), Some("m"), "largest: a settles on m")
    assertEquals(largestFixed.get("z"), Some("z"), "largest: z settles on z")
    assertEquals(largestFixed.get("b"), Some("z"), "largest: b settles on z")
    assertEquals(largestFixed.get("bridge"), Some("z"), "largest: bridge settles on z")
  }

  // -------------------------------------------------------------------------
  // Review round S14 (MJ-2): every check carries a class, and the classes agree
  // with the code. A check added without a label used to be invisible, which is
  // how a self-comparison could be reported as an independent measurement.
  // -------------------------------------------------------------------------

  test("bridge: every check carries exactly one class label") {
    assert(
      BridgeInvariants.classesAreComplete,
      "BridgeInvariants.CheckClasses must label every entry of CheckNames exactly once with " +
        "'independent', 'a' or 'b'; got " + BridgeInvariants.CheckClasses.toString
    )
  }

}
