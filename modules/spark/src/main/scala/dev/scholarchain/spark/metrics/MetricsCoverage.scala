package dev.scholarchain.spark.metrics

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession

import dev.scholarchain.spark.model.GraphWindow

/** The one-row coverage block carried next to the metrics table.
  *
  * Identity rule **9** says no report may state a person-level count without the measured coverage,
  * and condition **C1** says the caveat belongs **inside** the metrics output, not only in a
  * report. The block therefore travels with the metrics: it carries the recorded coverage figures
  * ([[IdentityCoverage]]), the resolved and provisional node counts measured on the metrics rows,
  * and one caveat sentence that names every reading hazard of this table.
  */
object MetricsCoverage {

  /** The caveat that must accompany any figure taken from the metrics table.
    *
    * It is assembled from the values of the run, never hard-coded, so a run cannot quote one run's
    * coverage next to another run's nodes.
    */
  def caveat(
      coverage: IdentityCoverage,
      resolvedNodes: Long,
      provisionalNodes: Long,
      totalNodes: Long
  ): String =
    "Identity coverage (RR3 figures as recorded, quoted not recomputed; not a matcher-quality " +
      "measure): " + coverage.acceptedAuthorPairs.toString + " accepted, " +
      coverage.conflictedAuthorPairs.toString + " conflicted, " +
      coverage.unresolvedAuthorPairs.toString + " unresolved author candidate pairs of " +
      coverage.authorCandidatePairs.toString + "; the decided-pairs output holds " +
      coverage.decidedPairRows.toString + " rows, of which " +
      coverage.workCandidatePairs.toString + " are work candidate pairs (RR4: no work merge " +
      "exists). The recorded coverage statement is \"" +
      grouped(coverage.acceptedAuthorPairs) + " accepted / " +
      grouped(coverage.decidedPairRows) + " pairs; " +
      coverage.recordedAcceptedSharePercent.toString + "%\" — the accepted share of the " +
      "decided-pairs rows exactly as the run recorded it, quoted here and not recomputed from the " +
      "counts. Researcher nodes measured here: " + resolvedNodes.toString + " resolved + " +
      provisionalNodes.toString + " provisional = " + totalNodes.toString + ". A provisional " +
      "node is a disputed mention, never a distinct real-world researcher, and a provisional or " +
      "mixed coauthorship relationship is never a verified researcher-level match. P_r counts " +
      "work records, not merged publications: one publication supplied by two sources counts " +
      "twice (RR4, review n3). Resolved-only columns exclude provisional nodes entirely and are " +
      "null for a provisional row."

  /** `1544` rendered `1,544`: the recorded coverage figures are quoted with the digit grouping the
    * Phase 5 record uses. Presentation only — no measured value is changed or recomputed.
    */
  private def grouped(value: Long): String =
    value.toString.reverse.grouped(3).mkString(",").reverse

  /** Build the one-row coverage frame.
    *
    * @param transitionCount
    *   `provisionalNodesSuppressedByResolvedClaim`, carried from the S1 counters: the conflicted
    *   members a non-conflicted cluster had already resolved, so one mention never became two
    *   nodes. It is copied, not recounted, because the canonical table layer has no cluster input
    */
  def frame(
      session: SparkSession,
      window: GraphWindow,
      coverage: IdentityCoverage,
      resolvedNodes: Long,
      provisionalNodes: Long,
      totalNodes: Long,
      transitionCount: Long
  ): DataFrame = {
    val row = Row.fromSeq(
      Vector[Any](
        window.startYear,
        window.endYear,
        coverage.source,
        coverage.decidedPairRows,
        coverage.authorCandidatePairs,
        coverage.workCandidatePairs,
        coverage.acceptedAuthorPairs,
        coverage.conflictedAuthorPairs,
        coverage.unresolvedAuthorPairs,
        coverage.recordedAcceptedSharePercent,
        resolvedNodes,
        provisionalNodes,
        totalNodes,
        transitionCount,
        caveat(coverage, resolvedNodes, provisionalNodes, totalNodes)
      )
    )
    // One partition, one row: a constant block, never a collect of the metrics.
    session.createDataFrame(
      session.sparkContext.parallelize(Seq(row), 1),
      MetricsSchemas.Coverage
    )
  }
}
