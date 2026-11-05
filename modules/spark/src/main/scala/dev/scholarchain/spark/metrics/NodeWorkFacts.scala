package dev.scholarchain.spark.metrics

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.explode
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.LongType
import org.apache.spark.sql.types.StringType

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus

/** The single derivation of "which researcher node authored which in-window work".
  *
  * `P_r`, `M_r` and the work ids behind `M_r` cannot be read from the coauthorship edge table: a
  * single-author work has no edge, and an edge does not say which works support it beyond a bounded
  * evidence list. They need the authorship facts per **node**, so this object maps each `AUTHORED`
  * row to its endpoint exactly as [[dev.scholarchain.spark.graph.CoauthorshipGraphBuilder]] does:
  *
  *   1. `authorKind = RESEARCHER` → `authorId`, the Phase 5 identity id;
  *   2. `authorKind = UNRESOLVED_MENTION` and S1 created a `provisional` node for that mention →
  *      that node's id (read from `memberMentionIds`, never re-derived here);
  *   3. otherwise no endpoint, and the fact is counted, never silently dropped.
  *
  * **One definition, checked against the other one.** This mapping is written once, here, and both
  * the metrics builder and the invariant checks call it. It is *not* trusted on its own: the
  * per-row identity `T_r = W_r` (total coauthor occurrences from this work frame equals weighted
  * degree from the coauthorship edge table) is enforced by the metrics job, so a divergence between
  * this mapping and the one S2 applies would fail the build on any input where it changed a count.
  *
  * Only **in-window** facts are returned: the work must have a work node with a year inside the
  * window. A fact whose work has no node, or whose work has no year, cannot be placed in a window
  * and is counted in [[Derived]] rather than guessed.
  */
object NodeWorkFacts {

  /** The derived facts plus the residue that did not become a fact.
    *
    * @param facts
    *   distinct `(researcherId, identityStatus, workId)` rows inside the window; `identityStatus`
    *   is the node table's status, joined in, not a re-derivation
    * @param authoredFactsWithoutEndpointNode
    *   `AUTHORED` rows with no endpoint node at all: an unresolved mention that no conflicted
    *   cluster named. They are mention rows, never person facts
    * @param authoredFactsWithoutWorkNode
    *   `AUTHORED` rows whose `workId` has no work node, so no year and no window
    * @param authoredFactsWithUnknownNode
    *   `AUTHORED` rows whose derived endpoint id is absent from the node table. Must be `0`; a
    *   non-zero value means the endpoint rule and the node table disagree
    */
  final case class Derived(
      facts: DataFrame,
      authoredFactsWithoutEndpointNode: Long,
      authoredFactsWithoutWorkNode: Long,
      authoredFactsWithUnknownNode: Long
  )

  /** Derive the in-window node/work facts of one window from the canonical tables. */
  def derive(session: SparkSession, tables: CanonicalTables, window: GraphWindow): Derived = {
    // S1 owns the provisional id derivation. Reading it from the node table keeps a single owner;
    // `explode` keeps the mapping right if a node ever names more than one member mention.
    val provisionalNodes: DataFrame = tables.provisionalResearchers
      .select(
        explode(col("memberMentionIds")).as("provisionalMentionId"),
        col("identityId").as("provisionalNodeId")
      )

    val endpoints: DataFrame = tables.authoredEdges
      .select(
        col("mentionId"),
        col("authorKind"),
        col("authorId"),
        col("workId")
      )
      .join(provisionalNodes, col("mentionId") === col("provisionalMentionId"), "left")
      .withColumn(
        "researcherId",
        when(col("authorKind") === lit(AuthorKind.Researcher), col("authorId"))
          .when(col("provisionalNodeId").isNotNull, col("provisionalNodeId"))
          .otherwise(lit(null).cast(StringType))
      )

    val withoutEndpoint = endpoints.filter(col("researcherId").isNull).count()

    val nodes: DataFrame = tables.researcherNodes
      .select(
        col("identityId").as("nodeId"),
        col("identityStatus").as("nodeStatus")
      )

    val withNode: DataFrame = endpoints
      .filter(col("researcherId").isNotNull)
      .join(nodes, col("researcherId") === col("nodeId"), "left")

    val withUnknownNode =
      withNode.filter(col("nodeId").isNull && col("researcherId").isNotNull).count()

    val works: DataFrame = tables.works
      .select(col("workId").as("knownWorkId"), col("year").as("workYear"))

    val withWork: DataFrame = withNode.join(
      works,
      col("workId") === col("knownWorkId"),
      "left"
    )
    val withoutWork = withWork.filter(col("knownWorkId").isNull).count()

    val facts: DataFrame = withWork
      .filter(
        col("knownWorkId").isNotNull && col("nodeId").isNotNull && col("workYear").isNotNull &&
          col("workYear") >= lit(window.startYear) && col("workYear") <= lit(window.endYear)
      )
      .select(
        col("researcherId"),
        col("nodeStatus").as("identityStatus"),
        col("workId")
      )
      .distinct()

    Derived(
      facts = facts,
      authoredFactsWithoutEndpointNode = withoutEndpoint,
      authoredFactsWithoutWorkNode = withoutWork,
      authoredFactsWithUnknownNode = withUnknownNode
    )
  }

  /** The distinct node count per work, overall and resolved-only.
    *
    * `facts` holds one row per `(node, work)`, so `count(*)` is the team size and
    * `sum(identityStatus = resolved)` is the resolved part of it. Both are measured by their own
    * aggregation over the same frame, never derived from one another.
    */
  def workSizes(facts: DataFrame): DataFrame =
    facts
      .groupBy(col("workId"))
      .agg(
        count(lit(1L)).as("nodesAll"),
        sum(
          when(col("identityStatus") === lit(IdentityStatus.Resolved), lit(1L)).otherwise(lit(0L))
        )
          .as("nodesResolved")
      )

  /** One row per `(node, work)` with the scope coauthor counts of that work.
    *
    * `coauthorsAll` is `team size − 1`; `coauthorsResolvedOnly` is `resolved team size − 1` for a
    * resolved node and `null` for a provisional one, because a provisional node has no
    * resolved-only value at all ([[IdentityScope]]).
    */
  def perNodeWork(facts: DataFrame): DataFrame =
    facts
      .join(workSizes(facts), Seq("workId"))
      .withColumn("coauthorsAll", col("nodesAll") - lit(1L))
      .withColumn(
        "coauthorsResolvedOnly",
        when(
          col("identityStatus") === lit(IdentityStatus.Resolved),
          col("nodesResolved") - lit(1L)
        ).otherwise(lit(null).cast(LongType))
      )
}
