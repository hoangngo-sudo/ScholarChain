package dev.scholarchain.rag.runtime.community

import dev.scholarchain.rag.runtime.metrics.DatasetCatalogue
import dev.scholarchain.rag.runtime.metrics.MetricName
import dev.scholarchain.rag.runtime.metrics.MetricQuery
import dev.scholarchain.rag.runtime.metrics.MetricQueryFilter
import dev.scholarchain.rag.runtime.metrics.MetricRecord
import dev.scholarchain.rag.runtime.metrics.MetricStore
import dev.scholarchain.rag.runtime.metrics.MetricValue
import dev.scholarchain.rag.runtime.plan.QueryPlan

/** One stored community, quoted from the community store.
  *
  * `memberCount`, `crossCommunityEdgeCount` and the window are the Phase 6 community figures,
  * carried verbatim. `topMemberIds` is the stored ranking of most-connected members, not a
  * recomputation, and `sharedTopics` and `institutions` are the recorded descriptive attributes.
  */
final case class CommunityFact(
    communityId: String,
    identityScope: String,
    memberCount: Long,
    crossCommunityEdgeCount: Long,
    internalEdgeCount: Long,
    yearStart: Int,
    yearEnd: Int,
    topMemberIds: Vector[String],
    sharedTopics: Vector[String],
    institutions: Vector[String],
    metricVersion: String,
    runId: String
)

/** One stored bridge score, quoted from the bridge store.
  *
  * The bridge measures are deliberately separate from the degree measures: `weightedDegree` is
  * collaboration *popularity* (how much collaboration passes through a node) while `bridgeScore`
  * and `participationCoefficient` are *structural* importance (whether the node's edges cross
  * community boundaries). The two can disagree, and keeping them apart is the whole point of the
  * analyst.
  */
final case class BridgeFact(
    researcherId: String,
    displayName: String,
    identityScope: String,
    communityId: String,
    degree: Long,
    weightedDegree: Long,
    bridgeScore: Double,
    participationCoefficient: Double,
    neighbourCommunityCount: Int,
    isCommunityBoundaryNode: Boolean,
    metricVersion: String,
    runId: String
)

/** One researcher's membership in one community. */
final case class CommunityMembership(
    researcherId: String,
    displayName: String,
    communityId: String,
    identityScope: String
)

/** The port the analyst reads.
  *
  * Three reads, no writes: a community by id, a bounded ranking of communities by size, and the
  * bridge facts for a set of researchers. A live implementation reads the Phase 6 exported
  * `community-membership`, `bridge-scores` and `bridge-participation` tables.
  */
trait CommunityStore {

  /** One community, or `None`. */
  def community(communityId: String, identityScope: String): Option[CommunityFact]

  /** The largest communities, descending by member count, at most `limit`. */
  def largestCommunities(identityScope: String, limit: Int): Vector[CommunityFact]

  /** The bridge facts for `researcherIds`, ascending by bridge score then id. */
  def bridges(researcherIds: Vector[String], identityScope: String): Vector[BridgeFact]

  /** The membership of `researcherIds`. */
  def memberships(researcherIds: Vector[String], identityScope: String): Vector[CommunityMembership]

  /** The dataset catalogue, for the caveat an answer must carry. */
  def catalogue: DatasetCatalogue
}

/** The community facts a question needs, with the popularity-versus-bridge distinction kept. */
final case class CommunityEvidence(
    communities: Vector[CommunityFact],
    bridges: Vector[BridgeFact],
    memberships: Vector[CommunityMembership],
    missing: Vector[String],
    runId: String,
    metricVersion: String,
    catalogue: DatasetCatalogue
) {

  /** The bridge fact for one researcher, if present. */
  def bridgeFor(researcherId: String): Option[BridgeFact] =
    bridges.find(_.researcherId == researcherId)

  /** The researchers whose collaboration popularity and structural bridge importance disagree: a
    * high weighted degree paired with a low bridge score means the collaborations stay inside one
    * community. `null`-safe: only measured facts are compared.
    */
  def popularityWithoutBridging(degreeQ: Double, bridgeQ: Double): Vector[BridgeFact] = {
    if (bridges.isEmpty) Vector.empty
    else {
      val degrees = bridges.map(_.weightedDegree.toDouble).sorted
      val scores = bridges.map(_.bridgeScore).sorted
      val degreeCut = quantile(degrees, degreeQ)
      val bridgeCut = quantile(scores, bridgeQ)
      bridges
        .filter(fact => fact.weightedDegree.toDouble >= degreeCut && fact.bridgeScore <= bridgeCut)
        .sortBy(fact => (-fact.weightedDegree, fact.researcherId))
    }
  }

  private def quantile(sorted: Vector[Double], q: Double): Double =
    if (sorted.isEmpty) Double.PositiveInfinity
    else {
      val clamped = math.max(0.0, math.min(1.0, q))
      val index = math.floor(clamped * (sorted.size - 1).toDouble).toInt
      sorted(math.max(0, math.min(sorted.size - 1, index)))
    }
}

