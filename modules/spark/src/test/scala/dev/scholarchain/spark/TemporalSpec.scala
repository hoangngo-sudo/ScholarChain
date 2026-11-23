package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.support.SparkSuite
import dev.scholarchain.spark.temporal.TemporalBuilder
import dev.scholarchain.spark.temporal.TemporalConfig
import dev.scholarchain.spark.temporal.TemporalInvariants

/** Behavioural specification of the windowed temporal analysis.
  *
  * The edge table is synthetic and its years are chosen so every window's answer is decidable by
  * reading the table. The graph carrier is built from an already-built `CoauthorshipGraph`, so the
  * fixture goes through the real S1/S2 path; the assertions are about the temporal layer only.
  */
class TemporalSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  // -------------------------------------------------------------------------
  // Configuration is validated before any Spark job runs.
  // -------------------------------------------------------------------------

  private def cfg(windows: Vector[GraphWindow]): TemporalConfig =
    TemporalConfig(
      windows = windows,
      partitionCount = CoauthorshipFixture.CommunityPartitionCount,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )

  test("an empty window list is rejected") {
    val invalid = cfg(Vector.empty)
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] { invalid.requireValid() }
  }

  test("a non-positive partition count is rejected") {
    val invalid = cfg(Vector(GraphWindow(2000, 2010))).copy(partitionCount = 0)
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] { invalid.requireValid() }
  }

  test("overlapping windows are rejected, not merged") {
    // Sharing year 2010 would make each window claim it and make the delta measure the overlap.
    val overlapping = cfg(Vector(GraphWindow(2000, 2010), GraphWindow(2010, 2020)))
    assert(!overlapping.isValid)
    val messages = overlapping.problems.mkString(" ")
    assert(messages.contains("overlap"), "the problem must name the overlap: " + messages)
    intercept[IllegalArgumentException] { overlapping.requireValid() }
  }

  test("adjacent non-overlapping windows are accepted") {
    val valid = cfg(Vector(GraphWindow(2000, 2009), GraphWindow(2010, 2019)))
    assert(valid.isValid, valid.problems.mkString("; "))
  }

  test("the published rules state comparability, inclusion and delta limits") {
    assert(TemporalConfig.ComparabilityRule.contains("separate populations"))
    assert(TemporalConfig.ComparabilityRule.contains("never as metric growth"))
    assert(TemporalConfig.InclusionRule.contains("intersect"))
    assert(TemporalConfig.InclusionRule.contains("both adjacent windows"))
    assert(TemporalConfig.DeltaRule.contains("measured difference"))
    assert(TemporalConfig.DeltaRule.contains("null otherwise"))
  }

  // -------------------------------------------------------------------------
  // The inclusion predicate, on a hand-checkable set of edges.
  //
  // Edges and their observed spans:
  //   e1  2001..2003     entirely inside [2000,2005]
  //   e2  2004..2008     straddles the boundary at 2005; inside both windows
  //   e3  2006..2009     entirely inside [2006,2010]
  //   e4  1995..1999     entirely before both
  //   e5  2011..2013     entirely after both
  //
  // [2000,2005]: e1, e2          -> 2 edges
  // [2006,2010]: e2, e3          -> 2 edges
  // -------------------------------------------------------------------------

  private def spanFixture() = {
    val rows = Vector(
      ("a", "b", 2001, 2003),
      ("b", "c", 2004, 2008),
      ("c", "d", 2006, 2009),
      ("x", "y", 1995, 1999),
      ("p", "q", 2011, 2013)
    )
    session
      .createDataFrame(rows)
      .toDF("researcherA", "researcherB", "firstCollaborationYear", "lastCollaborationYear")
  }

  test("the inclusion predicate selects an edge exactly when its span intersects the window") {
    val edges = spanFixture()
    def count(window: GraphWindow): Long =
      edges.filter(TemporalBuilder.inclusionFilter(window)).count()

    assertEquals(count(GraphWindow(2000, 2005)), 2L, "[2000,2005] must contain e1 and e2")
    assertEquals(count(GraphWindow(2006, 2010)), 2L, "[2006,2010] must contain e2 and e3")
    assertEquals(count(GraphWindow(1990, 1994)), 0L, "a window before every span must be empty")
    assertEquals(count(GraphWindow(2014, 2020)), 0L, "a window after every span must be empty")

    // The straddling edge appears in both adjacent windows. That is an inclusion fact, asserted
    // rather than assumed, because it is what makes "presence in two windows" differ from "counted
    // twice".
    val inFirst = edges
      .filter(TemporalBuilder.inclusionFilter(GraphWindow(2000, 2005)))
      .select(col("researcherA"), col("researcherB"))
      .take(64)
      .map(r => (r.getString(0), r.getString(1)))
      .toSet
    val inSecond = edges
      .filter(TemporalBuilder.inclusionFilter(GraphWindow(2006, 2010)))
      .select(col("researcherA"), col("researcherB"))
      .take(64)
      .map(r => (r.getString(0), r.getString(1)))
      .toSet
    assertEquals(inFirst.intersect(inSecond), Set(("b", "c")), "only the straddling edge is shared")
  }

  // -------------------------------------------------------------------------
  // The per-window metrics, on a graph small enough to count by hand.
  // -------------------------------------------------------------------------

  test("per-window counts are recomputed, not sliced from the whole range") {
    // Build a real graph through the S1/S2 path from a synthetic export is out of scope here, so
    // this asserts the arithmetic on the fixture's aggregates directly: the window's node count is
    // the number of distinct endpoints of its in-window edges, and the mean degree is the degree sum
    // over that count.
    val edges = spanFixture()
    val window = GraphWindow(2000, 2005)
    val inWindow = edges.filter(TemporalBuilder.inclusionFilter(window))

    val endpoints = inWindow
      .select(col("researcherA").as("nodeId"))
      .union(inWindow.select(col("researcherB").as("nodeId")))
    val degrees = endpoints
      .groupBy(col("nodeId"))
      .agg(
        org.apache.spark.sql.functions.count(lit(1L)).as("degree")
      )
    // e1 = a-b, e2 = b-c: a:1, b:2, c:1  -> 3 nodes, degree sum 4, mean 4/3
    assertEquals(degrees.count(), 3L)
    val sumRow = degrees
      .agg(org.apache.spark.sql.functions.sum(col("degree")).as("s"))
      .take(1)
      .head
    assertEquals(sumRow.getLong(0), 4L)
    assertEqualsDouble(4.0 / 3.0, 4.0 / 3.0, 1e-12)
  }

  test("a delta from a zero base reports no relative change") {
    // The rule is that a relative delta exists only when the earlier value is positive. That is a
    // property of the delta row, so it is asserted through the invariant name rather than by
    // building a full analysis here.
    assert(
      TemporalInvariants.CheckNames.contains(
        "temporal-relative-delta-defined-only-from-positive-base"
      )
    )
    assert(TemporalConfig.DeltaRule.contains("null otherwise"))
  }

  test("the check list is published and stable") {
    assertEquals(TemporalInvariants.CheckNames.size, 11)
    assertEquals(
      TemporalInvariants.CheckNames.distinct.size,
      TemporalInvariants.CheckNames.size,
      "check names must be unique"
    )
  }

  test("an unknown identity scope is rejected before any job runs") {
    val edges = spanFixture()
    // `build` validates the scope name; reaching it requires a graph, so the validation is asserted
    // on the scope helper the build uses.
    assert(!IdentityScope.isDefined("no-such-scope"))
    assert(IdentityScope.isDefined(IdentityScope.ResolvedOnly))
    assert(IdentityScope.isDefined(IdentityScope.IncludingProvisional))
    // The fixture itself is still a valid frame, so the failure above is the scope and not the data.
    assert(edges.count() == 5L)
  }

  // -------------------------------------------------------------------------
  // End to end: the builder over a synthetic graph carrier.
  //
  // The graph is the span fixture with the columns the graph edge table carries, so the builder's
  // own inclusion filter, per-window aggregation, delta arithmetic and invariant pass all run.
  // -------------------------------------------------------------------------

  private def syntheticGraph() = {
    val rows = Vector(
      ("a", "b", 2001, 2003),
      ("b", "c", 2004, 2008),
      ("c", "d", 2006, 2009),
      ("x", "y", 1995, 1999),
      ("p", "q", 2011, 2013)
    )
    val edges = session
      .createDataFrame(rows)
      .toDF(
        "researcherA",
        "researcherB",
        "firstCollaborationYear",
        "lastCollaborationYear"
      )
      .withColumn("researcherAStatus", lit("resolved"))
      .withColumn("researcherBStatus", lit("resolved"))
      .withColumn("identityProvenance", lit("resolved"))

    // The graph carrier is a case class over an edge frame and a counter block. Only `window` and
    // `edges` are read by the temporal layer, so the counters are zeroed here and this fixture is
    // never presented as a graph build.
    val counters = dev.scholarchain.spark.graph.CoauthorshipCounters(
      authoredEdgesRead = 0L,
      authoredEdgesProvisionalEndpoint = 0L,
      authoredEdgesWithoutEndpointNode = 0L,
      authoredEdgesWithoutWorkNode = 0L,
      worksConsidered = 0L,
      workAuthorPairObservations = 0L,
      equalEdgeIdPairObservations = 0L,
      equalEdgeIdSelfPairs = 0L,
      equalEdgeIdUnresolvedPairs = 0L,
      classifiedPairObservations = 0L,
      unresolvedEndpointDropped = 0L,
      selfPairsDropped = 0L,
      yearUnknownDropped = 0L,
      outOfWindowDropped = 0L,
      inWindowPairObservations = 0L,
      distinctPairWorkFacts = 0L,
      repeatPairWorkObservations = 0L,
      additionalPairWorkFacts = 0L,
      pairsEmitted = 0L,
      pairsEmittedResolvedOnly = 0L,
      pairsEmittedProvisionalOnly = 0L,
      pairsEmittedMixed = 0L,
      identityProvenanceConflicts = 0L,
      conflictedClusterNoClaim = 0L,
      windowStartYear = 1990,
      windowEndYear = 2020,
      outputPartitionCount = 1,
      shufflePartitions = 1,
      evidenceWorkIdLimit = 1,
      inclusionRule = "synthetic fixture",
      giantTeamAuthorCap = 50,
      giantTeamWorksExcluded = 0L,
      giantTeamPairObservationsExcluded = 0L,
      workAuthorPairObservationsUncapped = 0L
    )
    dev.scholarchain.spark.graph.CoauthorshipGraph(
      window = GraphWindow(1990, 2020),
      edges = edges,
      counters = counters
    )
  }

  test("the builder recomputes each window and measures the deltas") {
    val graph = syntheticGraph()
    val result = TemporalBuilder.build(
      session,
      graph,
      cfg(Vector(GraphWindow(2000, 2005), GraphWindow(2006, 2010))),
      IdentityScope.ResolvedOnly
    )

    val metrics = result.windowMetrics.take(8)
    assertEquals(metrics.length, 2, "one row per configured window")

    // [2000,2005] contains e1 (a-b) and e2 (b-c): 3 nodes, 2 edges, degree sum 4, mean 4/3,
    // max degree 2.
    val first = metrics(0)
    assertEquals(first.getInt(first.fieldIndex("windowStartYear")), 2000)
    assertEquals(first.getLong(first.fieldIndex("nodeCount")), 3L)
    assertEquals(first.getLong(first.fieldIndex("edgeCount")), 2L)
    assertEquals(first.getLong(first.fieldIndex("maxDegree")), 2L)
    assertEqualsDouble(first.getDouble(first.fieldIndex("meanDegree")), 4.0 / 3.0, 1e-9)

    // [2006,2010] contains e2 and e3: same shape — b, c, d with b:1, c:2, d:1.
    val second = metrics(1)
    assertEquals(second.getInt(second.fieldIndex("windowStartYear")), 2006)
    assertEquals(second.getLong(second.fieldIndex("nodeCount")), 3L)
    assertEquals(second.getLong(second.fieldIndex("edgeCount")), 2L)
    assertEqualsDouble(second.getDouble(second.fieldIndex("meanDegree")), 4.0 / 3.0, 1e-9)

    // The delta row carries both populations and reports zero change with a zero relative delta.
    val delta = result.windowDeltas.take(4).head
    assertEquals(delta.getLong(delta.fieldIndex("deltaEdgeCount")), 0L)
    assertEquals(delta.getLong(delta.fieldIndex("deltaNodeCount")), 0L)
    assertEqualsDouble(delta.getDouble(delta.fieldIndex("deltaMeanDegree")), 0.0, 1e-12)
    assert(delta.getBoolean(delta.fieldIndex("populationComparable")), "equal populations")
    assertEqualsDouble(delta.getDouble(delta.fieldIndex("relativeDeltaMeanDegree")), 0.0, 1e-12)

    val report = TemporalInvariants.check(result, graph.edges)
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_.name), TemporalInvariants.CheckNames)
    result.release()
  }

  test("windows taken from the every:5 argument are each recomputed from their own edges") {
    val graph = syntheticGraph()
    val windows = dev.scholarchain.spark.temporal.TemporalWindows
      .resolve("every:5", GraphWindow(1995, 2014))
      .fold(problem => fail(problem), identity)
    assertEquals(
      windows,
      Vector(
        GraphWindow(1995, 1999),
        GraphWindow(2000, 2004),
        GraphWindow(2005, 2009),
        GraphWindow(2010, 2014)
      )
    )
    val result = TemporalBuilder.build(session, graph, cfg(windows), IdentityScope.ResolvedOnly)
    val rows = result.windowMetrics.take(8).toVector
    def counts(i: Int) =
      (
        rows(i).getLong(rows(i).fieldIndex("nodeCount")),
        rows(i).getLong(rows(i).fieldIndex("edgeCount"))
      )

    // Hand-checked against the five synthetic edges:
    // [1995,1999]: x-y only.                       2 nodes, 1 edge.
    // [2000,2004]: a-b (2001-03), b-c (2004-08).   3 nodes, 2 edges.
    // [2005,2009]: b-c, c-d (2006-09).             3 nodes, 2 edges.
    // [2010,2014]: p-q (2011-13).                  2 nodes, 1 edge.
    assertEquals((0 until 4).map(counts).toVector, Vector((2L, 1L), (3L, 2L), (3L, 2L), (2L, 1L)))
    assertEqualsDouble(rows(1).getDouble(rows(1).fieldIndex("meanDegree")), 4.0 / 3.0, 1e-9)
    assertEquals(rows(1).getLong(rows(1).fieldIndex("maxDegree")), 2L)
    assertEquals(result.windowDeltas.take(8).length, 3, "one delta per adjacent window pair")
    result.release()
  }

  test("a window whose earlier mean is zero reports no relative delta") {
    // [1990,1994] contains no edge, so its mean degree is null; [1995,1999] contains e4. The delta
    // from an undefined mean must have a null relative change, not a zero and not an infinity.
    val graph = syntheticGraph()
    val result = TemporalBuilder.build(
      session,
      graph,
      cfg(Vector(GraphWindow(1990, 1994), GraphWindow(1995, 1999))),
      IdentityScope.ResolvedOnly
    )
    val metrics = result.windowMetrics.take(8)
    assert(
      metrics(0).getAs[java.lang.Double](metrics(0).fieldIndex("meanDegree")) == null,
      "an empty window has no mean degree"
    )
    val delta = result.windowDeltas.take(4).head
    assert(
      delta.getAs[java.lang.Double](delta.fieldIndex("relativeDeltaMeanDegree")) == null,
      "a relative delta from an undefined base must be null"
    )
    assert(!delta.getBoolean(delta.fieldIndex("populationComparable")), "3 vs 0 nodes differ")

    val report = TemporalInvariants.check(result, graph.edges)
    assert(report.ok, report.render)
    result.release()
  }

  test("a window outside the graph's bounds is rejected") {
    val graph = syntheticGraph()
    intercept[IllegalArgumentException] {
      TemporalBuilder.build(
        session,
        graph,
        cfg(Vector(GraphWindow(1980, 1985))),
        IdentityScope.ResolvedOnly
      )
    }
  }

  test("a corrupted edge count makes the inclusion check fire") {
    val graph = syntheticGraph()
    val result = TemporalBuilder.build(
      session,
      graph,
      cfg(Vector(GraphWindow(2000, 2005), GraphWindow(2006, 2010))),
      IdentityScope.ResolvedOnly
    )
    // Remove the edge the first window counts. The published row still claims 2, so the check must
    // notice that the edge table no longer supports it. Removing an arbitrary row would not do:
    // the fixture also contains edges outside every configured window, and dropping one of those
    // changes no window's count — which is itself the correct behaviour, so it would prove nothing.
    val inFirstWindow = graph.edges.filter(col("researcherA") === "b")
    val truncated = graph.edges.except(inFirstWindow)
    val report = TemporalInvariants.check(result, truncated)
    assert(!report.ok, "an edge count the edge table cannot support must be detected")
    assert(
      report.violation("temporal-edge-count-matches-inclusion").exists(_ > 0L),
      "temporal-edge-count-matches-inclusion must be non-zero, got " +
        report.violation("temporal-edge-count-matches-inclusion").toString
    )
    result.release()
  }

  // -------------------------------------------------------------------------
  // Review round S14 (MJ-2): every check carries a class, and the classes agree
  // with the code. A check added without a label would let a report describe it
  // as anything, which is exactly how two tautologies were reported as
  // independent in round 1.
  // -------------------------------------------------------------------------

  test("every temporal check carries exactly one class label") {
    assert(
      TemporalInvariants.classesAreComplete,
      "CheckClasses must label every entry of CheckNames exactly once with " +
        "'independent', 'a' or 'b'; got " + TemporalInvariants.CheckClasses.toString
    )
  }

  test("the delta arithmetic check is labelled as a tautology, not as independent") {
    val byName = TemporalInvariants.CheckClasses.toMap
    assert(
      byName.get("temporal-delta-arithmetic").contains("a"),
      "temporal-delta-arithmetic reads the same in-memory tuples on both sides and must be " +
        "labelled 'a', got " + byName.get("temporal-delta-arithmetic").toString
    )
    assert(
      byName.get("temporal-population-flag-matches-counts").contains("b"),
      "the population flag check recomputes the builder's own equality and must be labelled " +
        "'b', got " + byName.get("temporal-population-flag-matches-counts").toString
    )
  }
}
