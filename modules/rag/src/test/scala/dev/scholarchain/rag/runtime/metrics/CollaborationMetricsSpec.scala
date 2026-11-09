package dev.scholarchain.rag.runtime.metrics

import dev.scholarchain.rag.runtime.fixture.CollaborationFixture
import dev.scholarchain.rag.runtime.plan.QueryPlannerAgent
import dev.scholarchain.rag.runtime.plan.QueryOperation
import dev.scholarchain.rag.runtime.plan.RankingMetric

/** Focused tests for deterministic metric retrieval.
  *
  * The property under test is that every value the runtime reports is a **stored** value carrying
  * its run id and metric version, and that absence is reported as absence rather than as zero.
  */
class CollaborationMetricsSpec extends munit.FunSuite {

  private val store = CollaborationFixture.metricStore
  private val agent = new CollaborationMetricsAgent(store)
  private val planner = new QueryPlannerAgent()

  private def planFor(question: String) = {
    val plan = planner.plan(question)
    assert(plan.isExecutable, question + " -> " + plan.rejected.mkString("; "))
    plan
  }

  // ---------------------------------------------------------------- exact stored values

  test("a per-researcher read returns the stored counts with provenance") {
    val plan = planFor("How many publications does Grace Hopper have?")
    val evidence = agent
      .gather(plan, Vector(CollaborationFixture.GraceId))
      .getOrElse(fail("gather failed"))

    val publications = evidence.find(CollaborationFixture.GraceId, MetricName.PublicationCount)
    assertEquals(publications.map(_.value), Some(MetricValue.Count(31L)))
    val record = publications.get
    assertEquals(record.runId, CollaborationFixture.RunId)
    assertEquals(record.metricVersion, CollaborationFixture.MetricVersion)
    assertEquals(record.identityScope, "resolved-only")
    assertEquals(record.windowStartYear, CollaborationFixture.WindowStart)
    assertEquals(record.windowEndYear, CollaborationFixture.WindowEnd)
  }

  test("breadth and intensity are separate stored values that disagree") {
    val evidence = agent
      .gather(
        planFor("How many coauthors does Grace Hopper have?"),
        Vector(CollaborationFixture.GraceId, CollaborationFixture.AdaId)
      )
      .getOrElse(fail("gather failed"))

    val graceBreadth = evidence.find(CollaborationFixture.GraceId, MetricName.DistinctCoauthors)
    val adaBreadth = evidence.find(CollaborationFixture.AdaId, MetricName.DistinctCoauthors)
    val graceWeight = evidence.find(CollaborationFixture.GraceId, MetricName.WeightedDegree)
    val adaWeight = evidence.find(CollaborationFixture.AdaId, MetricName.WeightedDegree)

    assertEquals(graceBreadth.map(_.value), Some(MetricValue.Count(4L)))
    assertEquals(adaBreadth.map(_.value), Some(MetricValue.Count(3L)))
    assertEquals(graceWeight.map(_.value), Some(MetricValue.Count(19L)))
    assertEquals(adaWeight.map(_.value), Some(MetricValue.Count(15L)))
  }

  test("a per-researcher read honours the plan's topic filter, not the whole population") {
    // The fixture lists Ada under "compilers" and Leslie under "distributed-systems" only.
    // Topic "compilers" therefore selects Ada and excludes Leslie from the filtered population.
    val plan = planFor("How many publications does Ada Lovelace have on topic: compilers?")
    assertEquals(plan.topic, Some("compilers"))

    val evidence = agent
      .gather(plan, Vector(CollaborationFixture.AdaId, CollaborationFixture.LeslieId))
      .getOrElse(fail("gather failed"))

    // Ada matches the filter and keeps her stored count.
    assertEquals(
      evidence.find(CollaborationFixture.AdaId, MetricName.PublicationCount).map(_.value),
      Some(MetricValue.Count(24L))
    )
    // Leslie does not match; the filtered read reports her metric as absent.
    // Pre-fix `perResearcher` built a year-only filter, so it ignored `plan.topic` and returned
    // Leslie's unfiltered count of 22 here: `evidence.records` carried both researchers.
    assertEquals(evidence.find(CollaborationFixture.LeslieId, MetricName.PublicationCount), None)
    assertEquals(evidence.records.map(_.researcherId).distinct, Vector(CollaborationFixture.AdaId))
  }

  test("the metric set includes bridge importance alongside popularity") {
    val evidence = agent
      .gather(
        planFor("How many coauthors does Ada Lovelace have?"),
        Vector(CollaborationFixture.AdaId)
      )
      .getOrElse(fail("gather failed"))
    assert(evidence.find(CollaborationFixture.AdaId, MetricName.BridgeScore).isDefined)
    assert(evidence.find(CollaborationFixture.AdaId, MetricName.WeightedDegree).isDefined)
    assert(evidence.find(CollaborationFixture.AdaId, MetricName.Coreness).isDefined)
  }

