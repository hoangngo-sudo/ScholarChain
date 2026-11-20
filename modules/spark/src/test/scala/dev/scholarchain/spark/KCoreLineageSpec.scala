package dev.scholarchain.spark

import java.io.File

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.catalyst.plans.logical.LogicalPlan

import dev.scholarchain.spark.core.KCoreConfig
import dev.scholarchain.spark.core.KCoreScopes
import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.support.SparkSuite
import dev.scholarchain.spark.support.SparkTestSession

/** Regression specification: the k-core output frames do not carry the peeling history.
  *
  * ## The defect
  *
  * Phase 15 run `p15-dblp10500-002`, attempt 4 (10.5k DBLP works, `-Xmx16g`, idle host) ran out of
  * heap in `QueryExecution.explainString` during a `count()` after the k-core peeling. `nodeShells`
  * was a cached frame over the union of **every** peeling pass's frame (42 per scope on that
  * slice), each holding two joins over the persisted edge frame. Every later action over
  * `nodeShells` (the invariant pass alone runs about twenty) made Spark render that whole history
  * as plan text.
  *
  * ## What is asserted
  *
  * A path of `n` nodes peels two end nodes per pass, so its pass count grows with `n`. The analysed
  * logical plans of `nodeShells` and `coreSummaries` must be the **same size** for a 4-node and a
  * 20-node path, and small in absolute terms. The core numbers are checked by hand: every node of a
  * path has core number 1, so cutting the lineage changes no value.
  */
class KCoreLineageSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(600, scala.concurrent.duration.SECONDS)

  /** An upper bound on the plan size of the outputs: a few projections, a join and an aggregate
    * over the checkpointed core assignment. Before the fix a 20-node path gave 1155 nodes for
    * `nodeShells` alone.
    */
  private val BoundedPlanNodes: Long = 100L

  private def config: KCoreConfig =
    KCoreConfig(
      window = CoauthorshipFixture.CommunityWindow,
      partitionCount = 2,
      maxIterations = 64,
      checkpointDirectory =
        new File(SparkTestSession.targetRoot, "k-core-lineage-checkpoints").getAbsolutePath,
      coverage = CoauthorshipFixture.CommunityJobConfig.coverage
    )

  private def nodeId(index: Int): String = f"p$index%02d"

  private def path(length: Int): (DataFrame, DataFrame) = {
    val s = session
    import s.implicits._
    val ids = (0 until length).map(nodeId)
    val nodes = ids.map(id => (id, IdentityStatus.Resolved)).toDF("researcherId", "identityStatus")
    val edges = ids.zip(ids.tail).toDF("researcherA", "researcherB")
    (nodes, edges)
  }

  private def planNodes(plan: LogicalPlan): Long = 1L + plan.children.map(planNodes).sum

  private final case class Measured(
      shellPlan: Long,
      summaryPlan: Long,
      iterations: Int,
      cores: Map[String, Long]
  )

  private def measure(length: Int): Measured = {
    val (nodes, edges) = path(length)
    val scoped = KCoreScopes.peelForTest(session, nodes, edges, config, IdentityScope.ResolvedOnly)
    // Bounded read: the fixture has at most twenty rows.
    val cores = scoped.nodeShells
      .select("researcherId", "coreNumber")
      .take(64)
      .map(row => row.getString(0) -> row.getLong(1))
      .toMap
    Measured(
      shellPlan = planNodes(scoped.nodeShells.queryExecution.analyzed),
      summaryPlan = planNodes(scoped.coreSummaries.queryExecution.analyzed),
      iterations = scoped.iterations,
      cores = cores
    )
  }

  test("every node of a path has core number 1") {
    val measured = measure(20)
    assertEquals(measured.cores.size, 20)
    assertEquals(measured.cores.values.toSet, Set(1L))
  }

  test("the k-core output plans do not grow with the number of peeling passes") {
    val short = measure(4)
    val long = measure(20)
    assert(
      long.shellPlan <= BoundedPlanNodes,
      s"nodeShells of a 20-node path has a plan of ${long.shellPlan} nodes; the peeling " +
        "history was not cut"
    )
    assert(
      long.summaryPlan <= BoundedPlanNodes,
      s"coreSummaries of a 20-node path has a plan of ${long.summaryPlan} nodes"
    )
    assertEquals(long.shellPlan, short.shellPlan, "nodeShells plan grew with the path length")
    assertEquals(long.summaryPlan, short.summaryPlan, "coreSummaries plan grew with the path")
  }
}
