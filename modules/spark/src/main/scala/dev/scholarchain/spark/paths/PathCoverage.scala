package dev.scholarchain.spark.paths

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

import dev.scholarchain.spark.model.GraphWindow

/** The one-row coverage block carried next to a path result table.
  *
  * Identity rule **9** forbids a figure about people without the measured coverage next to it, and
  * condition **C1** requires the caveat inside the output, not only in a report. A path count is
  * not a person count, but it is built from a node population whose identity coverage is exactly
  * what makes a path tentative or firm — so the block travels with the table:
  *
  *   - the coverage source the run recorded, quoted verbatim;
  *   - both scopes' node counts, side by side (identity rule 1a: never only a total);
  *   - every outcome count of the closed set, so a reader cannot see `found` without seeing
  *     `unreachable`, `unknown-endpoint` and `ambiguous-endpoint` next to it;
  *   - the number of found paths that visit a provisional node, which is the count of paths that
  *     are **not** verified researcher-level connections;
  *   - one caveat sentence assembled from these values.
  */
object PathCoverage {

  /** The caveat that must accompany any figure taken from a path result table.
    *
    * Assembled from the run's own values, never hard-coded, so a run cannot quote one scope's
    * coverage next to another scope's paths.
    */
  def caveat(scope: String, counters: PathCounters): String =
    "Path queries in identity scope " + scope + ". " +
      (if (scope == dev.scholarchain.spark.metrics.IdentityScope.ResolvedOnly)
         "Every node on a found path is a Phase 5 identity claim, so a path states connectivity " +
           "between claims in this window's coauthorship graph."
       else
         "A found path may pass through provisional nodes, which are disputed mentions and never " +
           "verified distinct researchers: " + counters.provisionalPathCount.toString +
           " of " + counters.foundCount.toString + " found paths do, and each of those is a path " +
           "through disputed mentions, never a verified researcher-level connection.") +
      " A path is a shortest path in this window's coauthorship graph, not evidence of a " +
      "real-world collaboration, and it is not a count of researchers. Path length counts " +
      "coauthorship hops between researcher nodes; it is not a bibliographic distance. " +
      counters.depthLimitReachedCount.toString + " pair(s) reached the configured search depth " +
      "bound of " + counters.maxSearchDepth.toString + " and are reported UNREACHABLE with " +
      "depthLimitReached = true: a cut-off is not a proof that two nodes are disconnected. " +
      (if (counters.diameterSampleSize == 0)
         "The component diameter estimate was disabled in this run (sample size 0); no diameter " +
           "figure is available and none is implied."
       else
         "The component diameter figures are estimates from a sample of at most " +
           counters.diameterSampleSize.toString + " members per component (seed " +
           counters.diameterSeed.toString + "), never an all-pairs computation: they are lower " +
           "bounds on the true diameter, exact only for the components flagged exhaustive.")

  /** Build the one-row coverage frame. */
  def frame(
      session: SparkSession,
      window: GraphWindow,
      scope: String,
      coverageSource: String,
      resolvedResearcherNodes: Long,
      provisionalResearcherNodes: Long,
      researcherNodes: Long,
      counters: PathCounters
  ): DataFrame = {
    val row = Row.fromSeq(
      Vector[Any](
        window.startYear,
        window.endYear,
        coverageSource,
        scope,
        resolvedResearcherNodes,
        provisionalResearcherNodes,
        researcherNodes,
        counters.queriesSubmitted,
        counters.foundCount,
        counters.selfCount,
        counters.unreachableCount,
        counters.unknownEndpointCount,
        counters.ambiguousEndpointCount,
        counters.depthLimitReachedCount,
        counters.provisionalPathCount,
        caveat(scope, counters)
      )
    )
    // One partition, one row: a constant block, never a collection of a path set.
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(row), 1),
      PathSchemas.Coverage
    )
  }
}
