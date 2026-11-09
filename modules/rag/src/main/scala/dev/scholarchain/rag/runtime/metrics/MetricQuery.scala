package dev.scholarchain.rag.runtime.metrics

/** A flat filter a metric query may apply.
  *
  * The filter is a small closed record rather than a predicate expression because the metric store
  * is a remote, typed store: the only filters it can honour are equality on a known attribute and
  * an optional value range. Keeping the filter closed means a plan can never smuggle an expression
  * into the store.
  */
final case class MetricQueryFilter(
    topic: Option[String] = None,
    institution: Option[String] = None,
    venue: Option[String] = None,
    yearStart: Option[Int] = None,
    yearEnd: Option[Int] = None,
    identityScope: String = MetricQuery.DefaultScope
)

/** One read against the metric store.
  *
  * `limit` is always explicit and always bounded: a ranking reads at most `limit` rows, and a
  * per-researcher read names the researcher. There is no unbounded read.
  */
final case class MetricQuery(
    researcherIds: Vector[String],
    names: Vector[MetricName],
    filter: MetricQueryFilter,
    limit: Int
)

object MetricQuery {

  /** The identity scope every read defaults to: the resolved population. */
  val DefaultScope: String = "resolved-only"

  /** The largest number of rows any read may request. */
  val MaxLimit: Int = 200
}

/** One metric value as the store returns it, before it is attributed to a plan.
  *
  * `researcherId` is the authoritative identity the store measured. `yearStart`/`yearEnd` are the
  * window of the stored row, which may be narrower than the query filter when the filter fell
  * between two stored windows.
  */
final case class StoredMetric(
    researcherId: String,
    displayName: String,
    identityScope: String,
    name: MetricName,
    value: MetricValue,
    metricVersion: String,
    runId: String,
    yearStart: Int,
    yearEnd: Int,
    evidenceWorkIds: Vector[String] = Vector.empty
) {

  /** A [[MetricRecord]] carrying this value's provenance. */
  def toRecord: MetricRecord =
    MetricRecord(
      researcherId = researcherId,
      name = name,
      identityScope = identityScope,
      value = value,
      metricVersion = metricVersion,
      runId = runId,
      windowStartYear = yearStart,
      windowEndYear = yearEnd
    )
}
