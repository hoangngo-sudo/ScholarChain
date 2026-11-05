package dev.scholarchain.spark.community

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when

import dev.scholarchain.spark.metrics.IdentityScope

/** The result of one label-propagation run in one identity scope.
  *
  * The frame is consumed by [[LabelPropagationBuilder]] inside the cluster and is never collected.
  * It is eagerly checkpointed, so the returned value is materialised and its lineage is truncated
  * when the loop exits rather than growing with the round count.
  *
  * @param labels
  *   one row per node of the scope: `(nodeId, label)`, where `label` is the **propagated**
  *   community label — an internal value, arbitrary up to relabelling. It is never published; see
  *   [[LabelPropagation.IdRelabellingRule]]
  * @param iterations
  *   the number of rounds executed: for a fixed point, the index (1-based) of the confirming round;
  *   for a cycle, the round at which a repeated state was detected. Always `<= maxIterations`
  * @param convergenceKind
  *   [[LabelPropagation.FixedPoint]] or [[LabelPropagation.Cycle]], from the closed set
  *   [[LabelPropagation.convergenceKinds]]
  */
final case class LabelPropagationResult(
    labels: DataFrame,
    iterations: Int,
    convergenceKind: String
)

/** Distributed label propagation over the researcher coauthorship graph, one identity scope at a
  * time.
  *
  * ## Why it is implemented on DataFrames
  *
  * `spark-graphx` and `graphframes` are **separate** Maven artifacts that this build does not
  * declare. Using either would need a new library, a `build.sbt` edit and a dependency-ledger
  * change — all outside this order and forbidden by it. The DataFrames are already the module's
  * substrate, and label propagation is a sequence of joins and `groupBy` aggregations, so no
  * library is needed.
  *
  * ## The update rule, exactly
  *
  * The algorithm is **synchronous**: every node updates from the previous round's labels, so a
  * round is a pure function of the previous round's frame and the shuffle cannot change the result.
  * One round is:
  *
  * {{{
  * for each node v of the scope:
  *   own         = label(v)
  *   support(l)  = #{ u : {v,u} is an in-scope undirected edge and label(u) = l }   // distinct u
  *   candidate   = own, plus one extra vote for own per distinct neighbour carrying it
  *   if v has at least one in-scope neighbour:
  *       label'(v) = the label with the largest candidate support   // tie: smallest label id
  *   else
  *       label'(v) = own                                           // no neighbour: keep the seed
  * }}}
  *
  * The extra vote for `own` is the classical label-propagation self-count "`own` counts once, plus
  * once more per neighbour that also carries it", written so that it never double-counts: `own`'s
  * score is `1 + #{distinct neighbours carrying own}`, and every other label's score is its
  * neighbour count. Support is per **distinct neighbour** (a pair observed through several works
  * supports once), and it is computed over the **previous** round's labels only.
  *
  * The self-count is not a stylistic choice. A rule that ignores the node's own label makes a node
  * prefer *any* neighbour label to staying where it is, because its own community has no score at
  * all; that rule oscillates on a single edge between two equal groups and never reaches a fixed
  * point. The self-count gives the current community exactly the weight the classical algorithm
  * gives it, and that is what lets a partition settle.
  *
  * ## The deterministic tie-break (a total rule)
  *
  * **When the largest candidate supports are tied, the lexicographically smallest label id (binary
  * string order) wins.** It is implemented as a `min` over exactly the labels that reach the
  * maximum, so it is a total order on the closed set of labels and does not depend on which tie the
  * aggregation happened to return, on the partition count or on the shuffle width. Ties are
  * frequent on this graph — a node with two neighbours in two singleton communities always ties —
  * so the suite exercises the rule rather than only asserting it.
  *
  * ## Seeding
  *
  * The run is seeded: `label(v) = v` for every node of the scope. This is why
  * [[CommunityConfig.seed]] is recorded on every row even though this rule draws **no** random
  * number: the recorded seed states that the only initial labelling is the node's own id. Every
  * label present at round `k` is a node id of the scope (round 0) or a label of round `k - 1`, so
  * no label is invented and no community can contain a node reached except through in-scope
  * coauthorship edges.
  *
  * ## Convergence is measured, and it is a fixed point *or* a detected cycle
  *
  * Label propagation does not always reach a fixed point. Two equal groups joined by a single edge
  * (the textbook example) and a path of even length both oscillate, because the rule is symmetric
  * and there is no state that satisfies it. Hiding that would mean returning an assignment without
  * saying what it is, so the rule is stated as follows and **both outcomes are measured**:
  *
  *   1. The loop runs while the state changes. It stops when a round changes **no** label — the
  *      fixed point — or when the state **repeats** a state seen earlier in this run — a cycle. The
  *      round count at which that happened is the `iterations` counter, and `convergenceKind` says
  *      which of the two it was.
  *   1. On a fixed point the returned frame is that fixed point.
  *   1. On a cycle the returned frame is one member of the cycle, chosen deterministically: the
  *      **lexicographically smallest of the states in the detected cycle**, compared as the sorted
  *      `(nodeId, label)` sequence. Every state of the cycle satisfies the same update rule, so the
  *      choice states which member is published rather than pretending one is the answer.
  *   1. [[CommunityConfig.maxIterations]] is an explicit safety bound. Reaching it without a fixed
  *      point or a detected cycle throws: that outcome means the history buffer is too small for
  *      the graph, and the job must not publish a state whose relationship to the rule is unknown.
  *
  * The cycle history is bounded by [[CommunityConfig.maxIterations]] states, each one round's label
  * frame, and every recorded state is eagerly checkpointed so the history is a set of materialised
  * frames rather than a growing plan (this is one of the per-node collections disclosed in the S6
  * report under obligation C2: it is bounded by the iteration bound, not by the graph).
  *
  * ## There is no canonical partition; ids are reproducible only by relabelling
  *
  * Label propagation has **no canonical partition**: at a fixed input it yields *a* valid community
  * structure, not *the* one, and the raw label values are internal and arbitrary up to relabelling.
  * Two things are stated and done about that:
  *
  *   1. The update rule, the tie-break, the node population and the edge set are all fixed, so for
  *      a fixed input and configuration the **assignment is reproducible**: the same nodes end in
  *      the same groups on every run and at every partition count, including on the cycle path,
  *      where the published member is chosen by a total order over states. The suite proves this
  *      with two partition counts.
  *   1. The raw labels are never published. [[IdRelabellingRule]] maps each internal label to the
  *      sortable text of its community's smallest member id — a function of the member set, not of
  *      the label — so the same groups receive the same ids on every run.
  *
  * What this **cannot** do is make the partition itself unique or canonical. A consumer that needs
  * "the" community of a node must treat it as one partition produced under a stated rule, and any
  * across-run comparison must use the published ids, not the internal labels.
  *
  * ## Distribution and memory
  *
  * Every step is a Spark transformation or aggregation. The only driver reads inside this object
  * are `count()` actions; no node, edge, membership or community set is collected. Every frame the
  * loop builds is eagerly checkpointed under the caller's configured checkpoint directory (set by
  * [[LabelPropagationBuilder]] before this object is called), and each round releases the frames it
  * replaces.
  *
  * **Memory is bounded by the configuration, not by a constant.** Cycle detection must be able to
  * compare the current frame against earlier ones, so the loop retains the label frames it has
  * produced in a `history` buffer: up to `maxIterations - 1` materialised frames, in addition to
  * the current frame and the adjacency. A caller that chooses a large bound must therefore expect
  * that many retained frames, and a caller that runs this inside a larger job (as S7 will, once per
  * bridge build) must budget for it. The bound is a safety stop, not a convergence estimate.
  */
