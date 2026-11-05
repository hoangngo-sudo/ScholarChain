package dev.scholarchain.spark.metrics

import org.apache.spark.sql.types.ArrayType
import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the researcher-metrics output.
  *
  * Nothing is inferred. A column that appears, disappears or changes type is a compile-time-visible
  * edit here rather than a silent difference between two runs, exactly as in the graph layer.
  *
  * **One row per researcher node, two columns per metric.** A provisional node carries `null` in
  * every resolved-only metric column, because it is not part of that population; it never carries a
  * zero there. A `null` is the only representation of "not applicable", so a consumer that sees a
  * number knows the scope it came from ([[IdentityScope]]).
  */
object MetricsSchemas {

  private def idArray: ArrayType = ArrayType(StringType, containsNull = false)

  /** One researcher-metrics row.
    *
    * The window is stamped into every row and is also part of the table name, so two windows can
    * never be written into one directory. `metricPolicyVersion` identifies the derivation: a change
    * to how a metric is computed produces a new version rather than reinterpreting existing rows.
    */
  val ResearcherMetric: StructType = StructType(
    Seq(
      StructField("researcherId", StringType, nullable = false),
      StructField("identityStatus", StringType, nullable = false),
      StructField("resolvedOnlyApplicable", BooleanType, nullable = false),
      StructField("publicationCountResolvedOnly", LongType, nullable = true),
      StructField("publicationCountIncludingProvisional", LongType, nullable = false),
      StructField("distinctCoauthorCountResolvedOnly", LongType, nullable = true),
      StructField("distinctCoauthorCountIncludingProvisional", LongType, nullable = false),
      StructField("totalCoauthorOccurrencesResolvedOnly", LongType, nullable = true),
      StructField("totalCoauthorOccurrencesIncludingProvisional", LongType, nullable = false),
      StructField("averageCoauthorsPerWorkResolvedOnly", DoubleType, nullable = true),
      StructField("averageCoauthorsPerWorkIncludingProvisional", DoubleType, nullable = false),
      StructField("maxCoauthorsOnOneWorkResolvedOnly", LongType, nullable = true),
      StructField("maxCoauthorsOnOneWorkIncludingProvisional", LongType, nullable = false),
      StructField("maxCoauthorsWorkIdsResolvedOnly", idArray, nullable = true),
      StructField("maxCoauthorsWorkIdsIncludingProvisional", idArray, nullable = false),
      StructField("maxCoauthorsWorkIdsTruncatedResolvedOnly", BooleanType, nullable = true),
      StructField(
        "maxCoauthorsWorkIdsTruncatedIncludingProvisional",
        BooleanType,
        nullable = false
      ),
      StructField("weightedDegreeResolvedOnly", LongType, nullable = true),
      StructField("weightedDegreeIncludingProvisional", LongType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The metric-row column names, in schema order. */
  val ResearcherMetricColumns: Vector[String] = ResearcherMetric.fieldNames.toVector

  /** The one-row coverage block carried next to the metrics.
    *
    * The block repeats the identity-coverage figures the run records (RR3) instead of deriving one
    * number from another: `decidedPairRows` counts every decided-pairs row, `authorCandidatePairs`
    * and `workCandidatePairs` split that population, and the three author-pair classes are reported
    * side by side. RR3 forbids collapsing a mixed population into one percentage, and RR7 forbids
    * conflating a Phase 4 multiplicity count with a Phase 5 value-disagreement count, so the block
    * keeps them separate.
    */
  val Coverage: StructType = StructType(
    Seq(
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("coverageSource", StringType, nullable = false),
      StructField("decidedPairRows", LongType, nullable = false),
      StructField("authorCandidatePairs", LongType, nullable = false),
      StructField("workCandidatePairs", LongType, nullable = false),
      StructField("acceptedAuthorPairs", LongType, nullable = false),
      StructField("conflictedAuthorPairs", LongType, nullable = false),
      StructField("unresolvedAuthorPairs", LongType, nullable = false),
      StructField("recordedAcceptedSharePercent", DoubleType, nullable = false),
      StructField("resolvedResearcherNodes", LongType, nullable = false),
      StructField("provisionalResearcherNodes", LongType, nullable = false),
      StructField("researcherNodes", LongType, nullable = false),
      StructField("provisionalNodesSuppressedByResolvedClaim", LongType, nullable = false),
      StructField("caveat", StringType, nullable = false)
    )
  )

  /** The coverage-block column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector
}
