package dev.scholarchain.spark.components

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.desc
import org.apache.spark.sql.functions.greatest
import org.apache.spark.sql.functions.least
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.round
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.DoubleType
import org.apache.spark.sql.types.StringType
import org.apache.spark.sql.types.StructType
import org.apache.spark.storage.StorageLevel

import scala.util.Try

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.IdentityProvenance
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus

/** Computes the connected components of the researcher coauthorship graph, **independently for two
  * identity scopes**.
  *
  * **Population.** Both scopes read [[CanonicalTables.researcherNodes]] — every resolved **and**
  * provisional node — and never [[CanonicalTables.researchers]], the resolved-only slice that
  * condition C1 exists to keep out of production reads. A node with no in-scope edge is a singleton
  * component; it is never dropped by an inner join, because the label frame is seeded from the node
  * table and every round unions each node's own label back in.
  *
  * **The two scopes.**
  *
  *   - [[IdentityScope.ResolvedOnly]] — the population is the `resolved` nodes and the edge set is
  *     the coauthorship edges whose **both** endpoint statuses are `resolved`.
  *   - [[IdentityScope.IncludingProvisional]] — the population is every node and the edge set is
  *     every coauthorship edge, including `provisional` and `mixed` edges.
  *
  * Each scope is computed from its own inputs in its own call to [[computeScope]]; neither result
  * is a filter, a renumbering or any other function of the other. The relationship the build
  * **can** enforce is that the resolved-only assignment is a **refinement** of the
  * including-provisional assignment on the resolved nodes: resolved-only connectivity implies
  * full-graph connectivity, so every resolved-only component lies inside exactly one
  * including-provisional component, and its component id can never be smaller than that component's
  * id. The relationship it **cannot** enforce — and must not assume — is equality: a provisional
  * node that appears on more than one work joins resolved nodes that no resolved edge connects, and
  * the including-provisional scope then merges resolved-only components. The provisional-bridge
  * test in the suite exhibits exactly that case.
  *
  * **Algorithm: min-label propagation.** Chosen over GraphX because `spark-graphx` is a
  * **separate** Maven artifact (`org.apache.spark:spark-graphx_2.12`) that this build does not
  * declare, so using it would need a new library, a `build.sbt` edit and a ledger change — all
  * outside this order and forbidden by it. The DataFrames are already the module's substrate, and
  * min-label propagation is exact for connected components, not an approximation.
  *
  * Each round sets a node's label to the minimum of its own label and the labels of its in-scope
  * neighbours. Labels only ever decrease and are bounded below by the smallest node id in the
  * component, so the least fixpoint assigns every node the smallest id in its component — which is
  * therefore the component id, a pure function of the member set. Convergence takes at most
  * `diameter + 1` rounds: `diameter` rounds to propagate the minimum along every shortest path, one
  * more to observe that nothing changed.
  *
  * **Termination is measured, not assumed.** After each round the build counts the nodes whose
  * label changed, with a distributed join-and-count; a round that changes nothing ends the loop.
  * The configured [[ComponentsConfig.maxIterations]] is only a safety bound: reaching it without a
  * zero-change round throws, so a partially propagated assignment can never be returned as a
  * component table. The per-round cost is one shuffle join of the edge set with the label frame,
  * one `groupBy` aggregation and one count action; the whole build costs
  * `O(iterations × (|E| + |V|))` in shuffle traffic.
  *
  * **Checkpointing.** Every round's label frame is checkpointed (`DataFrame.checkpoint`, eager)
  * into [[ComponentsConfig.checkpointDirectory]]. Without it each round appends a join and an
  * aggregation to the logical plan of the label frame, so the plan grows by one level per
  * iteration, the driver can exhaust its stack while planning a long chain, and any task failure
  * recomputes the entire chain instead of one round. The directory is configuration, is required to
  * be non-blank, and must live under a build output root such as
  * `target/phase-06-spark/<run-id>/checkpoints`; it is never a version-controlled path.
  *
  * **Distribution.** Every step is a Spark transformation or aggregation. No node, edge or
  * component set is collected: the only driver reads are `count()` actions, `take(1)` over
  * single-row aggregates, and one `take(1)` over the component frame ordered by size and id. No
  * driver-side union-find exists. No wall clock is read anywhere.
  *
  * **Determinism.** The least fixpoint is unique, so the assignment does not depend on partition
  * count, iteration order or the machine; the component id is the minimum member id, so two runs
  * and two partition counts produce the same ids. Rows are range-partitioned on a stable key into
  * the configured number of partitions and sorted inside each partition, exactly as S2 and S3 do.
  */
