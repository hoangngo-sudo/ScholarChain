package dev.scholarchain.rag.runtime.metrics

import dev.scholarchain.rag.runtime.plan.QueryOperation
import dev.scholarchain.rag.runtime.plan.QueryPlan
import dev.scholarchain.rag.runtime.plan.RankingMetric

/** The metrics a question needs, gathered from the store and nothing else.
  *
  * `records` are the exact stored values, in request order, each carrying its provenance. `ranking`
  * is the ordered result of a ranked read. `missing` names what the store did not hold, so the
  * synthesis stage can say "not available" instead of inventing a value.
  *
  * @param question
  *   the question the metrics were gathered for, retained for the answer
  * @param records
  *   the per-researcher metrics
  * @param ranking
  *   the ranked researchers for a ranking operation, or empty
  * @param rankedTotal
  *   the population size the ranking was measured over, or zero when no ranking ran
  * @param missing
  *   human-readable descriptions of values the store did not hold
  * @param runId
  *   the metric-store run the values came from
  * @param metricVersion
  *   the metric-store version the values came from
  */
final case class MetricEvidence(
    question: String,
    records: Vector[MetricRecord],
    ranking: Vector[MetricRecord],
    rankedTotal: Long,
    missing: Vector[String],
    runId: String,
    metricVersion: String
) {

  /** Every record, per-researcher first then ranking. */
  def allRecords: Vector[MetricRecord] = records ++ ranking

  /** The record for one researcher and metric, if present. */
  def find(researcherId: String, name: MetricName): Option[MetricRecord] =
    allRecords.find(record => record.researcherId == researcherId && record.name == name)
}

object MetricEvidence {

  /** An empty evidence set for a run that produced nothing. */
  def empty(question: String, runId: String, metricVersion: String): MetricEvidence =
    MetricEvidence(question, Vector.empty, Vector.empty, 0L, Vector.empty, runId, metricVersion)
}

/** Fetches the stored metrics a plan requests.
  *
  * The agent maps a [[QueryPlan]] onto a fixed set of store reads. It has no arithmetic: it never
  * sums, averages or compares two stored values to produce a third. A derived figure would be a
  * computation the metric store did not perform, and the Phase 9 gate forbids the runtime from
  * presenting one as an authoritative value.
  *
  * The mapping is:
  *
  *   - [[QueryOperation.CollaborationCounts]], [[QueryOperation.DirectCollaborators]],
  *     [[QueryOperation.Components]], [[QueryOperation.Communities]] → per-researcher counts plus
  *     the membership identifiers;
  *   - a ranking operation → [[MetricStore.rank]] over the requested metric;
  *   - [[QueryOperation.DatasetSummary]] → the catalogue only, no per-researcher read.
  *
  * An operation this agent does not implement returns an error rather than an empty result, so a
  * wiring mistake is visible.
  */
final class CollaborationMetricsAgent(store: MetricStore) {

  import CollaborationMetricsAgent._

  /** Gather the metrics `plan` needs. */
  def gather(
      plan: QueryPlan,
      researcherIds: Vector[String]
  ): Either[MetricError, MetricEvidence] =
    plan.operation match {
      case None => Left(MetricError.StorageFailure("the plan carries no operation"))
      case Some(QueryOperation.ResearcherRanking) =>
        ranking(plan, plan.rankingMetric.getOrElse(RankingMetric.DistinctCoauthors))
      case Some(QueryOperation.BridgeRanking) =>
        ranking(plan, RankingMetric.BridgeScore)
      case Some(QueryOperation.CoreRanking) =>
        ranking(plan, RankingMetric.Coreness)
      case Some(QueryOperation.CollaborationCounts) =>
        perResearcher(plan, researcherIds, collaborationMetricSet(plan.rankingMetric))
      case Some(QueryOperation.DirectCollaborators) =>
        perResearcher(plan, researcherIds, collaborationMetricSet(plan.rankingMetric))
      case Some(QueryOperation.Components) =>
        perResearcher(plan, researcherIds, Vector(MetricName.ComponentId, MetricName.ComponentSize))
      case Some(QueryOperation.Communities) =>
        perResearcher(
          plan,
          researcherIds,
          Vector(
            MetricName.CommunityId,
            MetricName.CommunitySize,
            MetricName.CommunityCrossEdges,
            MetricName.BridgeScore
          )
        )
      case Some(QueryOperation.ShortestPath) =>
        // A path question needs the endpoints' identity and degree context, not a path; the path
        // itself comes from the bounded graph templates in PathFinderAgent.
        perResearcher(
          plan,
          researcherIds,
          Vector(MetricName.WeightedDegree, MetricName.DistinctCoauthors, MetricName.ComponentId)
        )
      case Some(QueryOperation.TemporalComparison) =>
        perResearcher(
          plan,
          researcherIds,
          Vector(MetricName.PublicationCount, MetricName.DistinctCoauthors)
        )
      case Some(QueryOperation.DatasetSummary) =>
        Right(
          MetricEvidence(
            plan.question,
            Vector.empty,
            Vector.empty,
            0L,
            Vector.empty,
            store.catalogue.runId,
            store.catalogue.metricVersion
          )
        )
      case Some(QueryOperation.SemanticExplanation) =>
        // A semantic explanation reads descriptive context elsewhere; stored counts are added only
        // when the plan named a researcher.
        if (researcherIds.isEmpty)
          Right(
            MetricEvidence(
              plan.question,
              Vector.empty,
              Vector.empty,
              0L,
              Vector.empty,
              store.catalogue.runId,
              store.catalogue.metricVersion
            )
          )
        else
          perResearcher(
            plan,
            researcherIds,
            Vector(
              MetricName.PublicationCount,
              MetricName.DistinctCoauthors,
              MetricName.WeightedDegree
            )
          )
    }

