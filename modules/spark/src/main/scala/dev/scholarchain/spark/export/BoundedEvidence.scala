package dev.scholarchain.spark.export

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.expressions.Window
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.row_number
import org.apache.spark.sql.functions.sum

/** The bounded evidence and giant-team rules, implemented once.
  *
  * ## The defect this closes
  *
  * Review round 1 (M3) found two unbounded constructions carried from S1/S2 into the export:
  *
  *   1. **Unbounded evidence arrays.** `collect_set` / `collect_list` over a pair's work ids grows
  *      without limit in executor memory before any `slice`, so a pair with a very large number of
  *      shared works can exhaust an executor *before* the limit is applied.
  *   2. **An undisclosed quadratic per-work self-join.** Joining a work's author rows to each other
  *      is `O(a²)` in the work's author count. A work with 5,000 authors is 25,000,000 pairs.
  *
  * ## Both are enforced at their call sites, and the call sites are named here
  *
  * Review round S14 (B-1, B-2) found that this object's helpers had **no production caller**: the
  * rules were implemented, tested and reported closed while the running code still collected
  * everything and still expanded every work. The rules are now applied in the two places that
  * actually produce the data:
  *
  *   - giant-team cap → `CoauthorshipGraphBuilder.build`, section 2a: works above
  *     `CoauthorshipConfig.giantTeamAuthorCap` are excluded from the pair join by a `left_anti`
  *     join *before* the self-join, and both the excluded works and the observations they would
  *     have contributed are counted.
  *   - bounded top-k → `CoauthorshipGraphBuilder.build`, section 4: `evidenceWorkIds` is ranked
  *     with [[topK]] and the per-pair total is carried by [[groupTotals]], so the *total* is known
  *     even when the list is a prefix.
  *
  * A helper here with no caller is a latent rule, not a closed finding. Any future addition to this
  * object must name its call site in this comment.
  *
  * ## What "bounded top-k" means here
  *
  * The bound is applied **inside** the aggregation, not after it. Rather than collecting everything
  * and slicing, each group's members are ranked with a window function and only the first `k` are
  * ever materialised. The output carries `evidenceTruncated` so a consumer can tell a complete list
  * from a prefix, and the group total so the *true* size is known even when the list is a prefix.
  *
  * ## What the giant-team cap means here
  *
  * A work whose author count exceeds the cap contributes **no pairwise evidence**, and its
  * suppression is **counted**, never silent. The work itself is still exported; only the quadratic
  * expansion is skipped.
  */
object BoundedEvidence {

  /** The policy version written beside every bounded array. */
  val PolicyVersion: String = "phase-06-s11-bounded-evidence-1"

  /** The rule, as a published constant so a report can quote it without paraphrasing. */
  val BoundRule: String =
    "at most k items are materialised per group, chosen by a stated ordering; the true total is " +
      "reported beside the prefix, and evidenceTruncated states whether the list is complete"

  /** The giant-team rule, as a published constant. */
  val GiantTeamRule: String =
    "a work with more than the configured author cap contributes no pairwise evidence; the work is " +
      "still exported and the suppression is counted, never silent"

  /** Rank the members of each group by `orderBy` and keep the first `k`.
    *
    * @param frame
    *   a frame with group, item and ordering columns already present
    * @param groupColumn
    *   the grouping key written into the output as `itemRank`'s partition
    * @param orderColumns
    *   the ordering, applied ascending. It must be **total** within a group for the prefix to be
    *   well defined; a tie at the boundary is broken by the caller's own final key, never by the
    *   shuffle
    * @param k
    *   the maximum number of items kept per group. Must be positive
    * @param keyColumns
    *   when non-empty, the group key is the tuple of these columns. It is used when a caller has no
    *   single group column to hand, which is the common case for a pair of ids. At most one of
    *   `groupColumn` and `keyColumns` is meaningful; `groupColumn` is ignored when `keyColumns` is
    *   given
    * @return
    *   the frame with an added `itemRank` column, filtered to `itemRank <= k`
    */
  def topK(
      frame: DataFrame,
      groupColumn: String,
      orderColumns: Vector[String],
      k: Int,
      keyColumns: Vector[String] = Vector.empty
  ): DataFrame = {
    require(k > 0, "bounded evidence top-k must be positive, found " + k)
    require(orderColumns.nonEmpty, "bounded evidence needs at least one ordering column")
    require(
      keyColumns.nonEmpty || frame.columns.contains(groupColumn),
      "group column '" + groupColumn + "' is missing"
    )
    orderColumns.foreach(column =>
      require(frame.columns.contains(column), "ordering column '" + column + "' is missing")
    )
    keyColumns.foreach(column =>
      require(frame.columns.contains(column), "key column '" + column + "' is missing")
    )

    val partition = if (keyColumns.nonEmpty) keyColumns.map(col) else Vector(col(groupColumn))
    val window = Window
      .partitionBy(partition: _*)
      .orderBy(orderColumns.map(col): _*)

    frame
      .withColumn("itemRank", row_number().over(window))
      .filter(col("itemRank") <= lit(k))
  }

