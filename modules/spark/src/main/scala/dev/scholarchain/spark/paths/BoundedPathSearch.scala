package dev.scholarchain.spark.paths

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.concat
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.split
import org.apache.spark.storage.StorageLevel

/** The result of one bounded search plan: every node reached, for **all** queries at once.
  *
  * Each row of [[reached]] is `(queryKey, nodeId, depth, encodedPath)`, where `encodedPath` is the
  * ids from the query's source to `nodeId` inclusive, joined by
  * [[BoundedPathSearch.PathSeparator]]. A node is reached **at most once** per query, at its
  * shortest depth, by the lexicographically smallest path of that depth.
  *
  * The frame is consumed by [[PathQueryBuilder]] inside the cluster and is never collected.
  *
  * @param depthsExecuted
  *   how many depth levels the plan actually executed; at most `maxSearchDepth`
  * @param queriesSearched
  *   how many live query keys entered the plan
  * @param queriesCutOff
  *   how many queries were still looking for their target **and** still had an unexpanded frontier
  *   when the depth bound was reached. Each is reported `UNREACHABLE` with
  *   `depthLimitReached = true`, because a cut-off is **not** a proof that two nodes are
  *   disconnected. A query whose own component ran out before the bound is never counted here
  * @param cutOffQueries
  *   exactly those query keys, one column `cutOffQueryKey`. The plan's surviving live set, so a
  *   target that was reached, or whose search was exhausted, is never confused with a target that
  *   was cut off
  *
  * **These four fields are cross-checked before the result is returned.** If `cutOffQueries` does
  * not have exactly `queriesCutOff` rows, or if `queriesCutOff > 0` disagrees with the budget flag,
  * the plan **throws `IllegalStateException`** rather than returning a result whose cut-off set and
  * cut-off count tell different stories. A reader relying on this result should expect a failing
  * job, not a degraded one, when that happens.
  */
final case class SearchPlanResult(
    reached: DataFrame,
    depthsExecuted: Int,
    queriesSearched: Long,
    queriesCutOff: Long,
    cutOffQueries: DataFrame
)

