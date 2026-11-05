package dev.scholarchain.spark.community

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one label-propagation community build.
  *
  * Every field is required, so no call site inherits a default: the window is configuration and
  * never a literal, the partition count is an explicit number rather than whatever the session or
  * the machine happens to use, and the iteration bound, the seed and the checkpoint directory are
  * stated rather than implied by a loop.
  *
  * [[problems]] is evaluated **before any Spark job runs**, and [[requireValid]] fails loudly, so a
  * blank checkpoint directory or a non-positive iteration bound can never produce a partially
  * propagated assignment that a report then quotes.
  *
  * @param window
  *   the inclusive year window; it must equal the window of the canonical tables and of the
  *   coauthorship graph being summarised
  * @param partitionCount
  *   the exact number of output partitions of every output table of each scope. It never changes
  *   the assignment: the update rule aggregates over a set with a total tie-break, so the result is
  *   independent of the shuffle width and the partition count (the determinism test builds the same
  *   graph with two partition counts and compares the assignment)
  * @param maxIterations
  *   the explicit iteration bound. It is **not** the termination test: the loop ends when a round
  *   changes no label. The bound exists so a non-converging graph fails the job loudly instead of
  *   running forever, and the number of rounds that actually ran is reported as the `iterations`
  *   counter so a report can show convergence rather than a silent cut-off
  * @param seed
  *   the fixed seed recorded in [[LabelPropagation.UpdateRule]] and on every row. It is required by
  *   the order and it is *constant*: this implementation never draws a random number, because every
  *   choice it makes is resolved by a total order. Recording the seed says that the run's
  *   randomness budget is exhausted by the initial labelling rule, which is the node's own id
  * @param checkpointDirectory
  *   the durable directory the iterative build truncates its lineage in. Required, and expected
  *   under a build output root such as `target/phase-06-spark/<run-id>/community-checkpoints`,
  *   never a version-controlled path
  * @param coverage
  *   the identity-coverage figures the run records, carried into the coverage block so a community
  *   figure is never quoted without the coverage it was measured under (identity rule 9, condition
  *   C1)
  */
final case class CommunityConfig(
    window: GraphWindow,
    partitionCount: Int,
    maxIterations: Int,
    seed: Long,
    checkpointDirectory: String,
    coverage: IdentityCoverage
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val partitions =
      if (partitionCount > 0) Vector.empty
      else
        Vector(
          "community partition count must be positive, found " + partitionCount.toString
        )
    val iterations =
      if (maxIterations > 0) Vector.empty
      else
        Vector(
          "community iteration bound must be positive, found " + maxIterations.toString +
            "; a non-positive bound cannot converge"
        )
    val checkpoint =
      if (checkpointDirectory == null || checkpointDirectory.trim.isEmpty)
        Vector(
          "community checkpoint directory is blank; an iterative build must truncate its " +
            "lineage in a durable directory under a build output root"
        )
      else Vector.empty
    windowProblems ++ partitions ++ iterations ++ checkpoint ++ coverage.problems
  }

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid community configuration: " + problems.mkString("; ")
      )
    }

  /** The checkpoint directory of one identity scope, so a scope's checkpoint files can never be
    * mistaken for another scope's and a failed build leaves evidence of which scope failed.
    */
  def scopeCheckpointDirectory(scope: String): String = {
    val base = if (checkpointDirectory == null) "" else checkpointDirectory.trim
    val withoutTrailing =
      if (base.endsWith("/")) base.substring(0, base.length - 1) else base
    withoutTrailing + "/" + CommunityScope.require(scope)
  }
}

object CommunityConfig {

  /** The iteration bound used by the hand-checkable fixtures.
    *
    * It is a fixture value, not a job default. The bound is a **safety stop**, not a convergence
    * estimate: convergence and periodicity are detected independently of it, by comparing
    * successive label frames, so a bound that is too large costs time rather than correctness.
    *
    * The fixture's resolved component `{aaa … ggg}` is a chain that needs **6** rounds to reach its
    * fixed point, per the hand-computed table in `CoauthorshipFixture.createCommunities`. `20` is
    * retained as a stated margin above that measured figure, chosen to leave room to observe the
    * confirming round while still failing a genuinely non-converging graph. It is deliberately
    * **not** justified by the component's diameter: a diameter argument would be an estimate of a
    * different quantity, and stating one would overclaim what this bound guarantees.
    */
  val FixtureMaxIterations: Int = 20

  /** The fixture seed. Fixed, never a clock read, and never used to draw a random number. */
  val FixtureSeed: Long = 20261102L
}