  /** Per-group totals and truncation flags, computed **without** materialising the members.
    *
    * `itemCount` is a `count(*)` per group, so the true total is known even when the exported list
    * is a prefix. `truncated` is `itemCount > k`. `keyColumns` has the same meaning as in [[topK]].
    */
  def groupTotals(
      frame: DataFrame,
      groupColumn: String,
      k: Int,
      keyColumns: Vector[String] = Vector.empty
  ): DataFrame = {
    require(k > 0, "bounded evidence top-k must be positive, found " + k)
    require(
      keyColumns.nonEmpty || frame.columns.contains(groupColumn),
      "group column '" + groupColumn + "' is missing"
    )
    keyColumns.foreach(column =>
      require(frame.columns.contains(column), "key column '" + column + "' is missing")
    )
    val groupBy = if (keyColumns.nonEmpty) keyColumns.map(col) else Vector(col(groupColumn))
    frame
      .groupBy(groupBy: _*)
      .agg(count(lit(1L)).as("itemCount"))
      .withColumn("truncated", col("itemCount") > lit(k))
  }

  /** Classify a work by its author count against the cap.
    *
    * The cap is applied to the **author count**, which is the quantity that makes the pairwise
    * expansion quadratic. A work at or below the cap is `pairwise-eligible`; above it is
    * `giant-suppressed`.
    */
  def teamClass(authorCount: String, cap: Int): org.apache.spark.sql.Column =
    org.apache.spark.sql.functions
      .when(col(authorCount) <= lit(cap), lit("pairwise-eligible"))
      .otherwise(lit("giant-suppressed"))

  /** Count the pairs a work would contribute if the expansion were not bounded.
    *
    * `a * (a - 1) / 2`. This exists so a report can state the suppression's size rather than merely
    * asserting that it happened.
    */
  def candidatePairs(authorCount: String): org.apache.spark.sql.Column = {
    // `cast("long")` is required: Spark's integer division promotes to `double` (ANSI mode off,
    // `/` is true division), so without the cast the result is a Double and a caller reading it as
    // a Long gets a ClassCastException. `a * (a - 1)` is always even, so the division is exact.
    val a = col(authorCount)
    ((a * (a - lit(1L))) / lit(2L)).cast("long")
  }

  /** The suppression counters for one frame of works.
    *
    * Returns `(giantWorkCount, suppressedCandidatePairs, eligibleWorkCount)`: the works above the
    * cap, the pairs they would have contributed, and the works that were expanded normally.
    */
  def suppressionCounters(
      works: DataFrame,
      authorCountColumn: String,
      cap: Int
  ): (Long, Long, Long) = {
    require(works.columns.contains(authorCountColumn), "author count column is missing")
    val classified = works.withColumn("teamClass", teamClass(authorCountColumn, cap))

    val giants = classified.filter(col("teamClass") === lit("giant-suppressed"))
    val giantWorkCount = giants.count()
    val suppressedPairs = giants
      .select(sum(candidatePairs(authorCountColumn)).as("pairs"))
      .take(1)
      .head
      .getAs[java.lang.Long](0) match {
      case null => 0L
      case value => value.longValue()
    }
    val eligible = classified.filter(col("teamClass") === lit("pairwise-eligible")).count()

    (giantWorkCount, suppressedPairs, eligible)
  }
}
