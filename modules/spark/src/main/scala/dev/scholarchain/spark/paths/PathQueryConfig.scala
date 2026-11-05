package dev.scholarchain.spark.paths

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType

import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** The configuration of one bounded path-query job.
  *
  * Every field is required, so no call site inherits a default: the window is configuration, the
  * scope is one of the closed [[IdentityScope]] set, the partition count is an explicit number and
  * every bound the algorithm uses is stated here rather than implied by a loop.
  *
  * @param window
  *   the inclusive year window; it must equal the window of the coauthorship graph and of the
  *   components being queried, because a path over one window and components from another cannot be
  *   read together
  * @param scope
  *   `resolved-only` or `including-provisional`. The job computes **one** scope per call; it never
  *   returns a mixed-scope path
  * @param partitionCount
  *   the exact number of output partitions of the result table, and the width the per-search
  *   shuffle aggregation is coalesced to
  * @param maxSearchDepth
  *   the hop bound of one search. A query that has not met its target by the depth the plan
  *   executed is reported `UNREACHABLE` with `depthLimitReached = true` (the query was still live
  *   **and** still had an unexpanded frontier when the bound fired), so a cut-off is visibly *not*
  *   a proof of disconnectedness. It is a safety bound: the number of depths actually executed is
  *   `min(maxSearchDepth, largest per-component eccentricity)`, never more than this value, and is
  *   reported twice — as the plan-level counter `depthsExecuted` and as the **constant** per-row
  *   column `searchDepth`. The row column is a plan stamp, not a per-query measurement: it is the
  *   same value on every row, including cut-off rows, so a consumer must read `depthLimitReached` —
  *   not `searchDepth` — to tell a cut-off from an exhaustion
  * @param diameterSampleSize
  *   `k`, the number of sample nodes per component for the diameter estimate. `0` disables the
  *   estimate and says so in the counters and in the report instead of returning an empty table
  *   without explanation
  * @param diameterSeed
  *   the seed of the deterministic per-component sample selection (see
  *   [[ComponentDiameterEstimate.SelectionRule]]). A seed fixes which nodes are sampled; it does
  *   not make the estimate exact
  * @param coverageSource
  *   the recorded identity-coverage source string, carried into the coverage block next to the path
  *   counters so a path figure is never quoted without the coverage it was measured under
  * @param checkpointDirectory
  *   the lineage-truncation directory of the per-depth frontiers. Required, and expected under a
  *   build output root such as `target/phase-06-spark/<run-id>/path-checkpoints`: without it the
  *   plan accumulates one materialisation per round and its memory grows with the search depth
  */
final case class PathQueryConfig(
    window: dev.scholarchain.spark.model.GraphWindow,
    scope: String,
    partitionCount: Int,
    maxSearchDepth: Int,
    diameterSampleSize: Int,
    diameterSeed: Long,
    coverageSource: String,
    checkpointDirectory: String
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val scopeProblem =
      if (IdentityScope.isDefined(scope)) Vector.empty
      else
        Vector(
          "path scope '" + scope + "' is not one of " + IdentityScope.values.mkString(", ") +
            "; a path query runs in exactly one scope"
        )
    val partitions =
      if (partitionCount > 0) Vector.empty
      else Vector("path partition count must be positive, found " + partitionCount.toString)
    val depth =
      if (maxSearchDepth > 0) Vector.empty
      else Vector("path search depth bound must be positive, found " + maxSearchDepth.toString)
    val sample =
      if (diameterSampleSize >= 0) Vector.empty
      else
        Vector(
          "diameter sample size must be zero or positive, found " + diameterSampleSize.toString
        )
    val source =
      if (coverageSource == null || coverageSource.trim.isEmpty)
        Vector(
          "coverage source is blank; a path count must carry the coverage it was measured under"
        )
      else Vector.empty
    val checkpoint =
      if (checkpointDirectory == null || checkpointDirectory.trim.isEmpty)
        Vector(
          "path checkpoint directory is blank; an iterative search must truncate its lineage in " +
            "a durable directory under a build output root"
        )
      else Vector.empty
    windowProblems ++ scopeProblem ++ partitions ++ depth ++ sample ++ source ++ checkpoint
  }

  /** Fail loudly before any Spark job runs. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid path-query configuration: " + problems.mkString("; ")
      )
    }
}

object PathQueryConfig {

  /** The search depth bound used by the hand-checkable fixtures.
    *
    * It is a fixture value, not a job default. The fixture graphs have eccentricity at most 4, so
    * 16 is an outer bound that still fails a non-converging search loudly instead of hiding it.
    */
  val FixtureMaxSearchDepth: Int = 16

  /** The per-component diameter sample size used by the fixtures: small enough that a test can
    * enumerate the sample by hand, large enough to touch every component of the fixture.
    */
  val FixtureDiameterSampleSize: Int = 4

  /** The fixture seed for the diameter sample. Fixed, never a clock read. */
  val FixtureDiameterSeed: Long = 20261101L
}

/** The endpoint-presence and node-status facts of a scope, derived once from the node table.
  *
  * One row per **distinct** id: `occurrences` is the number of scope nodes carrying that id. A
  * well-formed node table has `occurrences = 1` everywhere; a value greater than one makes every
  * query naming that id `AMBIGUOUS_ENDPOINT` rather than resolving it arbitrarily.
  */
