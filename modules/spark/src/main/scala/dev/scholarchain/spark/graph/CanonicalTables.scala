package dev.scholarchain.spark.graph

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.io.Phase4AuthorMention
import dev.scholarchain.spark.io.Phase4AuthorPaper
import dev.scholarchain.spark.io.Phase4Institution
import dev.scholarchain.spark.io.Phase4Venue
import dev.scholarchain.spark.io.Phase4Work
import dev.scholarchain.spark.io.Phase4ExportReader
import dev.scholarchain.spark.io.Phase5DecisionReader
import dev.scholarchain.spark.io.Phase5IdentityCluster
import dev.scholarchain.spark.io.ReadResult
import dev.scholarchain.spark.model.EntityKind
import dev.scholarchain.spark.model.GraphWindow
import org.apache.spark.sql.SparkSession

/** One counter of the canonicalisation, named and typed so a report cannot mislabel it. */
final case class RejectCount(entity: String, count: Long)

/** Everything the canonicalisation counted, plus the rejects observed per input.
  *
  * The counters are deliberately separate numbers rather than one "coverage" figure: RR3 forbids
  * turning a mixed population into a single percentage, and RR7 forbids conflating Phase 4
  * multiplicity with Phase 5 value disagreement. `conflictedClusterNoClaim` counts clusters, not
  * members, because the cluster is the decision that made no claim, while `provisionalNodesCreated`
  * counts the nodes those clusters caused.
  *
  * The split counters are measured, never subtracted: `unresolvedMentions` and
  * `authoredEdgesUnresolvedAuthor` each count their own predicate, and [[partitionIdentities]]
  * asserts `total = resolved + unresolved` for mentions and for edges, so a mis-classified row
  * cannot hide inside a remainder (review finding MINOR-3).
  *
  * Researcher nodes are counted by identity status and never only in total (identity rule 1a):
  * `resolvedResearcherNodes` and `provisionalNodesCreated` are reported side by side, and
  * `researcherNodes` is the total measured on its own action so it is not a re-labelled sum.
  *
  * @param identityClusters
  *   every Phase 5 `identity-cluster` record read
  * @param conflictedClusterNoClaim
  *   clusters with `conflicted = true`; each claims no identity and is counted here
  *   (`conflicted-cluster-no-claim`)
  * @param duplicateClusterClaims
  *   mentions claimed by more than one non-conflicted cluster; no claim is used for those
  * @param claimedMentions
  *   distinct mentions a non-conflicted cluster claimed
  * @param resolvedResearcherNodes
  *   `resolved` researcher nodes written, one per claiming cluster
  * @param provisionalNodesCreated
  *   `provisional` researcher nodes written, one per member mention of a conflicted cluster
  *   (`provisional-nodes-created`); never a claim of sameness. The rows it counts are
  *   [[CanonicalTables.provisionalResearchers]].
  * @param researcherNodes
  *   every researcher node row written, resolved and provisional together
  * @param provisionalNodesSuppressedByResolvedClaim
  *   conflicted-cluster members that were already resolved by a non-conflicted cluster, so no
  *   provisional node was created for them; one mention never becomes two nodes
  * @param authorMentions
  *   author-mention rows written, resolved or not
  * @param resolvedMentions
  *   mention rows carrying an accepted identity
  * @param unresolvedMentions
  *   mention rows carrying no identity; never dropped, never promoted. Measured by its own
  *   predicate, not as a remainder, and asserted as a partition with `resolvedMentions`
  * @param duplicateAuthorMentionIds
  *   mention ids appearing more than once in the export; would multiply a join
  * @param mentionsWithoutAuthorshipRecord
  *   mentions with no `author-paper` row, so no `AUTHORED` edge
  * @param authoredEdges
  *   `AUTHORED` edges written, one per `author-paper` row whose mention exists
  * @param authoredEdgesResolvedAuthor
  *   edges whose author endpoint is a resolved researcher node
  * @param authoredEdgesUnresolvedAuthor
  *   edges whose author endpoint is the mention itself. R1b deliberately left this table unchanged:
  *   a member of a `conflicted = true` cluster still appears here as an unresolved mention, and
  *   provisional participation happens in the coauthorship graph ([[CoauthorshipGraphBuilder]]),
  *   which maps that mention to the provisional node S1 created for it. Measured by its own
  *   predicate, never as a remainder: `authoredEdges = authoredEdgesResolvedAuthor +
  *   authoredEdgesUnresolvedAuthor`
  * @param authoredEdgesWithoutMention
  *   `author-paper` rows whose mention is missing from the export
  * @param rejectsByEntity
  *   refused lines per input entity, sorted by entity name
  */
