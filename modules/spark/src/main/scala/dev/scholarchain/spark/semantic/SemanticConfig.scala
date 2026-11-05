package dev.scholarchain.spark.semantic

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one semantic-summary build.
  *
  * @param window
  *   the inclusive year window. It must equal the window of the canonical tables, because a summary
  *   that names one window while describing another is a claim about neither
  * @param partitionCount
  *   the exact number of output partitions of each output table
  * @param coverage
  *   the identity-coverage figures carried into the output's coverage block
  */
final case class SemanticConfig(
    window: GraphWindow,
    partitionCount: Int,
    coverage: IdentityCoverage
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val partitions =
      if (partitionCount > 0) Vector.empty
      else Vector("semantic partition count must be positive, found " + partitionCount.toString)
    windowProblems ++ partitions ++ coverage.problems
  }

  /** True when [[problems]] is empty. */
  def isValid: Boolean = problems.isEmpty

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid semantic configuration: " + problems.mkString("; ")
      )
    }
}

object SemanticConfig {

  /** The policy version written into every row. */
  val PolicyVersion: String = "phase-06-s10-semantic-1"

  /** The provenance rule, published so a report cannot paraphrase it into a stronger claim.
    *
    * **Every sentence a profile contains is a template filled from computed counts and from source
    * records.** No sentence is generated, summarised or inferred by a model, and no sentence
    * asserts anything the tables do not contain. A profile says "4 works in 2004–2009" because a
    * count says so; it never says "a leading researcher in graph databases", because nothing
    * computes that.
    */
  val ProvenanceRule: String =
    "every summary sentence is a template over computed counts or a verbatim source field; no " +
      "sentence is model-generated and no sentence states anything the tables do not contain"

  /** The title-fidelity note: a verbatim title is quoted, not cleaned or shortened. */
  val TitleRule: String =
    "titles are quoted verbatim from the work record; they are never shortened, normalised for " +
      "display, or used to infer a topic"

  /** The absence rule: a missing fact is stated as missing, never as zero. */
  val AbsenceRule: String =
    "a missing value is reported as absent, never as 0; an unknown year is not the year 0 and an " +
      "absent coauthor count is not zero coauthors"
}