object LabelPropagation {

  /** Convergence kind: a round changed no label. */
  val FixedPoint: String = "fixed-point"

  /** Convergence kind: the state repeated a state already seen, so the run is periodic. */
  val Cycle: String = "cycle"

  /** Every convergence kind, in a fixed order. */
  val convergenceKinds: Vector[String] = Vector(FixedPoint, Cycle)

  /** The update rule, written into counters and reports so it is never paraphrased differently. */
  val UpdateRule: String =
    "synchronous label propagation seeded with label(v) = v; one round gives each node the label " +
      "with the largest candidate support among its distinct in-scope neighbours, where the " +
      "candidate support of v's own label is one plus the number of distinct neighbours carrying " +
      "it (the classical self-count) and every other label's support is its neighbour count; a " +
      "tie is broken by the lexicographically smallest label id; a node with no in-scope neighbour " +
      "keeps its own label"

  /** The tie-break, stated as a total rule. */
  val TieBreakRule: String =
    "when the largest candidate supports are tied, the lexicographically smallest label id " +
      "(binary string order) wins; implemented as a min over exactly the tied labels, a total " +
      "order independent of aggregation, partition count and shuffle width"

  /** The relabelling rule that makes published community ids reproducible. */
  val IdRelabellingRule: String =
    "published communityId = the sortable text of the smallest member researcherId of the " +
      "community, a function of the member set and not of the internal label; the internal label " +
      "is never published, and the partition itself is not canonical"

