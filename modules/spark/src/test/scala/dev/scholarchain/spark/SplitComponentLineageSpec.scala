package dev.scholarchain.spark

import java.io.File

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.catalyst.plans.logical.LogicalPlan

import dev.scholarchain.spark.community.LabelPropagationBuilder
import dev.scholarchain.spark.support.SparkSuite
import dev.scholarchain.spark.support.SparkTestSession

/** Regression specification for the split-component labelling inside the community build.
  *
  * ## The defect
  *
  * Phase 15 run `p15-dblp10500-002` (10.5k DBLP works, `-Xmx16g`) died with
  * `OutOfMemoryError: Java heap space` inside `CachedRDDBuilder.toString`. The min-label loop of
  * `LabelPropagationBuilder.countSplitComponents` persisted each round on top of the previous
  * round's frame, which it reads twice (own label and neighbour join). Lineage was never cut, so
  * the plan tree doubled every round and Spark's string description of the nested cached plans grew
  * as `2^rounds`.
  *
  * ## What is asserted
  *
  * A path graph needs one round per hop, so its round count is set by its length. The logical plan
  * of the final label frame must be the **same size** for a 3-node path and a 12-node path, and
  * small in absolute terms: the plan does not grow with the round count. The labels themselves are
  * checked by hand — every node of a connected path carries the smallest id — so cutting the
  * lineage changes no value.
  *
  * Before the fix the 12-node plan has thousands of nodes (`~2^12` times a constant); after it, the
  * frame is a checkpointed leaf.
  */
class SplitComponentLineageSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  /** An upper bound on the plan size of a checkpointed frame with a projection on top. */
  private val BoundedPlanNodes: Int = 10

  override def beforeAll(): Unit = {
    super.beforeAll()
    val dir = new File(SparkTestSession.targetRoot, "split-component-lineage-checkpoints")
    session.sparkContext.setCheckpointDir(dir.getAbsolutePath)
  }

  private def nodeId(index: Int): String = f"n$index%02d"

  /** A path `n00 - n01 - ... - n(length-1)`: the adjacency in both directions and one membership
    * row per node, each node its own community.
    */
  private def path(length: Int): (DataFrame, DataFrame) = {
    val s = session
    import s.implicits._
    val ids = (0 until length).map(nodeId)
    val pairs = ids.zip(ids.tail)
    val adjacency = (pairs ++ pairs.map(_.swap)).toDF("nodeId", "neighbour")
    val membership = ids.map(id => (id, id)).toDF("researcherId", "communityId")
    (adjacency, membership)
  }

  private def planNodes(plan: LogicalPlan): Long = 1L + plan.children.map(planNodes).sum

  private def label(length: Int): (Long, Int, Map[String, String]) = {
    val (adjacency, membership) = path(length)
    val labelling = LabelPropagationBuilder.splitComponentLabels(adjacency, membership)
    val size = planNodes(labelling.labels.queryExecution.analyzed)
    // Bounded read: the fixture has at most twelve rows.
    val rows = labelling.labels
      .take(64)
      .map(row => row.getString(0) -> row.getString(1))
      .toMap
    val _ = labelling.labels.unpersist()
    (size, labelling.rounds, rows)
  }

  test("every node of a connected path carries the smallest id after one round per hop") {
    val (_, rounds, labels) = label(12)
    assertEquals(labels.size, 12)
    assertEquals(labels.values.toSet, Set("n00"))
    // Eleven hops to carry n00 to n11, plus the confirming round that changes nothing.
    assertEquals(rounds, 12)
  }

  test("the label frame's plan does not grow with the round count") {
    val (shortPlan, shortRounds, _) = label(3)
    val (longPlan, longRounds, _) = label(12)
    assert(longRounds > shortRounds, s"rounds: short=$shortRounds long=$longRounds")
    assert(
      longPlan <= BoundedPlanNodes.toLong,
      s"12-node path left a plan of $longPlan nodes after $longRounds rounds; lineage was not cut"
    )
    assertEquals(longPlan, shortPlan, s"plan size grew from $shortPlan to $longPlan nodes")
  }
}
