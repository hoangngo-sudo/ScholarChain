package dev.scholarchain.spark

import org.apache.spark.sql.Row
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.sum

import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.metrics.MetricColumns
import dev.scholarchain.spark.metrics.MetricName
import dev.scholarchain.spark.metrics.MetricsConfig
import dev.scholarchain.spark.metrics.MetricsInvariants
import dev.scholarchain.spark.metrics.MetricsSchemas
import dev.scholarchain.spark.metrics.ResearcherMetrics
import dev.scholarchain.spark.metrics.ResearcherMetricsBuilder
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.support.SparkSuite

/** One expected metrics row, both scopes. `None` is a `null` resolved-only value.
  *
  * It lives at file scope, not inside the suite: a case class nested in a class makes Scala 2.12
  * emit "the outer reference in this type test cannot be checked at run time" for its generated
  * equality, and a test fixture should not ship a warning.
  */
private[spark] final case class MetricsExpected(
    id: String,
    status: String,
    publicationResolvedOnly: Option[Long],
    publication: Long,
    distinctResolvedOnly: Option[Long],
    distinct: Long,
    occurrencesResolvedOnly: Option[Long],
    occurrences: Long,
    meanResolvedOnly: Option[Double],
    mean: Double,
    maxResolvedOnly: Option[Long],
    max: Long,
    maxIdsResolvedOnly: Option[Vector[String]],
    maxIds: Vector[String],
    weightedDegreeResolvedOnly: Option[Long],
    weightedDegree: Long
)

private[spark] object MetricsExpected {

  /** A resolved node, whose resolved-only columns are all defined. */
  def resolved(
      id: String,
      publication: Long,
      distinctResolvedOnly: Long,
      distinct: Long,
      occurrencesResolvedOnly: Long,
      occurrences: Long,
      meanResolvedOnly: Double,
      mean: Double,
      maxResolvedOnly: Long,
      max: Long,
      maxIdsResolvedOnly: Vector[String],
      maxIds: Vector[String],
      weightedDegreeResolvedOnly: Long,
      weightedDegree: Long
  ): MetricsExpected =
    MetricsExpected(
      id = id,
      status = IdentityStatus.Resolved,
      publicationResolvedOnly = Some(publication),
      publication = publication,
      distinctResolvedOnly = Some(distinctResolvedOnly),
      distinct = distinct,
      occurrencesResolvedOnly = Some(occurrencesResolvedOnly),
      occurrences = occurrences,
      meanResolvedOnly = Some(meanResolvedOnly),
      mean = mean,
      maxResolvedOnly = Some(maxResolvedOnly),
      max = max,
      maxIdsResolvedOnly = Some(maxIdsResolvedOnly),
      maxIds = maxIds,
      weightedDegreeResolvedOnly = Some(weightedDegreeResolvedOnly),
      weightedDegree = weightedDegree
    )

  /** A provisional node, whose resolved-only columns are `null` because it is not in that
    * population.
    */
  def provisional(
      id: String,
      publication: Long,
      distinct: Long,
      occurrences: Long,
      mean: Double,
      max: Long,
      maxIds: Vector[String],
      weightedDegree: Long
  ): MetricsExpected =
    MetricsExpected(
      id = id,
      status = IdentityStatus.Provisional,
      publicationResolvedOnly = None,
      publication = publication,
      distinctResolvedOnly = None,
      distinct = distinct,
      occurrencesResolvedOnly = None,
      occurrences = occurrences,
      meanResolvedOnly = None,
      mean = mean,
      maxResolvedOnly = None,
      max = max,
      maxIdsResolvedOnly = None,
      maxIds = maxIds,
      weightedDegreeResolvedOnly = None,
      weightedDegree = weightedDegree
    )
}

/** Behavioural specification of the researcher metrics on a hand-checkable fixture.
  *
  * Every number asserted here is decidable by reading the scenario in
  * [[CoauthorshipFixture.createMetrics]]: five resolved researchers and one conflicted cluster
  * whose two members are two provisional nodes, over four works, one of which has a single author.
  *
  * The bounded read helper uses `take(64)`: the fixture has seven nodes, so 64 is a sample bound,
  * never a collection of a production metric set.
  */
