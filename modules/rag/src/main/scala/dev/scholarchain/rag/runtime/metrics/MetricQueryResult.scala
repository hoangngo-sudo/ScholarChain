package dev.scholarchain.rag.runtime.metrics

/** The result of one metric-store read.
  *
  * `requested` and `returned` are both recorded so a missing value is a measured absence, not an
  * assumed one. `absentNames` lists the metrics the store does not hold for the requested
  * researchers at all; a metric absent here is *never* rendered as `0`.
  */
final case class MetricQueryResult(
    requested: Vector[(String, MetricName)],
    metrics: Vector[StoredMetric],
    absentNames: Vector[(String, MetricName)],
    runId: String,
    metricVersion: String,
    rankedTotal: Long = 0L
) {

  /** The metrics for one researcher, in the order the store returned them. */
  def forResearcher(researcherId: String): Vector[StoredMetric] =
    metrics.filter(_.researcherId == researcherId)

  /** One metric for one researcher, if present. */
  def find(researcherId: String, name: MetricName): Option[StoredMetric] =
    metrics.find(metric => metric.researcherId == researcherId && metric.name == name)

  /** Whether the store answered every requested value. */
  def isComplete: Boolean = absentNames.isEmpty && metrics.size == requested.size
}

/** The metric-store failure surface.
  *
  * The store is a deterministic read path, so there is no transient case: a failure is a typed
  * `UnknownResearcher` or a `StorageFailure` carrying the underlying reason. Both are surfaced to
  * the workflow, which turns them into missing evidence rather than a guess.
  */
sealed trait MetricError extends Product with Serializable {

  /** A human-readable description. Not a programmatic contract. */
  def message: String
}

object MetricError {

  /** A researcher id the store does not know. */
  final case class UnknownResearcher(researcherId: String) extends MetricError {
    def message: String = "metric store has no researcher '" + researcherId + "'"
  }

  /** A metric name the store does not hold. */
  final case class UnsupportedMetric(name: String) extends MetricError {
    def message: String = "metric store does not hold metric '" + name + "'"
  }

  /** The underlying store refused the read. */
  final case class StorageFailure(reason: String) extends MetricError {
    def message: String = "metric store failure: " + reason
  }
}
