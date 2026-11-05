package dev.scholarchain.spark.paths

import org.apache.spark.sql.types.ArrayType
import org.apache.spark.sql.types.BooleanType
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructField
import org.apache.spark.sql.types.StructType

/** The explicit schemas of the bounded-path output.
  *
  * Nothing is inferred, exactly as in the graph, metrics and component layers: a column that
  * appears, disappears or changes type is a compile-time-visible edit here rather than a silent
  * difference between two runs.
  *
  * Every result row carries `identityScope`, so a result can never be read without the scope that
  * produced it, and the path itself is an ordered array of node ids, so a row cannot describe a set
  * and call it a path.
  */
object PathSchemas {

  /** One query result: exactly one row per submitted pair.
    *
    * A `FOUND` row carries `pathLength >= 1` and a `path` of `pathLength + 1` distinct ids starting
    * at `sourceId` and ending at `targetId`. `SELF` carries `pathLength = 0` and `path = [id]`.
    * Every other outcome carries `pathLength = null` and `path = null`: an absent path is stated,
    * never mimicked by an empty array.
    *
    * `searchDepth` is the plan-level count of depths executed, the same value on every row of a
    * build, and `depthLimitReached` says whether this row's query was still live (and still able to
    * expand) when that bound fired. A cut-off row and an exhausted row can both carry
    * `depthLimitReached = false`/`true` with the same `searchDepth`; only `depthLimitReached`
    * distinguishes them.
    *
    * `pathProvisionallyConnected` is true exactly when the path visits at least one `provisional`
    * node. A true value means **the path is not a verified researcher-level connection**; in
    * `resolved-only` it can never be true, because that scope's population contains no provisional
    * node.
    */
  val Result: StructType = StructType(
    Seq(
      StructField("queryKey", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("sourceId", StringType, nullable = false),
      StructField("targetId", StringType, nullable = false),
      StructField("outcome", StringType, nullable = false),
      StructField("pathLength", IntegerType, nullable = true),
      StructField("path", ArrayType(StringType, containsNull = false), nullable = true),
      StructField("pathProvisionalNodeCount", IntegerType, nullable = false),
      StructField("pathResolvedNodeCount", IntegerType, nullable = false),
      StructField("pathProvisionallyConnected", BooleanType, nullable = false),
      StructField(
        "pathStepProvenances",
        ArrayType(StringType, containsNull = false),
        nullable = true
      ),
      StructField("depthLimitReached", BooleanType, nullable = false),
      // The plan-level number of depths executed, stamped onto every row — a **constant** per
      // build, not a per-query distance. It is measured against `maxSearchDepth` in
      // [[PathInvariants]]; a row's own cut-off is stated by `depthLimitReached`, never by this
      // column (see `PathQueryConfig.maxSearchDepth`).
      StructField("searchDepth", IntegerType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The result column names, in schema order. */
  val ResultColumns: Vector[String] = Result.fieldNames.toVector

  /** One component's diameter estimate row.
    *
    * Every field is a **measured** estimate of this component from this run; none is a bound and
    * none is an all-pairs computation. `sampleSizeUsed` may be smaller than the configured sample
    * size — a tiny component has no more members to sample — and `exhaustive` says whether the
    * sample happened to cover every member, which makes the value exact for that component without
    * ever running a full all-pairs scan.
    */
  val Diameter: StructType = StructType(
    Seq(
      StructField("componentId", StringType, nullable = false),
      StructField("identityScope", StringType, nullable = false),
      StructField("componentSize", LongType, nullable = false),
      StructField("sampleSizeRequested", IntegerType, nullable = false),
      StructField("sampleSizeUsed", IntegerType, nullable = false),
      StructField("sampleSeed", LongType, nullable = false),
      StructField("exhaustive", BooleanType, nullable = false),
      StructField("diameterEstimate", IntegerType, nullable = false),
      StructField("eccentricityMax", IntegerType, nullable = false),
      StructField("eccentricitySum", LongType, nullable = false),
      StructField("eccentricityMean", DoubleType, nullable = false),
      StructField("depthLimitReached", BooleanType, nullable = false),
      StructField("policyVersion", StringType, nullable = false),
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false)
    )
  )

  /** The diameter-table column names, in schema order. */
  val DiameterColumns: Vector[String] = Diameter.fieldNames.toVector

  /** The one-row coverage block carried next to the result table.
    *
    * It repeats the coverage source the run records, states both scopes' node counts (identity rule
    * 1a: the two scopes are always reported side by side), and carries the measured path counters
    * plus one caveat sentence.
    */
  val Coverage: StructType = StructType(
    Seq(
      StructField("windowStartYear", IntegerType, nullable = false),
      StructField("windowEndYear", IntegerType, nullable = false),
      StructField("coverageSource", StringType, nullable = false),
      StructField("scope", StringType, nullable = false),
      StructField("resolvedResearcherNodes", LongType, nullable = false),
      StructField("provisionalResearcherNodes", LongType, nullable = false),
      StructField("researcherNodes", LongType, nullable = false),
      StructField("queryCount", LongType, nullable = false),
      StructField("foundCount", LongType, nullable = false),
      StructField("selfCount", LongType, nullable = false),
      StructField("unreachableCount", LongType, nullable = false),
      StructField("unknownEndpointCount", LongType, nullable = false),
      StructField("ambiguousEndpointCount", LongType, nullable = false),
      StructField("depthLimitReachedCount", LongType, nullable = false),
      StructField("provisionalPathCount", LongType, nullable = false),
      StructField("caveat", StringType, nullable = false)
    )
  )

  /** The coverage-block column names, in schema order. */
  val CoverageColumns: Vector[String] = Coverage.fieldNames.toVector

  /** The input schema of a query table: one pair per row.
    *
    * `queryKey` is the caller's stable name for the pair and is required, because a result must be
    * joinable back to the query that produced it and a duplicate pair would otherwise produce two
    * indistinguishable rows.
    */
  val Query: StructType = StructType(
    Seq(
      StructField("queryKey", StringType, nullable = false),
      StructField("sourceId", StringType, nullable = false),
      StructField("targetId", StringType, nullable = false)
    )
  )
}
