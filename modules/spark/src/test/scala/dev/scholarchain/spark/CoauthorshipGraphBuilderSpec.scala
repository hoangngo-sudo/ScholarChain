package dev.scholarchain.spark

import org.apache.spark.sql.Row
import org.apache.spark.sql.functions.array_contains
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.size

import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorEdge
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipCounters
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.graph.CoauthorshipInvariants
import dev.scholarchain.spark.graph.CoauthorshipRows
import dev.scholarchain.spark.graph.CoauthorshipSchemas
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.io.Phase5DecisionReader
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.model.ResolutionStatus
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the temporal coauthorship graph on a hand-checkable fixture.
  *
  * Every number asserted here is decidable by reading the scenario in [[CoauthorshipFixture]]: the
  * fixture has four Phase 5 identity claims, eleven unordered authorship-fact pairs, two self
  * pairs, one pair with an endpoint that has no node, one undated work, one pair observed twice on
  * one work, and one conflicted cluster whose two members are two **provisional** nodes - so its
  * work yields one `provisional` edge and never a self-loop (human decision D1(b)).
  *
  * The bounded read helper uses `take(64)`: the fixture has at most five edges, so 64 is a sample
  * bound, never a collection of a production graph.
  */
class CoauthorshipGraphBuilderSpec extends SparkSuite {

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.create("coauthorship")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.Window)
    graph = CoauthorshipGraphBuilder.build(session, tables, CoauthorshipFixture.Config)
  }

  /** The ordered edge rows of one graph, read with the stated sample bound. */
  private def rows(of: CoauthorshipGraph): Vector[Row] =
    of.edges.take(SampleLimit).toVector

  /** A deterministic rendering of one row, used to compare two builds without relying on the
    * `toString` of an array-valued cell.
    */
  private def render(row: Row): String =
    Vector(
      row.getAs[String]("pairKey"),
      row.getAs[String]("researcherA"),
      row.getAs[String]("researcherB"),
      row.getAs[String]("researcherAStatus"),
      row.getAs[String]("researcherBStatus"),
      row.getAs[String]("identityProvenance"),
      row.getAs[Long]("jointPublicationCount").toString,
      row.getAs[Int]("firstCollaborationYear").toString,
      row.getAs[Int]("lastCollaborationYear").toString,
      row.getAs[Seq[String]]("evidenceWorkIds").mkString(","),
      row.getAs[Seq[String]]("evidenceSnapshotIds").mkString(","),
      row.getAs[Boolean]("evidenceTruncated").toString,
      row.getAs[Long]("observationCount").toString,
      row.getAs[String]("policyVersion"),
      row.getAs[Int]("windowStartYear").toString,
      row.getAs[Int]("windowEndYear").toString
    ).mkString(" | ")

  private def byPair(of: CoauthorshipGraph): Map[(String, String), Row] =
    rows(of).map(row => pairOf(row) -> row).toMap

  private def pairOf(row: Row): (String, String) =
    (row.getAs[String]("researcherA"), row.getAs[String]("researcherB"))

  /** The canonical order of the two provisional nodes of the conflicted cluster on `W7`.
    *
    * The two ids are derived from the mentions, so the test can name them without recomputing any
    * production logic: `Researcher.provisionalIdFor` is S1's derivation, asserted by S1's own
    * suite, and this suite only uses it to say which pair the edge must join.
    */
  private val provisionalPair: (String, String) =
    orderedPair(
      Researcher.provisionalIdFor(CoauthorshipFixture.ConflictedMentionOne),
      Researcher.provisionalIdFor(CoauthorshipFixture.ConflictedMentionTwo)
    )

  private def orderedPair(first: String, second: String): (String, String) =
    if (first.compareTo(second) < 0) (first, second) else (second, first)

  test("pair weights count distinct works and both collaboration years are the work years") {
    val pairs = byPair(graph)
    // Five rows: four between Phase 5 identity claims and one between the two provisional nodes.
    assertEquals(pairs.size, 5)
    val resolvedPairs = Set(
      (CoauthorshipFixture.Alice, CoauthorshipFixture.Bob),
      (CoauthorshipFixture.Alice, CoauthorshipFixture.Carol),
      (CoauthorshipFixture.Bob, CoauthorshipFixture.Carol),
      (CoauthorshipFixture.Carol, CoauthorshipFixture.Dave)
    )
    assert(resolvedPairs.subsetOf(pairs.keySet), pairs.keySet.toString)
    assertEquals(pairs.keySet.diff(resolvedPairs), Set(provisionalPair))

    val ab = pairs((CoauthorshipFixture.Alice, CoauthorshipFixture.Bob))
    assertEquals(ab.getAs[Long]("jointPublicationCount"), 2L)
    assertEquals(ab.getAs[Int]("firstCollaborationYear"), 2001)
    assertEquals(ab.getAs[Int]("lastCollaborationYear"), 2005)
    assertEquals(ab.getAs[Long]("observationCount"), 2L)
    assertEquals(
      ab.getAs[Seq[String]]("evidenceWorkIds").toVector,
      Vector(CoauthorshipFixture.WorkOne, CoauthorshipFixture.WorkTwo)
    )

    val ac = pairs((CoauthorshipFixture.Alice, CoauthorshipFixture.Carol))
    assertEquals(ac.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(ac.getAs[Int]("firstCollaborationYear"), 2005)
    assertEquals(ac.getAs[Int]("lastCollaborationYear"), 2005)
    assertEquals(ac.getAs[Long]("observationCount"), 1L)

    val bc = pairs((CoauthorshipFixture.Bob, CoauthorshipFixture.Carol))
    assertEquals(bc.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(bc.getAs[Int]("firstCollaborationYear"), 2005)
    assertEquals(bc.getAs[Int]("lastCollaborationYear"), 2005)

    // The same pair observed twice on one work is one work, two observations.
    val cd = pairs((CoauthorshipFixture.Carol, CoauthorshipFixture.Dave))
    assertEquals(cd.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(cd.getAs[Long]("observationCount"), 2L)
    assertEquals(cd.getAs[Int]("firstCollaborationYear"), 2006)
    assertEquals(cd.getAs[Int]("lastCollaborationYear"), 2006)
  }

  test("every row is canonically ordered and named by the repository coauthor-edge id") {
    val edges = rows(graph)
    assertEquals(edges.length, 5)
    edges.foreach { row =>
      val first = row.getAs[String]("researcherA")
      val second = row.getAs[String]("researcherB")
      assert(first.compareTo(second) < 0, "pair " + first + " / " + second + " is not ordered")
      val forward = StableIdentifiers.coauthorEdgeId(
        first,
        second,
        CoauthorshipFixture.Window.startYear,
        CoauthorshipFixture.Window.endYear,
        CoauthorshipGraphBuilder.PolicyVersion
      )
      val reversed = StableIdentifiers.coauthorEdgeId(
        second,
        first,
        CoauthorshipFixture.Window.startYear,
        CoauthorshipFixture.Window.endYear,
        CoauthorshipGraphBuilder.PolicyVersion
      )
      assertEquals(forward.toOption, Some(row.getAs[String]("pairKey")))
      assertEquals(reversed.toOption, Some(row.getAs[String]("pairKey")))
      assertEquals(row.getAs[String]("policyVersion"), CoauthorshipGraphBuilder.PolicyVersion)
    }
  }

  test("two mentions that resolve into one researcher drop as a self pair, never as a loop") {
    assertEquals(graph.counters.selfPairsDropped, 2L)
    assertEquals(
      graph.edges.filter(col("researcherA") === col("researcherB")).count(),
      0L
    )
  }

  test("a conflicted cluster's two members are two provisional nodes whose work yields one edge") {
    assertEquals(graph.counters.conflictedClusterNoClaim, 1L)
    assertEquals(
      graph.counters.conflictedClusterNoClaim,
      tables.counters.conflictedClusterNoClaim
    )
    val mentions = tables.mentions
      .filter(
        col("authorMentionId").isin(
          CoauthorshipFixture.ConflictedMentionOne,
          CoauthorshipFixture.ConflictedMentionTwo
        )
      )
      .take(SampleLimit)
      .toVector
    assertEquals(mentions.length, 2)
    mentions.foreach { row =>
      assertEquals(row.getAs[String]("workId"), CoauthorshipFixture.WorkSeven)
      assertEquals(row.getAs[String]("resolutionStatus"), ResolutionStatus.Unresolved)
      assertEquals(row.getAs[String]("resolvedIdentityId"), null)
    }
    // Four resolved identities exist, and the conflicted cluster contributes two provisional nodes.
    assertEquals(tables.researchers.count(), 4L)
    assertEquals(tables.counters.provisionalNodesCreated, 2L)
    assertEquals(tables.counters.researcherNodes, 6L)
    // The single pair with an endpoint that has no node is Erin's mention on W5, not this cluster.
    assertEquals(graph.counters.unresolvedEndpointDropped, 1L)
    assertEquals(graph.counters.selfPairsDropped, 2L)
    assertEquals(rows(graph).length, 5)

    // The pair is an edge with two provisional endpoints, marked `provisional`, and never a
    // self-loop: the two nodes are distinct even though one conflicted cluster named both.
    val edge = byPair(graph)(provisionalPair)
    assertEquals(edge.getAs[String]("researcherAStatus"), IdentityStatus.Provisional)
    assertEquals(edge.getAs[String]("researcherBStatus"), IdentityStatus.Provisional)
    assertEquals(edge.getAs[String]("identityProvenance"), IdentityProvenance.Provisional)
    assertEquals(edge.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(edge.getAs[Int]("firstCollaborationYear"), 2007)
    assertEquals(edge.getAs[Int]("lastCollaborationYear"), 2007)
    assertEquals(
      edge.getAs[Seq[String]]("evidenceWorkIds").toVector,
      Vector(CoauthorshipFixture.WorkSeven)
    )
    assertNotEquals(edge.getAs[String]("researcherA"), edge.getAs[String]("researcherB"))
    assertEquals(
      graph.edges.filter(col("identityProvenance") === IdentityProvenance.Provisional).count(),
      1L
    )
    assertEquals(
      graph.edges.filter(col("identityProvenance") === IdentityProvenance.Mixed).count(),
      0L
    )
  }

  test("a pair with an unresolved endpoint produces no edge and keeps its mention row") {
    val mention = tables.mentions
      .filter(col("authorMentionId") === CoauthorshipFixture.UnclaimedMention)
      .take(SampleLimit)
      .toVector
    assertEquals(mention.length, 1)
    assertEquals(mention.head.getAs[String]("workId"), CoauthorshipFixture.WorkFive)
    assertEquals(mention.head.getAs[String]("resolutionStatus"), ResolutionStatus.Unresolved)
    assertEquals(mention.head.getAs[String]("resolvedIdentityId"), null)
    assertEquals(mention.head.getAs[String]("sourceRecordId"), "fixture/an/11")
    // W5 supports no edge at all: its only pair has an unresolved endpoint.
    assertEquals(
      graph.edges
        .filter(array_contains(col("evidenceWorkIds"), lit(CoauthorshipFixture.WorkFive)))
        .count(),
      0L
    )
  }

  test("a 2001-2003 window keeps only the 2001 pair and reports every other drop reason") {
    val narrow =
      CoauthorshipGraphBuilder.build(session, tables, CoauthorshipFixture.NarrowConfig)
    val edges = rows(narrow)
    assertEquals(edges.length, 1)
    val row = edges.head
    assertEquals(row.getAs[String]("researcherA"), CoauthorshipFixture.Alice)
    assertEquals(row.getAs[String]("researcherB"), CoauthorshipFixture.Bob)
    assertEquals(row.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(row.getAs[Int]("firstCollaborationYear"), 2001)
    assertEquals(row.getAs[Int]("lastCollaborationYear"), 2001)
    assertEquals(
      row.getAs[Seq[String]]("evidenceWorkIds").toVector,
      Vector(CoauthorshipFixture.WorkOne)
    )
    assertEquals(row.getAs[Int]("windowStartYear"), 2001)
    assertEquals(row.getAs[Int]("windowEndYear"), 2003)
    assertEquals(narrow.tableName, "coauthored-with_w2001-2003")

    val counters = narrow.counters
    assertEquals(counters.workAuthorPairObservations, 11L)
    assertEquals(counters.classifiedPairObservations, 11L)
    assertEquals(counters.selfPairsDropped, 2L)
    assertEquals(counters.unresolvedEndpointDropped, 1L)
    // W4 has no year, so it is dropped before the window test - in both windows.
    assertEquals(counters.yearUnknownDropped, 1L)
    // W2 (3 observations), W6 (2 observations) and W7 (1 observation) are dated but outside
    // 2001-2003. The number is measured by the out-of-window predicate itself, not by subtraction.
    assertEquals(counters.outOfWindowDropped, 6L)
    assertEquals(counters.inWindowPairObservations, 1L)
    assertEquals(counters.distinctPairWorkFacts, 1L)
    assertEquals(counters.repeatPairWorkObservations, 0L)
    assertEquals(counters.additionalPairWorkFacts, 0L)
    assertEquals(counters.pairsEmitted, 1L)
    assertEquals(counters.pairsEmittedResolvedOnly, 1L)
    assertEquals(counters.pairsEmittedProvisionalOnly, 0L)
    assertEquals(counters.pairsEmittedMixed, 0L)
    assert(counters.reconciles, counters.render)
    // Same rule, different bounds: the two windows stay comparable.
    assertEquals(counters.inclusionRule, graph.counters.inclusionRule)
    assertEquals(counters.windowStartYear, 2001)
    assertEquals(counters.windowEndYear, 2003)
  }

  test("two builds of the same input produce identical rows in identical order") {
    val second = CoauthorshipGraphBuilder.build(session, tables, CoauthorshipFixture.Config)
    assertEquals(rows(second).map(render), rows(graph).map(render))
    assertEquals(second.counters, graph.counters)
  }

  test("the evidence list is capped and says so on the row that was capped") {
    val capped =
      CoauthorshipGraphBuilder.build(session, tables, CoauthorshipFixture.TruncatedConfig)
    val pairs = byPair(capped)
    val ab = pairs((CoauthorshipFixture.Alice, CoauthorshipFixture.Bob))
    assertEquals(ab.getAs[Long]("jointPublicationCount"), 2L)
    assertEquals(ab.getAs[Seq[String]]("evidenceWorkIds").toVector.length, 1)
    assertEquals(ab.getAs[Boolean]("evidenceTruncated"), true)
    // A pair supported by one work is not truncated by a cap of one.
    val ac = pairs((CoauthorshipFixture.Alice, CoauthorshipFixture.Carol))
    assertEquals(ac.getAs[Boolean]("evidenceTruncated"), false)
    val uncapped = byPair(graph)((CoauthorshipFixture.Alice, CoauthorshipFixture.Bob))
    assertEquals(uncapped.getAs[Boolean]("evidenceTruncated"), false)
    assertEquals(
      uncapped.getAs[Seq[String]]("evidenceWorkIds").toVector.length,
      2
    )
  }

  test("the counters report the fixture exactly and every observation is accounted for") {
    val counters = graph.counters
    assertEquals(counters.authoredEdgesRead, 16L)
    // The two members of the conflicted cluster are disputed-mention endpoints; Erin's mention has
    // no node at all. Both numbers are measured, and neither is derived from the other.
    assertEquals(counters.authoredEdgesProvisionalEndpoint, 2L)
    assertEquals(counters.authoredEdgesWithoutEndpointNode, 1L)
    assertEquals(counters.authoredEdgesWithoutWorkNode, 0L)
    assertEquals(counters.worksConsidered, 7L)
    assertEquals(counters.workAuthorPairObservations, 11L)
    assertEquals(counters.equalEdgeIdPairObservations, 0L)
    assertEquals(counters.equalEdgeIdSelfPairs, 0L)
    assertEquals(counters.equalEdgeIdUnresolvedPairs, 0L)
    assertEquals(counters.classifiedPairObservations, 11L)
    assertEquals(counters.selfPairsDropped, 2L)
    assertEquals(counters.unresolvedEndpointDropped, 1L)
    assertEquals(counters.yearUnknownDropped, 1L)
    assertEquals(counters.outOfWindowDropped, 0L)
    assertEquals(counters.inWindowPairObservations, 7L)
    assertEquals(counters.distinctPairWorkFacts, 6L)
    assertEquals(counters.repeatPairWorkObservations, 1L)
    assertEquals(counters.additionalPairWorkFacts, 1L)
    assertEquals(counters.pairsEmitted, 5L)
    assertEquals(counters.pairsEmittedResolvedOnly, 4L)
    assertEquals(counters.pairsEmittedProvisionalOnly, 1L)
    assertEquals(counters.pairsEmittedMixed, 0L)
    assertEquals(counters.pairsEmittedWithProvisional, 1L)
    assertEquals(counters.identityProvenanceConflicts, 0L)
    assertEquals(counters.conflictedClusterNoClaim, 1L)
    assertEquals(counters.windowStartYear, 2000)
    assertEquals(counters.windowEndYear, 2026)
    assertEquals(counters.evidenceWorkIdLimit, CoauthorshipFixture.EvidenceWorkIdLimit)
    assert(counters.reconciles, counters.render)

    // The six identities are checked one by one, so a failure names the broken one.
    assertEquals(counters.reconciliationFailures, Vector.empty[String])
    // Seven: the six class identities plus the giant-team cap's own accounting identity.
    assertEquals(counters.identities.length, 7)
    counters.identities.foreach { entry =>
      assertEquals(entry._2, entry._3, entry._1)
    }

    // The output partition count is the configured number, not the session's shuffle width.
    assertEquals(counters.outputPartitionCount, CoauthorshipFixture.PartitionCount)
    assertEquals(counters.shufflePartitions, 4)

    // The map is name-sorted, so a manifest built from it is byte-stable.
    assertEquals(
      counters.asMap.map(entry => entry._1).sorted,
      counters.asMap.map(entry => entry._1)
    )
    assert(counters.render.contains("pairs-emitted=5"), counters.render)
    assert(counters.render.contains("inclusion-rule="), counters.render)
    // The whole rendered counter line, so a manifest that quotes it is checked against a value the
    // fixture asserts rather than a value a report retyped.
    assertEquals(
      counters.render,
      "additional-pair-work-facts=1 authored-edges-provisional-endpoint=2 " +
        "authored-edges-read=16 authored-edges-without-endpoint-node=1 " +
        "authored-edges-without-work-node=0 classified-pair-observations=11 " +
        "conflicted-cluster-no-claim=1 distinct-pair-work-facts=6 " +
        "equal-edge-id-pair-observations=0 equal-edge-id-self-pairs=0 " +
        "equal-edge-id-unresolved-pairs=0 evidence-work-id-limit=4 giant-team-author-cap=50 " +
        "giant-team-pair-observations-excluded=0 giant-team-works-excluded=0 " +
        "identity-provenance-conflicts=0 in-window-pair-observations=7 " +
        "out-of-window-dropped=0 output-partitions=3 pairs-emitted=5 pairs-emitted-mixed=0 " +
        "pairs-emitted-provisional-only=1 pairs-emitted-resolved-only=4 " +
        "repeat-pair-work-observations=1 self-pairs-dropped=2 shuffle-partitions=4 " +
        "unresolved-endpoint-dropped=1 window-end-year=2026 window-start-year=2000 " +
        "work-author-pair-observations=11 work-author-pair-observations-uncapped=11 " +
        "works-considered=7 year-unknown-dropped=1 " +
        "inclusion-rule=\"" + CoauthorshipGraphBuilder.InclusionRule + "\""
    )
  }

  test("the declared schema and the window are carried into the table and every row") {
    assertEquals(graph.edges.schema, CoauthorshipSchemas.CoauthorEdge)
    assertEquals(graph.tableName, "coauthored-with_w2000-2026")
    assertEquals(graph.edgeTypeCode, "COAUTHORED_WITH")
    val windowRows = graph.edges.select("windowStartYear", "windowEndYear").take(SampleLimit)
    assert(windowRows.nonEmpty)
    assert(
      windowRows.forall(row => row.getInt(0) == 2000 && row.getInt(1) == 2026),
      "every row must carry the configured window"
    )
    val policyRows = graph.edges.select("policyVersion").take(SampleLimit)
    assert(
      policyRows.forall(row => row.getString(0) == CoauthorshipGraphBuilder.PolicyVersion),
      "every row must carry the coauthorship policy"
    )
    // Every row states both endpoint statuses and the derived provenance, and the provenance is one
    // of the closed set (identity rule 1a).
    val identityRows = graph.edges
      .select("researcherAStatus", "researcherBStatus", "identityProvenance")
      .take(SampleLimit)
    assert(identityRows.nonEmpty)
    assert(
      identityRows.forall { row =>
        IdentityStatus.isDefined(row.getString(0)) &&
        IdentityStatus.isDefined(row.getString(1)) &&
        IdentityProvenance.of(row.getString(0), row.getString(1)).contains(row.getString(2))
      },
      "every row's provenance must be the closed-set value implied by its two statuses"
    )
  }

  test("the edge table passes every integrity invariant") {
    val result = CoauthorshipInvariants.check(graph, tables)
    assertEquals(result.violations.map(entry => entry._1), CoauthorshipInvariants.CheckNames)
    assertEquals(
      result.render,
      CoauthorshipInvariants.CheckNames.map(name => name + "=0").mkString(" ")
    )
    assertEquals(result.ok, true)
    assertEquals(result.violation("pair-endpoint-missing"), Some(0L))
    // The endpoint check reads the node table, not the resolved-only slice: a provisional endpoint
    // is an existing endpoint, so it must not be reported as missing.
    assertEquals(result.violation("pair-endpoint-status-node-mismatch"), Some(0L))
    assertEquals(result.violation("pair-identity-provenance-mismatch"), Some(0L))
    assertEquals(result.violation("pair-observation-total-mismatch"), Some(0L))
    assertEquals(result.violation("pair-counter-reconciliation-failure"), Some(0L))
    assertEquals(CoauthorshipInvariants.CheckNames.length, 18)
  }

  test("the same pair observed as B-A yields the identical canonical row and key") {
    val roots = CoauthorshipFixture.createSymmetric("coauthorship-symmetry")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    val symmetric = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.Window)
    val symmetricGraph =
      CoauthorshipGraphBuilder.build(session, symmetric, CoauthorshipFixture.Config)
    val edges = rows(symmetricGraph)
    assertEquals(edges.length, 1)
    val row = edges.head
    assertEquals(row.getAs[String]("researcherA"), CoauthorshipFixture.Alice)
    assertEquals(row.getAs[String]("researcherB"), CoauthorshipFixture.Bob)
    assertEquals(row.getAs[Long]("jointPublicationCount"), 2L)
    assertEquals(row.getAs[Int]("firstCollaborationYear"), 2010)
    assertEquals(row.getAs[Int]("lastCollaborationYear"), 2011)
    // Same pair, same window, same policy: the same key in two different input files.
    val mainKey = graph.edges
      .filter(
        col("researcherA") === CoauthorshipFixture.Alice &&
          col("researcherB") === CoauthorshipFixture.Bob
      )
      .take(1)
      .head
      .getAs[String]("pairKey")
    assertEquals(row.getAs[String]("pairKey"), mainKey)
    assertEquals(CoauthorshipInvariants.check(symmetricGraph, symmetric).ok, true)
  }

  test("the edge rows are globally ordered by pairKey across partitions, not only inside one") {
    val pairKeys = rows(graph).map(_.getAs[String]("pairKey"))
    assertEquals(pairKeys.length, 5)
    assertEquals(pairKeys, pairKeys.sorted)
    // `pairKey` is the row identity, so no two rows can tie: the order is total, not merely stable.
    assertEquals(pairKeys.distinct.length, pairKeys.length)
    assertEquals(graph.edges.rdd.getNumPartitions, CoauthorshipFixture.PartitionCount)
    // One integer per partition, read with a bounded `take(partitionCount + 1)`: the row set itself
    // never reaches the driver.
    val perPartition = graph.edges.rdd
      .mapPartitions(iterator => Iterator.single(iterator.size))
      .take(CoauthorshipFixture.PartitionCount + 1)
      .toVector
    assertEquals(perPartition.length, CoauthorshipFixture.PartitionCount)
    assertEquals(perPartition.sum, 5)
    assert(
      perPartition.count(size => size > 0) >= 2,
      "the global order must span more than one partition, found " + perPartition.toString
    )
  }

  test("a resolved, a provisional and a mixed pair each carry their own identity provenance") {
    val pairs = byPair(provenanceGraph)
    assertEquals(pairs.size, 3)

    val aliceFrank = pairs(
      orderedPair(
        CoauthorshipFixture.ProvAlice,
        Researcher.provisionalIdFor(CoauthorshipFixture.ProvFrankMention)
      )
    )
    assertEquals(aliceFrank.getAs[String]("identityProvenance"), IdentityProvenance.Mixed)
    assertEquals(
      Set(
        aliceFrank.getAs[String]("researcherAStatus"),
        aliceFrank.getAs[String]("researcherBStatus")
      ),
      Set(IdentityStatus.Resolved, IdentityStatus.Provisional)
    )
    assertEquals(aliceFrank.getAs[Int]("firstCollaborationYear"), 2015)

    val ginaHank = pairs(
      orderedPair(
        Researcher.provisionalIdFor(CoauthorshipFixture.ProvGinaMention),
        Researcher.provisionalIdFor(CoauthorshipFixture.ProvHankMention)
      )
    )
    assertEquals(ginaHank.getAs[String]("identityProvenance"), IdentityProvenance.Provisional)
    assertEquals(ginaHank.getAs[String]("researcherAStatus"), IdentityStatus.Provisional)
    assertEquals(ginaHank.getAs[String]("researcherBStatus"), IdentityStatus.Provisional)
    assertEquals(ginaHank.getAs[Long]("jointPublicationCount"), 1L)
    assertEquals(ginaHank.getAs[Long]("observationCount"), 2L)
    assertEquals(ginaHank.getAs[Int]("firstCollaborationYear"), 2016)
    // Two members of one conflicted cluster never merge, so this can never be a loop.
    assertNotEquals(
      ginaHank.getAs[String]("researcherA"),
      ginaHank.getAs[String]("researcherB")
    )

    val aliceBob = pairs(
      orderedPair(CoauthorshipFixture.ProvAlice, CoauthorshipFixture.ProvBob)
    )
    assertEquals(aliceBob.getAs[String]("identityProvenance"), IdentityProvenance.Resolved)
    assertEquals(aliceBob.getAs[String]("researcherAStatus"), IdentityStatus.Resolved)
    assertEquals(aliceBob.getAs[String]("researcherBStatus"), IdentityStatus.Resolved)

    val counters = provenanceGraph.counters
    assertEquals(counters.authoredEdgesRead, 7L)
    assertEquals(counters.authoredEdgesProvisionalEndpoint, 4L)
    assertEquals(counters.authoredEdgesWithoutEndpointNode, 0L)
    assertEquals(counters.worksConsidered, 3L)
    assertEquals(counters.workAuthorPairObservations, 5L)
    assertEquals(counters.equalEdgeIdPairObservations, 1L)
    assertEquals(counters.equalEdgeIdSelfPairs, 1L)
    assertEquals(counters.equalEdgeIdUnresolvedPairs, 0L)
    assertEquals(counters.classifiedPairObservations, 4L)
    assertEquals(counters.unresolvedEndpointDropped, 0L)
    assertEquals(counters.selfPairsDropped, 1L)
    assertEquals(counters.inWindowPairObservations, 4L)
    assertEquals(counters.distinctPairWorkFacts, 3L)
    assertEquals(counters.repeatPairWorkObservations, 1L)
    assertEquals(counters.additionalPairWorkFacts, 0L)
    assertEquals(counters.pairsEmitted, 3L)
    assertEquals(counters.pairsEmittedResolvedOnly, 1L)
    assertEquals(counters.pairsEmittedProvisionalOnly, 1L)
    assertEquals(counters.pairsEmittedMixed, 1L)
    assertEquals(counters.pairsEmittedWithProvisional, 2L)
    assertEquals(counters.identityProvenanceConflicts, 0L)
    assert(counters.reconciles, counters.render)
    assertEquals(counters.reconciliationFailures, Vector.empty[String])
    assertEquals(CoauthorshipInvariants.check(provenanceGraph, provenanceTables).ok, true)
  }

  test("a pair that exists only in the Phase 5 decision file produces no edge") {
    val decided = Phase5DecisionReader(session, provenanceRoots.phase5Run).decidedPairs
    assertEquals(decided.recordCount, 1L)
    val pair = decided.takeRecords(1).head
    assertEquals(pair.pairKey, CoauthorshipFixture.ProvDecidedPairKey)
    assertEquals(pair.entityKind, "author")
    assertEquals(pair.sourceId, CoauthorshipFixture.ProvFrankMention)
    assertEquals(pair.targetId, CoauthorshipFixture.ProvBobMention)
    assertEquals(pair.decision, "UNRESOLVED")

    // The candidate pair names two mentions that never share a work. No edge may join them, and no
    // edge may join their nodes either - an edge needs a real work, never a decision file.
    val frankNode = Researcher.provisionalIdFor(CoauthorshipFixture.ProvFrankMention)
    val decisionOnlyEdges = provenanceGraph.edges
      .filter(
        (col("researcherA") === frankNode && col("researcherB") === CoauthorshipFixture.ProvBob) ||
          (col("researcherA") === CoauthorshipFixture.ProvBob && col("researcherB") === frankNode)
      )
      .count()
    assertEquals(decisionOnlyEdges, 0L)
    assertEquals(provenanceGraph.counters.pairsEmitted, 3L)
    // Frank's node does appear, but only in the pair that a real work supports.
    assertEquals(
      provenanceGraph.edges
        .filter(
          col("researcherA") === frankNode || col("researcherB") === frankNode
        )
        .count(),
      1L
    )
  }

  test("the configuration guards refuse a bad config before any Spark job runs") {
    val badPartitions = intercept[IllegalArgumentException] {
      CoauthorshipGraphBuilder.build(
        session,
        tables,
        CoauthorshipConfig(CoauthorshipFixture.Window, 0, 4)
      )
    }
    assert(badPartitions.getMessage.contains("partition count"), badPartitions.getMessage)
    val badLimit = intercept[IllegalArgumentException] {
      CoauthorshipGraphBuilder.build(
        session,
        tables,
        CoauthorshipConfig(CoauthorshipFixture.Window, 3, 0)
      )
    }
    assert(badLimit.getMessage.contains("evidence limit"), badLimit.getMessage)
    // An inverted window is refused too, and it is reported with the reason it was refused.
    val badWindow = intercept[IllegalArgumentException] {
      CoauthorshipGraphBuilder.build(
        session,
        tables,
        CoauthorshipConfig(GraphWindow(2026, 2000), 3, 4)
      )
    }
    assert(badWindow.getMessage.contains("invalid coauthorship window"), badWindow.getMessage)
    assert(badWindow.getMessage.contains("exceeds end"), badWindow.getMessage)
    // The giant-team cap is refused below 2, because such a cap would exclude every work.
    val badCap = intercept[IllegalArgumentException] {
      CoauthorshipGraphBuilder.build(
        session,
        tables,
        CoauthorshipConfig(CoauthorshipFixture.Window, 3, 4, giantTeamAuthorCap = 1)
      )
    }
    assert(badCap.getMessage.contains("giant-team author cap"), badCap.getMessage)
  }

  // -------------------------------------------------------------------------
  // Review round S14 (B-1): the giant-team cap must be applied to the pair join,
  // not merely to the export. A cap that suppresses only the output leaves the
  // quadratic join and its shuffle in the job, which is the cost M3 named.
  // -------------------------------------------------------------------------

  test("a work above the giant-team cap contributes no pairs, and the suppression is counted") {
    // The fixture's works have differing author counts, so the assertion is about the works the cap
    // excludes, not about the pair set being empty: a work at or below the cap must still be
    // expanded, which is what keeps this a test of the cap rather than a test of "emits nothing".
    val capped = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(CoauthorshipFixture.Window, 3, 4, giantTeamAuthorCap = 2)
    )
    val counters = capped.counters
    assert(
      counters.giantTeamWorksExcluded > 0L,
      "a cap of 2 must exclude at least one work from a fixture whose works have 3+ authors; " +
        "excluded=" + counters.giantTeamWorksExcluded.toString
    )
    assert(
      counters.giantTeamPairObservationsExcluded > 0L,
      "the excluded works must report the observations they would have contributed, got " +
        counters.giantTeamPairObservationsExcluded.toString
    )
    // The cap must account for the whole pool: what remains plus what was excluded is what the
    // fact table had. This is the identity that caught the cap being applied after the pool was
    // measured, so it is asserted here as well as in `identities`.
    assertEquals(
      counters.workAuthorPairObservations + counters.giantTeamPairObservationsExcluded,
      counters.workAuthorPairObservationsUncapped,
      "capped pool plus excluded observations must equal the uncapped pool"
    )
    assert(
      counters.pairsEmitted < counters.workAuthorPairObservationsUncapped,
      "a firing cap must emit fewer observations than the uncapped pool"
    )
    capped.edges.unpersist()
  }

  test("a cap the fixture cannot reach leaves the pair set unchanged") {
    // The mirror case, and the one that makes the test above mean something: at a cap the
    // fixture cannot reach, nothing is excluded and the pairs are the uncapped result. Without
    // this pair of tests a build that dropped every pair would pass the test above.
    val uncapped = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(CoauthorshipFixture.Window, 3, 4, giantTeamAuthorCap = 1000)
    )
    assert(
      uncapped.counters.giantTeamWorksExcluded == 0L,
      "a cap of 1000 must exclude nothing, got " +
        uncapped.counters.giantTeamWorksExcluded.toString
    )
    assert(
      uncapped.counters.pairsEmitted > 0L,
      "the uncapped build must emit pairs, got " + uncapped.counters.pairsEmitted.toString
    )
    uncapped.edges.unpersist()
  }

  // -------------------------------------------------------------------------
  // Review round S14-2 (MJ-R1). The cap partitions the fact table, so EVERY class
  // measured against the pool must be measured on the capped side. The equal-edge-id
  // counters were still grouped from the uncapped table, which put two populations
  // into identities 1 and 2 and would make `requireReconciled` throw on real data
  // (a giant work containing a mention recorded twice) while the fixture - whose
  // giant works happen to have distinct edgeIds - passed. This fixture has a genuine
  // duplicate edgeId, and the cap below fires.
  // -------------------------------------------------------------------------

  test("a firing cap reconciles on a fixture that contains a duplicate edgeId") {
    val capped = CoauthorshipGraphBuilder.build(
      session,
      provenanceTables,
      CoauthorshipConfig(CoauthorshipFixture.Window, 3, 4, giantTeamAuthorCap = 2)
    )
    val counters = capped.counters
    assert(
      counters.giantTeamWorksExcluded > 0L,
      "the cap must fire on this fixture for the test to mean anything, excluded=" +
        counters.giantTeamWorksExcluded.toString
    )
    // `build` already calls `requireReconciled`, so reaching here proves it held. Asserting it
    // again is not redundant: it names the property that the population split broke.
    assertEquals(
      counters.reconciliationFailures,
      Vector.empty[String],
      "every identity must hold across the capped population"
    )
    // The equal-edge-id class is measured on the capped side, so it can never exceed the pool it
    // is folded into. Before the repair this could exceed it.
    assert(
      counters.equalEdgeIdPairObservations <= counters.workAuthorPairObservations,
      "the excluded equal-edge-id observations (" +
        counters.equalEdgeIdPairObservations.toString + ") must not exceed the capped pool (" +
        counters.workAuthorPairObservations.toString + ")"
    )
    capped.edges.unpersist()
  }

  // -------------------------------------------------------------------------
  // Review round S14 (B-2): the evidence arrays must be bounded before
  // collection. The previous form collected every work id and then sliced, so a
  // pair sharing very many works could exhaust an executor before the bound was
  // reached.
  // -------------------------------------------------------------------------

  test("the evidence arrays respect the configured limit and report truncation") {
    val graph = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(CoauthorshipFixture.Window, 3, 1, giantTeamAuthorCap = 1000)
    )
    val longest = graph.edges
      .select(size(col("evidenceWorkIds")).as("n"))
      .agg(max(col("n")).as("longest"))
      .head()
      .getAs[java.lang.Integer](0)
    assert(longest != null, "the evidence array length must be measurable")
    assert(
      longest.intValue() <= 1,
      "a configured limit of 1 must cap every evidence array at 1, got " + longest.toString
    )
    // Truncation must be reported where it happens, not merely possible.
    val truncated = graph.edges.filter(col("evidenceTruncated")).count()
    assert(
      truncated > 0L,
      "at least one pair shares more than one work in this fixture, so at least one edge must " +
        "report evidenceTruncated; got " + truncated.toString
    )
    graph.edges.unpersist()
  }

  test("an authorship table with no facts yields an empty graph with zeroed counters") {
    val roots = CoauthorshipFixture.createEmpty("coauthorship-empty")
    val emptyTables = buildTables(roots)
    assertEquals(emptyTables.counters.authoredEdges, 0L)
    val emptyGraph =
      CoauthorshipGraphBuilder.build(session, emptyTables, CoauthorshipFixture.Config)
    assertEquals(emptyGraph.edges.count(), 0L)
    assertEquals(emptyGraph.counters.authoredEdgesRead, 0L)
    assertEquals(emptyGraph.counters.workAuthorPairObservations, 0L)
    assertEquals(emptyGraph.counters.classifiedPairObservations, 0L)
    assertEquals(emptyGraph.counters.inWindowPairObservations, 0L)
    assertEquals(emptyGraph.counters.pairsEmitted, 0L)
    assertEquals(emptyGraph.counters.pairsEmittedResolvedOnly, 0L)
    assertEquals(emptyGraph.counters.pairsEmittedProvisionalOnly, 0L)
    assertEquals(emptyGraph.counters.pairsEmittedMixed, 0L)
    assertEquals(emptyGraph.counters.identityProvenanceConflicts, 0L)
    assert(emptyGraph.counters.reconciles, emptyGraph.counters.render)
    assertEquals(CoauthorshipInvariants.check(emptyGraph, emptyTables).ok, true)
  }

  test("every invariant check detects a violation, so none of them is vacuous") {
    val alice = CoauthorshipFixture.Alice
    val bob = CoauthorshipFixture.Bob
    val crafted = Vector(
      craftedEdge("sch1:crafted-self-loop", alice, alice),
      craftedEdge("sch1:crafted-missing-endpoint", alice, "sch1:crafted-absent-node"),
      craftedEdge(
        "sch1:crafted-status-mismatch",
        alice,
        bob,
        statusA = IdentityStatus.Provisional,
        provenance = IdentityProvenance.Mixed
      ),
      craftedEdge(
        "sch1:crafted-provenance-mismatch",
        alice,
        bob,
        provenance = IdentityProvenance.Mixed
      ),
      craftedEdge(
        "sch1:crafted-status-invalid",
        alice,
        bob,
        statusA = "unknown"
      ),
      craftedEdge(
        "sch1:crafted-provenance-invalid",
        alice,
        bob,
        provenance = "verified"
      ),
      craftedEdge("sch1:crafted-window", alice, bob, window = GraphWindow(1990, 1999)),
      craftedEdge("sch1:crafted-weight", alice, bob, weight = 0L),
      craftedEdge("sch1:crafted-years", alice, bob, first = 2005, last = 2001),
      craftedEdge("sch1:crafted-outside", alice, bob, first = 1990, last = 1990),
      craftedEdge("sch1:crafted-evidence-empty", alice, bob, workIds = Seq.empty),
      craftedEdge(
        "sch1:crafted-evidence-over",
        alice,
        bob,
        workIds = (1 to 5).map(index => "sch1:crafted-work-" + index.toString)
      ),
      craftedEdge("sch1:crafted-duplicate-key", alice, bob),
      craftedEdge("sch1:crafted-duplicate-key", alice, bob)
    )
    val craftedCounters = graph.counters.copy(pairsEmitted = 999L)
    val craftedFrame = session.createDataFrame(
      session.sparkContext.parallelize(crafted).map(CoauthorshipRows.coauthorEdge),
      CoauthorshipSchemas.CoauthorEdge
    )
    val craftedGraph =
      CoauthorshipGraph(CoauthorshipFixture.Window, craftedFrame, craftedCounters)
    val result = CoauthorshipInvariants.check(craftedGraph, tables)

    assertEquals(result.ok, false)
    assertEquals(result.violations.length, CoauthorshipInvariants.CheckNames.length)
    val silent =
      CoauthorshipInvariants.CheckNames.filter(name => result.violation(name).contains(0L))
    assertEquals(silent, Vector.empty[String], "these checks did not detect their violation")
  }

  test("the reconciliation identity is enforced by the builder and can actually fail") {
    val counters = graph.counters
    assert(counters.reconciles)
    val broken = counters.copy(pairsEmitted = counters.pairsEmitted + 1L)
    assertEquals(broken.reconciles, false)
    assert(
      broken.reconciliationFailures.exists(_.contains("emitted")),
      broken.reconciliationFailures.toString
    )
    val error = intercept[IllegalStateException](broken.requireReconciled())
    assert(error.getMessage.contains("do not reconcile"), error.getMessage)
    // A second, unrelated identity fails for a different reason, so no single counter is load-bearing.
    val dropped = counters.copy(outOfWindowDropped = counters.outOfWindowDropped + 3L)
    assertEquals(dropped.reconciles, false)
    assert(
      dropped.reconciliationFailures.exists(_.contains("out-of-window")),
      dropped.reconciliationFailures.toString
    )
    intercept[IllegalStateException](dropped.requireReconciled())
  }

  // -------------------------------------------------------------------------
  // Helpers for the fixtures built by the tests above.
  // -------------------------------------------------------------------------

  /** The canonical tables of one fixture tree, built through the production readers. */
  private def buildTables(roots: CoauthorshipFixture.Roots): CanonicalTables = {
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.Window)
  }

  private lazy val provenanceRoots: CoauthorshipFixture.Roots =
    CoauthorshipFixture.createProvenance("coauthorship-provenance")

  private lazy val provenanceTables: CanonicalTables = buildTables(provenanceRoots)

  private lazy val provenanceGraph: CoauthorshipGraph =
    CoauthorshipGraphBuilder.build(session, provenanceTables, CoauthorshipFixture.Config)

  /** One hand-built edge row, used only to prove that the invariant checks can fire. */
  private def craftedEdge(
      pairKey: String,
      researcherA: String,
      researcherB: String,
      statusA: String = IdentityStatus.Resolved,
      statusB: String = IdentityStatus.Resolved,
      provenance: String = IdentityProvenance.Resolved,
      weight: Long = 1L,
      first: Int = 2001,
      last: Int = 2001,
      workIds: Seq[String] = Seq("sch1:crafted-work-0001"),
      observations: Long = 0L,
      window: GraphWindow = CoauthorshipFixture.Window
  ): CoauthorEdge =
    CoauthorEdge(
      pairKey = pairKey,
      researcherA = researcherA,
      researcherB = researcherB,
      researcherAStatus = statusA,
      researcherBStatus = statusB,
      identityProvenance = provenance,
      jointPublicationCount = weight,
      firstCollaborationYear = first,
      lastCollaborationYear = last,
      evidenceWorkIds = workIds,
      evidenceSnapshotIds = Seq("sch1:crafted-snapshot"),
      evidenceTruncated = false,
      observationCount = observations,
      policyVersion = "crafted",
      window = window
    )
}
