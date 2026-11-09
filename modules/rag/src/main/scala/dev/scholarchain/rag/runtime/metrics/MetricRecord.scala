package dev.scholarchain.rag.runtime.metrics

/** One measured value, with the provenance that makes it quotable.
  *
  * A metric is never a bare number. `metricVersion`, `runId`, `identityScope`, `windowStartYear`
  * and `windowEndYear` travel with it so the answer can say *which run* produced the value and
  * *which population* it describes. A consumer that drops the provenance has dropped the evidence.
  *
  * The value is a small closed union because metrics are not all numbers: a component id, a
  * community id and a year window are identifiers or pairs. Keeping them typed stops a consumer
  * from subtracting two ids or formatting a window as a count.
  */
sealed trait MetricValue extends Product with Serializable {

  /** The canonical rendering used in answers, evidence and audit records. */
  def render: String
}

object MetricValue {

  /** An exact count. */
  final case class Count(value: Long) extends MetricValue {
    def render: String = value.toString
  }

  /** An exact decimal measure (for example a mean). */
  final case class Decimal(value: Double) extends MetricValue {
    def render: String = java.math.BigDecimal.valueOf(value).toPlainString
  }

  /** A stable identifier (component id, community id). */
  final case class Identifier(value: String) extends MetricValue {
    def render: String = String.valueOf(value)
  }

  /** An inclusive year window. */
  final case class Years(start: Int, end: Int) extends MetricValue {
    def render: String = start.toString + "-" + end.toString
  }
}

/** A single stored metric with its provenance. */
final case class MetricRecord(
    researcherId: String,
    name: MetricName,
    identityScope: String,
    value: MetricValue,
    metricVersion: String,
    runId: String,
    windowStartYear: Int,
    windowEndYear: Int
) {

  /** The provenance line quoted beside the value. */
  def provenance: String =
    "metric=" + name.wireName + " scope=" + identityScope + " version=" + metricVersion +
      " run=" + runId + " window=" + windowStartYear.toString + "-" + windowEndYear.toString
}

object MetricRecord {

  /** Build a count record. */
  def count(
      researcherId: String,
      name: MetricName,
      identityScope: String,
      value: Long,
      metricVersion: String,
      runId: String,
      windowStartYear: Int,
      windowEndYear: Int
  ): MetricRecord =
    MetricRecord(
      researcherId,
      name,
      identityScope,
      MetricValue.Count(value),
      metricVersion,
      runId,
      windowStartYear,
      windowEndYear
    )

  /** Build a decimal record. */
  def decimal(
      researcherId: String,
      name: MetricName,
      identityScope: String,
      value: Double,
      metricVersion: String,
      runId: String,
      windowStartYear: Int,
      windowEndYear: Int
  ): MetricRecord =
    MetricRecord(
      researcherId,
      name,
      identityScope,
      MetricValue.Decimal(value),
      metricVersion,
      runId,
      windowStartYear,
      windowEndYear
    )

  /** Build an identifier record. */
  def identifier(
      researcherId: String,
      name: MetricName,
      identityScope: String,
      value: String,
      metricVersion: String,
      runId: String,
      windowStartYear: Int,
      windowEndYear: Int
  ): MetricRecord =
    MetricRecord(
      researcherId,
      name,
      identityScope,
      MetricValue.Identifier(value),
      metricVersion,
      runId,
      windowStartYear,
      windowEndYear
    )
}