  /** The convergence rule, written next to the `iterations` and `convergenceKind` counters. */
  val ConvergenceRule: String =
    "the loop ends on the first round that changes no label (fixed-point) or the first round " +
      "whose state repeats a recorded state (cycle); on a cycle the published state is the " +
      "lexicographically smallest state of the detected cycle, compared as the sorted " +
      "(nodeId, label) sequence; reaching maxIterations without either throws"

  /** The scope's edge filter.
    *
    * Defined once and used by the build, the invariants and the cross-edge count, so the three
    * cannot disagree about which edges belong to a scope. The resolved-only scope keeps an edge
    * only when **both** endpoint statuses are `resolved`; the including-provisional scope keeps
    * every edge. Endpoint statuses are used rather than the `identityProvenance` label because the
    * scope is a statement about nodes, and the invariants separately check that the label agrees.
    */
  def inScopeEdgeFilter(scope: String): Column = {
    CommunityScope.require(scope)
    if (scope == IdentityScope.ResolvedOnly) {
      col("researcherAStatus") === lit("resolved") &&
      col("researcherBStatus") === lit("resolved")
    } else {
      lit(true)
    }
  }

  /** Propagate labels over one scope's node and adjacency frames.
    *
    * The checkpoint directory must already be set on the session, because the caller owns it and
    * must be able to label it per scope.
    *
    * **Frame lifetime.** The only frames ever eagerly checkpointed are the current label frame, the
    * round's intermediates, and the bounded state history. Every round releases the frames it
    * replaced, and the history is fully released before the method returns.
    *
    * @param nodes
    *   one row per node of the scope: `(nodeId, identityStatus)`; persisted by the caller
    * @param adjacency
    *   the scope's undirected edge set as **two directed rows per distinct edge**,
    *   `(nodeId, neighbour)`; persisted by the caller, and never itself relabelled
    * @param maxIterations
    *   the explicit safety bound; must be positive. It is also the size bound of the state history
    * @param scope
    *   the scope name, used in error messages only
    * @throws IllegalArgumentException
    *   when the bound is not positive or a required column is missing
    * @throws IllegalStateException
    *   when the bound fires without a fixed point or a detected cycle, or when a label frame loses
    *   or gains a node
    */
  def propagate(
      nodes: DataFrame,
      adjacency: DataFrame,
      maxIterations: Int,
      scope: String
  ): LabelPropagationResult = {
    CommunityScope.require(scope)
    if (maxIterations <= 0) {
      throw new IllegalArgumentException(
        "label propagation needs a positive iteration bound, found " + maxIterations.toString
      )
    }
    require(nodes.columns.contains("nodeId"), "label propagation needs a nodeId column in nodes")
    require(
      adjacency.columns.contains("nodeId") && adjacency.columns.contains("neighbour"),
      "label propagation needs nodeId and neighbour columns in the adjacency"
    )

    val nodeCount = nodes.count()

    // The seed. No random number is drawn: v's label is v's own id, which is what makes the
    // assignment reproducible from the input alone.
    var labels: DataFrame = checkpointed(
      nodes.select(col("nodeId").as("nodeId"), col("nodeId").as("label"))
    )

    // The states already visited, one checkpointed frame each, bounded by the iteration bound and
    // released before this method returns. A state is one whole label frame, never a per-node
    // collection.
    //
    // **Cost.** The cycle search walks the visited states from the most recent backwards and stops
    // at the first match, so a run that settles immediately compares once and a run that cycles
    // compares only within the cycle it entered. Comparing the new state against *every* recorded
    // state, from oldest to newest, made each round replay the whole history and turned the loop
    // into an unbounded quadratic scan — measured as a hung suite while the check bound was 1000.
    val history: scala.collection.mutable.ArrayBuffer[DataFrame] =
      scala.collection.mutable.ArrayBuffer.empty
    var iterations = 0
    var kind: String = ""

    while (kind.isEmpty && iterations < maxIterations) {
      val previous: DataFrame = labels
      val next: DataFrame = oneRound(previous, adjacency)
      val changed = next.filter(col("changed")).count()
      val newLabels: DataFrame = checkpointed(next.select(col("nodeId"), col("label")))
      iterations += 1

      if (changed == 0L) {
        kind = FixedPoint
        release(next)
        labels = newLabels
      } else {
        val repeatedAt = lastMatchingIndex(history, newLabels)
        if (repeatedAt >= 0) {
          // The run is periodic. The published state is the lexicographically smallest state of the
          // cycle, chosen by comparing whole frames inside the cluster, so the choice does not
          // depend on where in the cycle the repetition was detected.
          val cycleStates = history.drop(repeatedAt).toVector :+ newLabels
          release(newLabels)
          labels = smallestState(cycleStates)
          kind = Cycle
        } else {
          history += previous
          labels = newLabels
        }
        release(next)
      }
    }

    if (kind.isEmpty) {
      throw new IllegalStateException(
        "label propagation did not reach a fixed point or a detected cycle in scope " + scope +
          " within " + maxIterations.toString + " rounds. " + ConvergenceRule
      )
    }

    val labelCount = labels.count()
    if (labelCount != nodeCount) {
      throw new IllegalStateException(
        "label propagation in scope " + scope + " produced " + labelCount.toString +
          " label row(s) for " + nodeCount.toString + " node(s)"
      )
    }

    history.foreach(release)
    history.clear()

    LabelPropagationResult(labels = labels, iterations = iterations, convergenceKind = kind)
  }