class ResearcherMetricsBuilderSpec extends SparkSuite {

  import MetricsExpected.resolved
  import MetricsExpected.provisional

  private val SampleLimit: Int = 64

  private var tables: CanonicalTables = _

  private var graph: CoauthorshipGraph = _

  private var metrics: ResearcherMetrics = _

  private var narrowGraph: CoauthorshipGraph = _

  private var narrowMetrics: ResearcherMetrics = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val roots = CoauthorshipFixture.createMetrics("researcher-metrics")
    val inputs = CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run)
    tables = CanonicalTablesBuilder.build(session, inputs, CoauthorshipFixture.MetricsWindow)

    val graphConfig =
      CoauthorshipConfig(
        CoauthorshipFixture.MetricsWindow,
        CoauthorshipFixture.MetricsPartitionCount,
        CoauthorshipFixture.MetricsWorkIdLimit
      )
    graph = CoauthorshipGraphBuilder.build(session, tables, graphConfig)
    metrics =
      ResearcherMetricsBuilder.build(session, tables, graph, CoauthorshipFixture.MetricsJobConfig)

    val narrowConfig =
      CoauthorshipConfig(
        CoauthorshipFixture.MetricsNarrowWindow,
        CoauthorshipFixture.MetricsPartitionCount,
        CoauthorshipFixture.MetricsWorkIdLimit
      )
    narrowGraph = CoauthorshipGraphBuilder.build(session, tables, narrowConfig)
    narrowMetrics = ResearcherMetricsBuilder.build(
      session,
      tables,
      narrowGraph,
      CoauthorshipFixture.MetricsNarrowJobConfig
    )
  }

  private val fullWindowExpected: Vector[MetricsExpected] =
    Vector(
      resolved(
        CoauthorshipFixture.MetricsAna,
        publication = 3L,
        distinctResolvedOnly = 3L,
        distinct = 4L,
        occurrencesResolvedOnly = 4L,
        occurrences = 5L,
        meanResolvedOnly = 1.333333,
        mean = 1.666667,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne, CoauthorshipFixture.MetricsWorkTwo),
        weightedDegreeResolvedOnly = 4L,
        weightedDegree = 5L
      ),
      resolved(
        CoauthorshipFixture.MetricsBen,
        publication = 2L,
        distinctResolvedOnly = 2L,
        distinct = 3L,
        occurrencesResolvedOnly = 3L,
        occurrences = 4L,
        meanResolvedOnly = 1.5,
        mean = 2.0,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne, CoauthorshipFixture.MetricsWorkTwo),
        weightedDegreeResolvedOnly = 3L,
        weightedDegree = 4L
      ),
      resolved(
        CoauthorshipFixture.MetricsCid,
        publication = 1L,
        distinctResolvedOnly = 2L,
        distinct = 2L,
        occurrencesResolvedOnly = 2L,
        occurrences = 2L,
        meanResolvedOnly = 2.0,
        mean = 2.0,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne),
        weightedDegreeResolvedOnly = 2L,
        weightedDegree = 2L
      ),
      resolved(
        CoauthorshipFixture.MetricsDee,
        publication = 1L,
        distinctResolvedOnly = 1L,
        distinct = 1L,
        occurrencesResolvedOnly = 1L,
        occurrences = 1L,
        meanResolvedOnly = 1.0,
        mean = 1.0,
        maxResolvedOnly = 1L,
        max = 1L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkThree),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkThree),
        weightedDegreeResolvedOnly = 1L,
        weightedDegree = 1L
      ),
      resolved(
        CoauthorshipFixture.MetricsFaye,
        publication = 1L,
        distinctResolvedOnly = 0L,
        distinct = 0L,
        occurrencesResolvedOnly = 0L,
        occurrences = 0L,
        meanResolvedOnly = 0.0,
        mean = 0.0,
        maxResolvedOnly = 0L,
        max = 0L,
        maxIdsResolvedOnly = Vector.empty,
        maxIds = Vector.empty,
        weightedDegreeResolvedOnly = 0L,
        weightedDegree = 0L
      ),
      provisional(
        CoauthorshipFixture.MetricsDara,
        publication = 1L,
        distinct = 2L,
        occurrences = 2L,
        mean = 2.0,
        max = 2L,
        maxIds = Vector(CoauthorshipFixture.MetricsWorkTwo),
        weightedDegree = 2L
      ),
      provisional(
        CoauthorshipFixture.MetricsEve,
        publication = 0L,
        distinct = 0L,
        occurrences = 0L,
        mean = 0.0,
        max = 0L,
        maxIds = Vector.empty,
        weightedDegree = 0L
      )
    )

  /** The narrow window keeps `W1` (2001) and `W2` (2003) only. */
  private val narrowWindowExpected: Vector[MetricsExpected] =
    Vector(
      resolved(
        CoauthorshipFixture.MetricsAna,
        publication = 2L,
        distinctResolvedOnly = 2L,
        distinct = 3L,
        occurrencesResolvedOnly = 3L,
        occurrences = 4L,
        meanResolvedOnly = 1.5,
        mean = 2.0,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne, CoauthorshipFixture.MetricsWorkTwo),
        weightedDegreeResolvedOnly = 3L,
        weightedDegree = 4L
      ),
      resolved(
        CoauthorshipFixture.MetricsBen,
        publication = 2L,
        distinctResolvedOnly = 2L,
        distinct = 3L,
        occurrencesResolvedOnly = 3L,
        occurrences = 4L,
        meanResolvedOnly = 1.5,
        mean = 2.0,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne, CoauthorshipFixture.MetricsWorkTwo),
        weightedDegreeResolvedOnly = 3L,
        weightedDegree = 4L
      ),
      resolved(
        CoauthorshipFixture.MetricsCid,
        publication = 1L,
        distinctResolvedOnly = 2L,
        distinct = 2L,
        occurrencesResolvedOnly = 2L,
        occurrences = 2L,
        meanResolvedOnly = 2.0,
        mean = 2.0,
        maxResolvedOnly = 2L,
        max = 2L,
        maxIdsResolvedOnly = Vector(CoauthorshipFixture.MetricsWorkOne),
        maxIds = Vector(CoauthorshipFixture.MetricsWorkOne),
        weightedDegreeResolvedOnly = 2L,
        weightedDegree = 2L
      ),
      resolved(
        CoauthorshipFixture.MetricsDee,
        publication = 0L,
        distinctResolvedOnly = 0L,
        distinct = 0L,
        occurrencesResolvedOnly = 0L,
        occurrences = 0L,
        meanResolvedOnly = 0.0,
        mean = 0.0,
        maxResolvedOnly = 0L,
        max = 0L,
        maxIdsResolvedOnly = Vector.empty,
        maxIds = Vector.empty,
        weightedDegreeResolvedOnly = 0L,
        weightedDegree = 0L
      ),
      resolved(
        CoauthorshipFixture.MetricsFaye,
        publication = 0L,
        distinctResolvedOnly = 0L,
        distinct = 0L,
        occurrencesResolvedOnly = 0L,
        occurrences = 0L,
        meanResolvedOnly = 0.0,
        mean = 0.0,
        maxResolvedOnly = 0L,
        max = 0L,
        maxIdsResolvedOnly = Vector.empty,
        maxIds = Vector.empty,
        weightedDegreeResolvedOnly = 0L,
        weightedDegree = 0L
      ),
      provisional(
        CoauthorshipFixture.MetricsDara,
        publication = 1L,
        distinct = 2L,
        occurrences = 2L,
        mean = 2.0,
        max = 2L,
        maxIds = Vector(CoauthorshipFixture.MetricsWorkTwo),
        weightedDegree = 2L
      ),
      provisional(
        CoauthorshipFixture.MetricsEve,
        publication = 0L,
        distinct = 0L,
        occurrences = 0L,
        mean = 0.0,
        max = 0L,
        maxIds = Vector.empty,
        weightedDegree = 0L
      )
    )

  private def rowsOf(of: ResearcherMetrics): Vector[Row] = of.rows.take(SampleLimit).toVector

  private def byId(of: ResearcherMetrics): Map[String, Row] =
    rowsOf(of).map(row => row.getAs[String]("researcherId") -> row).toMap

  private def assertNullableLong(
      row: Row,
      column: String,
      expected: Option[Long],
      label: String
  ): Unit =
    expected match {
      case Some(value) => assertEquals(row.getAs[Long](column), value, label + " " + column)
      case None =>
        assert(row.isNullAt(row.fieldIndex(column)), label + " " + column + " must be null")
    }

  private def assertNullableDouble(
      row: Row,
      column: String,
      expected: Option[Double],
      label: String
  ): Unit =
    expected match {
      case Some(value) => assertEquals(row.getAs[Double](column), value, label + " " + column)
      case None =>
        assert(row.isNullAt(row.fieldIndex(column)), label + " " + column + " must be null")
    }

  private def assertNullableIds(
      row: Row,
      column: String,
      expected: Option[Vector[String]],
      label: String
  ): Unit =
    expected match {
      case Some(value) =>
        assertEquals(row.getAs[Seq[String]](column).toVector, value, label + " " + column)
      case None =>
        assert(row.isNullAt(row.fieldIndex(column)), label + " " + column + " must be null")
    }

  private def assertRow(row: Row, expected: MetricsExpected, window: GraphWindow): Unit = {
    val label = expected.id
    assertEquals(row.getAs[String]("identityStatus"), expected.status, label)
    assertEquals(
      row.getAs[Boolean]("resolvedOnlyApplicable"),
      expected.status == IdentityStatus.Resolved,
      label
    )
    assertNullableLong(row, "publicationCountResolvedOnly", expected.publicationResolvedOnly, label)
    assertEquals(
      row.getAs[Long]("publicationCountIncludingProvisional"),
      expected.publication,
      label
    )
    assertNullableLong(
      row,
      "distinctCoauthorCountResolvedOnly",
      expected.distinctResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Long]("distinctCoauthorCountIncludingProvisional"),
      expected.distinct,
      label
    )
    assertNullableLong(
      row,
      "totalCoauthorOccurrencesResolvedOnly",
      expected.occurrencesResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Long]("totalCoauthorOccurrencesIncludingProvisional"),
      expected.occurrences,
      label
    )
    assertNullableDouble(
      row,
      "averageCoauthorsPerWorkResolvedOnly",
      expected.meanResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Double]("averageCoauthorsPerWorkIncludingProvisional"),
      expected.mean,
      label
    )
    assertNullableLong(
      row,
      "maxCoauthorsOnOneWorkResolvedOnly",
      expected.maxResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Long]("maxCoauthorsOnOneWorkIncludingProvisional"),
      expected.max,
      label
    )
    assertNullableIds(
      row,
      "maxCoauthorsWorkIdsResolvedOnly",
      expected.maxIdsResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      expected.maxIds,
      label
    )
    assertNullableLong(
      row,
      "weightedDegreeResolvedOnly",
      expected.weightedDegreeResolvedOnly,
      label
    )
    assertEquals(
      row.getAs[Long]("weightedDegreeIncludingProvisional"),
      expected.weightedDegree,
      label
    )
    assertEquals(row.getAs[String]("policyVersion"), ResearcherMetricsBuilder.PolicyVersion, label)
    assertEquals(row.getAs[Int]("windowStartYear"), window.startYear, label)
    assertEquals(row.getAs[Int]("windowEndYear"), window.endYear, label)
  }

  private def assertTable(of: ResearcherMetrics, expected: Vector[MetricsExpected]): Unit = {
    val rows = rowsOf(of)
    assertEquals(rows.length, expected.length)
    val actualIds = rows.map(_.getAs[String]("researcherId"))
    assertEquals(actualIds, expected.map(_.id).sorted)
    val index = rows.map(row => row.getAs[String]("researcherId") -> row).toMap
    expected.foreach(entry => assertRow(index(entry.id), entry, of.window))
  }

  test("every researcher node has one row with the six hand-computed metrics and the M work ids") {
    assertTable(metrics, fullWindowExpected)
    assert(MetricsInvariants.check(metrics, tables, graph).ok)
  }

  test("the metrics population is the full node table, not the resolved-only slice") {
    // C1: the metrics read `researcherNodes`; the resolved-only slice is a different population.
    assertEquals(tables.researcherNodes.count(), 7L)
    assertEquals(tables.researchers.count(), 5L)
    assertEquals(metrics.counters.researcherNodes, 7L)
    assertEquals(metrics.counters.resolvedResearcherNodes, 5L)
    assertEquals(metrics.counters.provisionalResearcherNodes, 2L)
    assert(byId(metrics).contains(CoauthorshipFixture.MetricsDara))
    assert(byId(metrics).contains(CoauthorshipFixture.MetricsEve))
  }

  test("a node with one work and no coauthors reports one publication and five zeros") {
    val faye = byId(metrics)(CoauthorshipFixture.MetricsFaye)
    assertEquals(faye.getAs[Long]("publicationCountIncludingProvisional"), 1L)
    assertEquals(faye.getAs[Long]("publicationCountResolvedOnly"), 1L)
    Vector(
      "distinctCoauthorCountIncludingProvisional",
      "totalCoauthorOccurrencesIncludingProvisional",
      "maxCoauthorsOnOneWorkIncludingProvisional",
      "weightedDegreeIncludingProvisional",
      "distinctCoauthorCountResolvedOnly",
      "totalCoauthorOccurrencesResolvedOnly",
      "maxCoauthorsOnOneWorkResolvedOnly",
      "weightedDegreeResolvedOnly"
    ).foreach(column => assertEquals(faye.getAs[Long](column), 0L, column))
    assertEquals(faye.getAs[Double]("averageCoauthorsPerWorkIncludingProvisional"), 0.0)
    assertEquals(faye.getAs[Double]("averageCoauthorsPerWorkResolvedOnly"), 0.0)
    assertEquals(
      faye.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      Vector.empty
    )
    assert(!faye.getAs[Boolean]("maxCoauthorsWorkIdsTruncatedIncludingProvisional"))

    // A provisional node with no work at all follows the same empty convention on its side.
    val eve = byId(metrics)(CoauthorshipFixture.MetricsEve)
    assertEquals(eve.getAs[Long]("publicationCountIncludingProvisional"), 0L)
    assertEquals(eve.getAs[Long]("distinctCoauthorCountIncludingProvisional"), 0L)
    assertEquals(eve.getAs[Long]("totalCoauthorOccurrencesIncludingProvisional"), 0L)
    assertEquals(eve.getAs[Double]("averageCoauthorsPerWorkIncludingProvisional"), 0.0)
    assertEquals(eve.getAs[Long]("maxCoauthorsOnOneWorkIncludingProvisional"), 0L)
    assertEquals(eve.getAs[Long]("weightedDegreeIncludingProvisional"), 0L)
    assertEquals(
      eve.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      Vector.empty
    )
  }

  test("a provisional node has metrics only in the including-provisional scope") {
    Vector(CoauthorshipFixture.MetricsDara, CoauthorshipFixture.MetricsEve).foreach { id =>
      val row = byId(metrics)(id)
      assertEquals(row.getAs[String]("identityStatus"), IdentityStatus.Provisional)
      assert(!row.getAs[Boolean]("resolvedOnlyApplicable"))
      Vector(
        "publicationCountResolvedOnly",
        "distinctCoauthorCountResolvedOnly",
        "totalCoauthorOccurrencesResolvedOnly",
        "averageCoauthorsPerWorkResolvedOnly",
        "maxCoauthorsOnOneWorkResolvedOnly",
        "maxCoauthorsWorkIdsResolvedOnly",
        "maxCoauthorsWorkIdsTruncatedResolvedOnly",
        "weightedDegreeResolvedOnly"
      ).foreach(column => assert(row.isNullAt(row.fieldIndex(column)), id + " " + column))
    }

    // Dara's including-provisional values are exactly her side of W2.
    val dara = byId(metrics)(CoauthorshipFixture.MetricsDara)
    assertEquals(dara.getAs[Long]("publicationCountIncludingProvisional"), 1L)
    assertEquals(dara.getAs[Long]("distinctCoauthorCountIncludingProvisional"), 2L)
    assertEquals(dara.getAs[Long]("totalCoauthorOccurrencesIncludingProvisional"), 2L)
    assertEquals(dara.getAs[Double]("averageCoauthorsPerWorkIncludingProvisional"), 2.0)
    assertEquals(dara.getAs[Long]("maxCoauthorsOnOneWorkIncludingProvisional"), 2L)
    assertEquals(
      dara.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      Vector(CoauthorshipFixture.MetricsWorkTwo)
    )
    assertEquals(dara.getAs[Long]("weightedDegreeIncludingProvisional"), 2L)
  }

  test("the resolved-only columns equal an independent computation over resolved edges") {
    val resolvedEdges =
      graph.edges.filter(col("identityProvenance") === IdentityProvenance.Resolved)
    val perNode = resolvedEdges
      .select(
        col("researcherA").as("researcherId"),
        col("researcherB").as("coauthorId"),
        col("jointPublicationCount")
      )
      .union(
        resolvedEdges.select(
          col("researcherB").as("researcherId"),
          col("researcherA").as("coauthorId"),
          col("jointPublicationCount")
        )
      )
      .groupBy(col("researcherId"))
      .agg(
        countDistinct(col("coauthorId")).as("coauthors"),
        sum(col("jointPublicationCount")).as("weight")
      )
      .take(SampleLimit)
      .map { row =>
        row.getAs[String]("researcherId") -> (
          row.getAs[Long]("coauthors"),
          row.getAs[Long]("weight")
        )
      }
      .toMap

    val resolvedRows =
      metrics.rows.filter(col("identityStatus") === IdentityStatus.Resolved).take(SampleLimit)
    assertEquals(resolvedRows.length, 5)
    resolvedRows.foreach { row =>
      val id = row.getAs[String]("researcherId")
      val expected = perNode.getOrElse(id, (0L, 0L))
      assertEquals(row.getAs[Long]("distinctCoauthorCountResolvedOnly"), expected._1, id)
      assertEquals(row.getAs[Long]("weightedDegreeResolvedOnly"), expected._2, id)
    }

    // The resolved-only rows are exactly the resolved slice of the node table, and no provisional
    // node appears among them.
    assertEquals(metrics.rows.filter(col("resolvedOnlyApplicable")).count(), 5L)
    assertEquals(tables.researchers.count(), 5L)
  }

  test("two builds of the same input produce identical ordered rows") {
    val second =
      ResearcherMetricsBuilder.build(session, tables, graph, CoauthorshipFixture.MetricsJobConfig)
    assertEquals(rowsOf(second).map(render).toVector, rowsOf(metrics).map(render).toVector)

    val ids = rowsOf(metrics).map(_.getAs[String]("researcherId"))
    assertEquals(ids, ids.sorted)
    assertEquals(ids.distinct.length, ids.length)
    assertEquals(metrics.rows.rdd.getNumPartitions, CoauthorshipFixture.MetricsPartitionCount)
  }

  test("the narrow window keeps only the in-window works and keeps zero-publication nodes") {
    assertTable(narrowMetrics, narrowWindowExpected)
    assert(MetricsInvariants.check(narrowMetrics, tables, narrowGraph).ok)
    assertEquals(narrowMetrics.counters.inWindowWorks, 2L)
    assertEquals(narrowMetrics.counters.nodesWithoutInWindowPublications, 3L)
    assertEquals(narrowMetrics.counters.researcherNodes, 7L)
  }

  test("the M work-id list is capped and carries an explicit truncation flag") {
    val capped = ResearcherMetricsBuilder.build(
      session,
      tables,
      graph,
      MetricsConfig(
        CoauthorshipFixture.MetricsWindow,
        CoauthorshipFixture.MetricsPartitionCount,
        1,
        CoauthorshipFixture.MetricsCoverage
      )
    )
    val rows = byId(capped)
    val ana = rows(CoauthorshipFixture.MetricsAna)
    assertEquals(
      ana.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      Vector(CoauthorshipFixture.MetricsWorkOne)
    )
    assert(ana.getAs[Boolean]("maxCoauthorsWorkIdsTruncatedIncludingProvisional"))
    assertEquals(
      ana.getAs[Seq[String]]("maxCoauthorsWorkIdsResolvedOnly").toVector,
      Vector(CoauthorshipFixture.MetricsWorkOne)
    )
    assert(!ana.getAs[Boolean]("maxCoauthorsWorkIdsTruncatedResolvedOnly"))

    val cid = rows(CoauthorshipFixture.MetricsCid)
    assertEquals(
      cid.getAs[Seq[String]]("maxCoauthorsWorkIdsIncludingProvisional").toVector,
      Vector(CoauthorshipFixture.MetricsWorkOne)
    )
    assert(!cid.getAs[Boolean]("maxCoauthorsWorkIdsTruncatedIncludingProvisional"))
    assert(MetricsInvariants.check(capped, tables, graph).ok)
  }

  test("the counters are measured and reconcile") {
    val counters = metrics.counters
    assert(counters.reconciles, counters.render)
    assertEquals(counters.researcherNodes, 7L)
    assertEquals(counters.resolvedResearcherNodes, 5L)
    assertEquals(counters.provisionalResearcherNodes, 2L)
    assertEquals(counters.nodesWithInWindowPublications, 6L)
    assertEquals(counters.nodesWithoutInWindowPublications, 1L)
    assertEquals(counters.inWindowNodeWorkFacts, 9L)
    assertEquals(counters.inWindowNodeWorkFactsResolvedOnly, 8L)
    assertEquals(counters.inWindowWorks, 4L)
    assertEquals(counters.inWindowWorksWithProvisionalAuthors, 1L)
    assertEquals(counters.publicationTotalIncludingProvisional, 9L)
    assertEquals(counters.publicationTotalResolvedOnly, 8L)
    assertEquals(counters.occurrencesTotalIncludingProvisional, 14L)
    assertEquals(counters.occurrencesTotalResolvedOnly, 10L)
    assertEquals(counters.weightedDegreeTotalIncludingProvisional, 14L)
    assertEquals(counters.weightedDegreeTotalResolvedOnly, 10L)
    assertEquals(counters.edgeWeightTotal, 7L)
    assertEquals(counters.edgeWeightTotalResolvedOnly, 5L)
    assertEquals(counters.edgesConsidered, 6L)
    assertEquals(counters.edgesResolvedOnly, 4L)
    assertEquals(counters.edgesWithProvisional, 2L)
    assertEquals(counters.distinctCoauthorPeakIncludingProvisional, 4L)
    assertEquals(counters.distinctCoauthorPeakResolvedOnly, 3L)
    assertEquals(counters.maxCoauthorsPeakIncludingProvisional, 2L)
    assertEquals(counters.maxCoauthorsPeakResolvedOnly, 2L)
    assertEquals(counters.authoredFactsWithoutEndpointNode, 0L)
    assertEquals(counters.authoredFactsWithoutWorkNode, 0L)
    assertEquals(counters.authoredFactsWithUnknownNode, 0L)
    assertEquals(counters.maxWorkIdLimit, CoauthorshipFixture.MetricsWorkIdLimit)
    assertEquals(counters.outputPartitionCount, CoauthorshipFixture.MetricsPartitionCount)
  }

  test("the coverage block carries the recorded figures and the caveat") {
    val block = metrics.coverage.take(1).head
    val expected = CoauthorshipFixture.MetricsCoverage
    assertEquals(block.getAs[Int]("windowStartYear"), CoauthorshipFixture.MetricsWindow.startYear)
    assertEquals(block.getAs[Int]("windowEndYear"), CoauthorshipFixture.MetricsWindow.endYear)
    assertEquals(block.getAs[String]("coverageSource"), expected.source)
    assertEquals(block.getAs[Long]("decidedPairRows"), expected.decidedPairRows)
    assertEquals(block.getAs[Long]("authorCandidatePairs"), expected.authorCandidatePairs)
    assertEquals(block.getAs[Long]("workCandidatePairs"), expected.workCandidatePairs)
    assertEquals(block.getAs[Long]("acceptedAuthorPairs"), expected.acceptedAuthorPairs)
    assertEquals(block.getAs[Long]("conflictedAuthorPairs"), expected.conflictedAuthorPairs)
    assertEquals(block.getAs[Long]("unresolvedAuthorPairs"), expected.unresolvedAuthorPairs)
    assertEquals(
      block.getAs[Double]("recordedAcceptedSharePercent"),
      expected.recordedAcceptedSharePercent
    )
    assertEquals(block.getAs[Long]("resolvedResearcherNodes"), 5L)
    assertEquals(block.getAs[Long]("provisionalResearcherNodes"), 2L)
    assertEquals(block.getAs[Long]("researcherNodes"), 7L)
    assertEquals(block.getAs[Long]("provisionalNodesSuppressedByResolvedClaim"), 0L)

    val caveat = block.getAs[String]("caveat")
    assert(caveat.contains("not a matcher-quality measure"), caveat)
    assert(caveat.contains("3 accepted, 4 conflicted, 1 unresolved"), caveat)
    assert(caveat.contains("P_r counts work records"), caveat)
    assert(caveat.contains("disputed mention, never a distinct real-world researcher"), caveat)
    assert(caveat.contains("Resolved-only columns exclude provisional nodes"), caveat)
  }

  test("a corrupted metrics row makes the integrity checks fire") {
    val corrupted = metrics.rows.withColumn(
      "totalCoauthorOccurrencesIncludingProvisional",
      col("totalCoauthorOccurrencesIncludingProvisional") + 7L
    )
    val report = MetricsInvariants.check(metrics.copy(rows = corrupted), tables, graph)
    assert(!report.ok, report.render)
    assert(
      report.violation("metric-occurrences-differ-from-weighted-degree").exists(_ > 0L),
      report.render
    )
    assert(report.violation("metric-mean-mismatch").exists(_ > 0L), report.render)
    assert(
      report.violation("metric-weighted-degree-differs-from-edge-table").exists(_ == 0L),
      report.render
    )
  }

  test("a broken counter identity fails the job-level reconciliation") {
    val broken = metrics.counters.copy(
      publicationTotalIncludingProvisional =
        metrics.counters.publicationTotalIncludingProvisional + 1L
    )
    assert(!broken.reconciles)
    assert(
      broken.reconciliationFailures.exists(
        _.startsWith("publication-total-including-provisional = in-window-node-work-facts")
      ),
      broken.reconciliationFailures.mkString("; ")
    )
    intercept[IllegalStateException](broken.requireReconciled())
  }

  test("metric column names exist only for a known metric and a named scope") {
    assertEquals(
      MetricColumns.resolvedOnly(MetricName.WeightedDegree),
      "weightedDegreeResolvedOnly"
    )
    assertEquals(
      MetricColumns.includingProvisional(MetricName.PublicationCount),
      "publicationCountIncludingProvisional"
    )
    intercept[IllegalArgumentException](
      MetricColumns.column(MetricName.WeightedDegree, "mixed")
    )
    intercept[IllegalArgumentException](
      MetricColumns.column("collaborationScore", IdentityScope.ResolvedOnly)
    )

    val columns = metrics.rows.columns.toSet
    MetricName.values.foreach { metric =>
      assert(columns.contains(MetricColumns.resolvedOnly(metric)), metric)
      assert(columns.contains(MetricColumns.includingProvisional(metric)), metric)
      assert(!columns.contains(metric), "unsuffixed metric column present: " + metric)
    }
  }

  /** A deterministic rendering of every column of one row, used to compare two builds without
    * relying on the `toString` of an array-valued cell.
    */
  private def render(row: Row): String =
    MetricsInvariantsRendering.render(row)
}

/** The row rendering used only by the determinism test. Kept outside the suite so the test body
  * reads as an assertion rather than a formatting exercise.
  */
object MetricsInvariantsRendering {

  /** Every metric column, both scopes, in a fixed order. */
  def render(row: Row): String = {
    val names = MetricsSchemas.ResearcherMetricColumns
    names
      .map { name =>
        val index = row.fieldIndex(name)
        if (row.isNullAt(index)) name + "=null"
        else {
          row.get(index) match {
            case values: Seq[_] => name + "=" + values.mkString(",")
            case other => name + "=" + other.toString
          }
        }
      }
      .mkString("|")
  }
}