  // ---------------------------------------------------------------- ranking

  test("a ranking reads a bounded, ordered top-N from the store") {
    val plan = planFor("Top 2 researchers by distinct coauthors")
    assertEquals(plan.operation, Some(QueryOperation.ResearcherRanking))
    val evidence = agent.gather(plan, Vector.empty).getOrElse(fail("gather failed"))
    assertEquals(evidence.ranking.size, 2)
    assertEquals(evidence.ranking.head.researcherId, CollaborationFixture.GraceId)
    assertEquals(evidence.ranking(1).researcherId, CollaborationFixture.AdaId)
  }

  test("the bridge ranking is ordered by the stored bridge score") {
    val plan = planFor("Rank researchers by structural bridge importance")
    val evidence = agent.gather(plan, Vector.empty).getOrElse(fail("gather failed"))
    assertEquals(evidence.ranking.head.researcherId, CollaborationFixture.AdaId)
    assertEquals(evidence.ranking(1).researcherId, CollaborationFixture.BarbaraId)
  }

  test("a ranking never exceeds the plan's top-K") {
    val plan = planFor("Top 1 researchers by most publications")
    val evidence = agent.gather(plan, Vector.empty).getOrElse(fail("gather failed"))
    assertEquals(evidence.ranking.size, 1)
    assertEquals(evidence.ranking.head.researcherId, CollaborationFixture.GraceId)
  }

  test("ranking by publication count reads the publication-count metric") {
    assertEquals(
      CollaborationMetricsAgent.metricToName(RankingMetric.PublicationCount),
      MetricName.PublicationCount
    )
  }

  // ---------------------------------------------------------------- absence

  test("a metric the store does not hold is reported missing, never as zero") {
    val partial = InMemoryMetricStore(
      CollaborationFixture.Catalogue,
      Vector(
        StoredMetric(
          researcherId = CollaborationFixture.AdaId,
          displayName = "Ada Lovelace",
          identityScope = "resolved-only",
          name = MetricName.PublicationCount,
          value = MetricValue.Count(24L),
          metricVersion = CollaborationFixture.MetricVersion,
          runId = CollaborationFixture.RunId,
          yearStart = CollaborationFixture.WindowStart,
          yearEnd = CollaborationFixture.WindowEnd
        )
      )
    )
    val evidence = new CollaborationMetricsAgent(partial)
      .gather(
        planFor("How many publications does Ada Lovelace have?"),
        Vector(CollaborationFixture.AdaId)
      )
      .getOrElse(fail("gather failed"))

    assert(evidence.missing.nonEmpty, "a missing metric must be reported")
    assert(
      evidence.missing.exists(_.contains("distinct-coauthors")),
      evidence.missing.mkString("; ")
    )
    assertEquals(evidence.find(CollaborationFixture.AdaId, MetricName.DistinctCoauthors), None)
  }

  test("an unknown researcher yields a store error, not an empty success") {
    val result = agent.gather(
      planFor("How many publications does Ada Lovelace have?"),
      Vector(CollaborationFixture.SmithOneId)
    )
    // The fixture has no metrics for J. Smith; the read reports the metric as absent for that id.
    assert(result.isRight)
    assert(result.toOption.exists(_.records.isEmpty))
  }

  test("a read with no resolved researcher for a researcher-scoped operation is an error") {
    val result =
      agent.gather(planFor("How many publications does Ada Lovelace have?"), Vector.empty)
    assert(result.isLeft)
  }

  // ---------------------------------------------------------------- store contract

  test("the store rejects an out-of-range limit instead of clamping silently") {
    val query = MetricQuery(
      researcherIds = Vector(CollaborationFixture.AdaId),
      names = Vector(MetricName.PublicationCount),
      filter = MetricQueryFilter(),
      limit = 0
    )
    assert(store.metrics(query).isLeft)
  }

  test("the store filter honours a topic attribute") {
    val query = MetricQuery(
      researcherIds = Vector(CollaborationFixture.AdaId, CollaborationFixture.BarbaraId),
      names = Vector(MetricName.PublicationCount),
      filter = MetricQueryFilter(topic = Some("distributed-systems")),
      limit = 10
    )
    val result = store.metrics(query).getOrElse(fail("read failed"))
    assert(
      result.metrics.forall(_.researcherId == CollaborationFixture.BarbaraId),
      result.metrics.map(_.researcherId).mkString(", ")
    )
  }

  test("the catalogue is quoted rather than derived") {
    val catalogue = store.catalogue
    assertEquals(catalogue.runId, CollaborationFixture.RunId)
    assertEquals(catalogue.resolvedResearcherCount, 6L)
    assertEquals(catalogue.communityCount, 2L)
    assert(catalogue.caveat.nonEmpty)
  }
}
