package dev.scholarchain.rag.runtime.metrics

/** An in-memory [[MetricStore]] backed by a fixed fixture.
  *
  * The store is the local stand-in for the Phase 6 exported metric tables. It answers only from
  * values the fixture supplied, and it never computes a metric: if a row is absent the read reports
  * it in `absentNames`. Ranking sorts by the stored value only, with a deterministic tie-break on
  * researcher id, and cuts to the requested limit *after* the sort so the reported `rankedTotal` is
  * a real population count.
  *
  * The filter is honoured on the attributes the fixture declares per researcher (`topic`,
  * `institution`, `venue`, `yearStart`, `yearEnd`). A researcher that does not declare a filter
  * attribute is excluded when that filter is set, which is the honest reading: the runtime cannot
  * claim a match it cannot see.
  */
final class InMemoryMetricStore(
    datasetCatalogue: DatasetCatalogue,
    rows: Vector[StoredMetric],
    attributes: Map[String, ResearcherAttributes] = Map.empty,
    displayNames: Map[String, String] = Map.empty
) extends MetricStore {

  require(datasetCatalogue != null, "a dataset catalogue is required")

  def catalogue: DatasetCatalogue = datasetCatalogue

  private val rowsByResearcher: Map[String, Vector[StoredMetric]] =
    rows.groupBy(_.researcherId)

  def metrics(query: MetricQuery): Either[MetricError, MetricQueryResult] = {
    if (query == null) return Left(MetricError.StorageFailure("a metric query is required"))
    if (query.limit < 1 || query.limit > MetricQuery.MaxLimit)
      return Left(
        MetricError.StorageFailure(
          "limit " + query.limit.toString + " is outside 1.." + MetricQuery.MaxLimit.toString
        )
      )
    if (query.names.isEmpty)
      return Left(MetricError.StorageFailure("a metric query must name at least one metric"))

    val unknown = query.names.filterNot(name => MetricName.All.contains(name))
    if (unknown.nonEmpty)
      return Left(MetricError.UnsupportedMetric(unknown.head.wireName))

    val requested = for {
      researcherId <- query.researcherIds
      name <- query.names
    } yield (researcherId, name)

    val kept = Vector.newBuilder[StoredMetric]
    val absent = Vector.newBuilder[(String, MetricName)]
    query.researcherIds.foreach { researcherId =>
      val available = rowsByResearcher
        .getOrElse(researcherId, Vector.empty)
        .filter(row => matches(row, query.filter))
      query.names.foreach { name =>
        available.find(_.name == name) match {
          case Some(row) =>
            kept += row.copy(displayName = displayNameOf(row, query))
          case None =>
            absent += ((researcherId, name))
        }
      }
    }

    Right(
      MetricQueryResult(
        requested = requested,
        metrics = kept.result(),
        absentNames = absent.result(),
        runId = catalogue.runId,
        metricVersion = catalogue.metricVersion
      )
    )
  }

  def rank(
      name: MetricName,
      filter: MetricQueryFilter,
      limit: Int
  ): Either[MetricError, MetricQueryResult] = {
    if (name == null) return Left(MetricError.UnsupportedMetric("null"))
    if (limit < 1 || limit > MetricQuery.MaxLimit)
      return Left(
        MetricError.StorageFailure(
          "limit " + limit.toString + " is outside 1.." + MetricQuery.MaxLimit.toString
        )
      )
    val candidates = rows
      .filter(_.name == name)
      .filter(row => matches(row, filter))
      .sortBy(row => (-numericOf(row.value), row.researcherId))

    if (candidates.isEmpty)
      return Right(
        MetricQueryResult(
          requested = Vector.empty,
          metrics = Vector.empty,
          absentNames = Vector.empty,
          runId = catalogue.runId,
          metricVersion = catalogue.metricVersion
        )
      )

    val bounded = candidates.take(limit)
    Right(
      MetricQueryResult(
        requested = bounded.map(row => (row.researcherId, row.name)),
        metrics = bounded.map(row =>
          row.copy(displayName = displayNames.getOrElse(row.researcherId, row.displayName))
        ),
        absentNames = Vector.empty,
        runId = catalogue.runId,
        metricVersion = catalogue.metricVersion,
        // The measured population before the cut, so an answer can honestly say "top N of M".
        rankedTotal = candidates.size.toLong
      )
    )
  }

  private def displayNameOf(row: StoredMetric, query: MetricQuery): String =
    displayNames.getOrElse(row.researcherId, row.displayName)

  /** A deterministic numeric ordering for a stored value. Identifiers rank below every number. */
  private def numericOf(value: MetricValue): Double = value match {
    case MetricValue.Count(number) => number.toDouble
    case MetricValue.Decimal(number) => number
    case MetricValue.Years(start, _) => start.toDouble
    case MetricValue.Identifier(_) => 0.0
  }

  private def matches(row: StoredMetric, filter: MetricQueryFilter): Boolean = {
    if (filter == null) true
    else {
      val entry = attributes.getOrElse(row.researcherId, ResearcherAttributes.empty)
      val scopeOk = filter.identityScope == null || filter.identityScope.isEmpty ||
        row.identityScope == filter.identityScope
      val topicOk = filter.topic.forall(value => entry.topics.contains(value))
      val institutionOk = filter.institution.forall(value => entry.institutions.contains(value))
      val venueOk = filter.venue.forall(value => entry.venues.contains(value))
      val yearOk =
        filter.yearStart.forall(start => row.yearEnd >= start) &&
          filter.yearEnd.forall(end => row.yearStart <= end)
      scopeOk && topicOk && institutionOk && venueOk && yearOk
    }
  }
}

/** The filter attributes one researcher declares in the fixture. */
final case class ResearcherAttributes(
    topics: Set[String] = Set.empty,
    institutions: Set[String] = Set.empty,
    venues: Set[String] = Set.empty
)

object ResearcherAttributes {

  /** A researcher with no declared filter attributes. */
  val empty: ResearcherAttributes = ResearcherAttributes()
}

object InMemoryMetricStore {

  /** Build a store from explicit parts. */
  def apply(
      catalogue: DatasetCatalogue,
      rows: Vector[StoredMetric],
      attributes: Map[String, ResearcherAttributes] = Map.empty,
      displayNames: Map[String, String] = Map.empty
  ): InMemoryMetricStore =
    new InMemoryMetricStore(catalogue, rows, attributes, displayNames)
}
