package dev.scholarchain.spark.core

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one k-core decomposition.
  *
  * Every field is required: no call site inherits a default. The window is configuration and never
  * a literal, the partition count is an explicit number, the iteration limit is a safety bound
  * stated rather than implied, and the checkpoint directory is where the iterative build truncates
  * its lineage.
  *
  * @param window
  *   the inclusive year window. It must equal the window of the graph being decomposed, because a
  *   core number computed over one window's edges and labelled with another window's years is not a
  *   comparable claim
  * @param partitionCount
  *   the exact number of output partitions of each output table
  * @param maxIterations
  *   the safety bound of the peeling loop. It is **not** the termination test: the loop ends when a
  *   round removes no node. Exceeding the bound fails the build loudly rather than returning a
  *   partially peeled graph
  * @param checkpointDirectory
  *   a writable directory under a build output root (for example
  *   `target/phase-06-spark/<run-id>/checkpoints`), never a version-controlled path
  * @param coverage
  *   the identity-coverage figures carried into the output's coverage block
  */
final case class KCoreConfig(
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
      else Vector("k-core partition count must be positive, found " + partitionCount.toString)
    val iterations =
      if (maxIterations > 0) Vector.empty
      else Vector("k-core iteration limit must be positive, found " + maxIterations.toString)
    val checkpoint =
      if (checkpointDirectory == null || checkpointDirectory.trim.isEmpty)
        Vector(
          "k-core checkpoint directory is blank; an iterative build must truncate its lineage in " +
            "a durable directory under a build output root"
        )
      else Vector.empty
    windowProblems ++ partitions ++ iterations ++ checkpoint ++ coverage.problems
  }

  /** True when [[problems]] is empty. */
  def isValid: Boolean = problems.isEmpty

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid k-core configuration: " + problems.mkString("; ")
      )
    }
}

object KCoreConfig {

  /** The policy version written into every row. */
  val PolicyVersion: String = "phase-06-s8-k-core-1"

  /** The degenerate-core note, published so a coverage block never has to paraphrase it.
    *
    * The **0-core is the whole node population**, not a finding. Every node has at least zero
    * neighbours, so a table that reports "core 0 contains every node" is reporting the definition,
    * not a result. Reports must therefore quote the maximum core number and the population of the
    * cores at or above a stated threshold, never the 0-core size as though it were a discovery.
    */
  val ZeroCoreNote: String =
    "the 0-core is the entire node population by definition; a report must quote the maximum core " +
      "number and the population of cores at or above a stated threshold, never the 0-core size " +
      "as a result"

  /** The degeneracy rule, so the maximum core number is not confused with a graph diameter. */
  val DegeneracyRule: String =
    "the maximum core number equals the graph's degeneracy; it is a lower bound on the maximum " +
      "degree of the largest clique, NOT a diameter, NOT a connectivity measure and NOT a claim " +
      "that a k-core is connected"
}
