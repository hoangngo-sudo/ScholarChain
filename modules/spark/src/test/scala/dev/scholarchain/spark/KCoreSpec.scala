package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.core.KCoreBuilder
import dev.scholarchain.spark.core.KCoreConfig
import dev.scholarchain.spark.core.KCoreInvariants
import dev.scholarchain.spark.core.KCoreScopes
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the k-core decomposition.
  *
  * Every expected number below is derived by hand from the graph in the comment above it, so a
  * reader can check the assertion without running the code. The graphs are small enough to be
  * enumerated on paper; that is the point, and none of them is data (RR9).
  */
class KCoreSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  private val SampleLimit: Int = 64

  // -------------------------------------------------------------------------
  // The reference graph, with hand-worked core numbers.
  //
  // Two triangles joined by a single bridge edge, plus two pendant leaves and
  // one isolated node:
  //
  //        n1 --- n2                 n4 --- n5
  //         \     /                   \     /
  //          \   /                     \   /
  //           n3 -------- n6 -----------n7
  //            |                          |
  //           n8                         n9
  //                                      n10 (isolated)
  //
  // Hand-worked peeling:
  //   degrees: n1=2 n2=2 n3=3 n4=2 n5=2 n6=2 n7=3 n8=1 n9=1 n10=0
  //   round shell=0: peel degree < 1  -> n10            (core 0)
  //   round shell=1: degrees recomputed, n8=1 n9=1 < 2  -> n8, n9  (core 1)
  //   round shell=2:
  //     remaining n1..n7.  degrees: n1=2 n2=2 n3=2(3-1 for n8),
  //                                 n4=2 n5=2 n6=2 n7=2(3-1 for n9)
  //     none below 2, so nothing peels.  -> n1..n7 survive with core 2
  //
  // So: core 0 = {n10}; core 1 = {n8,n9}; core 2 = {n1..n7}; max core = 2.
  // -------------------------------------------------------------------------

  private def referenceGraph() = {
    val edges = Vector(
      ("n1", "n2"),
      ("n2", "n3"),
      ("n1", "n3"),
      ("n3", "n6"),
      ("n4", "n5"),
      ("n5", "n7"),
      ("n4", "n7"),
      ("n6", "n7"),
      ("n3", "n8"),
      ("n7", "n9")
    )
    val nodes = Vector("n1", "n2", "n3", "n4", "n5", "n6", "n7", "n8", "n9", "n10")

    val nodeFrame = session
      .createDataFrame(nodes.map(id => (id, "resolved")))
      .toDF("researcherId", "identityStatus")
    val edgeFrame = session
      .createDataFrame(edges)
      .toDF("researcherA", "researcherB")
    (nodeFrame, edgeFrame)
  }

  /** Run the peeling over a bare node/edge frame pair, without a canonical table set. */
  private def coresOf(
      nodes: org.apache.spark.sql.DataFrame,
      edges: org.apache.spark.sql.DataFrame
  ) = {
    val config = KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = CoauthorshipFixture.CommunityPartitionCount,
      maxIterations = 64,
      checkpointDirectory = CoauthorshipFixture.CommunityJobConfig.checkpointDirectory,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    KCoreScopes.peelForTest(session, nodes, edges, config, IdentityScope.ResolvedOnly)
  }

  // -------------------------------------------------------------------------
  // The decomposition, against the hand table.
  // -------------------------------------------------------------------------

  test("the reference graph decomposes into the hand-worked cores") {
    val (nodes, edges) = referenceGraph()
    val result = coresOf(nodes, edges)

    def coreOf(id: String): Long = {
      val rows = result.nodeShells.filter(col("researcherId") === id).take(1)
      assertEquals(rows.length, 1, "node " + id + " must have exactly one shell row")
      rows.head.getLong(rows.head.fieldIndex("coreNumber"))
    }

    // The four nodes the peeling removes, each at the shell its degree puts it in.
    assertEquals(coreOf("n10"), 0L, "an isolated node is in the 0-core")
    assertEquals(coreOf("n8"), 1L, "a pendant leaf is in the 1-core")
    assertEquals(coreOf("n9"), 1L, "the other pendant leaf is in the 1-core")

    // The seven survivors: two triangles joined by n6, with the leaves gone.
    Vector("n1", "n2", "n3", "n4", "n5", "n6", "n7").foreach { id =>
      assertEquals(coreOf(id), 2L, "node " + id + " must be in the 2-core")
    }

    assertEquals(result.maxCoreNumber, 2L, "the maximum core number is the degeneracy")
    assertEquals(result.degeneracy, 2L, "degeneracy is the maximum core number")
    assertEquals(result.nodeCount, 10L)
  }

  test("the maximum core number is the graph's degeneracy, not its diameter or a clique size") {
    // The reference graph has a 2-core of seven nodes and a diameter of 6 between n8 and n9 through
    // the bridge. Asserting 2 separately from 6 shows the field is not accidentally a path length.
    val (nodes, edges) = referenceGraph()
    val result = coresOf(nodes, edges)
    assertEquals(result.maxCoreNumber, 2L)
    assert(result.maxCoreNumber != 6L, "the maximum core number is not the diameter")
    // The largest clique is a triangle (3 nodes), whose degree is 2, so the degeneracy equals the
    // maximum in-clique degree and is strictly below the clique's node count.
    assertEquals(result.maxCoreNumber, 2L, "degeneracy equals the max clique's degree here")
  }

  test("a complete graph K4 has every node in the 3-core") {
    // K4: every node has degree 3, so nothing peels below 3 and nothing is above 3.
    val ids = Vector("a", "b", "c", "d")
    val pairs = for {
      i <- ids.indices
      j <- (i + 1) until ids.length
    } yield (ids(i), ids(j))
    val nodes = session
      .createDataFrame(ids.map(id => (id, "resolved")))
      .toDF("researcherId", "identityStatus")
    val edges = session.createDataFrame(pairs).toDF("researcherA", "researcherB")

    val result = coresOf(nodes, edges)
    val cores = result.nodeShells.select(col("coreNumber")).distinct().take(SampleLimit)
    assertEquals(cores.map(_.getLong(0)).toVector, Vector(3L), "K4 is exactly the 3-core")

    // K4 has size 4; the core number is 3, so the two numbers are different and the field is not a
    // node count either.
    assertEquals(result.nodeCount, 4L)
    assertEquals(result.maxCoreNumber, 3L)
  }

  test("a star has every leaf in the 1-core and the centre in the 1-core too") {
    // Star with centre c and leaves l1..l4: degrees are c=4 and each leaf=1.
    // Round shell=0 peels nothing (all degrees >= 1). Bound is 1.
    // Round shell=1: after no removals, the leaves have degree 1 and < 2, so they peel.
    //   Then c has degree 0 < 2, so c peels too — all five nodes land in core 1.
    // A star is 2-degenerate-free: its degeneracy is 1.
    val leaves = Vector("l1", "l2", "l3", "l4")
    val nodes = session
      .createDataFrame(("c" +: leaves).map(id => (id, "resolved")))
      .toDF("researcherId", "identityStatus")
    val edges = session
      .createDataFrame(leaves.map(l => ("c", l)))
      .toDF("researcherA", "researcherB")

    val result = coresOf(nodes, edges)
    assertEquals(result.maxCoreNumber, 1L, "a star's degeneracy is 1")
    val allCoreOne = result.nodeShells.filter(col("coreNumber") =!= 1L).count()
    assertEquals(allCoreOne, 0L, "every node of a star is in the 1-core")
  }

  test("an empty graph produces an empty decomposition, not an invented core") {
    val nodes = session
      .createDataFrame(Vector(("x", "resolved")))
      .toDF("researcherId", "identityStatus")
      .filter(col("researcherId") =!= "x")
    val edges = session
      .createDataFrame(Vector(("a", "b")))
      .toDF("researcherA", "researcherB")
      .filter(col("researcherA") =!= "a")

    val result = coresOf(nodes, edges)
    assertEquals(result.nodeCount, 0L)
    assertEquals(result.nodeShells.count(), 0L)
    assertEquals(result.maxCoreNumber, 0L, "no node means no maximum, reported as 0")
  }

  test("a single node with no edges is in the 0-core") {
    val nodes = session
      .createDataFrame(Vector(("solo", "resolved")))
      .toDF("researcherId", "identityStatus")
    val edges = session
      .createDataFrame(Vector(("a", "b")))
      .toDF("researcherA", "researcherB")
      .filter(col("researcherA") =!= "a")

    val result = coresOf(nodes, edges)
    assertEquals(result.nodeCount, 1L)
    val row = result.nodeShells.take(1).head
    assertEquals(row.getLong(row.fieldIndex("coreNumber")), 0L)
    assertEquals(result.maxCoreNumber, 0L)
  }

  // -------------------------------------------------------------------------
  // The surviving-degree definition, asserted directly per core.
  // -------------------------------------------------------------------------

  test("every node assigned core k has at least k neighbours of core at least k") {
    // The definition of a k-core, checked on the reference graph from the edge table rather than
    // from the peeling output: for each node, count its neighbours whose core number is at least
    // its own, and require that count to be at least its own core number.
    val (nodes, edges) = referenceGraph()
    val result = coresOf(nodes, edges)

    val coreMap = result.nodeShells
      .select(col("researcherId"), col("coreNumber"))
      .take(SampleLimit)
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap

    val adjacency: Map[String, Vector[String]] = edges
      .take(SampleLimit)
      .flatMap { r =>
        val a = r.getString(0)
        val b = r.getString(1)
        Vector(a -> b, b -> a)
      }
      .toVector
      .groupBy(_._1)
      .map { case (node, pairs) => node -> pairs.map(_._2).distinct }

    coreMap.foreach { case (node, coreNumber) =>
      val qualified = adjacency.getOrElse(node, Vector.empty).count(n => coreMap(n) >= coreNumber)
      assert(
        qualified >= coreNumber,
        "node " + node + " assigned core " + coreNumber.toString + " has only " +
          qualified.toString + " qualified neighbours"
      )
    }
  }

  // -------------------------------------------------------------------------
  // Determinism: the decomposition is a function of the graph, not the shuffle.
  // -------------------------------------------------------------------------

  test("the decomposition does not depend on the partition count") {
    val (nodes, edges) = referenceGraph()
    val base = KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 1,
      maxIterations = 64,
      checkpointDirectory = CoauthorshipFixture.CommunityJobConfig.checkpointDirectory,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    val wide = base.copy(partitionCount = 7)

    val narrow =
      KCoreScopes.peelForTest(session, nodes, edges, base, IdentityScope.ResolvedOnly)
    val broad =
      KCoreScopes.peelForTest(session, nodes, edges, wide, IdentityScope.ResolvedOnly)

    val a = narrow.nodeShells
      .select(col("researcherId"), col("coreNumber"))
      .take(SampleLimit)
      .map(r => (r.getString(0), r.getLong(1)))
      .toVector
      .sortBy(_._1)
    val b = broad.nodeShells
      .select(col("researcherId"), col("coreNumber"))
      .take(SampleLimit)
      .map(r => (r.getString(0), r.getLong(1)))
      .toVector
      .sortBy(_._1)

    assertEquals(a, b, "the same graph must decompose identically at 1 and 7 partitions")
  }

  // -------------------------------------------------------------------------
  // Configuration is validated before any Spark job runs.
  // -------------------------------------------------------------------------

  test("a non-positive partition count is rejected before any job runs") {
    val invalid = KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 0,
      maxIterations = 64,
      checkpointDirectory = CoauthorshipFixture.CommunityJobConfig.checkpointDirectory,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] {
      invalid.requireValid()
    }
  }

  test("a non-positive iteration limit is rejected before any job runs") {
    val invalid = KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 3,
      maxIterations = 0,
      checkpointDirectory = CoauthorshipFixture.CommunityJobConfig.checkpointDirectory,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] {
      invalid.requireValid()
    }
  }

  test("a blank checkpoint directory is rejected before any job runs") {
    val invalid = KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 3,
      maxIterations = 64,
      checkpointDirectory = "  ",
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] {
      invalid.requireValid()
    }
  }

  // -------------------------------------------------------------------------
  // The invariants must be able to fail.
  //
  // Phase 6 has four times shipped a check that compared a derivation with
  // itself (S5 M-3, S7 B1, and twice in S7's participation checks). Each test
  // below corrupts the *output* in one direction and requires the specific
  // check that claims to detect it to fire. A check that only passes on clean
  // data is not evidence that it can reject dirty data.
  // -------------------------------------------------------------------------

  test("the invariant pass reports zero violations on a clean build") {
    val report = KCoreInvariants.check(referenceResult(), referenceSources(), referenceConfig())
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_.name), KCoreInvariants.CheckNames)
    assertEquals(report.violations.size, 15)
  }

  test("a corrupted core number breaks the minimum-degree check") {
    // Raise one node's core number above what the graph supports. Its qualified-neighbour count
    // does not change, so `k-core-minimum-degree` must fire.
    val clean = referenceResult()
    val victim = clean.resolvedOnly.nodeShells.select(col("researcherId")).take(1).head.getString(0)
    val corruptedShells = clean.resolvedOnly.nodeShells.withColumn(
      "coreNumber",
      org.apache.spark.sql.functions
        .when(col("researcherId") === victim, col("coreNumber") + lit(5L))
        .otherwise(col("coreNumber"))
    )
    val corrupted = clean.copy(
      resolvedOnly = clean.resolvedOnly.copy(nodeShells = corruptedShells)
    )

    val report = KCoreInvariants.check(corrupted, referenceSources(), referenceConfig())
    assert(!report.ok, "an unsupported core number must be detected")
    assert(
      report.violation("k-core-minimum-degree").exists(_ > 0L),
      "k-core-minimum-degree must be non-zero, got " +
        report.violation("k-core-minimum-degree").toString
    )
  }

  test("a dropped node breaks the one-row-per-node check") {
    val clean = referenceResult()
    val victim = clean.resolvedOnly.nodeShells.select(col("researcherId")).take(1).head.getString(0)
    val corruptedShells = clean.resolvedOnly.nodeShells.filter(col("researcherId") =!= victim)
    val corrupted = clean.copy(
      resolvedOnly = clean.resolvedOnly.copy(nodeShells = corruptedShells)
    )

    val report = KCoreInvariants.check(corrupted, referenceSources(), referenceConfig())
    assert(
      report.violation("k-core-one-row-per-node").exists(_ > 0L),
      "a node missing from the shell table must be detected"
    )
  }

  test("a wrong shell size breaks the shell-size check") {
    val clean = referenceResult()
    val corruptedShells =
      clean.resolvedOnly.nodeShells.withColumn("shellSize", col("shellSize") + lit(1L))
    val corrupted = clean.copy(
      resolvedOnly = clean.resolvedOnly.copy(nodeShells = corruptedShells)
    )

    val report = KCoreInvariants.check(corrupted, referenceSources(), referenceConfig())
    assert(
      report.violation("k-core-shell-size-matches-node-table").exists(_ > 0L),
      "a shell size that disagrees with the node table must be detected"
    )
  }

  test("a corrupted alive count breaks the definition check") {
    val clean = referenceResult()
    val corruptedSummaries =
      clean.resolvedOnly.coreSummaries.withColumn("aliveNodeCount", col("aliveNodeCount") + lit(1L))
    val corrupted = clean.copy(
      resolvedOnly = clean.resolvedOnly.copy(coreSummaries = corruptedSummaries)
    )

    val report = KCoreInvariants.check(corrupted, referenceSources(), referenceConfig())
    assert(
      report.violation("k-core-alive-count-matches-definition").exists(_ > 0L),
      "an alive count that disagrees with the node table must be detected"
    )
  }

  test("a scope column that names the wrong scope is detected") {
    val clean = referenceResult()
    val corruptedShells = clean.resolvedOnly.nodeShells
      .withColumn("identityScope", lit("including-provisional"))
    val corrupted = clean.copy(
      resolvedOnly = clean.resolvedOnly.copy(nodeShells = corruptedShells)
    )

    val report = KCoreInvariants.check(corrupted, referenceSources(), referenceConfig())
    assert(
      report.violation("k-core-scope-column-constant").exists(_ > 0L),
      "a row in the wrong scope must be detected"
    )
  }

  // -------------------------------------------------------------------------
  // Fixtures for the invariant tests, built from the reference graph.
  // -------------------------------------------------------------------------

  private def referenceConfig(): KCoreConfig =
    KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = CoauthorshipFixture.CommunityPartitionCount,
      maxIterations = 64,
      checkpointDirectory = CoauthorshipFixture.CommunityJobConfig.checkpointDirectory,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )

  /** The reference graph's sources, in the form the invariant pass consumes. */
  private def referenceSources(): KCoreInvariants.Sources = {
    val (nodes, edges) = referenceGraph()
    KCoreInvariants.fromFrames(nodes, edges)
  }

  /** A clean result over the reference graph, built without the invariant gate.
    *
    * `peelForTest` deliberately does not run the invariants, so a mutation test can obtain a
    * corruptible result before anything has judged it.
    */
  private def referenceResult(): KCoreBuilder.KCoreResult = {
    val (nodes, edges) = referenceGraph()
    val config = referenceConfig()
    val resolved =
      KCoreScopes.peelForTest(session, nodes, edges, config, IdentityScope.ResolvedOnly)
    KCoreBuilder.KCoreResult(
      window = config.window,
      resolvedOnly = resolved,
      includingProvisional = resolved,
      coverage = KCoreBuilder.coverageFrame(
        session,
        config,
        config.coverage,
        resolvedNodes = resolved.nodeCount,
        provisionalNodes = 0L,
        resolvedOnly = resolved,
        includingProvisional = resolved
      )
    )
  }

  // -------------------------------------------------------------------------
  // Review round S14 (MJ-2): every check carries a class, and the classes agree
  // with the code. A check added without a label used to be invisible, which is
  // how a self-comparison could be reported as an independent measurement.
  // -------------------------------------------------------------------------

  test("k-core: every check carries exactly one class label") {
    assert(
      KCoreInvariants.classesAreComplete,
      "KCoreInvariants.CheckClasses must label every entry of CheckNames exactly once with " +
        "'independent', 'a' or 'b'; got " + KCoreInvariants.CheckClasses.toString
    )
  }

}
