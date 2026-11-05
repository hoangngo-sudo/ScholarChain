package dev.scholarchain.spark.temporal

import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the temporal output.
  *
  * Nothing is inferred. A column that appears, disappears or changes type is a visible edit here
  * rather than a silent difference between two runs.
  */
object TemporalSchemas {

  /** One row per window: the metrics recomputed **in that window alone**, plus its population.
    *
    * `nodeCount` is the number of distinct researcher nodes with at least one in-window edge. It is
    * carried on every row precisely so two windows can be compared on the population they describe
    * rather than on the metric alone ([[TemporalConfig.ComparabilityRule]]).
    */
  val WindowMetrics: StructType = StructType(
    Seq(
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("windowLabel", StringType, nullable = false),
      StructField("nodeCount", LongType, nullable = false),
      StructField("edgeCount", LongType, nullable = false),
      StructField("meanDegree", DoubleType, nullable = true),
      StructField("maxDegree", LongType, nullable = false),
      StructField("meanCollaborationSpan", DoubleType, nullable = true),
      StructField("policyVersion", StringType, nullable = false)
    )
  )

  /** The window-metrics column names, in schema order. */
  val WindowMetricsColumns: Vector[String] = WindowMetrics.fieldNames.toVector

  /** One row per adjacent window pair: the measured delta of each metric.
    *
    * `relativeDelta*` is null when the earlier value is not a positive number, because a relative
    * change from zero or from an undefined value has no meaning ([[TemporalConfig.DeltaRule]]).
    */
  val WindowDelta: StructType = StructType(
    Seq(
      StructField("earlierStartYear", IntegerType, nullable = false),
      StructField("earlierEndYear", IntegerType, nullable = false),
      StructField("laterStartYear", IntegerType, nullable = false),
      StructField("laterEndYear", IntegerType, nullable = false),
      StructField("earlierNodeCount", LongType, nullable = false),
      StructField("laterNodeCount", LongType, nullable = false),
      StructField("deltaNodeCount", LongType, nullable = false),
      StructField("earlierEdgeCount", LongType, nullable = false),
      StructField("laterEdgeCount", LongType, nullable = false),
      StructField("deltaEdgeCount", LongType, nullable = false),
      StructField("deltaMeanDegree", DoubleType, nullable = true),
      StructField("relativeDeltaMeanDegree", DoubleType, nullable = true),
      StructField("populationComparable", BooleanType, nullable = false),
      StructField("policyVersion", StringType, nullable = false)
    )
  )

  /** The window-delta column names, in schema order. */
  val WindowDeltaColumns: Vector[String] = WindowDelta.fieldNames.toVector

  /** The one-row coverage block, stating the comparability and inclusion rules verbatim. */
  val Coverage: StructType = StructType(
    Seq(
      StructField("windowCount", IntegerType, nullable = false),
      StructField("comparabilityRule", StringType, nullable = false),
      StructField("inclusionRule", StringType, nullable = false),
      StructField("deltaRule", StringType, nullable = false),
      StructField("policyVersion", StringType, nullable = false)
    )
  )

  /** The coverage column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