/** Distributed, bounded, deterministic breadth-first search for a **set** of endpoint pairs.
  *
  * ## Why it is bounded
  *
  * No all-pairs computation is performed and no graph is collected. For one pair `(s, t)` the
  * search reaches each node **at most once** — a candidate is anti-joined against the nodes already
  * reached for that query — so one pair costs at most `|V_c|` reached nodes and `|E_c|` adjacency
  * probes inside its component `c`, and never more than `maxSearchDepth` hops.
  *
  * All pairs are searched **together**, one depth at a time. A frontier row is
  * `(queryKey, nodeId, depth, encodedPath)`; every depth costs one shuffle join of the frontier
  * with the adjacency, one anti-join against the reached set, one `groupBy` with the tie-break
  * aggregate, and a pair of `count()` actions (the candidate frame, and the surviving live set).
  * The driver therefore executes `O(depthsExecuted)` actions, not one per pair, and
  * `depthsExecuted <= maxSearchDepth` always. Total shuffle work is `O(D x (|E| + |V|))` where `D`
  * is the number of depths executed.
  *
  * **Memory is bounded too.** Every frame the loop builds is checkpointed, and each round releases
  * every frame it replaces. The plan therefore holds this round's frontier, the reached set and the
  * live query set — three eagerly checkpointed frames, not one materialisation per round; a
  * `persist` on the growing union instead keeps every intermediate alive and fails on a graph large
  * enough to matter. Checkpointing requires a directory under a build output root, which
  * [[PathQueryConfig.checkpointDirectory]] supplies; it is never a version-controlled path.
  *
  * ## Exhaustion is per query
  *
  * A query is **exhausted** when a round produces no candidate for it, whatever the other queries
  * in the batch do; exhaustion is therefore a per-query property recorded by dropping that key from
  * the live set, never a plan-level flag. [[SearchPlanResult.cutOffQueries]] is the surviving live
  * set at loop exit — queries that still had an unexpanded frontier when the depth bound fired — so
  * a query that ran out of component while a neighbouring query kept producing candidates is
  * reported `UNREACHABLE` with `depthLimitReached = false`, never as a cut-off.
  *
  * ## Singleton and isolated endpoints
  *
  * A node with no in-scope edge has no adjacency row. Its frontier extends to nothing, the next
  * frontier is empty, and the pair is finished `UNREACHABLE` after exactly **one** executed depth —
  * no special case, no null dereference and no unbounded loop. A `SELF` pair never enters the
  * search at all: it is classified before any Spark job runs.
  *
  * ## Determinism and tie-break
  *
  * The rule is: **among equal-length shortest paths the returned path is the lexicographically
  * smallest sequence of node ids.**
  *
  * It is implemented by carrying the smallest **encoded path string** per `(query, node)` at each
  * depth: ids are joined by `\u0000`, a character no id can contain (ids are `system:body` over
  * `[A-Za-z0-9._:/-]`, **stated by `core`'s identifier rules but not enforced here**: a retained
  * `paths/` assertion of the alphabet does not exist, so an id containing `\u0000` would break the
  * order-preserving property; the risk is recorded in the S5 report). The separator sorts before
  * every character a body can contain and every sequence of one depth has the same number of
  * fields, so `min` over encoded strings is exactly the lexicographic order of the id sequences.
  * The chosen value is a deterministic aggregate over a **set**, so it does not depend on partition
  * count or on the order rows are emitted, and the path is carried forward, never rebuilt from row
  * order. Shorter paths always win, because the search stops each query at the first depth that
  * reaches its target; the tie-break only orders equal-length paths.
  *
  * ## No driver collection
  *
  * Inside the plan the only driver reads are `count()` on a frontier and on the one-row live set —
  * both reducing actions.
  */
object BoundedPathSearch {

  /** The tie-break rule, written into counters and reports so it is never paraphrased differently.
    */
  val TieBreakRule: String =
    "among equal-length shortest paths the returned path is the lexicographically smallest " +
      "sequence of node ids; implemented as the minimum encoded-path string per (query, node) at " +
      "each BFS depth, a min over a set and therefore independent of partition count and " +
      "iteration order; shorter paths always win and the tie-break only orders equal-length paths"

  /** The path encoder's separator. No researcher id may contain it. */
  val PathSeparator: String = "\u0000"