final case class CanonicalCounters(
    identityClusters: Long,
    conflictedClusterNoClaim: Long,
    duplicateClusterClaims: Long,
    claimedMentions: Long,
    resolvedResearcherNodes: Long,
    provisionalNodesCreated: Long,
    researcherNodes: Long,
    provisionalNodesSuppressedByResolvedClaim: Long,
    authorMentions: Long,
    resolvedMentions: Long,
    unresolvedMentions: Long,
    duplicateAuthorMentionIds: Long,
    mentionsWithoutAuthorshipRecord: Long,
    authoredEdges: Long,
    authoredEdgesResolvedAuthor: Long,
    authoredEdgesUnresolvedAuthor: Long,
    authoredEdgesWithoutMention: Long,
    works: Long,
    venues: Long,
    institutions: Long,
    topics: Long,
    rejectsByEntity: Vector[RejectCount]
) {

  /** Total refused lines across every input. */
  def rejectedLines: Long = rejectsByEntity.foldLeft(0L)((sum, entry) => sum + entry.count)

  /** The two partition identities, each as `(name, total, parts)`.
    *
    * Both parts of each identity are measured by their own predicate over the same frame, so a
    * disagreement is evidence, not arithmetic: a predicate that is mis-specified, overlapping or
    * gapped leaves a row counted twice or not at all. [[partitionsHold]] can therefore be false.
    */
  def partitionIdentities: Vector[(String, Long, Long)] =
    Vector(
      (
        "author-mentions = resolved + unresolved",
        authorMentions,
        resolvedMentions + unresolvedMentions
      ),
      (
        "authored-edges = resolved-author + unresolved-author",
        authoredEdges,
        authoredEdgesResolvedAuthor + authoredEdgesUnresolvedAuthor
      )
    )

  /** One line per partition identity that does not hold. Empty when every identity holds. */
  def partitionFailures: Vector[String] =
    partitionIdentities.collect {
      case (name, total, parts) if total != parts =>
        name + ": " + total.toString + " != " + parts.toString
    }

  /** True when every partition identity holds on the measured values. */
  def partitionsHold: Boolean = partitionFailures.isEmpty

  /** Fail loudly when a partition identity does not hold.
    *
    * `CanonicalTablesBuilder.build` calls this before it returns, so a mis-classified row can never
    * be quoted by S2 or S3 as a valid counter.
    */
  def requirePartitioned(): Unit =
    if (!partitionsHold) {
      throw new IllegalStateException(
        "canonical counters are not a partition: " + partitionFailures.mkString("; ") +
          " [" + render + "]"
      )
    }

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable.
    *
    * The report aliases used by the Phase 6 work order are the kebab-case forms of these names:
    * `provisionalNodesCreated` is `provisional-nodes-created` and `conflictedClusterNoClaim` is
    * `conflicted-cluster-no-claim`.
    */
  def asMap: Vector[(String, Long)] =
    Vector(
      "authoredEdges" -> authoredEdges,
      "authoredEdgesResolvedAuthor" -> authoredEdgesResolvedAuthor,
      "authoredEdgesUnresolvedAuthor" -> authoredEdgesUnresolvedAuthor,
      "authoredEdgesWithoutMention" -> authoredEdgesWithoutMention,
      "authorMentions" -> authorMentions,
      "claimedMentions" -> claimedMentions,
      "conflictedClusterNoClaim" -> conflictedClusterNoClaim,
      "duplicateAuthorMentionIds" -> duplicateAuthorMentionIds,
      "duplicateClusterClaims" -> duplicateClusterClaims,
      "identityClusters" -> identityClusters,
      "institutions" -> institutions,
      "mentionsWithoutAuthorshipRecord" -> mentionsWithoutAuthorshipRecord,
      "provisionalNodesCreated" -> provisionalNodesCreated,
      "provisionalNodesSuppressedByResolvedClaim" -> provisionalNodesSuppressedByResolvedClaim,
      "rejectedLines" -> rejectedLines,
      "researcherNodes" -> researcherNodes,
      "resolvedResearcherNodes" -> resolvedResearcherNodes,
      "resolvedMentions" -> resolvedMentions,
      "topics" -> topics,
      "unresolvedMentions" -> unresolvedMentions,
      "venues" -> venues,
      "works" -> works
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs, for evidence files. */
  def render: String = asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
}

/** The decoded inputs of a canonicalisation, each read once.
  *
  * There is no topic input and no `researcher` input: the Phase 4 widened export carries no topic
  * entity tree, and Phase 4 researcher rows are not a Phase 6 identity source.
  */
final case class CanonicalInputs(
    authorMentions: ReadResult[Phase4AuthorMention],
    authorPapers: ReadResult[Phase4AuthorPaper],
    works: ReadResult[Phase4Work],
    venues: ReadResult[Phase4Venue],
    institutions: ReadResult[Phase4Institution],
    identityClusters: ReadResult[Phase5IdentityCluster]
) {

  /** Refused lines per input, sorted by entity name. */
  def rejectsByEntity: Vector[RejectCount] =
    Vector(
      RejectCount(authorMentions.entity, authorMentions.rejectCount),
      RejectCount(authorPapers.entity, authorPapers.rejectCount),
      RejectCount(works.entity, works.rejectCount),
      RejectCount(venues.entity, venues.rejectCount),
      RejectCount(institutions.entity, institutions.rejectCount),
      RejectCount(identityClusters.entity, identityClusters.rejectCount)
    ).sortBy(entry => entry.entity)

  /** Release the cached parse of every input. */
  def release(): Unit = {
    authorMentions.release()
    authorPapers.release()
    works.release()
    venues.release()
    institutions.release()
    identityClusters.release()
  }
}

object CanonicalInputs {

  /** Read the canonicalisation inputs from an accepted Phase 4 export and Phase 5 run. */
  def fromExport(
      session: SparkSession,
      phase4ExportRoot: String,
      phase5RunRoot: String
  ): CanonicalInputs = {
    val phase4 = Phase4ExportReader(session, phase4ExportRoot)
    val phase5 = Phase5DecisionReader(session, phase5RunRoot)
    CanonicalInputs(
      authorMentions = phase4.authorMentions,
      authorPapers = phase4.authorPapers,
      works = phase4.works,
      venues = phase4.venues,
      institutions = phase4.institutions,
      identityClusters = phase5.identityClusters
    )
  }
}

/** The canonical table layer every later Phase 6 order reads.
  *
  * Each table is a `DataFrame` created from an explicit `StructType` (see [[CanonicalSchemas]]) and
  * an `RDD[Row]`; nothing is inferred from data, and every row carries the graph window it belongs
  * to. Table names include that window, so two windows can never be written into one directory.
  *
  * Researcher nodes are exposed three ways, and the difference is load-bearing (identity rule 1a):
  *
  *   - [[researcherNodes]] is **the** node table: every resolved and every provisional row, told
  *     apart by `identityStatus`. Exports, validation and every downstream consumer must read this
  *     one. It is what [[frames]] publishes as the `researcher` table.
  *   - [[provisionalResearchers]] is exactly the `identityStatus = provisional` rows: one per
  *     member mention of a `conflicted = true` cluster. A row here is a disputed mention, never a
  *     distinct real-world researcher.
  *   - [[researchers]] is the `identityStatus = resolved` rows only. It is retained under that name
  *     because the committed S2 suite reads it, and it is an alias of [[resolvedResearchers]] so
  *     the narrower meaning is visible at a call site. Use [[researcherNodes]] unless resolved-only
  *     is what you mean.
  */
final case class CanonicalTables(
    window: GraphWindow,
    researchers: DataFrame,
    provisionalResearchers: DataFrame,
    researcherNodes: DataFrame,
    works: DataFrame,
    venues: DataFrame,
    institutions: DataFrame,
    topics: DataFrame,
    mentions: DataFrame,
    authoredEdges: DataFrame,
    counters: CanonicalCounters
) {

  /** The `resolved` slice of [[researcherNodes]], under a name that says so. */
  def resolvedResearchers: DataFrame = researchers

  /** The window-qualified name of one table, for example `work_w1900-2026`. */
  def tableName(kind: String): String = kind + "_" + window.label

  /** Every table with its window-qualified name, in a fixed order.
    *
    * The `researcher` table is [[researcherNodes]], not the resolved-only slice: an export must
    * never be able to omit provisional rows silently.
    */
  def frames: Vector[(String, DataFrame)] =
    Vector(
      EntityKind.Researcher -> researcherNodes,
      EntityKind.Work -> works,
      EntityKind.Venue -> venues,
      EntityKind.Institution -> institutions,
      EntityKind.Topic -> topics,
      EntityKind.AuthorMention -> mentions,
      EntityKind.AuthoredEdge -> authoredEdges
    ).map(entry => (tableName(entry._1), entry._2))
}