  /** One synchronous round of the update rule, producing `(nodeId, previousLabel, label, changed)`.
    *
    * For every node: one vote for its own label, plus one vote for each **distinct** neighbour
    * carrying that label, and one vote for each distinct neighbour's label. The candidate with the
    * largest support wins; a tie is broken by the smallest label id. A node with no in-scope
    * neighbour has only its own candidate and keeps its label.
    *
    * The own vote is a separate one-row-per-node frame unioned into the neighbour counts before the
    * final aggregation, so the self-count cannot be duplicated by a join.
    */
  private def oneRound(previous: DataFrame, adjacency: DataFrame): DataFrame = {
    val neighbourCandidates: DataFrame = adjacency
      .join(previous, adjacency.col("neighbour") === previous.col("nodeId"), "inner")
      .select(
        adjacency.col("nodeId").as("nodeId"),
        previous.col("label").as("candidateLabel"),
        lit(1L).as("votes")
      )
      .groupBy(col("nodeId"), col("candidateLabel"))
      .agg(sum(col("votes")).as("votes"))

    val ownCandidates: DataFrame = previous
      .select(col("nodeId"), col("label").as("candidateLabel"), lit(1L).as("votes"))

    val candidates: DataFrame = neighbourCandidates
      .union(ownCandidates)
      .groupBy(col("nodeId"), col("candidateLabel"))
      .agg(sum(col("votes")).as("candidateVotes"))

    val maximum: DataFrame = candidates
      .groupBy(col("nodeId"))
      .agg(max(col("candidateVotes")).as("bestVotes"))

    // The tie-break: the smallest label id among exactly the labels that reach the maximum.
    val chosen: DataFrame = candidates
      .join(maximum, Seq("nodeId"), "inner")
      .filter(col("candidateVotes") === col("bestVotes"))
      .groupBy(col("nodeId"))
      .agg(min(col("candidateLabel")).as("chosenLabel"))

    previous
      .select(col("nodeId").as("roundNode"), col("label").as("previousLabel"))
      .join(chosen, col("roundNode") === chosen.col("nodeId"), "left")
      .select(
        col("roundNode").as("nodeId"),
        col("previousLabel"),
        when(col("chosenLabel").isNull, col("previousLabel"))
          .otherwise(col("chosenLabel"))
          .as("label")
      )
      .withColumn("changed", col("label") =!= col("previousLabel"))
  }

