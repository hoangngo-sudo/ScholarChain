package dev.scholarchain.spark.core

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** The k-core decomposition of one window's coauthorship graph, in both identity scopes.
  *
  * ## What a k-core is, and what it is not
  *
  * The `k`-core of a graph is the maximal subgraph in which every vertex has degree at least `k`
  * *within the subgraph*. A node's **core number** is the largest `k` whose core contains it. The
  * maximum core number over all nodes is the graph's **degeneracy**.
  *
  * A core is **not** a clique, **not** a connected component and **not** a community. It is defined
  * purely by minimum degree inside a vertex set. Two nodes with the same core number need not be
  * adjacent, and a node in the 5-core need not sit in any dense cluster a reader would recognise.
  * [[KCoreConfig.DegeneracyRule]] publishes that limitation as a constant so a report cannot
  * paraphrase it into a stronger claim.
  *
  * The **0-core is every node**. Reporting its size as a finding is a definitional restatement, so
  * [[KCoreConfig.ZeroCoreNote]] says so and the coverage block carries it verbatim.
  *
  * ## Algorithm: iterative minimum-degree peeling
  *
  * The textbook algorithm, implemented with DataFrames:
  *
  * ```text
  * alive := all nodes of the scope
  * shell := 0
  * repeat
  *   deg(v) := number of alive distinct neighbours of v      (for each alive v)
  *   peeled := { v alive : deg(v) < shell + 1 }
  *   if peeled is empty: stop
  *   assign coreNumber = shell to every v in peeled
  *   alive := alive minus peeled
  *   shell := shell + 1
  * ```
  *
  * This is the Batagelj–Zaveršnik peeling order stated at round granularity rather than per node: a
  * node is removed at the first round in which its current degree falls below the next threshold,
  * and the round index is then exactly its core number. Because the threshold rises by one per
  * round and only nodes below it are removed, a node that survives to round `k` has degree at least
  * `k` in the surviving graph — which is precisely the definition. The assignment is therefore
  * exact, not an approximation.
  *
  * **Termination is measured, not assumed.** Each round counts the nodes it peels with a
  * distributed action; a round that peels nothing ends the loop. [[KCoreConfig.maxIterations]] is
  * only a safety bound, and reaching it without an empty round **throws** — a partially peeled
  * graph can never be returned as a core-number table.
  *
  * ## Scope independence (condition C1)
  *
  * Both scopes read [[dev.scholarchain.spark.graph.CanonicalTables.researcherNodes]] — every
  * resolved **and** provisional node — via [[KCoreBuilder.nodePopulation]], and never the
  * resolved-only slice. The resolved-only scope then filters *that* population by status and keeps
  * only edges whose endpoints are both resolved; the including-provisional scope keeps every node
  * and every edge. Neither result is derived from the other.
  *
  * ## Distribution and determinism
  *
  * Every step is a `DataFrame` transformation or aggregation. The only driver reads are `count()`
  * actions, single-row aggregates, and one `take(1)` per scope for the maximum core number. No node
  * or edge set is collected. No wall clock is read. The peeling order is fixed by the round
  * structure and the surviving set is a set, so the decomposition does not depend on partition
  * count: a test builds at 1 and 7 partitions and compares every node.
  */
object KCoreBuilder {

  /** One scope's core numbers, with the iteration count it took to reach them. */
  final case class ScopeKCore(
      window: GraphWindow,
      scope: String,
      nodeShells: DataFrame,
      coreSummaries: DataFrame,
      nodeCount: Long,
      maxCoreNumber: Long,
      iterations: Int,
      degeneracy: Long
  ) {

    /** The window- and scope-qualified node-shell table name. */
    def nodeShellTableName: String =
      KCoreBuilder.tableName(KCoreBuilder.NodeShellPrefix, window.label, scope)

    /** The window- and scope-qualified core-summary table name. */
    def coreSummaryTableName: String =
      KCoreBuilder.tableName(KCoreBuilder.CoreSummaryPrefix, window.label, scope)
  }