object PathPopulations {

  /** The scope's node population as `(researcherId, identityStatus, occurrences)`.
    *
    * The population is read from [[dev.scholarchain.spark.graph.CanonicalTables.researcherNodes]],
    * the same table S3 and S4 read, and filtered by status only for the resolved-only scope. It is
    * never read from the resolved-only slice table (condition C1).
    */
  def frame(tables: dev.scholarchain.spark.graph.CanonicalTables, scope: String): DataFrame = {
    val nodes = tables.researcherNodes
      .select(col("identityId").as("researcherId"), col("identityStatus"))
    val scoped =
      if (scope == IdentityScope.ResolvedOnly) {
        nodes.filter(col("identityStatus") === lit(IdentityStatus.Resolved))
      } else if (scope == IdentityScope.IncludingProvisional) {
        nodes
      } else {
        throw new IllegalArgumentException(
          "unknown identity scope '" + scope + "'; expected one of " +
            IdentityScope.values.mkString(", ")
        )
      }
    scoped
      .groupBy(col("researcherId"))
      .agg(
        max(col("identityStatus")).as("identityStatus"),
        count(lit(1L)).as("occurrences")
      )
  }
}

/** The scope's undirected adjacency, derived once from the coauthorship edge table.
  *
  * The scope rule is
  * [[dev.scholarchain.spark.components.ConnectedComponentsBuilder.inScopeEdgeFilter]]: the same
  * filter S4 propagates labels over, so a path and a component assignment can never disagree about
  * which edges exist in a scope. Self-loops are dropped because S2 already drops them and a
  * self-loop cannot shorten a path; duplicates are collapsed because S2 emits one row per canonical
  * pair and a duplicated row would only repeat the same adjacency entry.
  */
object PathAdjacency {

  /** The scope's adjacency as two directed rows per undirected edge (`fromId` → `toId`). */
  def frame(graph: CoauthorshipGraph, scope: String): DataFrame = {
    val inScope = dev.scholarchain.spark.components.ConnectedComponentsBuilder
      .inScopeEdgeFilter(scope)
    val pairs = graph.edges
      .filter(inScope)
      .select(col("researcherA").as("leftId"), col("researcherB").as("rightId"))
      .filter(col("leftId") =!= col("rightId"))
      .distinct()
    pairs
      .select(col("leftId").as("fromId"), col("rightId").as("toId"))
      .union(pairs.select(col("rightId").as("fromId"), col("leftId").as("toId")))
      .distinct()
  }

  /** The scope's adjacency with the edge provenance carried on each directed row, for evidence
    * paths. The same rows as [[frame]], joined to the provenance label of the undirected pair, so a
    * step of a path can state whether it crossed a `resolved`, `provisional` or `mixed` edge.
    */
  def evidencedFrame(graph: CoauthorshipGraph, scope: String): DataFrame = {
    val inScope = dev.scholarchain.spark.components.ConnectedComponentsBuilder
      .inScopeEdgeFilter(scope)
    val pairs = graph.edges
      .filter(inScope)
      .select(
        col("researcherA").as("leftId"),
        col("researcherB").as("rightId"),
        col("identityProvenance")
      )
      .filter(col("leftId") =!= col("rightId"))
      .groupBy(col("leftId"), col("rightId"))
      .agg(max(col("identityProvenance")).as("edgeProvenance"))
    pairs
      .select(
        col("leftId").as("fromId"),
        col("rightId").as("toId"),
        col("edgeProvenance")
      )
      .union(
        pairs.select(
          col("rightId").as("fromId"),
          col("leftId").as("toId"),
          col("edgeProvenance")
        )
      )
  }

  /** The closed set of provenance values a path step may carry, restated from S2 so a reader of a
    * path never has to re-derive it.
    */
  val stepProvenanceValues: Vector[String] = IdentityProvenance.values

  /** The node-share helper used by the diameter rows: `part / whole`, half-up to six places, `0.0`
    * for a zero whole.
    */
  def shareColumn(part: Column, whole: Long): Column =
    if (whole <= 0L) lit(0.0)
    else round(part.cast(DoubleType) / lit(whole.toDouble), 6)

  /** The sum of a column, as an expression usable in one `agg` and one `take(1)`. */
  def sumOf(column: String): Column = sum(coalesce(col(column), lit(0L)))

  /** A `when` that turns a boolean column into 0/1, for summing predicates without a `count`. */
  def indicator(condition: Column): Column = when(condition, lit(1L)).otherwise(lit(0L))

  /** A short label for a scope, used in table names. Identical to the scope name so a table name
    * and a row's `identityScope` cannot disagree.
    */
  def tableScope(scope: String): String = {
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException("unknown identity scope '" + scope + "'")
    }
    scope
  }

  /** The provenance of the scope itself, written into every row. */
  def scopeNote(scope: String): String =
    if (scope == IdentityScope.ResolvedOnly)
      "resolved-only: every node on the path is a Phase 5 identity claim; the path states " +
        "connectivity between claims in this window's coauthorship graph"
    else
      "including-provisional: the path may pass through provisional nodes, which are disputed " +
        "mentions and never verified distinct researchers; such a path is never a verified " +
        "researcher-level connection"
}