  /** The index of the most recent recorded state equal to `candidate`, or `-1` when none matches.
    *
    * The search runs from the newest state backwards and stops at the first match, so it compares
    * against at most one state when the run settles immediately, and only within the cycle when the
    * run is periodic. Each comparison is one distributed join and one `count()`; no node set
    * reaches the driver.
    */
  private def lastMatchingIndex(
      history: scala.collection.mutable.ArrayBuffer[DataFrame],
      candidate: DataFrame
  ): Int = {
    var index = history.length - 1
    var found = -1
    while (index >= 0 && found < 0) {
      if (sameAssignment(history(index), candidate)) {
        found = index
      }
      index -= 1
    }
    found
  }

  /** True when two label frames carry the same `(nodeId, label)` assignment, compared **inside the
    * cluster**: the frames are full-outer-joined on `nodeId` and the number of disagreeing or
    * unmatched rows is read as one `count()`.
    */
  private def sameAssignment(left: DataFrame, right: DataFrame): Boolean = {
    val disagreeing = left
      .select(col("nodeId").as("leftNode"), col("label").as("leftLabel"))
      .join(
        right.select(col("nodeId").as("rightNode"), col("label").as("rightLabel")),
        col("leftNode") === col("rightNode"),
        "full_outer"
      )
      .filter(
        col("leftLabel").isNull ||
          col("rightLabel").isNull ||
          col("leftLabel") =!= col("rightLabel")
      )
      .count()
    disagreeing == 0L
  }

  /** The lexicographically smallest state of a cycle.
    *
    * States are compared node by node in `nodeId` order, and at the first node whose labels differ
    * the state with the smaller label wins. The reduction is over **state handles**, whose count is
    * bounded by [[CommunityConfig.maxIterations]]; every comparison itself is one distributed join
    * and one bounded `take(1)`, so no node set ever reaches the driver.
    */
  private def smallestState(states: Vector[DataFrame]): DataFrame =
    states.reduceLeft { (left, right) =>
      if (firstDifferencePrefersLeft(left, right)) left else right
    }

  /** True when `left` is strictly smaller than `right` at the first `nodeId` where they differ. */
  private def firstDifferencePrefersLeft(left: DataFrame, right: DataFrame): Boolean = {
    val differences = left
      .select(col("nodeId").as("diffNode"), col("label").as("leftLabel"))
      .join(
        right.select(col("nodeId").as("rightNode"), col("label").as("rightLabel")),
        col("diffNode") === col("rightNode"),
        "inner"
      )
      .filter(col("leftLabel") =!= col("rightLabel"))
      .orderBy(col("diffNode"))
      .take(1)
    if (differences.isEmpty) false
    else differences.head.getString(1) < differences.head.getString(2)
  }

  /** Release one frame; `unpersist` returns the frame, so the result is bound rather than discarded
    * in statement position where it would be dropped.
    */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }

  /** Eager checkpoint, so the frame stands on its own and its lineage does not grow per round. */
  private def checkpointed(frame: DataFrame): DataFrame = frame.checkpoint(eager = true)
}
