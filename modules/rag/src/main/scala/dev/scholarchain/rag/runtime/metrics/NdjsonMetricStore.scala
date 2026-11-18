package dev.scholarchain.rag.runtime.metrics

import dev.scholarchain.rag.runtime.source.NdjsonRelationReader
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.runtime.source.RelationError
import dev.scholarchain.storage.model.Row

/** A [[MetricStore]] over the exported `researcher-metrics` relation.
  *
  * ## Column mapping
  *
  * `MetricsSchemas.ResearcherMetric` stores one row per identity node and **two columns per
  * metric**, one per identity scope. A `resolved-only` read therefore reads the `...ResolvedOnly`
  * column and requires `resolvedOnlyApplicable = true` and a non-null value; an
  * `including-provisional` read reads the `...IncludingProvisional` column. A `null` in a
  * resolved-only column is a provisional node for whom the measure is not applicable, so it is
  * reported as absent, never as zero.
  *
  * Mapped measures: `publication-count`, `distinct-coauthors`, `total-coauthor-occurrences`,
  * `average-coauthors-per-work` and `weighted-degree`. `max-team-size` is **not** mapped: the only
  * candidate column (`maxCoauthorsOnOneWork*`) counts *coauthors* on one work, which is one fewer
  * than the team, so quoting it as a team size would misstate the measure. Every other
  * [[MetricName]] is a measure of a different relation (`components`, `community-membership`,
  * `bridge-scores`, `k-core-nodes`) and is refused as unsupported by this store, which reads one
  * relation only.
  *
  * ## Filters
  *
  * The relation carries no topic, institution or venue column. A plan filter on any of them is
  * refused with a typed failure rather than ignored, because ignoring it would describe a wider
  * population than the plan asked about. The year filter is honoured against the stored window with
  * the same overlap rule the in-memory store uses.
  *
  * ## Catalogue
  *
  * [[catalogue]] is the [[DatasetCatalogue]] supplied at construction. It is **not** derived from
  * the rows: the run records those figures, and today no exported relation carries them (the
  * per-layer coverage blocks are written next to the Parquet tables but are not among the exported
  * relations). The wiring must supply the recorded values from the run's own metadata.
  *
  * ## Immutability
  *
  * The relation is read once, in the constructor. The result is exposed as [[loadResult]], and the
  * constructor never throws.
  *
  * @param location
  *   where the run's exported relations live
  * @param datasetCatalogue
  *   the recorded dataset-level facts, supplied by the run's metadata
  * @param relation
  *   the relation name; defaults to the exported metrics table
  */