  /** The dataset catalogue, exposed for the summary operation. */
  def catalogue: DatasetCatalogue = store.catalogue

  private def ranking(
      plan: QueryPlan,
      metric: RankingMetric
  ): Either[MetricError, MetricEvidence] = {
    val filter = MetricQueryFilter(
      topic = plan.topic,
      institution = plan.institution,
      venue = plan.venue,
      yearStart = plan.yearWindow.map(_.start),
      yearEnd = plan.yearWindow.map(_.end)
    )
    store.rank(metricToName(metric), filter, math.min(plan.topK, MetricQuery.MaxLimit)).map {
      result =>
        MetricEvidence(
          question = plan.question,
          records = Vector.empty,
          ranking = result.metrics.map(_.toRecord),
          rankedTotal = result.rankedTotal,
          missing = Vector.empty,
          runId = result.runId,
          metricVersion = result.metricVersion
        )
    }
  }

  private def perResearcher(
      plan: QueryPlan,
      researcherIds: Vector[String],
      names: Vector[MetricName]
  ): Either[MetricError, MetricEvidence] = {
    if (researcherIds.isEmpty)
      return Left(
        MetricError.StorageFailure("the plan needs a resolved researcher but none was supplied")
      )
    val filter = MetricQueryFilter(
      topic = plan.topic,
      institution = plan.institution,
      venue = plan.venue,
      yearStart = plan.yearWindow.map(_.start),
      yearEnd = plan.yearWindow.map(_.end)
    )
    store
      .metrics(
        MetricQuery(
          researcherIds = researcherIds,
          names = names,
          filter = filter,
          limit = math.min(MetricQuery.MaxLimit, researcherIds.size * names.size)
        )
      )
      .map { result =>
        val missing = result.absentNames.map { case (id, name) =>
          "the metric store holds no '" + name.wireName + "' value for researcher " + id +
            " in run " + result.runId
        }
        MetricEvidence(
          question = plan.question,
          records = result.metrics.map(_.toRecord),
          ranking = Vector.empty,
          rankedTotal = 0L,
          missing = missing,
          runId = result.runId,
          metricVersion = result.metricVersion
        )
      }
  }
}

object CollaborationMetricsAgent {

  /** The prompt/derivation version recorded on every metric-evidence block. */
  val PromptVersion: String = "phase-09-metrics-1"

  /** The per-researcher collaboration metric set.
    *
    * The set is the same whichever metric the question ranked by: collaboration breadth, intensity,
    * team size, connectivity and bridge importance are all reported, so the answer can distinguish
    * them. The requested metric is only used to choose the ranking column.
    */
  def collaborationMetricSet(ranking: Option[RankingMetric]): Vector[MetricName] =
    Vector(
      MetricName.PublicationCount,
      MetricName.DistinctCoauthors,
      MetricName.TotalCoauthorOccurrences,
      MetricName.AverageCoauthorsPerWork,
      MetricName.MaxTeamSize,
      MetricName.WeightedDegree,
      MetricName.ComponentId,
      MetricName.CommunityId,
      MetricName.BridgeScore,
      MetricName.Coreness
    )

  /** Map a plan ranking metric onto the stored metric it reads. */
  def metricToName(metric: RankingMetric): MetricName = metric match {
    case RankingMetric.DistinctCoauthors => MetricName.DistinctCoauthors
    case RankingMetric.WeightedDegree => MetricName.WeightedDegree
    case RankingMetric.PublicationCount => MetricName.PublicationCount
    case RankingMetric.MaxTeamSize => MetricName.MaxTeamSize
    case RankingMetric.BridgeScore => MetricName.BridgeScore
    case RankingMetric.Coreness => MetricName.Coreness
  }
}