object ConnectedComponentsBuilder {

  /** The components policy this phase implements.
    *
    * It is written into every row, so a change to the derivation produces rows that say so instead
    * of silently reinterpreting the previous ones.
    */
  val PolicyVersion: String = "phase-06-s4-connected-components-1"

  /** The convergence and termination rule, written into the report next to the counters. */
  val ConvergenceRule: String =
    "min-label propagation: each round sets label(v) = min(label(v), labels of v's in-scope " +
      "neighbours); labels never increase and the least fixpoint labels every node with the " +
      "smallest node id in its component, so at most diameter + 1 rounds are needed. Termination " +
      "is measured: a round in which no label changes ends the loop; maxIterations is a safety " +
      "bound, and reaching it without a zero-change round fails the build."

  /** The component-id rule, stated once so a report cannot paraphrase it differently. */
  val ComponentIdRule: String =
    "componentId = the lexicographically smallest member researcherId (binary string order); " +
      "it is the least fixpoint of min-label propagation and therefore independent of partition " +
      "count, iteration order and machine"

  /** Build the connected components of one window in both identity scopes.
    *
    * @param session
    *   the Spark session the frames are created in
    * @param tables
    *   the canonical tables of S1; read only, never modified
    * @param graph
    *   the coauthorship graph of S2 for the **same** window
    * @param config
    *   the window, the exact output partition count, the iteration bound, the checkpoint directory
    *   and the coverage block
    * @return
    *   both scopes, the coverage block and the recorded checkpoint directory
    */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: ComponentsConfig
  ): ConnectedComponents = {
    config.requireValid()
    if (graph.window != config.window) {
      throw new IllegalArgumentException(
        "components window " + config.window.label + " must equal the coauthorship graph window " +
          graph.window.label + "; components over one window and edges from another cannot be " +
          "read together"
      )
    }
    if (tables.window != config.window) {
      throw new IllegalArgumentException(
        "components window " + config.window.label + " must equal the canonical table window " +
          tables.window.label + "; the node population carries the window it was built for"
      )
    }

    // One scope at a time, each from its own node and edge population. The second call never reads
    // the first call's result: the scopes are independent by construction, not by renumbering.
    val resolvedOnly =
      computeScope(session, tables, graph, config, IdentityScope.ResolvedOnly)
    val includingProvisional =
      computeScope(session, tables, graph, config, IdentityScope.IncludingProvisional)

    val coverage = ComponentsCoverage.frame(
      session = session,
      window = config.window,
      coverage = config.coverage,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      transitionCount = tables.counters.provisionalNodesSuppressedByResolvedClaim
    )

    val result = ConnectedComponents(
      window = config.window,
      resolvedOnly = resolvedOnly,
      includingProvisional = includingProvisional,
      coverage = coverage,
      checkpointDirectory = config.checkpointDirectory
    )

    // Integrity, not only reconciliation: the full invariant pass runs inside the job, so a
    // component table that violates a definition can never be returned as a successful build.
    val report = ComponentsInvariants.check(result, tables, graph)
    if (!report.ok) {
      throw new IllegalStateException(
        "connected components failed integrity checks: " + report.render + " [" +
          result.renderCounters + "]"
      )
    }

    result
  }

  /** The scope's edge filter, defined once and used by both the build and the invariants.
    *
    * The resolved-only scope keeps an edge only when **both** endpoint statuses are `resolved`; the
    * including-provisional scope keeps every edge. Using the endpoint statuses rather than the
    * `identityProvenance` label makes the scope a statement about nodes, and the build separately
    * checks that the label agrees with those statuses ([[IdentityProvenance.columnOf]]).
    */
  def inScopeEdgeFilter(scope: String): Column =
    if (scope == IdentityScope.ResolvedOnly) {
      col("researcherAStatus") === lit(IdentityStatus.Resolved) &&
      col("researcherBStatus") === lit(IdentityStatus.Resolved)
    } else {
      lit(true)
    }

  /** Compute one scope's components from its own node population and edge set. */
  private def computeScope(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      config: ComponentsConfig,
      scope: String
  ): ScopeComponents = {
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException(
        "unknown identity scope '" + scope + "'; expected one of " +
          IdentityScope.values.mkString(", ")
      )
    }
    val window = config.window
    val resolvedOnlyScope = scope == IdentityScope.ResolvedOnly

    // -----------------------------------------------------------------------
    // 1. Node population. The full node table, filtered by status only for the
    //    resolved-only scope; never the resolved-only slice table (condition C1).
    // -----------------------------------------------------------------------
    val nodeTable: DataFrame = tables.researcherNodes
      .select(col("identityId").as("researcherId"), col("identityStatus"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val scopeNodes: DataFrame =
      if (resolvedOnlyScope) {
        nodeTable.filter(col("identityStatus") === lit(IdentityStatus.Resolved))
      } else {
        nodeTable
      }
    val nodes: DataFrame = scopeNodes.persist(StorageLevel.MEMORY_AND_DISK)

    // -----------------------------------------------------------------------
    // 2. Edge rows, read once, then validated against the node statuses. The
    //    validation is reported through counters and enforced by the invariants.
    // -----------------------------------------------------------------------
    val edgeRows: DataFrame = graph.edges
      .select(
        col("researcherA"),
        col("researcherB"),
        col("researcherAStatus"),
        col("researcherBStatus"),
        col("identityProvenance")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeRowsConsidered = edgeRows.count()

    val expectedProvenance: Column =
      IdentityProvenance.columnOf(col("researcherAStatus"), col("researcherBStatus"))
    val edgeProvenanceInconsistencies = edgeRows
      .filter(expectedProvenance.isNull || col("identityProvenance") =!= expectedProvenance)
      .count()

    val knownStatuses: DataFrame = nodeTable
      .select(col("researcherId").as("knownNodeId"), col("identityStatus").as("knownNodeStatus"))
    val joinedA = edgeRows.join(knownStatuses, col("researcherA") === col("knownNodeId"), "left")
    val unknownA = joinedA.filter(col("knownNodeStatus").isNull).count()
    val mismatchedA = joinedA
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherAStatus") =!= col("knownNodeStatus")
      )
      .count()
    val joinedB = edgeRows.join(knownStatuses, col("researcherB") === col("knownNodeId"), "left")
    val unknownB = joinedB.filter(col("knownNodeStatus").isNull).count()
    val mismatchedB = joinedB
      .filter(
        col("knownNodeStatus").isNotNull && col("researcherBStatus") =!= col("knownNodeStatus")
      )
      .count()
    val edgeEndpointStatusDefects = unknownA + unknownB + mismatchedA + mismatchedB

    // -----------------------------------------------------------------------
    // 3. The scope's edge set: filter, drop self-loops, collapse duplicates and
    //    build the undirected adjacency. Every class is measured by its own
    //    predicate or aggregate, never as a remainder (the S2 rule).
    // -----------------------------------------------------------------------
    val inScope: Column = inScopeEdgeFilter(scope)
    val scopeEdges: DataFrame = edgeRows.filter(inScope).persist(StorageLevel.MEMORY_AND_DISK)
    val edgeRowsInScope = scopeEdges.count()
    val edgeRowsExcludedByScope = edgeRows.filter(!inScope).count()

    val endpoints: DataFrame = scopeEdges
      .select(
        least(col("researcherA"), col("researcherB")).as("pairLeft"),
        greatest(col("researcherA"), col("researcherB")).as("pairRight")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeRowsSelfLoop =
      endpoints.filter(col("pairLeft") === col("pairRight")).count()

    val pairGroups: DataFrame = endpoints
      .filter(col("pairLeft") =!= col("pairRight"))
      .groupBy(col("pairLeft"), col("pairRight"))
      .agg(count(lit(1L)).as("multiplicity"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val distinctUndirectedEdges = pairGroups.count()
    val edgeRowsDuplicate = aggregateCounts(
      pairGroups,
      Vector("duplicates" -> sum(col("multiplicity") - lit(1L)))
    )("duplicates")

    val adjacency: DataFrame = pairGroups
      .select(col("pairLeft").as("nodeId"), col("pairRight").as("neighbour"))
      .union(
        pairGroups.select(col("pairRight").as("nodeId"), col("pairLeft").as("neighbour"))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val edgeEndpointIds: DataFrame = adjacency
      .select(col("nodeId"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)

    val nodesWithEdges = edgeEndpointIds.count()
    val nodesWithoutEdges = nodes
      .select(col("researcherId"))
      .join(edgeEndpointIds, col("researcherId") === col("nodeId"), "left_anti")
      .count()

    // -----------------------------------------------------------------------
    // 4. Min-label propagation with checkpointed rounds. Terminating on a
    //    measured zero-change round; the configured bound is a safety net only.
    // -----------------------------------------------------------------------
    session.sparkContext.setCheckpointDir(config.scopeCheckpointDirectory(scope))

    var labels: DataFrame = nodes.select(
      col("researcherId").as("nodeId"),
      col("researcherId").as("label")
    )
    var iterations = 0
    var changedLabels = 1L
    while (changedLabels > 0L && iterations < config.maxIterations) {
      // One row per node with its current label, and one row per (node, neighbour label). The
      // aggregation therefore computes the new label and the change flag from the same data, which
      // keeps the round a single pass and avoids joining the label frame to itself.
      val current: DataFrame = labels.select(
        col("nodeId"),
        col("label").as("ownLabel"),
        col("label").as("candidateLabel")
      )
      val fromNeighbours: DataFrame = adjacency
        .join(labels, adjacency.col("neighbour") === labels.col("nodeId"))
        .select(
          adjacency.col("nodeId").as("nodeId"),
          lit(null).cast(StringType).as("ownLabel"),
          labels.col("label").as("candidateLabel")
        )
      val next: DataFrame = current
        .union(fromNeighbours)
        .groupBy(col("nodeId"))
        .agg(
          min(col("candidateLabel")).as("label"),
          max(col("ownLabel")).as("previousLabel")
        )
        .withColumn("changed", col("previousLabel") =!= col("label"))
        .checkpoint()
      changedLabels = next.filter(col("changed")).count()
      labels = next.select(col("nodeId"), col("label"))
      iterations += 1
    }
    if (changedLabels != 0L) {
      throw new IllegalStateException(
        "connected components did not converge in scope " + scope + " within " +
          config.maxIterations.toString + " label-propagation rounds; the last round changed " +
          changedLabels.toString + " label(s). " + ConvergenceRule
      )
    }

    // -----------------------------------------------------------------------
    // 5. Membership and components. `componentSize` (distinct member ids) and
    //    `memberCount` (membership rows) are measured by different aggregates,
    //    so a duplicated membership row makes them disagree.
    // -----------------------------------------------------------------------
    val membershipBase: DataFrame = labels
      .join(nodes, labels.col("nodeId") === nodes.col("researcherId"))
      .select(
        nodes.col("researcherId").as("researcherId"),
        nodes.col("identityStatus").as("identityStatus"),
        labels.col("label").as("componentId")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val componentAgg: DataFrame = membershipBase
      .groupBy(col("componentId"))
      .agg(
        countDistinct(col("researcherId")).as("componentSize"),
        count(lit(1L)).as("memberCount"),
        sum(
          when(
            col("identityStatus") === lit(IdentityStatus.Resolved),
            lit(1L)
          ).otherwise(lit(0L))
        ).as("resolvedMemberCount"),
        sum(
          when(
            col("identityStatus") === lit(IdentityStatus.Provisional),
            lit(1L)
          ).otherwise(lit(0L))
        ).as("provisionalMemberCount")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val nodeCount = nodes.count()
    val resolvedNodeCount =
      nodes.filter(col("identityStatus") === lit(IdentityStatus.Resolved)).count()
    val provisionalNodeCount =
      nodes.filter(col("identityStatus") === lit(IdentityStatus.Provisional)).count()

    val componentTotals = aggregateCounts(
      componentAgg,
      Vector(
        "componentCount" -> sum(lit(1L)),
        "singletonComponentCount" -> sum(
          when(col("componentSize") === lit(1L), lit(1L)).otherwise(lit(0L))
        ),
        "nonSingletonComponentCount" -> sum(
          when(col("componentSize") > lit(1L), lit(1L)).otherwise(lit(0L))
        ),
        "singletonMemberTotal" -> sum(
          when(col("componentSize") === lit(1L), col("componentSize")).otherwise(lit(0L))
        ),
        "sumComponentSizes" -> sum(col("componentSize")),
        "sumResolvedMembers" -> sum(col("resolvedMemberCount")),
        "sumProvisionalMembers" -> sum(col("provisionalMemberCount"))
      )
    )

    // The largest component, read with a bounded `take(1)` over a total order: the tie-break is
    // the smallest component id, so the answer is deterministic. This is one row, never a set.
    val largest: Array[Row] =
      componentAgg.orderBy(desc("componentSize"), asc("componentId")).take(1)
    val largestComponentSize = largest.headOption.map(_.getAs[Long]("componentSize")).getOrElse(0L)
    val largestComponentId = largest.headOption.map(_.getAs[String]("componentId"))

    val memberComponents: DataFrame = componentAgg.select(
      col("componentId"),
      col("componentSize"),
      col("resolvedMemberCount").as("componentResolvedMemberCount"),
      col("provisionalMemberCount").as("componentProvisionalMemberCount")
    )

    val membershipShaped: DataFrame = membershipBase
      .join(memberComponents, Seq("componentId"))
      .withColumn("identityScope", lit(scope))
      .withColumn("componentIsSingleton", col("componentSize") === lit(1L))
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .select(ComponentsSchemas.MembershipColumns.map(name => col(name)): _*)

    val componentsShaped: DataFrame = componentAgg
      .withColumn("identityScope", lit(scope))
      .withColumn("singletonComponent", col("componentSize") === lit(1L))
      .withColumn("componentNodeShare", shareColumn(nodeCount))
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .select(ComponentsSchemas.ComponentColumns.map(name => col(name)): _*)

    val membership: DataFrame = orderAndCache(
      session,
      membershipShaped,
      ComponentsSchemas.Membership,
      config.partitionCount,
      "researcherId"
    )
    val components: DataFrame = orderAndCache(
      session,
      componentsShaped,
      ComponentsSchemas.Component,
      config.partitionCount,
      "componentId"
    )

    // Materialise both outputs before releasing the frames they were derived from, and confirm the
    // two independent counts agree with the frames they were computed from.
    val membershipRowCount = membership.count()
    val componentRowCount = components.count()
    if (membershipRowCount != nodeCount) {
      throw new IllegalStateException(
        "scope " + scope + " wrote " + membershipRowCount.toString + " membership row(s) for " +
          nodeCount.toString + " node(s)"
      )
    }
    if (componentRowCount != componentTotals("componentCount")) {
      throw new IllegalStateException(
        "scope " + scope + " wrote " + componentRowCount.toString + " component row(s) but " +
          "measured " + componentTotals("componentCount").toString
      )
    }

    val membershipPartitions = membership.rdd.getNumPartitions
    val componentPartitions = components.rdd.getNumPartitions
    // `repartitionByRange` is asked for an exact partition count, but Spark's range partitioner
    // collapses partitions whose bounds coincide, so a table with fewer distinct keys than the
    // requested count yields fewer partitions. The layout is still ordered: the partitioner's
    // bounds define ascending key ranges, so concatenating the partitions keeps the global order.
    // Only a count above the request, or a non-positive one, is a defect.
    if (
      membershipPartitions < 1 || membershipPartitions > config.partitionCount ||
      componentPartitions < 1 || componentPartitions > config.partitionCount
    ) {
      throw new IllegalStateException(
        "scope " + scope + " asked for at most " + config.partitionCount.toString +
          " partition(s) but the membership table has " + membershipPartitions.toString +
          " and the component table has " + componentPartitions.toString
      )
    }

    val counters = ComponentCounters(
      scope = scope,
      researcherNodes = nodeCount,
      resolvedResearcherNodes = resolvedNodeCount,
      provisionalResearcherNodes = provisionalNodeCount,
      edgeRowsConsidered = edgeRowsConsidered,
      edgeRowsExcludedByScope = edgeRowsExcludedByScope,
      edgeRowsInScope = edgeRowsInScope,
      edgeRowsSelfLoop = edgeRowsSelfLoop,
      edgeRowsDuplicate = edgeRowsDuplicate,
      distinctUndirectedEdges = distinctUndirectedEdges,
      nodesWithEdges = nodesWithEdges,
      nodesWithoutEdges = nodesWithoutEdges,
      componentCount = componentTotals("componentCount"),
      singletonComponentCount = componentTotals("singletonComponentCount"),
      nonSingletonComponentCount = componentTotals("nonSingletonComponentCount"),
      singletonMemberTotal = componentTotals("singletonMemberTotal"),
      largestComponentSize = largestComponentSize,
      sumComponentSizes = componentTotals("sumComponentSizes"),
      sumResolvedMembers = componentTotals("sumResolvedMembers"),
      sumProvisionalMembers = componentTotals("sumProvisionalMembers"),
      edgeEndpointStatusDefects = edgeEndpointStatusDefects,
      edgeProvenanceInconsistencies = edgeProvenanceInconsistencies,
      iterations = iterations,
      maxIterations = config.maxIterations,
      windowStartYear = window.startYear,
      windowEndYear = window.endYear,
      outputPartitionCount = membershipPartitions,
      componentsOutputPartitionCount = componentPartitions,
      requestedPartitionCount = config.partitionCount,
      shufflePartitions = shufflePartitionsOf(session),
      policyVersion = PolicyVersion
    )

    // Enforced by the job, not only by a test: a frame whose totals disagree with the frames it was
    // built from fails here instead of being absorbed into a report.
    counters.requireReconciled()

    release(scopeEdges)
    release(endpoints)
    release(pairGroups)
    release(adjacency)
    release(edgeEndpointIds)
    release(membershipBase)
    release(componentAgg)
    release(edgeRows)
    release(nodes)
    release(nodeTable)

    ScopeComponents(
      window = window,
      scope = scope,
      membership = membership,
      components = components,
      counters = counters,
      largestComponentId = largestComponentId,
      largestComponentFraction = shareOf(largestComponentSize, nodeCount)
    )
  }

  /** The component's share of the scope's nodes as a column: size / total, rounded half-up to six
    * decimal places, `0.0` when the scope has no nodes.
    */
  private def shareColumn(nodeCount: Long): Column =
    if (nodeCount == 0L) lit(0.0)
    else round(col("componentSize").cast(DoubleType) / lit(nodeCount.toDouble), 6)

  /** The same rule evaluated on the driver for the largest-component summary. */
  private def shareOf(size: Long, total: Long): Double =
    if (total == 0L) 0.0
    else
      BigDecimal(size.toDouble / total.toDouble)
        .setScale(6, BigDecimal.RoundingMode.HALF_UP)
        .toDouble

  /** Enforce the explicit schema and the deterministic physical layout: a range partition on the
    * stable key and a sort inside each partition. No global sort, no collection.
    */
  private def orderAndCache(
      session: SparkSession,
      frame: DataFrame,
      schema: StructType,
      partitionCount: Int,
      key: String
  ): DataFrame = {
    val rows: RDD[Row] = frame.rdd.map(row => Row.fromSeq(row.toSeq))
    val unordered: DataFrame = session.createDataFrame(rows, schema)
    unordered
      .repartitionByRange(partitionCount, col(key))
      .sortWithinPartitions(col(key))
      .persist(StorageLevel.MEMORY_AND_DISK)
  }

  /** Evaluate several single-row aggregates in one action and read the result with a bounded
    * `take(1)`.
    *
    * This is a driver read of **one row**, never of a component set: the caller passes a
    * `groupBy(...).agg(...)` frame or `sum`/`count` expressions, so the plan reduces before
    * anything reaches the driver. A null aggregate (an empty frame) reads as `0`.
    */
  private def aggregateCounts(
      frame: DataFrame,
      expressions: Vector[(String, Column)]
  ): Map[String, Long] = {
    require(expressions.nonEmpty, "aggregateCounts needs at least one expression")
    val aliased = expressions.zipWithIndex.map { case (entry, index) =>
      entry._2.as("a" + index.toString)
    }
    val result = frame.agg(aliased.head, aliased.tail: _*).take(1)
    if (result.isEmpty) expressions.map(entry => entry._1 -> 0L).toMap
    else {
      expressions.zipWithIndex.map { case (entry, index) =>
        val value = result.head.get(index)
        val count = value match {
          case null => 0L
          case number: java.lang.Number => number.longValue()
          case other =>
            throw new IllegalStateException(
              "aggregate " + entry._1 + " is not numeric: " + other.getClass.getName
            )
        }
        entry._1 -> count
      }.toMap
    }
  }

  /** The session's shuffle width, recorded because it decides the width of every intermediate
    * shuffle; it is configuration of the run, never inferred from the output.
    */
  private def shufflePartitionsOf(session: SparkSession): Int =
    Try(session.conf.get("spark.sql.shuffle.partitions", "200").toInt).getOrElse(-1)

  /** Drop one intermediate cache. `unpersist` returns the frame it was called on, so the result is
    * bound here rather than discarded in statement position.
    */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }
}