  /** Run the bounded multi-query BFS.
    *
    * @param adjacency
    *   the scope's directed adjacency: two rows per undirected edge, `(fromId, toId)`
    * @param liveQueries
    *   `(queryKey, sourceId, targetId)`, one row per query still needing an answer — distinct,
    *   non-ambiguous endpoints that both occur in the scope's population
    * @param partitionCount
    *   the width every frontier is coalesced to, so the per-depth shuffle width is configured
    *   rather than inherited
    * @param maxSearchDepth
    *   the hop bound. Reaching it with queries still live ends the plan and reports those queries
    *   as cut off
    * @param checkpointDirectory
    *   the lineage-truncation directory of this plan. Required, and expected under a build output
    *   root: a checkpoint is what keeps the plan's memory bounded at one frontier plus the reached
    *   set
    */
  def plan(
      adjacency: DataFrame,
      liveQueries: DataFrame,
      partitionCount: Int,
      maxSearchDepth: Int,
      checkpointDirectory: String
  ): SearchPlanResult = {
    require(partitionCount > 0, "path partition count must be positive")
    require(maxSearchDepth > 0, "path search depth bound must be positive")
    require(
      checkpointDirectory != null && checkpointDirectory.trim.nonEmpty,
      "a path search must checkpoint into a non-blank directory under a build output root"
    )

    val session = liveQueries.sparkSession
    session.sparkContext.setCheckpointDir(checkpointDirectory)

    val adjacencyPairs = adjacency
      .select(col("fromId").as("fromId"), col("toId").as("toId"))
      .persist(StorageLevel.MEMORY_AND_DISK)

    val live = liveQueries
      .select(col("queryKey"), col("sourceId"), col("targetId"))
      .persist(StorageLevel.MEMORY_AND_DISK)
    val queriesSearched = live.count()

    var frontier: DataFrame = live
      .select(
        col("queryKey"),
        col("sourceId").as("nodeId"),
        lit(0).as("depth"),
        col("sourceId").as("encodedPath")
      )
      .coalesce(partitionCount)
      .checkpoint(eager = true)

    var reached: DataFrame = frontier
      .select(col("queryKey"), col("nodeId"), col("depth"), col("encodedPath"))
      .checkpoint(eager = true)

    var liveKeys: DataFrame = live
      .select(col("queryKey"), col("targetId"))
      .checkpoint(eager = true)

    var depthsExecuted = 0
    var running = true
    // `true` when the loop ended because the depth bound fired with at least one query still live.
    // Exhaustion is **not** tracked here: a query is exhausted when a round produces no candidate
    // for it, which is a per-query property and is recorded by dropping that key from `liveKeys`
    // below. A query can therefore never be reported cut off merely because a *neighbouring* query
    // in the same batch produced candidates.
    var budgetEnded = false

    while (running) {
      // Bind this round's frontier and live set before building on them. Without this, every rule
      // below that names `frontier` would be re-planned against the *new* value assigned at the end
      // of the round, depth 0 would keep re-expanding, and the frontier would never advance.
      val current: DataFrame = frontier
      // The live set is materialised once per round, for the same reason as the frontier: every
      // rule below that names it (the candidate join, and the per-query exhaustion anti-join) must
      // read **this** round's live set, not the value `liveKeys` receives at the end of the round.
      // Without the `checkpoint` the frame is a lazy plan over the mutable variable and silently
      // re-reads the post-round live set — which made an exhausted query look like it had produced
      // a candidate and left it live into the cut-off set (the round-4 B-2 defect).
      val currentLive: DataFrame = liveKeys
        .withColumnRenamed("queryKey", "liveQueryKey")
        .withColumnRenamed("targetId", "liveTargetId")
        .checkpoint(eager = true)
      val candidates = current
        .join(currentLive, col("queryKey") === col("liveQueryKey"))
        .join(
          adjacencyPairs
            .withColumnRenamed("fromId", "adjacencyFromId")
            .withColumnRenamed("toId", "adjacencyToId"),
          col("nodeId") === col("adjacencyFromId")
        )
        .select(
          col("queryKey").as("queryKey"),
          col("adjacencyToId").as("nodeId"),
          (col("depth") + lit(1)).as("depth"),
          concat(col("encodedPath"), lit(PathSeparator), col("adjacencyToId")).as("encodedPath")
        )
        // A node reached earlier by this query is not reached again: a path through it would not be
        // shorter, and its prefix is already the smallest path to it.
        .join(
          reached.select(col("queryKey").as("seenQueryKey"), col("nodeId").as("seenNodeId")),
          col("queryKey") === col("seenQueryKey") && col("nodeId") === col("seenNodeId"),
          "left_anti"
        )
        .groupBy(col("queryKey"), col("nodeId"), col("depth"))
        .agg(min(col("encodedPath")).as("encodedPath"))

      depthsExecuted += 1
      val next = candidates
        .coalesce(partitionCount)
        .checkpoint(eager = true)
      val nextCount = next.count()

      if (nextCount == 0L) {
        // No live query produced a candidate at this depth, so every live query has exhausted its
        // component: each is provably unreachable, not cut off, and none stays live. The frontier
        // that produced them is kept, because it was the last depth actually reached.
        frontier = current
        liveKeys = liveKeys
          .filter(lit(false))
          .checkpoint(eager = true)
        running = false
      } else {
        // Exhaustion is a **per-query** property. `nextCount` is non-zero when *any* query in the
        // batch produced a candidate, so a neighbouring query's expansion says nothing about this
        // one. A live key with no candidate at this depth has explored its whole component: it is
        // dropped from the live set and recorded as exhausted. What survives is
        // (live, did not find its target) minus (produced a candidate) — precisely the queries
        // that are still looking *and* still have an unexpanded frontier.
        val produced = next
          .select(col("queryKey").as("producedQueryKey"))
          .distinct()
          .persist(StorageLevel.MEMORY_AND_DISK)
        val justReached = next
          .select(col("queryKey").as("hitQueryKey"), col("nodeId").as("hitNodeId"))
        val stillLive = currentLive
          .join(
            justReached,
            col("liveQueryKey") === col("hitQueryKey") && col("liveTargetId") === col("hitNodeId"),
            "left_anti"
          )
          .join(
            produced,
            col("liveQueryKey") === col("producedQueryKey"),
            "left_semi"
          )
          .select(
            col("liveQueryKey").as("queryKey"),
            col("liveTargetId").as("targetId")
          )
          .checkpoint(eager = true)
        // Bind the count before `produced` is released; a later `count()` would re-plan the frame.
        val liveRemaining = stillLive.count()
        release(produced)

        if (depthsExecuted >= maxSearchDepth && liveRemaining > 0L) {
          // The bound fired with queries still looking and still able to expand: those are cut
          // off. A query that found its target or ran out of frontier in this same round is not.
          budgetEnded = true
        }

        val previousReached = reached
        val previousFrontier = frontier
        val previousLive = liveKeys

        reached = previousReached
          .union(next)
          .coalesce(partitionCount)
          .checkpoint(eager = true)
        frontier = next
        liveKeys = stillLive

        // Release the versions this round replaced: the plan's memory is the frames it still
        // needs, never the sum of every round.
        release(previousReached)
        release(previousFrontier)
        release(previousLive)

        if (depthsExecuted >= maxSearchDepth || liveRemaining == 0L) {
          running = false
        }
      }
    }

    // The plan-level measurement: `liveKeys` now holds exactly the queries that were still live
    // **and** still had an unexpanded frontier when the loop exited, so this is cut off by the
    // bound and never by exhaustion. The count is compared with the per-query cut-off set itself,
    // so a divergence between the two frames is caught here rather than only described.
    val queriesCutOff = liveKeys.count()
    val cutOffRows = liveKeys
      .select(col("queryKey").as("cutOffQueryKey"))
      .checkpoint(eager = true)
    val cutOffRowsCount = cutOffRows.count()
    require(
      cutOffRowsCount == queriesCutOff,
      "path search cut-off set disagrees with its own count: " + cutOffRowsCount.toString +
        " rows vs " + queriesCutOff.toString
    )
    // Only a live remainder can be a cut-off. An exhaustion round empties `liveKeys`, and the
    // bound is only taken as a cut-off when the surviving live set is non-empty, so the flag and
    // the set can never disagree; it is asserted, not trusted.
    require(
      budgetEnded == (queriesCutOff > 0L),
      "path search exit is inconsistent: budgetEnded=" + budgetEnded.toString +
        " but cutOffQueries=" + queriesCutOff.toString
    )

    val result = SearchPlanResult(
      reached = reached
        .orderBy(col("queryKey"), col("nodeId"))
        .checkpoint(eager = true),
      depthsExecuted = depthsExecuted,
      queriesSearched = queriesSearched,
      queriesCutOff = queriesCutOff,
      cutOffQueries = cutOffRows
    )

    release(adjacencyPairs)
    release(live)
    result
  }

  /** Decode an encoded path column into its id array, inside the cluster (a `split`, no UDF). */
  def decodePath(column: Column): Column = split(column, PathSeparator)

  /** Drop one cached frame. `unpersist` returns its argument, so it is bound here. */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }
}
