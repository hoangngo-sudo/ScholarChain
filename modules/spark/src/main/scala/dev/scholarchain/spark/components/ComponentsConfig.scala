package dev.scholarchain.spark.components

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one connected-components build.
  *
  * Every field is required, so no call site inherits a default: the window is configuration and
  * never a literal, the partition count is an explicit number rather than whatever the session or
  * the machine happens to use, and the iteration limit and checkpoint directory are stated rather
  * than implied.
  *
  * @param window
  *   the inclusive year window; it must equal the window of the canonical tables and of the
  *   coauthorship graph being summarised, because components over one window and edges from another
  *   cannot be read together
  * @param partitionCount
  *   the exact number of output partitions of both output tables of each scope
  * @param maxIterations
  *   the safety bound of the label-propagation loop. It is **not** the termination test: the loop
  *   ends when a round changes no label. Exceeding the bound fails the build loudly instead of
  *   returning a partially propagated assignment
  * @param checkpointDirectory
  *   the durable directory the iterative build truncates its lineage in. It is configuration
  *   because every environment has a different writable root, and it must point somewhere under a
  *   build output directory (for example `target/phase-06-spark/<run-id>/checkpoints`), never at a
  *   version-controlled path
  * @param coverage
  *   the identity-coverage figures the run records, carried into the output's coverage block
  */
final case class ComponentsConfig(
    window: GraphWindow,
    partitionCount: Int,
    maxIterations: Int,
    checkpointDirectory: String,
    coverage: IdentityCoverage
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val partitions =
      if (partitionCount > 0) Vector.empty
      else Vector("components partition count must be positive, found " + partitionCount.toString)
    val iterations =
      if (maxIterations > 0) Vector.empty
      else Vector("components iteration limit must be positive, found " + maxIterations.toString)
    val checkpoint =
      if (checkpointDirectory == null || checkpointDirectory.trim.isEmpty)
        Vector(
          "components checkpoint directory is blank; an iterative build must truncate its " +
            "lineage in a durable directory under a build output root"
        )
      else Vector.empty
    windowProblems ++ partitions ++ iterations ++ checkpoint ++ coverage.problems
  }

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid connected-components configuration: " + problems.mkString("; ")
      )
    }

  /** The checkpoint directory of one identity scope.
    *
    * Each scope propagates labels in its own directory, so a scope's checkpoint files can never be
    * mistaken for another scope's, and a failed build leaves evidence of which scope failed.
    */
  def scopeCheckpointDirectory(scope: String): String = {
    val base = if (checkpointDirectory == null) "" else checkpointDirectory.trim
    val withoutTrailing =
      if (base.endsWith("/")) base.substring(0, base.length - 1) else base
    withoutTrailing + "/" + scope
  }
}

object ComponentsConfig {

  /** The iteration bound used by the hand-checkable fixtures.
    *
    * It is a fixture value, not a job default: `build` receives whatever bound its caller supplies.
    * The largest fixture component has diameter 2, and the convergence rule needs at most
    * `diameter + 1` rounds, so 10 leaves room to observe the confirming round without disguising a
    * non-converging graph.
    */
  val FixtureMaxIterations: Int = 10
}