  /** Both scopes' decompositions plus the coverage block. */
  final case class KCoreResult(
      window: GraphWindow,
      resolvedOnly: ScopeKCore,
      includingProvisional: ScopeKCore,
      coverage: DataFrame
  ) {

    /** Both scopes in [[IdentityScope.values]] order, so a report iterates deterministically. */
    def scopes: Vector[ScopeKCore] = Vector(resolvedOnly, includingProvisional)

    /** One scope by name, or `None` when the name is not a scope. */
    def scopeOrNone(name: String): Option[ScopeKCore] = scopes.find(_.scope == name)

    /** One scope by name.
      *
      * @throws IllegalArgumentException
      *   when the name is not a member of [[IdentityScope.values]], because guessing which scope
      *   was meant would silently mix two claims
      */
    def scope(name: String): ScopeKCore =
      scopeOrNone(name) match {
        case Some(found) => found
        case None =>
          throw new IllegalArgumentException(
            "unknown identity scope '" + name + "'; expected one of " +
              IdentityScope.values.mkString(", ")
          )
      }

    /** Release every cached frame of both scopes, and the coverage block. */
    def release(): Unit = {
      scopes.foreach { scoped =>
        scoped.nodeShells.unpersist(blocking = false)
        scoped.coreSummaries.unpersist(blocking = false)
      }
      coverage.unpersist(blocking = false)
      ()
    }
  }

  /** The relation name used in the node-shell table name. */
  val NodeShellPrefix: String = "k-core-nodes"

  /** The relation name used in the core-summary table name. */
  val CoreSummaryPrefix: String = "k-core-summary"

  /** The one-row coverage table relation name. */
  val CoveragePrefix: String = "k-core-coverage"

  /** `<prefix>-<window>-<scope>`, so a table name cannot be read as belonging to another scope. */
  def tableName(prefix: String, windowLabel: String, scope: String): String =
    prefix + "-" + windowLabel + "-" + scope

  /** The node population of a scope, read from the **full** node table and filtered by status.
    *
    * This is the only place the population is decided, so the build and the invariants cannot
    * disagree about which nodes a core number is claimed for. It never reads
    * `CanonicalTables.researchers`, the resolved-only slice that condition C1 keeps out of
    * production reads.
    */
  private[core] def nodePopulation(
      tables: dev.scholarchain.spark.graph.CanonicalTables,
      scope: String
  ): DataFrame = {
    val all = tables.researcherNodes.select(
      col("identityId").as("researcherId"),
      col("identityStatus")
    )
    if (scope == IdentityScope.ResolvedOnly)
      all.filter(
        col("identityStatus") === lit(dev.scholarchain.spark.model.IdentityStatus.Resolved)
      )
    else all
  }

  /** The scope's edge filter, defined once and used by both the build and the invariants. */
  private[core] def inScopeEdgeFilter(scope: String): org.apache.spark.sql.Column =
    if (scope == IdentityScope.ResolvedOnly) {
      col("researcherAStatus") === lit(dev.scholarchain.spark.model.IdentityStatus.Resolved) &&
      col("researcherBStatus") === lit(dev.scholarchain.spark.model.IdentityStatus.Resolved)
    } else {
      lit(true)
    }

  /** Build the decomposition of one window in both identity scopes. */
  def build(
      session: SparkSession,
      tables: dev.scholarchain.spark.graph.CanonicalTables,
      graph: CoauthorshipGraph,
      config: KCoreConfig
  ): KCoreResult =
    KCoreScopes.build(session, tables, graph, config)

  /** The coverage frame.
    *
    * `resolvedNodes` and `provisionalNodes` are passed in rather than read off
    * [[IdentityCoverage]], which carries the Phase 5 pair counts and not node counts. They are
    * measured from the node table by the caller, so the block reports what the build read.
    */
  private[scholarchain] def coverageFrame(
      session: SparkSession,
      config: KCoreConfig,
      coverage: IdentityCoverage,
      resolvedNodes: Long,
      provisionalNodes: Long,
      resolvedOnly: ScopeKCore,
      includingProvisional: ScopeKCore
  ): DataFrame = {
    val rows = Vector(
      (
        KCoreConfig.PolicyVersion,
        config.window.startYear,
        config.window.endYear,
        coverage.source,
        resolvedNodes,
        provisionalNodes,
        resolvedOnly.nodeCount,
        includingProvisional.nodeCount,
        resolvedOnly.maxCoreNumber,
        includingProvisional.maxCoreNumber,
        resolvedOnly.iterations,
        includingProvisional.iterations,
        KCoreConfig.ZeroCoreNote,
        KCoreConfig.DegeneracyRule
      )
    )
    session.createDataFrame(rows).toDF(KCoreSchemas.CoverageColumns: _*)
  }
}