/** The bridge metric records a plan may use, and what was withheld from it.
  *
  * `records` is empty whenever `omissions` is non-empty; a caller folds both into its evidence and
  * error lists so the omission is stated in the answer rather than silently dropped.
  */
final case class BridgeMetricRead(records: Vector[MetricRecord], omissions: Vector[String])

/** Explains community membership, size, cross-community structure and bridge importance.
  *
  * The analyst never computes a community figure itself: it reads the stored community and bridge
  * facts and renders them. Its only judgement is presentational — it reports collaboration
  * popularity (weighted degree) and structural bridge importance (bridge score, participation
  * coefficient) as two different measures, and it calls out researchers where the two disagree
  * instead of conflating them.
  *
  * A missing community or bridge record is reported in `missing`; it never becomes a zero.
  */
final class CommunityAnalystAgent(
    store: CommunityStore,
    metricStore: MetricStore
) {

  /** Gather the community evidence `plan` needs for the resolved researchers. */
  def analyse(plan: QueryPlan, researcherIds: Vector[String]): CommunityEvidence = {
    val scope = CommunityFact.defaultScope
    val memberships = store.memberships(researcherIds, scope)
    val bridges = store.bridges(researcherIds, scope)

    val communityIds = memberships.map(_.communityId).distinct
    val communities = communityIds.flatMap(id => store.community(id, scope))

    val unexploredCommunities = researcherIds
      .filterNot(id => memberships.exists(_.researcherId == id))
      .map(id => "the community store records no membership for researcher " + id)

    val missingBridges = researcherIds
      .filterNot(id => bridges.exists(_.researcherId == id))
      .map(id => "the bridge store records no bridge score for researcher " + id)

    // A community question without a named researcher is about the largest communities, so the
    // analyst offers the stored ranking rather than inventing a population.
    val rankedCommunities =
      if (researcherIds.isEmpty) store.largestCommunities(scope, plan.topK.max(1))
      else Vector.empty

    val allCommunities = (communities ++ rankedCommunities).distinctBy(_.communityId)

    CommunityEvidence(
      communities = allCommunities,
      bridges = bridges,
      memberships = memberships,
      missing = unexploredCommunities ++ missingBridges,
      runId = store.catalogue.runId,
      metricVersion = store.catalogue.metricVersion,
      catalogue = store.catalogue
    )
  }

  /** The bridge records for the resolved researchers, as metric records with provenance.
    *
    * The conversion is a pure relabelling: the value is the stored score and the identity scope,
    * metric version and run travel with it unchanged. The bridge store records no per-row year
    * window, so the window is taken from the dataset catalogue — the run's window — and that is
    * stated here rather than invented per row. The degree is carried as its own record so an answer
    * can cite popularity and structural importance separately.
    *
    * ## Plan filters
    *
    * The bridge store holds one bridge fact per researcher per run and applies none of the plan's
    * topic, venue, institution or year filters itself. So when the plan carries any such filter,
    * emitting the stored bridge facts unchanged would describe a wider population than the plan
    * asked about (review round 02, R5/N3). The analyst therefore does **not** reuse the stored
    * bridge facts for a filtered plan: it looks the researcher up in the same filtered metric store
    * the metric query reads, so the two evidence sets describe the same population. A researcher
    * the filter excludes is reported in `omissions` rather than quoted unfiltered. Emitting
    * nothing, plus an explicit omission, is preferred to emitting a figure the run cannot guarantee
    * is inside the plan's population.
    */
  def bridgeMetricRecords(plan: QueryPlan, researcherIds: Vector[String]): BridgeMetricRead = {
    if (plan == null)
      return BridgeMetricRead(
        Vector.empty,
        Vector("the plan is absent, so bridge filters cannot be honoured")
      )
    if (hasRetrievalFilter(plan)) {
      // Same closed filter the metric query builds from the plan, read from the SAME metric store,
      // so a filtered bridge figure describes the same population as a filtered metric figure. A
      // researcher the filter excludes has no stored row here, so it is reported as an omission by
      // name instead of being quoted from the unfiltered bridge table.
      val filter = MetricQueryFilter(
        topic = plan.topic,
        institution = plan.institution,
        venue = plan.venue,
        yearStart = plan.yearWindow.map(_.start),
        yearEnd = plan.yearWindow.map(_.end)
      )
      val wanted = Vector(MetricName.BridgeScore, MetricName.WeightedDegree)
      val read = metricStore.metrics(
        MetricQuery(researcherIds, wanted, filter, MetricQuery.MaxLimit)
      )
      read match {
        case Left(error) =>
          BridgeMetricRead(Vector.empty, Vector(error.message))
        case Right(result) =>
          val withheld = researcherIds
            .filterNot(id => result.metrics.exists(_.researcherId == id))
            .map(id => CommunityAnalystAgent.FilteredBridgeOmission(plan, id))
          BridgeMetricRead(result.metrics.map(_.toRecord), withheld)
      }
    } else {
      val catalogue = store.catalogue
      val records = store.bridges(researcherIds, CommunityFact.defaultScope).flatMap { fact =>
        Vector(
          MetricRecord(
            researcherId = fact.researcherId,
            name = MetricName.BridgeScore,
            identityScope = fact.identityScope,
            value = MetricValue.Decimal(fact.bridgeScore),
            metricVersion = fact.metricVersion,
            runId = fact.runId,
            windowStartYear = catalogue.windowStartYear,
            windowEndYear = catalogue.windowEndYear
          ),
          MetricRecord(
            researcherId = fact.researcherId,
            name = MetricName.WeightedDegree,
            identityScope = fact.identityScope,
            value = MetricValue.Count(fact.weightedDegree),
            metricVersion = fact.metricVersion,
            runId = fact.runId,
            windowStartYear = catalogue.windowStartYear,
            windowEndYear = catalogue.windowEndYear
          )
        )
      }
      BridgeMetricRead(records, Vector.empty)
    }
  }

  /** Whether the plan constrains the population at all.
    *
    * Each disjunct names one field of the same closed `MetricQueryFilter` the metric query builds
    * from the plan, so "the filtering applies" and "a metric query filters" are the same question.
    */
  private def hasRetrievalFilter(plan: QueryPlan): Boolean =
    plan.topic.isDefined || plan.venue.isDefined || plan.institution.isDefined ||
      plan.yearWindow.isDefined
}

