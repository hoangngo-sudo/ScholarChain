package dev.scholarchain.spark.paths

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.concat
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.md5
import org.apache.spark.sql.functions.row_number
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.types.DoubleType

import dev.scholarchain.spark.model.GraphWindow

/** A scalable **estimate** of each component's diameter by per-component sampling.
  *
  * ## Why it is an estimate and not a computation
  *
  * The exact diameter of a component is the maximum, over every ordered pair of its members, of the
  * shortest path between them. Computing it exactly is an all-pairs shortest-path computation,
  * which this order forbids on the driver and which is quadratic in the component size. Instead
  * each component is estimated from a **sample of its members**: every sampled member is an
  * eccentricity source, its eccentricity is measured by the same bounded, distributed
  * [[BoundedPathSearch]] that answers path queries, and the component's diameter is estimated by
  * the largest eccentricity observed in the sample.
  *
  * ## Sample size and seed rule (stated, not implied)
  *
  *   - **Per component**, not per graph. A component of `n` members is sampled `min(k, n)` times,
  *     so a large component gets `k` sources and a small one is fully covered.
  *   - The sample is chosen by **deterministic rank**: each member gets
  *     `md5(seed || componentId || researcherId)` and the first `k` by that rank are taken with
  *     `row_number()`. The rank is a pure function of the seed and the ids, so the same seed and
  *     the same component always select the same members regardless of partition count or the order
  *     rows arrive in. It is not a random draw from a clock.
  *   - When `componentSize <= k` the sample is the whole component, and the value is **exact for
  *     that component** (`exhaustive = true`) — reached without an all-pairs scan, because the
  *     eccentricity sources are only the `componentSize` members and each source is one bounded
  *     BFS.
  *   - `k = 0` disables the estimate. The diameter table is empty and the counters say
  *     `diameter-sample-size = 0`; nothing is silently omitted.
  *
  * ## What the number means
  *
  * `diameterEstimate` is the maximum eccentricity observed over the sampled sources. It is a
  * **lower bound** on the true diameter and an estimate of it, never an upper bound: two members
  * outside the sample may be farther apart. A component whose sample hit `maxSearchDepth` carries
  * `depthLimitReached = true`, and then even the observed eccentricity is a lower bound only. The
  * value must always be reported as an estimate, next to `k` and the seed.
  *
  * ## Cost
  *
  * `Q = sum over components of min(k, size)` eccentricity sources, each one bounded BFS of depth at
  * most `maxSearchDepth`. The plan costs `O(D x (|E| + |V|))` shuffle work with
  * `D <= maxSearchDepth`, exactly like the path queries. No all-pairs table is ever materialised.
  */
object ComponentDiameterEstimate {

  /** The rule, written into counters and reports. */
  val SelectionRule: String =
    "per component, the sample is the first k member ids ordered by md5(seed, componentId, " +
      "researcherId), taken with row_number, so selection depends only on the seed and the ids; a " +
      "component of size <= k is sampled exhaustively and its value is exact; diameterEstimate = " +
      "the largest eccentricity observed over the sample, a lower bound on the true diameter, never " +
      "an upper bound and never an all-pairs computation"

  /** The seed used when a caller does not override it. Fixed; never a clock read. */
  val DefaultSeed: Long = 20261101L

  /** The per-component sample's BFS sources.
    *
    * One row per sampled member: `(queryKey, componentId, sourceId, targetId)`. The `targetId` is
    * the component's smallest member id — the same member the component id names — so a source's
    * distance to it is measured even when it is the source itself. `queryKey` is derived from the
    * component and source ids, so it is deterministic and unique.
    *
    * @param membership
    *   `(researcherId, componentId)`, one row per member of the scope; the S4 membership table
    * @param sampleSize
    *   `k`; zero returns an empty frame with the query schema
    * @param seed
    *   the sample seed
    */
  def sampleQueries(
      session: SparkSession,
      membership: DataFrame,
      sampleSize: Int,
      seed: Long
  ): DataFrame = {
    require(sampleSize >= 0, "diameter sample size must be zero or positive")
    if (sampleSize == 0) {
      session.createDataFrame(session.sparkContext.emptyRDD[Row], PathSchemas.Query)
    } else {
      val rankWindow = Window.partitionBy(col("componentId")).orderBy(col("selectionRank"))
      val ranked = membership
        .select(col("researcherId"), col("componentId"))
        .withColumn(
          "selectionRank",
          md5(
            concat(
              lit(seed.toString),
              lit("\u0000"),
              col("componentId"),
              lit("\u0000"),
              col("researcherId")
            )
          )
        )
        .withColumn("sampleRank", row_number().over(rankWindow))
        .filter(col("sampleRank") <= lit(sampleSize))

      val componentMinimum = membership
        .select(col("researcherId"), col("componentId"))
        .groupBy(col("componentId"))
        .agg(
          org.apache.spark.sql.functions
            .min(col("researcherId"))
            .as("componentMinimumMember")
        )

      ranked
        .join(componentMinimum, Seq("componentId"))
        .select(
          concat(lit("diameter\u0001"), col("componentId"), lit("\u0001"), col("researcherId"))
            .as("queryKey"),
          col("componentId"),
          col("researcherId").as("sourceId"),
          col("componentMinimumMember").as("targetId")
        )
    }
  }

