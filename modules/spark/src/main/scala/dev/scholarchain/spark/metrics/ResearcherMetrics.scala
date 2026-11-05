package dev.scholarchain.spark.metrics

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.col

import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one researcher-metrics build.
  *
  * Every field is required, so no call site inherits a default: the window is configuration and
  * never a literal, the partition count is an explicit number rather than whatever the session
  * happens to use, and the evidence cap is stated instead of implied.
  *
  * @param window
  *   the inclusive year window; it must equal the window of the coauthorship graph being measured,
  *   because a metric over one window and an edge table from another cannot be read together
  * @param partitionCount
  *   the exact number of output partitions of the metrics table
  * @param maxWorkIdLimit
  *   the cap on the work-id list behind `M_r`, applied per row and per scope; the row carries an
  *   explicit truncation flag, exactly as the coauthorship evidence lists do
  * @param coverage
  *   the identity-coverage figures the run records, carried into the output's coverage block
  */
final case class MetricsConfig(
    window: GraphWindow,
    partitionCount: Int,
    maxWorkIdLimit: Int,
    coverage: IdentityCoverage
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val partitions =
      if (partitionCount > 0) Vector.empty
      else Vector("metrics partition count must be positive, found " + partitionCount.toString)
    val limit =
      if (maxWorkIdLimit > 0) Vector.empty
      else Vector("metrics work-id limit must be positive, found " + maxWorkIdLimit.toString)
    windowProblems ++ partitions ++ limit ++ coverage.problems
  }

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid metrics configuration: " + problems.mkString("; ")
      )
    }
}

/** The researcher-metrics output of one window.
  *
  * @param window
  *   the inclusive window every row and the coverage block carry
  * @param rows
  *   one row per researcher node, range-partitioned by `researcherId` into the configured number of
  *   partitions and sorted by `researcherId` inside each partition, so the partitions concatenate
  *   into one globally `researcherId`-ordered stream. Two columns per metric ([[IdentityScope]])
  *   and never a single mixed column
  * @param coverage
  *   exactly one row: the identity-coverage figures the run records plus the resolved and
  *   provisional node counts measured on [[rows]], and the caveat text that must accompany any
  *   figure taken from this table
  * @param counters
  *   the measured counters and the identities they must satisfy
  */
final case class ResearcherMetrics(
    window: GraphWindow,
    rows: DataFrame,
    coverage: DataFrame,
    counters: ResearcherMetricsCounters
) {

  /** The window-qualified metrics table name, for example `researcher-metrics_w1900-2026`. */
  def tableName: String = ResearcherMetrics.MetricsTablePrefix + "_" + window.label

  /** The window-qualified coverage table name. */
  def coverageTableName: String = ResearcherMetrics.CoverageTablePrefix + "_" + window.label

  /** The resolved-only column of one metric of the metrics table. */
  def resolvedOnly(metric: String): Column = col(MetricColumns.resolvedOnly(metric))

  /** The including-provisional column of one metric of the metrics table. */
  def includingProvisional(metric: String): Column =
    col(MetricColumns.includingProvisional(metric))
}

object ResearcherMetrics {

  /** The relation name used in the metrics table name. */
  val MetricsTablePrefix: String = "researcher-metrics"

  /** The relation name used in the coverage block's table name. */
  val CoverageTablePrefix: String = "researcher-metrics-coverage"
}