object CommunityAnalystAgent {

  /** The prompt/derivation version recorded on every community-evidence block. */
  val PromptVersion: String = "phase-09-community-1"

  /** The population qualifier every community answer must state. */
  val ScopeCaveat: String =
    "Community and bridge figures describe the resolved identity population; provisional nodes " +
      "are reported separately and are never merged into a resolved count."

  /** The explicit omission recorded when a filtered plan's population excludes a researcher.
    *
    * Stated with the filters and the researcher id that caused it, so an audit reader can see why a
    * bridge measure is absent rather than reading its absence as "no bridge".
    */
  def FilteredBridgeOmission(plan: QueryPlan, researcherId: String): String = {
    val filters = Vector(
      plan.topic.map(value => "topic=" + value),
      plan.venue.map(value => "venue=" + value),
      plan.institution.map(value => "institution=" + value),
      plan.yearWindow.map(window => "years=" + window.render)
    ).flatten
    "UnfilteredBridgeOmitted: the filtered metric population (" + filters.mkString(", ") +
      ") holds no bridge value for researcher " + researcherId +
      "; the unfiltered bridge fact is omitted rather than reported for a wider population than " +
      "the plan asked about"
  }
}

object CommunityFact {

  /** The identity scope community facts are read from. */
  val defaultScope: String = "resolved-only"
}
