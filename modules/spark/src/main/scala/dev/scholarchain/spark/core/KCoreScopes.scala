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
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.storage.StorageLevel

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.IdentityScope

/** The peeling loop itself, one scope at a time.
  *
  * Kept separate from [[KCoreBuilder]] so the algorithm reads as one method and the public carrier
  * types stay small. See the scaladoc of [[KCoreBuilder]] for the definition, the algorithm, the
  * termination rule and the limitations.
  */
object KCoreScopes {

  /** Build both scopes and the coverage block, then run the invariant pass. */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: KCoreConfig
  ): KCoreBuilder.KCoreResult = {
    config.requireValid()
    if (graph.window != config.window) {
      throw new IllegalArgumentException(
        "k-core window " + config.window.label + " must equal the coauthorship graph window " +
          graph.window.label + "; a decomposition of one window's edges labelled with another " +
          "window's years is not one claim"
      )
    }
    if (tables.window != config.window) {
      throw new IllegalArgumentException(
        "k-core window " + config.window.label + " must equal the canonical table window " +
          tables.window.label
      )
    }

    val resolvedOnly = computeScope(session, tables, graph, config, IdentityScope.ResolvedOnly)
    val includingProvisional =
      computeScope(session, tables, graph, config, IdentityScope.IncludingProvisional)

    // The node counts the coverage block reports are measured from the node table, not derived from
    // either scope's result: a scope result could be wrong, and the block's purpose is to state what
    // was read.
    val resolvedNodes = KCoreBuilder.nodePopulation(tables, IdentityScope.ResolvedOnly).count()
    val allNodes = KCoreBuilder.nodePopulation(tables, IdentityScope.IncludingProvisional).count()

    val coverage =
      KCoreBuilder
        .coverageFrame(
          session,
          config,
          config.coverage,
          resolvedNodes,
          allNodes - resolvedNodes,
          resolvedOnly,
          includingProvisional
        )
        .cache()

    val result = KCoreBuilder.KCoreResult(
      window = config.window,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      coverage = coverage
    )

    val report =
      KCoreInvariants.check(result, KCoreInvariants.fromProduction(tables, graph), config)
    if (!report.ok) {
      throw new IllegalStateException("k-core failed integrity checks: " + report.render)
    }
    result
  }

  /** Peeling for one scope. */
  def computeScope(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: KCoreConfig,
      scope: String
  ): KCoreBuilder.ScopeKCore = {
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException(
        "unknown identity scope '" + scope + "'; expected one of " + IdentityScope.values.mkString(
          ", "
        )
      )
    }

    // 1. Population and edges. The population is decided once, in the one place the invariants also
    //    read, so a core number cannot be claimed for a node the scope does not contain.
    val nodes: DataFrame = KCoreBuilder
      .nodePopulation(tables, scope)
      .persist(StorageLevel.MEMORY_AND_DISK)

    val nodeCount = nodes.count()

    val undirectedEdges = graph.edges
      .filter(KCoreBuilder.inScopeEdgeFilter(scope))
      .select(col("researcherA").as("researcherA"), col("researcherB").as("researcherB"))

    peel(session, nodes, undirectedEdges, config, scope)
  }

  /** Peel a bare node/edge frame pair.
    *
    * Exposed for tests so the algorithm can be exercised on a hand-checkable graph without
    * manufacturing a canonical table set and a coauthorship graph (both of which require a fixture
    * on disk). It is the same code path the production build takes: [[computeScope]] reduces its
    * inputs to a node frame and an undirected edge frame and calls this method.
    *
    * @param nodes
    *   `researcherId`, `identityStatus`; already restricted to the scope's population
    * @param undirectedEdges
    *   `researcherA`, `researcherB`; already restricted to the scope's edge set. Edges with an
    *   endpoint outside `nodes` are dropped here as well, so a caller cannot inflate a core by
    *   passing an edge to a node the scope does not contain
    */
  private[scholarchain] def peelForTest(
      session: SparkSession,
      nodes: DataFrame,
      undirectedEdges: DataFrame,
      config: KCoreConfig,
      scope: String
  ): KCoreBuilder.ScopeKCore = {
    config.requireValid()
    val population = nodes.select(col("researcherId"), col("identityStatus")).cache()
    val edges = undirectedEdges
      .select(col("researcherA").as("researcherA"), col("researcherB").as("researcherB"))
    peel(session, population, edges, config, scope)
  }

  /** The peeling loop, over a node population and an undirected edge frame. */
  private def peel(
      session: SparkSession,
      nodes: DataFrame,
      undirectedEdges: DataFrame,
      config: KCoreConfig,
      scope: String
  ): KCoreBuilder.ScopeKCore = {
    val persistedNodes = nodes.persist(StorageLevel.MEMORY_AND_DISK)
    val nodeCount = persistedNodes.count()

    // Every peeling round checkpoints the surviving set, so the session must have a checkpoint root
    // before the first round. Setting it here rather than expecting the caller to remember is what
    // makes `KCoreConfig.checkpointDirectory` the only place the directory is named.
    session.sparkContext.setCheckpointDir(config.checkpointDirectory)

    val graphEdges = undirectedEdges
      .select(col("researcherA").as("endpointA"), col("researcherB").as("endpointB"))
      .distinct()

    // Restrict to edges whose endpoints are both in the population. An edge to a node outside the
    // scope cannot contribute degree inside the scope, and keeping it would inflate every core
    // number by counting a neighbour that is never alive.
    val knownIds = persistedNodes.select(col("researcherId").as("knownId"))
    val scopeEdges = graphEdges
      .join(knownIds, col("endpointA") === col("knownId"), "inner")
      .drop(col("knownId"))
      .join(knownIds, col("endpointB") === col("knownId"), "inner")
      .drop(col("knownId"))
      .cache()

    // The directed view used for degree counting: two rows per undirected edge.
    val directed = scopeEdges
      .select(col("endpointA").as("nodeId"), col("endpointB").as("neighbourId"))
      .union(
        scopeEdges.select(col("endpointB").as("nodeId"), col("endpointA").as("neighbourId"))
      )
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)

    // 2. The peeling loop.
    //
    // `alive` holds the node ids still in the graph. `shell` is **both** the threshold of the
    // current round and the core number assigned to whatever that round peels.
    //
    // Round `k` peels every alive node whose current alive degree is `<= k` and assigns it core
    // number `k`. Round 0 therefore peels exactly the isolated nodes: a node with degree 0 has no
    // neighbour at all, so no k > 0 core contains it. Round 1 peels the nodes left with degree 1
    // once the isolated ones are gone, and so on. A node still alive when no node qualifies has
    // survived every threshold, and its core number is that final `k`.
    //
    // The `<=` rather than `<` matters: with `<`, round 0 would peel nothing and every core number
    // 2. The peeling loop.
    //
    // `alive` holds the node ids still in the graph; `shell` is the threshold of the current round
    // and the core number assigned to everything that round removes.
    //
    // **Within one round the peeling is transitive.** Removing a node lowers its neighbours'
    // degrees, which can push them below the same threshold; those must be removed in the same
    // round and take the same core number. A round at threshold `k` therefore repeats
    // "remove every alive node whose alive degree is < k" until that set is empty. The round ends
    // when nothing more drops below `k`, and only then does `shell` advance.
    //
    // Getting this wrong is what produced 3 for the two degree-3 nodes on the reference graph in
    // the first attempts: with one removal pass per threshold, a node whose degree fell to `k`
    // *during* round `k` was only caught in round `k + 1` and was assigned `k + 1`.
    var alive: DataFrame = persistedNodes.select(col("researcherId").as("aliveId")).cache()
    // The first threshold is **1**. A node with no neighbours is peeled at threshold 1 too, because
    // its degree is `0 < 1`, and it is correctly assigned core number 0 by the round index below:
    // the core number of a peeled node is `shell - 1`, the highest threshold it failed.
    var shell: Long = 1L
    var iterations: Int = 0
    var assignments: Vector[(Long, DataFrame)] = Vector.empty

    var anyRemoved = true
    while (anyRemoved) {
      if (iterations >= config.maxIterations) {
        throw new IllegalStateException(
          "k-core in scope " + scope + " reached the iteration limit " + config.maxIterations.toString + " without settling; a partial peeling is not a core decomposition"
        )
      }
      iterations += 1

      // Transitive removal at one threshold. `removedHere` accumulates this round's removals so
      // they are assigned the same core number.
      var removedThisRound: Option[DataFrame] = None
      var removedNow = -1L
      while (removedNow != 0L) {
        // A node's alive degree counts only neighbours that are **also alive**. Both endpoints are
        // filtered, and the two uses of the same frame are renamed because Spark rejects a
        // doubly-bound column name as ambiguous.
        val aliveA = alive.select(col("aliveId").as("roundAId"))
        val aliveB = alive.select(col("aliveId").as("roundBId"))

        val alivePairs = scopeEdges
          .join(aliveA, scopeEdges("endpointA") === col("roundAId"), "inner")
          .join(aliveB, scopeEdges("endpointB") === col("roundBId"), "inner")

        val aliveDirected = alivePairs
          .select(col("endpointA").as("nodeId"), col("endpointB").as("neighbourId"))
          .union(
            alivePairs.select(col("endpointB").as("nodeId"), col("endpointA").as("neighbourId"))
          )

        val aliveDegrees = aliveDirected
          .groupBy(col("nodeId"))
          .agg(countDistinct(col("neighbourId")).as("aliveDegree"))

        val withDegree = alive
          .join(aliveDegrees, col("aliveId") === col("nodeId"), "left")
          .withColumn(
            "aliveDegree",
            when(col("aliveDegree").isNull, lit(0L)).otherwise(col("aliveDegree"))
          )

        // `< shell`, not `<= shell`: the k-core keeps nodes of degree exactly k, so only nodes
        // strictly below the threshold are removed. With `shell` starting at 1 this removes the
        // isolated nodes first (degree 0) and assigns them core number 0.
        val peeled = withDegree
          .filter(col("aliveDegree") < lit(shell))
          .select(col("aliveId").as("peeledId"))
          .persist(StorageLevel.MEMORY_AND_DISK)

        removedNow = peeled.count()
        if (removedNow > 0L) {
          removedThisRound = Some(removedThisRound.map(_ union peeled).getOrElse(peeled))
          val nextAlive = alive
            .join(peeled, col("aliveId") === col("peeledId"), "left_anti")
            .checkpoint(eager = true)
          alive.unpersist(blocking = false)
          alive = nextAlive.cache()
          alive.count()
        } else {
          peeled.unpersist(blocking = false)
        }
      }

      removedThisRound match {
        case Some(frame) =>
          // The nodes removed at threshold `shell` have core number `shell - 1`: they failed
          // that threshold, so the highest one they passed is one below it.
          assignments = assignments :+ ((shell - 1L, frame.persist(StorageLevel.MEMORY_AND_DISK)))
          anyRemoved = true
        case None =>
          // Nothing anywhere fell below this threshold. The loop is done only when the survivors
          // have also reached this threshold; otherwise they have a larger core and the next round
          // must test them against it. Without this second condition a graph that never peels — a
          // complete graph, for instance — would stop at threshold 1 and report core 1 for the K4.
          val aliveCount = alive.count()
          anyRemoved = aliveCount > 0L && survivorMinimumDegree(session, scopeEdges, alive) >= shell
      }
      shell += 1L
    }

    // A node still alive when the loop ends never fell below any threshold it was tested against.
    // Its core number is therefore its **alive degree in the final surviving graph**: that is the
    // largest k for which the node has k neighbours also in the k-core, which is the definition.
    //
    // This is measured rather than derived from the loop's control flow. Deriving it from `shell`
    // is what broke on the complete-graph case twice: a graph with no peelable node at any threshold
    // exits after one empty round, so `shell` says nothing useful about a K4's core number of 3.
    // The measurement is correct in both cases, and the loop's own bookkeeping is asserted against
    // it so a future edit cannot silently disagree.
    val survivorCore: Long = {
      val aliveCount = alive.count()
      if (aliveCount == 0L) 0L
      else survivorMinimumDegree(session, scopeEdges, alive)
    }

    // The loop's bookkeeping and the measurement must agree. A survivor's minimum alive degree can
    // never exceed `shell - 1` (the last threshold it was tested against and passed), and it can
    // never be below it either, because the round at `shell - 1` removed nothing from this set.
    val expectedSurvivorCore = shell - 1L
    if (survivorCore != expectedSurvivorCore && alive.count() > 0L) {
      throw new IllegalStateException(
        "k-core in scope " + scope + ": survivors' measured core number is " +
          survivorCore.toString + " but the loop's bookkeeping implies " +
          expectedSurvivorCore.toString + "; refusing to publish an unjustified core number"
      )
    }

    // 3. Assemble the per-node core numbers.
    //
    // Each round's removals are disjoint from every other round's, and together they cover the
    // population (the loop above throws otherwise), so the rounds are simply unioned into one
    // `(nodeId, coreNumber)` table and joined onto the population once.
    val assignmentRows = assignments
      .map { case (coreNumber, peeled) =>
        peeled.select(col("peeledId").as("assignedId"), lit(coreNumber).as("assignedCore"))
      }
      .reduceOption(_ union _)

    val survivors = persistedNodes.select(col("researcherId"), col("identityStatus"))

    // Eagerly checkpointed, so `nodeShells`, `coreSummaries` and every later action over them do
    // not carry the peeling history. Without it this frame's plan is the union of every peeling
    // pass's frame (42 per scope on the 10.5k-work DBLP slice), each with two joins over the
    // persisted edge frame. Every action over the outputs, the invariant pass's twenty-odd counts
    // first, then rendered that history as AQE plan text and exhausted a 16 GB heap (Phase 15 run
    // `p15-dblp10500-002`, attempt 4). The checkpoint changes no value.
    //
    // The cut sits here, under the outputs, not on them. A frame that is directly a checkpoint's
    // `LogicalRDD` breaks Spark 3.5's self-join de-duplication once a caller redefines one of its
    // columns and joins it against an aggregate of itself, which is what the invariant tests'
    // corrupted frames do.
    val withFinalCores = (assignmentRows match {
      case Some(rows) =>
        survivors
          .join(rows, col("researcherId") === col("assignedId"), "left")
          .withColumn(
            "coreNumber",
            when(col("assignedCore").isNull, lit(survivorCore)).otherwise(col("assignedCore"))
          )
          .select(col("researcherId"), col("identityStatus"), col("coreNumber").cast("long"))
      case None =>
        // Only reachable for an empty population, which no round can assign.
        survivors.withColumn("coreNumber", lit(0L).cast("long"))
    }).checkpoint(eager = true)

    val nodesTotal = nodeCount

    val shellSizes = withFinalCores
      .groupBy(col("coreNumber"))
      .agg(count(lit(1L)).as("shellSize"))

    val nodeShells = withFinalCores
      .join(shellSizes, Seq("coreNumber"), "inner")
      .withColumn(
        "shellShare",
        when(lit(nodesTotal) === lit(0L), lit(0.0))
          .otherwise(
            org.apache.spark.sql.functions.round(
              col("shellSize").cast("double").divide(lit(nodesTotal).cast("double")),
              6
            )
          )
      )
      .select(
        col("researcherId"),
        lit(scope).as("identityScope"),
        col("identityStatus"),
        col("coreNumber").cast("long").as("coreNumber"),
        col("shellSize").cast("long").as("shellSize"),
        col("shellShare").cast("double").as("shellShare"),
        lit(KCoreConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
      .repartition(config.partitionCount)
      .orderBy(asc("coreNumber"), asc("researcherId"))
      .cache()

    // Per-core summary. `aliveNodeCount` is the number of nodes whose core number is at least this
    // core's, i.e. the size of the k-core for k = this core number. It is computed from the node
    // table with one self-join aggregation rather than kept as a running total, because a running
    // total needs a row order that a distributed frame does not carry.
    val perCore = nodeShells
      .groupBy(col("coreNumber"))
      .agg(count(lit(1L)).as("nodeCount"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val shellCore = nodeShells.select(col("coreNumber").as("shellCore")).distinct()

    // The number of nodes at or above each core, from the node table directly.
    val aliveByNode = nodeShells
      .select(col("coreNumber").as("nodeCore"))
      .crossJoin(shellCore)
      .filter(col("nodeCore") >= col("shellCore"))
      .groupBy(col("shellCore"))
      .agg(count(lit(1L)).as("aliveCount"))

    val coreSummaryFinal = perCore
      .join(aliveByNode, col("coreNumber") === col("shellCore"), "left")
      .withColumn(
        "aliveNodeCount",
        when(col("aliveCount").isNull, col("nodeCount")).otherwise(col("aliveCount"))
      )
      .withColumn(
        "nodeShare",
        when(lit(nodesTotal) === lit(0L), lit(0.0))
          .otherwise(
            org.apache.spark.sql.functions.round(
              col("nodeCount").cast("double").divide(lit(nodesTotal).cast("double")),
              6
            )
          )
      )
      .withColumn("isPlural", col("nodeCount") > lit(1L))
      .select(
        col("coreNumber").cast("long").as("coreNumber"),
        lit(scope).as("identityScope"),
        col("nodeCount").cast("long").as("nodeCount"),
        col("aliveNodeCount").cast("long").as("aliveNodeCount"),
        col("nodeShare").cast("double").as("nodeShare"),
        col("isPlural"),
        lit(KCoreConfig.PolicyVersion).as("policyVersion"),
        lit(config.window.startYear).as("windowStartYear"),
        lit(config.window.endYear).as("windowEndYear")
      )
      .repartition(config.partitionCount)
      .orderBy(asc("coreNumber"))
      .cache()

    perCore.unpersist(blocking = false)

    // 4. Max core number and degeneracy. Measured with one action each.
    val maxCore = maxCoreNumber(nodeShells)

    // Release the loop's intermediate frames; the outputs are cached and returned.
    alive.unpersist(blocking = false)
    directed.unpersist(blocking = false)
    scopeEdges.unpersist(blocking = false)
    persistedNodes.unpersist(blocking = false)
    assignments.foreach(_._2.unpersist(blocking = false))

    KCoreBuilder.ScopeKCore(
      window = config.window,
      scope = scope,
      nodeShells = nodeShells,
      coreSummaries = coreSummaryFinal,
      nodeCount = nodeCount,
      maxCoreNumber = maxCore,
      iterations = iterations,
      degeneracy = maxCore
    )
  }

  /** The smallest alive degree among the surviving nodes, or 0 when there are none.
    *
    * A node's alive degree counts its distinct neighbours that are also alive, which is the
    * quantity the peeling loop tests against. Measuring it here is what turns the survivor core
    * number from an inference about the loop's control flow into a value read off the graph.
    */
  private def survivorMinimumDegree(
      session: SparkSession,
      scopeEdges: DataFrame,
      alive: DataFrame
  ): Long = {
    val aliveA = alive.select(col("aliveId").as("survAId"))
    val aliveB = alive.select(col("aliveId").as("survBId"))
    val survivorPairs = scopeEdges
      .join(aliveA, scopeEdges("endpointA") === col("survAId"), "inner")
      .join(aliveB, scopeEdges("endpointB") === col("survBId"), "inner")
    val degrees = survivorPairs
      .select(col("endpointA").as("nodeId"), col("endpointB").as("neighbourId"))
      .union(
        survivorPairs.select(col("endpointB").as("nodeId"), col("endpointA").as("neighbourId"))
      )
      .groupBy(col("nodeId"))
      .agg(org.apache.spark.sql.functions.countDistinct(col("neighbourId")).as("aliveDegree"))
    val row = degrees
      .agg(org.apache.spark.sql.functions.min(col("aliveDegree")).as("minDegree"))
      .take(1)
      .head
    row.getAs[java.lang.Long](0) match {
      case null => 0L
      case value => value.longValue()
    }
  }

  /** The largest core number in the table, or 0 for an empty population. */
  private def maxCoreNumber(nodeShells: DataFrame): Long = {
    val rows = nodeShells
      .agg(max(col("coreNumber")).as("maxCore"))
      .take(1)
    if (rows.isEmpty) 0L
    else
      rows.head.getAs[java.lang.Long](0) match {
        case null => 0L
        case value => value.longValue()
      }
  }
}
