package dev.scholarchain.spark.temporal

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one windowed temporal analysis.
  *
  * A temporal analysis recomputes selected metrics **independently per window** and then measures
  * the delta between adjacent windows. Each window is a real rebuild over that window's own edges,
  * not a slice of a wider result, because a metric computed on a wider graph and then filtered is
  * not the metric of the narrower graph.
  *
  * @param windows
  *   the windows to analyse, in ascending order. They must be non-empty, must not overlap, and the
  *   delta between adjacent windows is reported as a measured difference rather than a ratio unless
  *   the earlier window's value is a positive number
  * @param partitionCount
  *   the exact number of output partitions of each output table
  * @param coverage
  *   the identity-coverage figures carried into the output's coverage block
  */
final case class TemporalConfig(
    windows: Vector[GraphWindow],
    partitionCount: Int,
    coverage: IdentityCoverage
) {

  /** True when two windows share at least one year. */
  def overlaps: Vector[(GraphWindow, GraphWindow)] =
    for {
      (earlier, later) <- windows.zip(windows.drop(1))
      if later.startYear <= earlier.endYear
    } yield (earlier, later)

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val empty =
      if (windows.nonEmpty) Vector.empty
      else Vector("temporal analysis needs at least one window")
    val windowProblems = windows.flatMap(window => window.problems.toVector)
    val partitions =
      if (partitionCount > 0) Vector.empty
      else Vector("temporal partition count must be positive, found " + partitionCount.toString)
    // Overlap is rejected rather than merged: two overlapping windows would each claim the shared
    // years, and a delta between them would measure the overlap rather than time.
    val overlapping = overlaps.map { case (earlier, later) =>
      "temporal windows overlap: " + earlier.label + " and " + later.label + " share year(s) " +
        later.startYear.toString + ".." + math.min(earlier.endYear, later.endYear).toString
    }
    empty ++ windowProblems ++ partitions ++ overlapping ++ coverage.problems
  }

  /** True when [[problems]] is empty. */
  def isValid: Boolean = problems.isEmpty

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid temporal configuration: " + problems.mkString("; ")
      )
    }
}

object TemporalConfig {

  /** The policy version written into every row. */
  val PolicyVersion: String = "phase-06-s9-temporal-1"

  /** The comparability rule, published so a report cannot paraphrase it into a stronger claim.
    *
    * Two windows are **not** comparable when their populations differ, because a metric over a
    * larger population is not a growth of the same thing. Every row of the temporal output
    * therefore carries the node population it was computed over, and every delta carries both
    * populations so a reader can see whether the two windows describe the same set of researchers.
    */
  val ComparabilityRule: String =
    "windows are compared only as separate populations: every delta carries the population of both " +
      "windows, and a population change is reported as a population change, never as metric growth"

  /** The inclusion-rule note, published beside the comparability rule.
    *
    * A metric computed over a window includes an edge exactly when that edge's observed years
    * intersect the window. Window boundaries are therefore inclusion boundaries, and the same pair
    * can appear in two adjacent windows only if its observations straddle the boundary — which is
    * exactly why adjacent windows are compared on **presence**, not on edge identity.
    */
  val InclusionRule: String =
    "a window includes an edge when the edge's first..last observed collaboration years intersect " +
      "the window; an edge whose observations straddle a boundary appears in both adjacent windows"

  /** The delta rule, stated so a report cannot present a ratio from a zero base. */
  val DeltaRule: String =
    "delta = later - earlier, a measured difference in the metric's own unit; a relative change is " +
      "reported only when the earlier value is a positive number, and is null otherwise"
}
