package dev.scholarchain.spark.paths

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.array
import org.apache.spark.sql.functions.coalesce
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.explode
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.size
import org.apache.spark.sql.functions.slice
import org.apache.spark.sql.functions.split
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.IntegerType
import org.apache.spark.storage.StorageLevel

import dev.scholarchain.spark.components.ConnectedComponents
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.IdentityScope

/** Answers a bounded set of researcher-id pairs with shortest paths, **in exactly one identity
  * scope**, on a distributed frontier.
  *
  * ## Scope
  *
  * The scope is a required part of [[PathQueryConfig]], never a default. The job reads
  * [[CanonicalTables.researcherNodes]] — the full node table — and filters by status only for the
  * resolved-only scope (condition C1: the resolved-only slice table is never a production read).
  * The edge set is the scope's own, through
  * [[dev.scholarchain.spark.components.ConnectedComponentsBuilder.inScopeEdgeFilter]], the same
  * filter S4 propagates labels over. The diameter estimate reads S4's membership table for the same
  * scope.
  *
  * There is **no method that returns a mixed-scope path**: the job returns exactly the scope it was
  * told to compute, every row carries it and the table name carries it.
  *
  * ## A path through a provisional node
  *
  * In `including-provisional` a `FOUND` path may visit a `provisional` node. That node is a
  * **disputed mention**, never a verified distinct researcher, so such a path is a path through a
  * disputed mention and is **never** a verified researcher-level connection. The row carries
  * `pathProvisionalNodeCount > 0` and `pathProvisionallyConnected = true` so that unmissable, and
  * the coverage block's caveat says it in words.
  *
  * ## Algorithm and cost
  *
  * See [[BoundedPathSearch]]: one distributed BFS per depth, for all pairs at once. A pair reaches
  * each node at most once, so it costs at most its component's node and edge count; the whole plan
  * costs `O(depthsExecuted x (|E| + |V|))` shuffle work, with `depthsExecuted <= maxSearchDepth`.
  *
  * ## Determinism
  *
  * Among equal-length shortest paths the returned path is the lexicographically smallest sequence
  * of node ids ([[BoundedPathSearch.TieBreakRule]]), a `min` over a set and therefore independent
  * of partition count and iteration order. The result table is range-partitioned and sorted by
  * `queryKey`, so two builds are row-for-row identical.
  *
  * ## No driver collection
  *
  * Every driver-side read in this job is a reducing action: `count()` on a frame, and one `take(1)`
  * over a one-row `agg`.
  */
object PathQueryBuilder {

  /** The path policy this phase implements. Written into every row. */
  val PolicyVersion: String = "phase-06-s5-bounded-paths-1"