final class NdjsonMetricStore(
    location: ReadPortLocation,
    datasetCatalogue: DatasetCatalogue,
    relation: String = NdjsonMetricStore.ResearcherMetricsRelation
) extends MetricStore {

  private val loaded: Either[RelationError, Vector[NdjsonMetricStore.MetricRow]] =
    new NdjsonRelationReader(location)
      .read(relation)
      .flatMap(rows => decodeRows(rows, if (location == null) "" else location.runId))

  private val rows: Vector[NdjsonMetricStore.MetricRow] =
    loaded.getOrElse(Vector.empty)

  private val byResearcher: Map[String, NdjsonMetricStore.MetricRow] =
    rows.map(row => row.researcherId -> row).toMap

  /** The typed outcome of the construction-time read. */
  def loadResult: Either[RelationError, Int] = loaded.map(_.size)

  /** The dataset-level facts the run recorded. */
  def catalogue: DatasetCatalogue = datasetCatalogue

  /** Read the named metrics for the named researchers. */
  def metrics(query: MetricQuery): Either[MetricError, MetricQueryResult] = {
    if (query == null) return Left(MetricError.StorageFailure("a metric query is required"))
    if (datasetCatalogue == null)
      return Left(MetricError.StorageFailure("no dataset catalogue was supplied"))
    if (query.limit < 1 || query.limit > MetricQuery.MaxLimit)
      return Left(limitFailure(query.limit))
    if (query.names.isEmpty)
      return Left(MetricError.StorageFailure("a metric query must name at least one metric"))

    val unsupported = query.names.filterNot(NdjsonMetricStore.isMapped)
    if (unsupported.nonEmpty)
      return Left(MetricError.UnsupportedMetric(unsupported.head.wireName))

    val filter = if (query.filter == null) MetricQueryFilter() else query.filter
    validateFilter(filter) match {
      case Some(failure) => Left(failure)
      case None =>
        scopeOf(filter.identityScope) match {
          case None => Left(MetricError.StorageFailure(unknownScope(filter.identityScope)))
          case Some(scope) =>
            loaded match {
              case Left(error) => Left(MetricError.StorageFailure(error.message))
              case Right(_) =>
                val requested = for {
                  researcherId <- query.researcherIds
                  name <- query.names
                } yield (researcherId, name)
                val kept = Vector.newBuilder[StoredMetric]
                val absent = Vector.newBuilder[(String, MetricName)]
                query.researcherIds.foreach { researcherId =>
                  val stored = byResearcher.get(researcherId).filter(row => matches(row, filter))
                  query.names.foreach { name =>
                    stored.flatMap(row => NdjsonMetricStore.valueFor(row, name, scope)) match {
                      case Some(value) => kept += value
                      case None => absent += ((researcherId, name))
                    }
                  }
                }
                Right(
                  MetricQueryResult(
                    requested = requested,
                    metrics = kept.result(),
                    absentNames = absent.result(),
                    runId = datasetCatalogue.runId,
                    metricVersion = datasetCatalogue.metricVersion
                  )
                )
            }
        }
    }
  }

  /** Rank researchers by one metric, descending, over the whole stored population then cut. */
  def rank(
      name: MetricName,
      filter: MetricQueryFilter,
      limit: Int
  ): Either[MetricError, MetricQueryResult] = {
    if (datasetCatalogue == null)
      return Left(MetricError.StorageFailure("no dataset catalogue was supplied"))
    if (name == null) return Left(MetricError.UnsupportedMetric("null"))
    if (!NdjsonMetricStore.isMapped(name))
      return Left(MetricError.UnsupportedMetric(name.wireName))
    if (limit < 1 || limit > MetricQuery.MaxLimit) return Left(limitFailure(limit))

    val effective = if (filter == null) MetricQueryFilter() else filter
    validateFilter(effective) match {
      case Some(failure) => Left(failure)
      case None =>
        scopeOf(effective.identityScope) match {
          case None => Left(MetricError.StorageFailure(unknownScope(effective.identityScope)))
          case Some(scope) =>
            loaded match {
              case Left(error) => Left(MetricError.StorageFailure(error.message))
              case Right(_) =>
                val population = rows
                  .filter(row => matches(row, effective))
                  .flatMap(row => NdjsonMetricStore.valueFor(row, name, scope))
                  .sortBy(value => (-NdjsonMetricStore.numericOf(value.value), value.researcherId))
                val bounded = population.take(limit)
                Right(
                  MetricQueryResult(
                    requested = bounded.map(value => (value.researcherId, value.name)),
                    metrics = bounded,
                    absentNames = Vector.empty,
                    runId = datasetCatalogue.runId,
                    metricVersion = datasetCatalogue.metricVersion,
                    rankedTotal = population.size.toLong
                  )
                )
            }
        }
    }
  }

  private def limitFailure(limit: Int): MetricError =
    MetricError.StorageFailure(
      "limit " + limit.toString + " is outside 1.." + MetricQuery.MaxLimit.toString
    )

  private def unknownScope(scope: String): String =
    "identity scope '" + String.valueOf(scope) + "' is not one of " +
      NdjsonMetricStore.ResolvedOnlyScope + ", " + NdjsonMetricStore.IncludingProvisionalScope

  private def scopeOf(scope: String): Option[String] = {
    val value = if (scope == null || scope.trim.isEmpty) MetricQuery.DefaultScope else scope
    if (value == NdjsonMetricStore.ResolvedOnlyScope) Some(NdjsonMetricStore.ResolvedOnlyScope)
    else if (value == NdjsonMetricStore.IncludingProvisionalScope)
      Some(NdjsonMetricStore.IncludingProvisionalScope)
    else None
  }

  /** A filter the relation cannot honour is refused, never ignored. */
  private def validateFilter(filter: MetricQueryFilter): Option[MetricError] =
    if (filter.topic.isDefined || filter.institution.isDefined || filter.venue.isDefined)
      Some(
        MetricError.StorageFailure(
          "the exported " + relation + " relation carries no topic, institution or venue column, " +
            "so a filter on one cannot be honoured"
        )
      )
    else None

  private def matches(row: NdjsonMetricStore.MetricRow, filter: MetricQueryFilter): Boolean =
    filter.yearStart.forall(start => row.windowEnd >= start) &&
      filter.yearEnd.forall(end => row.windowStart <= end)

  private def decodeRows(
      decoded: Vector[Row],
      runId: String
  ): Either[RelationError, Vector[NdjsonMetricStore.MetricRow]] = {
    val builder = Vector.newBuilder[NdjsonMetricStore.MetricRow]
    var failure: Option[RelationError] = None
    decoded.zipWithIndex.foreach { case (row, index) =>
      if (failure.isEmpty) {
        NdjsonMetricStore.metricRow(row, runId) match {
          case Left(detail) => failure = Some(RelationError.MalformedRow(relation, index, detail))
          case Right(metricRow) => builder += metricRow
        }
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None => Right(builder.result())
    }
  }
}

object NdjsonMetricStore {

  /** The exported metrics relation name. */
  val ResearcherMetricsRelation: String = "researcher-metrics-all"

  /** The resolved-only identity scope label. */
  val ResolvedOnlyScope: String = MetricQuery.DefaultScope

  /** The including-provisional identity scope label. */
  val IncludingProvisionalScope: String = "including-provisional"

  /** One decoded metrics row, with each mapped value already attributed to its scope. */
  private[metrics] final case class MetricRow(
      researcherId: String,
      runId: String,
      windowStart: Int,
      windowEnd: Int,
      policyVersion: String,
      values: Map[(MetricName, String), MetricValue]
  )

  /** One mapped metric: its stable name, the two scope column stems and its value kind. */
  private final case class ColumnPair(name: MetricName, stem: String, decimal: Boolean)

  private val ColumnPairs: Vector[ColumnPair] = Vector(
    ColumnPair(MetricName.PublicationCount, "publicationCount", decimal = false),
    ColumnPair(MetricName.DistinctCoauthors, "distinctCoauthorCount", decimal = false),
    ColumnPair(
      MetricName.TotalCoauthorOccurrences,
      "totalCoauthorOccurrences",
      decimal = false
    ),
    ColumnPair(MetricName.AverageCoauthorsPerWork, "averageCoauthorsPerWork", decimal = true),
    ColumnPair(MetricName.WeightedDegree, "weightedDegree", decimal = false)
  )

  /** Whether this store maps the metric. */
  def isMapped(name: MetricName): Boolean =
    name != null && ColumnPairs.exists(pair => pair.name == name)

  /** The deterministic numeric ordering a ranking uses. */
  def numericOf(value: MetricValue): Double = value match {
    case MetricValue.Count(number) => number.toDouble
    case MetricValue.Decimal(number) => number
    case MetricValue.Years(start, _) => start.toDouble
    case MetricValue.Identifier(_) => 0.0
  }

  /** The stored value of one metric of one row in one scope, if it was measured. */
  private[metrics] def valueFor(
      row: MetricRow,
      name: MetricName,
      scope: String
  ): Option[StoredMetric] =
    row.values.get((name, scope)).map { value =>
      StoredMetric(
        researcherId = row.researcherId,
        // The relation records no display name; an empty string is a recorded absence rather than
        // an invented label.
        displayName = "",
        identityScope = scope,
        name = name,
        value = value,
        // The relation records `policyVersion`, which is the derivation this row came from.
        metricVersion = row.policyVersion,
        runId = row.runId,
        yearStart = row.windowStart,
        yearEnd = row.windowEnd
      )
    }

  private[metrics] def metricRow(row: Row, runId: String): Either[String, MetricRow] =
    for {
      researcherId <- row
        .text("researcherId")
        .filter(_.trim.nonEmpty)
        .toRight(
          "required column 'researcherId' is absent"
        )
      start <- row.long("windowStartYear").toRight("required column 'windowStartYear' is absent")
      end <- row.long("windowEndYear").toRight("required column 'windowEndYear' is absent")
      policyVersion <- row
        .text("policyVersion")
        .toRight(
          "required column 'policyVersion' is absent"
        )
      resolvedApplicable <- row
        .bool("resolvedOnlyApplicable")
        .toRight(
          "required column 'resolvedOnlyApplicable' is absent"
        )
    } yield {
      val values = ColumnPairs.flatMap { pair =>
        val resolved = readValue(row, pair.stem + "ResolvedOnly", pair.decimal)
          .filter(_ => resolvedApplicable)
          .map(value => (pair.name, ResolvedOnlyScope) -> value)
        val including = readValue(row, pair.stem + "IncludingProvisional", pair.decimal)
          .map(value => (pair.name, IncludingProvisionalScope) -> value)
        Vector(resolved, including).flatten
      }.toMap
      MetricRow(
        researcherId = researcherId,
        runId = runId,
        windowStart = start.toInt,
        windowEnd = end.toInt,
        policyVersion = policyVersion,
        values = values
      )
    }

  private def readValue(row: Row, column: String, decimal: Boolean): Option[MetricValue] =
    if (decimal) row.double(column).map(value => MetricValue.Decimal(value))
    else row.long(column).map(value => MetricValue.Count(value))
}