  /** The diameter estimate rows for one scope.
    *
    * @param reached
    *   the plan's output for [[sampleQueries]]: `(queryKey, nodeId, depth, encodedPath)`. The
    *   horizon is joined on `queryKey` to recover `(componentId, sourceId)`; the key is never
    *   parsed
    * @param membership
    *   `(researcherId, componentId)` of the scope, for `componentSize`
    * @param sampleQueries
    *   the sample frame the plan was given, joined back on `queryKey`
    * @param cutOffQueryKeys
    *   the query keys the plan reported as cut off, so a component whose sample hit the bound is
    *   flagged rather than silently underestimating
    */
  def frame(
      session: SparkSession,
      reached: DataFrame,
      membership: DataFrame,
      sampleQueries: DataFrame,
      sampleSize: Int,
      seed: Long,
      cutOffQueryKeys: DataFrame,
      window: GraphWindow,
      scope: String
  ): DataFrame = {
    if (sampleSize == 0) {
      session.createDataFrame(session.sparkContext.emptyRDD[Row], PathSchemas.Diameter)
    } else {
      // One row per eccentricity source: the largest depth reached from it.
      val sourceEccentricity = reached
        .groupBy(col("queryKey"))
        .agg(max(col("depth")).as("eccentricity"))
        .join(
          sampleQueries.select(col("queryKey").as("sampleKey"), col("componentId")),
          col("queryKey") === col("sampleKey")
        )
        .select(col("componentId"), col("queryKey"), col("eccentricity"))

      val perComponent = sourceEccentricity
        .groupBy(col("componentId"))
        .agg(
          count(lit(1L)).as("sampleSizeUsed"),
          max(col("eccentricity")).as("eccentricityMax"),
          sum(col("eccentricity")).as("eccentricitySum")
        )

      val componentSizes = membership
        .select(col("componentId"))
        .groupBy(col("componentId"))
        .agg(count(lit(1L)).as("componentSize"))

      val cutOffComponents = sampleQueries
        .select(col("queryKey").as("sampleQueryKey"), col("componentId").as("cutComponentId"))
        .join(cutOffQueryKeys, col("sampleQueryKey") === col("cutOffQueryKey"))
        .select(col("cutComponentId"))
        .distinct()
        .withColumn("cutOff", lit(true))

      perComponent
        .join(componentSizes, Seq("componentId"))
        .join(cutOffComponents, col("componentId") === col("cutComponentId"), "left")
        .withColumn("depthLimitReached", coalesce(col("cutOff"), lit(false)))
        .withColumn("identityScope", lit(scope))
        .withColumn("sampleSizeRequested", lit(sampleSize))
        .withColumn("sampleSeed", lit(seed))
        .withColumn("exhaustive", col("sampleSizeUsed") >= col("componentSize"))
        .withColumn("diameterEstimate", col("eccentricityMax"))
        .withColumn(
          "eccentricityMean",
          round(col("eccentricitySum").cast(DoubleType) / col("sampleSizeUsed").cast(DoubleType), 6)
        )
        .withColumn("policyVersion", lit(PathQueryBuilder.PolicyVersion))
        .withColumn("windowStartYear", lit(window.startYear))
        .withColumn("windowEndYear", lit(window.endYear))
        .select(PathSchemas.DiameterColumns.map(name => col(name)): _*)
    }
  }
}