  /** Build the shortest-path answers for one scope.
    *
    * @param session
    *   the Spark session the frames are created in
    * @param tables
    *   the S1 canonical tables of this window; read only
    * @param graph
    *   the S2 coauthorship graph of the **same** window
    * @param components
    *   the S4 connected components of the **same** window, for the scope's membership
    * @param queries
    *   the pair set; its scope must equal `config.scope`
    * @param config
    *   window, scope, partition count, search bound and diameter sampling
    */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      graph: CoauthorshipGraph,
      components: ConnectedComponents,
      queries: PathQuerySet,
      config: PathQueryConfig
  ): PathQueryResult = {
    config.requireValid()
    require(
      graph.window == config.window,
      "path window " + config.window.label + " must equal the coauthorship graph window " +
        graph.window.label
    )
    require(
      components.window == config.window,
      "path window " + config.window.label + " must equal the components window " +
        components.window.label
    )
    require(
      queries.scope == config.scope,
      "query set scope '" + queries.scope + "' must equal the configured scope '" + config.scope +
        "'; a path query runs in exactly one scope"
    )

    val scope = config.scope
    val window = config.window

    // -------------------------------------------------------------------
    // 1. Population and adjacency of THIS scope only.
    // -------------------------------------------------------------------
    val populations: DataFrame = PathPopulations
      .frame(tables, scope)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val nodesInScope = populations.count()

    val adjacency: DataFrame = PathAdjacency
      .frame(graph, scope)
      .persist(StorageLevel.MEMORY_AND_DISK)
    val adjacencyRows = adjacency.count()

    // -------------------------------------------------------------------
    // 2. Classify every submitted pair. SELF, UNKNOWN and AMBIGUOUS are
    //    decided here, before any BFS runs; only a pair that needs a search
    //    enters the plan.
    // -------------------------------------------------------------------
    val submitted: DataFrame = queries.pairs
      .select(col("queryKey"), col("sourceId"), col("targetId"))
      .distinct()
      .persist(StorageLevel.MEMORY_AND_DISK)
    val queriesSubmitted = submitted.count()

    val sourceLookup = populations.select(
      col("researcherId").as("srcLookupId"),
      col("occurrences").as("srcOccurrences")
    )
    val targetLookup = populations.select(
      col("researcherId").as("tgtLookupId"),
      col("occurrences").as("tgtOccurrences")
    )
    val classified = submitted
      .join(sourceLookup, col("sourceId") === col("srcLookupId"), "left")
      .join(targetLookup, col("targetId") === col("tgtLookupId"), "left")
      .withColumn("sourcePresent", col("srcOccurrences").isNotNull)
      .withColumn("targetPresent", col("tgtOccurrences").isNotNull)
      .withColumn(
        "ambiguous",
        (coalesce(col("srcOccurrences"), lit(0L)) > lit(1L)) ||
          (coalesce(col("tgtOccurrences"), lit(0L)) > lit(1L))
      )
      .withColumn("identical", col("sourceId") === col("targetId"))
      .withColumn(
        "needsSearch",
        col("sourcePresent") && col("targetPresent") && !col("ambiguous") && !col("identical")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    // -------------------------------------------------------------------
    // 3. The distributed search, for every pair that needs one.
    // -------------------------------------------------------------------
    val searchable = classified
      .filter(col("needsSearch"))
      .select(col("queryKey"), col("sourceId"), col("targetId"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val planResult = BoundedPathSearch.plan(
      adjacency = adjacency,
      liveQueries = searchable,
      partitionCount = config.partitionCount,
      maxSearchDepth = config.maxSearchDepth,
      checkpointDirectory = config.checkpointDirectory + "/queries"
    )

    // A query's target as reached by the plan: the found path, or nothing.
    val reachedTargets = planResult.reached
      .join(
        searchable.select(
          col("queryKey").as("sbQueryKey"),
          col("targetId").as("sbTargetId")
        ),
        col("queryKey") === col("sbQueryKey") && col("nodeId") === col("sbTargetId")
      )
      .select(
        col("queryKey").as("foundQueryKey"),
        col("encodedPath").as("foundEncodedPath")
      )

    // A query that was still live when the plan stopped short of its target: the plan's own live
    // set, not an inference from the reached depths. A target that was reached and a target that
    // was cut off must never be confused.
    val cutOff = planResult.cutOffQueries

    // The plan's frames are eagerly checkpointed, so releasing them here is what keeps a two-scope
    // call from holding the previous scope's `reached` set alive. Review-finding m-3 of round 4.
    val releasedPlanFrames = planResult.reached
    val releasedCutOff = planResult.cutOffQueries

    // -------------------------------------------------------------------
    // 4. One result row per submitted pair, with the outcome from the
    //    closed rule in PathOutcomes.
    // -------------------------------------------------------------------
    // Review-finding NEW (round 4): this chain is a **restatement** of PathOutcomes.classify, not a
    // call to it. Classification here is a column expression over a distributed frame, so it cannot
    // call the Scala function row by row; the precedence below must stay identical to
    // `PathOutcomes.classify` (`AMBIGUOUS > UNKNOWN > SELF > FOUND > UNREACHABLE`), and the suite's
    // AMBIGUOUS-over-UNKNOWN-over-SELF precedence test guards it.
    val withOutcome = classified
      .join(reachedTargets, col("queryKey") === col("foundQueryKey"), "left")
      .join(cutOff, col("queryKey") === col("cutOffQueryKey"), "left")
      .withColumn("depthLimitReached", col("cutOffQueryKey").isNotNull)
      .withColumn(
        "outcome",
        when(col("ambiguous"), lit(PathOutcome.AmbiguousEndpoint))
          .when(!col("sourcePresent") || !col("targetPresent"), lit(PathOutcome.UnknownEndpoint))
          .when(col("identical"), lit(PathOutcome.Self))
          .when(col("foundEncodedPath").isNotNull, lit(PathOutcome.Found))
          .otherwise(lit(PathOutcome.Unreachable))
      )
      .withColumn(
        "decodedPath",
        when(
          col("outcome") === lit(PathOutcome.Found),
          split(col("foundEncodedPath"), BoundedPathSearch.PathSeparator)
        )
          .when(col("outcome") === lit(PathOutcome.Self), array(col("sourceId")))
          .otherwise(lit(null))
      )
      .withColumn(
        "pathLength",
        when(col("outcome") === lit(PathOutcome.Found), size(col("decodedPath")) - lit(1))
          .when(col("outcome") === lit(PathOutcome.Self), lit(0))
          .otherwise(lit(null))
          .cast(IntegerType)
      )

    // Provisional membership of each path node, joined from the full node table. This is what makes
    // `pathProvisionallyConnected` honest: it counts the nodes of THIS path, not the edge labels of
    // the path's steps.
    val provisionalNodes = tables.researcherNodes
      .filter(
        col("identityStatus") === lit(dev.scholarchain.spark.model.IdentityStatus.Provisional)
      )
      .select(col("identityId").as("provisionalNodeId"))

    val pathNodes = withOutcome
      .filter(col("decodedPath").isNotNull)
      .select(col("queryKey").as("pnQueryKey"), explode(col("decodedPath")).as("pathNode"))

    val provisionalCounts = pathNodes
      .join(provisionalNodes, col("pathNode") === col("provisionalNodeId"))
      .groupBy(col("pnQueryKey"))
      .agg(count(lit(1L)).as("provisionalNodeCount"))
      .select(
        col("pnQueryKey").as("pcQueryKey"),
        col("provisionalNodeCount")
      )

    // The provenance of every step of a found path, in path order. Each step is an undirected
    // coauthorship edge, so its provenance is the provenance of that pair's S2 row.
    val pathPairs = withOutcome
      .filter(col("outcome") === lit(PathOutcome.Found))
      .select(
        col("queryKey").as("spQueryKey"),
        org.apache.spark.sql.functions
          .posexplode(col("decodedPath"))
          .as(Seq("stepPosition", "stepNode"))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val stepPairs = pathPairs
      .groupBy(col("spQueryKey"))
      .agg(
        org.apache.spark.sql.functions
          .sort_array(
            org.apache.spark.sql.functions.collect_list(
              org.apache.spark.sql.functions
                .struct(col("stepPosition").as("p"), col("stepNode").as("n"))
            )
          )
          .as("orderedNodes")
      )

    val edgeProvenance = graph.edges
      .select(
        col("researcherA").as("edgeLeft"),
        col("researcherB").as("edgeRight"),
        col("identityProvenance")
      )

    // Build, for each found path, the provenance label of each consecutive pair of its nodes.
    val stepProvenances = stepPairs
      .withColumn(
        "nodes",
        org.apache.spark.sql.functions.transform(
          col("orderedNodes"),
          (element: org.apache.spark.sql.Column) => element.getField("n")
        )
      )
      .select(col("spQueryKey").as("stepQueryKey"), col("nodes"))
      .withColumn(
        "steps",
        org.apache.spark.sql.functions.expr(
          "transform(sequence(0, size(nodes) - 2), i -> struct(nodes[i] as leftNode, nodes[i + 1] as rightNode))"
        )
      )
      .select(
        col("stepQueryKey"),
        explode(col("steps")).as("step")
      )
      .select(
        col("stepQueryKey").as("provQueryKey"),
        org.apache.spark.sql.functions
          .least(col("step.leftNode"), col("step.rightNode"))
          .as("pairLeft"),
        org.apache.spark.sql.functions
          .greatest(col("step.leftNode"), col("step.rightNode"))
          .as("pairRight")
      )
      .join(
        edgeProvenance,
        col("pairLeft") === col("edgeLeft") && col("pairRight") === col("edgeRight")
      )
      .groupBy(col("provQueryKey"))
      .agg(
        org.apache.spark.sql.functions
          .collect_list(col("identityProvenance"))
          .as("pathStepProvenances")
      )
      .select(
        col("provQueryKey").as("spvQueryKey"),
        col("pathStepProvenances")
      )

    val resultShaped = withOutcome
      .withColumn("path", col("decodedPath"))
      .join(
        provisionalCounts.select(
          col("pcQueryKey").as("pcJoinKey"),
          col("provisionalNodeCount")
        ),
        col("queryKey") === col("pcJoinKey"),
        "left"
      )
      .join(
        stepProvenances.select(
          col("spvQueryKey").as("spvJoinKey"),
          col("pathStepProvenances")
        ),
        col("queryKey") === col("spvJoinKey"),
        "left"
      )
      .withColumn(
        "pathProvisionalNodeCount",
        coalesce(col("provisionalNodeCount"), lit(0L)).cast(IntegerType)
      )
      .withColumn(
        "pathResolvedNodeCount",
        when(col("path").isNull, lit(0L))
          .otherwise(size(col("path")) - coalesce(col("provisionalNodeCount"), lit(0L)))
          .cast(IntegerType)
      )
      .withColumn(
        "pathProvisionallyConnected",
        coalesce(col("provisionalNodeCount"), lit(0L)) > lit(0L)
      )
      .withColumn("identityScope", lit(scope))
      .withColumn("policyVersion", lit(PolicyVersion))
      .withColumn("windowStartYear", lit(window.startYear))
      .withColumn("windowEndYear", lit(window.endYear))
      .withColumn("searchDepth", lit(planResult.depthsExecuted))

    val results: DataFrame = resultShaped
      .select(PathSchemas.ResultColumns.map(name => col(name)): _*)
      .repartitionByRange(config.partitionCount, col("queryKey"))
      .sortWithinPartitions(col("queryKey"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val queriesAnswered = results.count()

    // -------------------------------------------------------------------
    // 5. The diameter estimate, if enabled.
    // -------------------------------------------------------------------
    var diameterPlanFrames: Vector[DataFrame] = Vector.empty
    val diameters: DataFrame =
      if (config.diameterSampleSize == 0) {
        session.createDataFrame(
          session.sparkContext.emptyRDD[Row],
          PathSchemas.Diameter
        )
      } else {
        val sample = ComponentDiameterEstimate
          .sampleQueries(
            session,
            components.scope(scope).membership,
            config.diameterSampleSize,
            config.diameterSeed
          )
          .persist(StorageLevel.MEMORY_AND_DISK)
        val diameterPlan = BoundedPathSearch.plan(
          adjacency = adjacency,
          liveQueries = sample.select(col("queryKey"), col("sourceId"), col("targetId")),
          partitionCount = config.partitionCount,
          maxSearchDepth = config.maxSearchDepth,
          checkpointDirectory = config.checkpointDirectory + "/diameter"
        )
        val diameterCutOff = diameterPlan.cutOffQueries
        val frame = ComponentDiameterEstimate
          .frame(
            session = session,
            reached = diameterPlan.reached,
            membership = components.scope(scope).membership,
            sampleQueries = sample,
            sampleSize = config.diameterSampleSize,
            seed = config.diameterSeed,
            cutOffQueryKeys = diameterCutOff,
            window = window,
            scope = scope
          )
          .persist(StorageLevel.MEMORY_AND_DISK)
        // The diameter plan's own checkpointed frames, released after the counters read them
        // (review-finding m-3 of round 4; volume accounting belongs to E7).
        diameterPlanFrames = Vector(sample, diameterPlan.reached, diameterCutOff)
        frame
      }

    // -------------------------------------------------------------------
    // 6. Counters. Every count is its own measured predicate or aggregate.
    // -------------------------------------------------------------------
    val outcomeTotals = outcomesOf(results)
    val foundCount = outcomeTotals(PathOutcome.Found)
    val selfCount = outcomeTotals(PathOutcome.Self)
    val unreachableCount = outcomeTotals(PathOutcome.Unreachable)
    val unknownEndpointCount = outcomeTotals(PathOutcome.UnknownEndpoint)
    val ambiguousEndpointCount = outcomeTotals(PathOutcome.AmbiguousEndpoint)

    val depthLimitReachedCount = results.filter(col("depthLimitReached")).count()
    val provisionalPathCount = results
      .filter(col("outcome") === lit(PathOutcome.Found) && col("pathProvisionallyConnected"))
      .count()
    val pathLengthSum = results
      .filter(col("pathLength").isNotNull)
      .agg(coalesce(sum(col("pathLength")), lit(0L)).as("total"))
      .take(1)
      .headOption
      .map(_.getLong(0))
      .getOrElse(0L)
    val pathLengthMax = results
      .filter(col("pathLength").isNotNull)
      .agg(coalesce(max(col("pathLength")), lit(0)).as("largest"))
      .take(1)
      .headOption
      .map(_.getInt(0))
      .getOrElse(0)
    val searchedQueries = searchable.count()
    val outputPartitionCount = results.rdd.getNumPartitions

    val diameterRows = diameters.count()
    val diameterExhaustiveComponents =
      if (config.diameterSampleSize == 0) 0L else diameters.filter(col("exhaustive")).count()
    val diameterEstimatedComponents = diameterRows - diameterExhaustiveComponents
    val diameterMaxEstimate =
      if (config.diameterSampleSize == 0) 0
      else
        diameters
          .agg(coalesce(max(col("diameterEstimate")), lit(0)).as("largest"))
          .take(1)
          .headOption
          .map(_.getInt(0))
          .getOrElse(0)
    val diameterDepthLimitReached =
      if (config.diameterSampleSize == 0) 0L else diameters.filter(col("depthLimitReached")).count()

    val nodeCounts = aggregateCounts(
      populations,
      Vector(
        "resolvedResearcherNodes" -> coalesce(
          sum(when(col("identityStatus") === lit("resolved"), lit(1L)).otherwise(lit(0L))),
          lit(0L)
        ),
        "provisionalResearcherNodes" -> coalesce(
          sum(when(col("identityStatus") === lit("provisional"), lit(1L)).otherwise(lit(0L))),
          lit(0L)
        )
      )
    )

    val counters = PathCounters(
      scope = scope,
      queriesSubmitted = queriesSubmitted,
      queriesAnswered = queriesAnswered,
      foundCount = foundCount,
      selfCount = selfCount,
      unreachableCount = unreachableCount,
      unknownEndpointCount = unknownEndpointCount,
      ambiguousEndpointCount = ambiguousEndpointCount,
      depthLimitReachedCount = depthLimitReachedCount,
      provisionalPathCount = provisionalPathCount,
      pathLengthSum = pathLengthSum,
      pathLengthMax = pathLengthMax.toLong,
      searchedQueries = searchedQueries,
      searchDepthsExecuted = planResult.depthsExecuted,
      maxSearchDepth = config.maxSearchDepth,
      partitionCount = config.partitionCount,
      outputPartitionCount = outputPartitionCount,
      diameterSampleSize = config.diameterSampleSize,
      diameterSeed = config.diameterSeed,
      diameterComponentsEstimated = diameterRows,
      diameterExhaustiveComponents = diameterExhaustiveComponents,
      diameterEstimatedComponents = diameterEstimatedComponents,
      diameterMaxEstimate = diameterMaxEstimate,
      diameterDepthLimitReached = diameterDepthLimitReached,
      nodesInScope = nodesInScope,
      adjacencyRows = adjacencyRows,
      windowStartYear = window.startYear,
      windowEndYear = window.endYear,
      policyVersion = PolicyVersion,
      outcomeRule = PathOutcomes.Rule,
      tieBreakRule = BoundedPathSearch.TieBreakRule
    )

    counters.requireReconciled()

    // -------------------------------------------------------------------
    // 7. The one-row coverage block, then the invariant pass.
    // -------------------------------------------------------------------
    val coverage = PathCoverage.frame(
      session = session,
      window = window,
      scope = scope,
      coverageSource = config.coverageSource,
      resolvedResearcherNodes = nodeCounts("resolvedResearcherNodes"),
      provisionalResearcherNodes = nodeCounts("provisionalResearcherNodes"),
      researcherNodes = nodesInScope,
      counters = counters
    )

    val scoped = ScopedPaths(
      window = window,
      scope = scope,
      results = results,
      diameters = diameters,
      coverage = coverage,
      counters = counters
    )

    val report = PathInvariants.check(scoped, tables, graph, submitted)
    if (!report.ok) {
      throw new IllegalStateException(
        "path query failed integrity checks: " + report.render + " [" + counters.render + "]"
      )
    }

    val result = PathQueryResult(window, Vector(scoped))

    release(populations)
    release(adjacency)
    release(submitted)
    release(classified)
    release(searchable)
    release(pathPairs)
    // The plan's frames and the diameter plan's frames are eagerly checkpointed; nothing outside
    // this build needs them once the counters and the invariants have read them. Their volume and
    // retention policy remain E7's obligation.
    release(releasedPlanFrames)
    release(releasedCutOff)
    diameterPlanFrames.foreach(release)
    result
  }

  /** One row of five measured counts, one per outcome of the closed set.
    *
    * Each value is its own `sum(when(...))` predicate over the result frame, so an outcome outside
    * the closed set is counted in no column and is caught by `path-outcome-invalid` in
    * [[PathInvariants]] rather than silently absorbed.
    */
  private def outcomesOf(results: DataFrame): Map[String, Long] = {
    val expressions = PathOutcomes.values.zipWithIndex.map { case (outcome, index) =>
      coalesce(
        sum(when(col("outcome") === lit(outcome), lit(1L)).otherwise(lit(0L))),
        lit(0L)
      ).as("o" + index.toString)
    }
    val row = results.agg(expressions.head, expressions.tail: _*).take(1)
    if (row.isEmpty) PathOutcomes.values.map(outcome => outcome -> 0L).toMap
    else
      PathOutcomes.values.zipWithIndex.map { case (outcome, index) =>
        outcome -> row.head.getLong(index)
      }.toMap
  }

  /** Evaluate several single-row aggregates in one action and read the result with a bounded
    * `take(1)`. A null aggregate (an empty frame) reads as `0`.
    */
  private def aggregateCounts(
      frame: DataFrame,
      expressions: Vector[(String, org.apache.spark.sql.Column)]
  ): Map[String, Long] = {
    val aliased = expressions.zipWithIndex.map { case (entry, index) =>
      entry._2.as("a" + index.toString)
    }
    val row = frame.agg(aliased.head, aliased.tail: _*).take(1)
    if (row.isEmpty) expressions.map(entry => entry._1 -> 0L).toMap
    else
      expressions.zipWithIndex.map { case (entry, index) =>
        val value = row.head.get(index)
        val number = value match {
          case null => 0L
          case n: java.lang.Number => n.longValue()
          case other =>
            throw new IllegalStateException(
              "aggregate " + entry._1 + " is not numeric: " + other.getClass.getName
            )
        }
        entry._1 -> number
      }.toMap
  }

  /** Drop one cached frame. `unpersist` returns its argument, so it is bound here. */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }
}
