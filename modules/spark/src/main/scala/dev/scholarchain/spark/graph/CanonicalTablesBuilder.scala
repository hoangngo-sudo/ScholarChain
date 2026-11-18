package dev.scholarchain.spark.graph

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.types.StructType

import dev.scholarchain.core.ids.StableId
import dev.scholarchain.spark.io.Phase4AuthorMention
import dev.scholarchain.spark.io.Phase4AuthorPaper
import dev.scholarchain.spark.io.Phase5IdentityCluster
import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.AuthorMention
import dev.scholarchain.spark.model.AuthoredEdge
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus
import dev.scholarchain.spark.model.Institution
import dev.scholarchain.spark.model.ResolutionStatus
import dev.scholarchain.spark.model.Researcher
import dev.scholarchain.spark.model.Topic
import dev.scholarchain.spark.model.Venue
import dev.scholarchain.spark.model.Work

/** Builds the canonical node and `AUTHORED` tables from the accepted Phase 4 and Phase 5 artefacts.
  *
  * Identity rules this builder implements and never relaxes:
  *
  *   1. A `resolved` person node exists only because a Phase 5 `identity-cluster` record with
  *      `conflicted = false` claimed its members. There is no name comparison, no string-equality
  *      identity and no re-scoring anywhere in this file.
  *   2. A `conflicted = true` cluster claims no identity and asserts no sameness, but its members
  *      are still represented (human decision D1(b), identity rule 1): each member mention of the
  *      cluster becomes exactly one `provisional` node whose id derives from that mention. The
  *      decision is counted as `conflictedClusterNoClaim` (clusters) and the nodes as
  *      `provisionalResearchers` (`provisional-nodes-created`). Provisional nodes are never merged
  *      with each other, never share an identity id, and are never described as distinct real
  *      researchers.
  *   3. A mention claimed by more than one non-conflicted cluster is contradictory evidence, so no
  *      claim is used for it and it is counted as a duplicate claim.
  *   4. Every author mention is written, resolved or not, with its own source record id. A mention
  *      is never dropped and never promoted. A provisional node does not change that: it is a
  *      *representation* of a disputed mention, not a resolution of it, so the mention row and its
  *      `AUTHORED` edge keep their unresolved status here.
  *   5. Every `author-paper` row becomes exactly one `AUTHORED` edge, whose author endpoint is the
  *      researcher identity when the mention resolved and the mention itself otherwise.
  *   6. Work nodes are per source record: no work merge is invented (RR4).
  *
  * **`AUTHORED` endpoints are unchanged.** This file is S1: it records authorship facts, and R1b
  * did not rewrite the table. A mention belonging to a conflicted cluster therefore keeps
  * `AuthorKind.UnresolvedMention` and still appears as an unresolved mention. Its provisional
  * participation is represented one layer up: [[CoauthorshipGraphBuilder]] reads the provisional
  * node this file created for that mention from [[CanonicalTables.provisionalResearchers]] and
  * marks the resulting coauthorship edge's identity provenance. Nothing is resolved here, and no
  * coauthorship edge is ever drawn from a Phase 5 candidate pair.
  *
  * The builder runs the Spark jobs needed to report real counters (a counter that is not counted is
  * a claim, not evidence). It never collects a node or edge set to the driver.
  */
object CanonicalTablesBuilder {

  /** The edge-id kind used with the repository's stable-id formula. */
  val AuthoredEdgeIdKind: String = "authored-edge"

  /** Canonicalise the inputs into the table layer.
    *
    * @param session
    *   the Spark session the tables are created in
    * @param inputs
    *   the decoded inputs, each read once
    * @param window
    *   the inclusive year window stamped into every row
    */
  def build(
      session: SparkSession,
      inputs: CanonicalInputs,
      window: GraphWindow
  ): CanonicalTables = {
    require(window.isValid, "invalid graph window: " + window.problems.getOrElse(""))

    // -----------------------------------------------------------------------
    // Person identity: Phase 5 clusters only.
    // -----------------------------------------------------------------------
    val clusters: RDD[Phase5IdentityCluster] = inputs.identityClusters.records
    val identityClusterCount = clusters.count()
    val conflictedClusters: RDD[Phase5IdentityCluster] =
      clusters.filter(cluster => cluster.conflicted)
    val conflictedClusterNoClaim = conflictedClusters.count()
    val claimingClusters = clusters.filter(cluster => cluster.claimsIdentity)

    val claims: RDD[(String, Vector[String])] = claimingClusters
      .flatMap { cluster =>
        cluster.identityId match {
          case Some(identityId) => cluster.memberIds.map(memberId => (memberId, identityId))
          case None => Vector.empty[(String, String)]
        }
      }
      .map(entry => (entry._1, Vector(entry._2)))
      .reduceByKey((left, right) => left ++ right)

    val duplicateClusterClaims = claims.filter(entry => entry._2.size > 1).count()

    // One identity per mention, sorted so the choice is deterministic; a mention with two claims
    // is left unclaimed rather than resolved by picking one.
    val resolution: RDD[(String, String)] =
      claims.filter(entry => entry._2.size == 1).map(entry => (entry._1, entry._2.head))
    val claimedMentions = resolution.count()

    val mentionRecords: RDD[Phase4AuthorMention] = inputs.authorMentions.records

    // -----------------------------------------------------------------------
    // Derived display names.
    //
    // The canonical schema carries no name, but every author mention does. A node's name is
    // therefore derived, never invented:
    //
    //   1. group the node's mentions by normalised name and count them;
    //   2. keep the largest count;
    //   3. break a tie with the lexicographically smallest normalised name;
    //   4. if several display spellings share that normalised name, keep the lexicographically
    //      smallest display spelling.
    //
    // Every step is a total order over the data, so the result cannot depend on partition order or
    // on which mention a partition happens to see first. A mention whose display name is blank
    // after trimming contributes no name; a node with no contributing mention keeps `None`, which
    // the schema writes as `null`.
    // -----------------------------------------------------------------------

    /** The mention's display name when it is usable, `None` for a null or blank one. */
    def usableName(record: Phase4AuthorMention): Option[String] =
      Option(record.displayName).map(_.trim).filter(_.nonEmpty)

    /** The grouping key: the normalised name, falling back to the display name when it is blank. */
    def nameKey(record: Phase4AuthorMention, display: String): String =
      Option(record.normalizedName).map(_.trim).filter(_.nonEmpty).getOrElse(display)

    // (identityId, (normalisedName, displayName)) for every mention a cluster claimed.
    val identityNameFacts: RDD[(String, (String, String))] = mentionRecords
      .map(record => (record.authorMentionId, record))
      .leftOuterJoin(resolution)
      .flatMap { case (_, (record, identityId)) =>
        (identityId, usableName(record)) match {
          case (Some(id), Some(name)) => Iterator.single((id, (nameKey(record, name), name)))
          case _ => Iterator.empty
        }
      }

    // (identityId, (count, normalisedName, displayName)) after the count and display tie-breaks.
    val identityNameCounts: RDD[(String, (Long, String, String))] = identityNameFacts
      .map { case (identityId, (key, display)) => ((identityId, key), (1L, display)) }
      .reduceByKey { (left, right) =>
        val count = left._1 + right._1
        val display = if (left._2.compareTo(right._2) <= 0) left._2 else right._2
        (count, display)
      }
      .map { case ((identityId, key), (count, display)) => (identityId, (count, key, display)) }

    val displayNames: RDD[(String, String)] = identityNameCounts
      .reduceByKey { (left, right) =>
        if (left._1 != right._1) {
          if (left._1 > right._1) left else right
        } else if (left._2 != right._2) {
          if (left._2.compareTo(right._2) < 0) left else right
        } else if (left._3.compareTo(right._3) <= 0) {
          left
        } else {
          right
        }
      }
      .map { case (identityId, (_, _, display)) => (identityId, display) }

    val researchers: RDD[Researcher] = claimingClusters
      .flatMap { cluster =>
        cluster.identityId match {
          case Some(identityId) => Iterator.single((identityId, cluster))
          case None => Iterator.empty
        }
      }
      .leftOuterJoin(displayNames)
      .map { case (identityId, (cluster, displayName)) =>
        val members = cluster.memberIds.sorted
        Researcher(
          identityId = identityId,
          identityStatus = IdentityStatus.Resolved,
          clusterId = cluster.clusterId,
          memberCount = members.size,
          memberMentionIds = members,
          clusterPolicyVersion = cluster.policyVersion,
          window = window,
          displayName = displayName
        )
      }

    // -----------------------------------------------------------------------
    // Provisional nodes: one per member of a conflicted cluster (D1(b)).
    //
    // A conflicted cluster claims no identity, so the node it causes says only "this mention exists
    // and its identity is disputed". The node id derives from the mention (see
    // `Researcher.provisionalIdFor`), so no identity is invented and two nodes can never be the same
    // person by construction.
    // -----------------------------------------------------------------------
    val conflictedMembers: RDD[(String, (String, String))] = conflictedClusters.flatMap { cluster =>
      cluster.memberIds.distinct.map { mentionId =>
        (mentionId, (cluster.clusterId, cluster.policyVersion))
      }
    }

    // A mention named by two conflicted clusters still yields exactly one node. The cluster with the
    // lexicographically smallest id is recorded, so the surviving row does not depend on partition
    // order; `clusterId` here is provenance for "who named the mention", not an identity claim.
    val conflictedMemberOwner: RDD[(String, (String, String))] = conflictedMembers
      .reduceByKey { (left, right) =>
        if (left._1.compareTo(right._1) <= 0) left else right
      }

    // A provisional node represents exactly one mention, so its display name is that mention's own
    // name when the mention carries one. Duplicate mention ids are already a counted data defect;
    // the lexicographically smallest name keeps the choice deterministic even then.
    val mentionNames: RDD[(String, String)] = mentionRecords
      .flatMap { record =>
        usableName(record) match {
          case Some(name) => Iterator.single((record.authorMentionId, name))
          case None => Iterator.empty
        }
      }
      .reduceByKey((left, right) => if (left.compareTo(right) <= 0) left else right)

    // A mention a non-conflicted cluster already resolved is that person. It is not also represented
    // provisionally, so one mention never has two nodes; the exclusion is counted, not silent.
    val provisionalCandidates: RDD[(String, (((String, String), Option[String]), Option[String]))] =
      conflictedMemberOwner.leftOuterJoin(resolution).leftOuterJoin(mentionNames)
    val provisionalNodesSuppressedByResolvedClaim = provisionalCandidates
      .filter { case (_, ((_, resolvedIdentity), _)) => resolvedIdentity.isDefined }
      .count()
    val provisionalResearchers: RDD[Researcher] = provisionalCandidates.flatMap {
      case (mentionId, ((owner, resolvedIdentity), displayName)) =>
        if (resolvedIdentity.isDefined) {
          Iterator.empty
        } else {
          Iterator.single(
            Researcher.provisional(
              mentionId = mentionId,
              clusterId = owner._1,
              clusterPolicyVersion = owner._2,
              window = window,
              displayName = displayName
            )
          )
        }
    }

    // The node table every consumer reads: resolved and provisional rows, told apart by the explicit
    // `identityStatus` column.
    val researcherNodes: RDD[Researcher] = researchers.union(provisionalResearchers)

    // -----------------------------------------------------------------------
    // Mentions: preserved whether resolved or not.
    // -----------------------------------------------------------------------
    val duplicateAuthorMentionIds = mentionRecords
      .map(record => (record.authorMentionId, 1L))
      .reduceByKey((left, right) => left + right)
      .filter(entry => entry._2 > 1L)
      .count()

    val mentionIndex: RDD[(String, AuthorMention)] = mentionRecords
      .map(record => (record.authorMentionId, record))
      .leftOuterJoin(resolution)
      .map { case (mentionId, (record, identityId)) =>
        val mention = AuthorMention(
          authorMentionId = mentionId,
          workId = record.workId,
          displayName = record.displayName,
          normalizedName = record.normalizedName,
          position = record.position,
          orcid = record.orcid,
          dblpAuthorId = record.dblpAuthorId,
          openalexAuthorId = record.openalexAuthorId,
          affiliationInstitutionIds = record.affiliationInstitutionIds,
          resolutionStatus =
            if (identityId.isDefined) ResolutionStatus.Resolved
            else ResolutionStatus.Unresolved,
          resolvedIdentityId = identityId,
          provenance = record.provenance,
          window = window
        )
        (mention.authorMentionId, mention)
      }

    val paperIndex: RDD[(String, Phase4AuthorPaper)] = inputs.authorPapers.records
      .map(record => (record.authorMentionId, record))

    val mentionsWithoutAuthorshipRecord = mentionIndex
      .leftOuterJoin(paperIndex)
      .filter { case (_, (_, paper)) => paper.isEmpty }
      .count()

    // -----------------------------------------------------------------------
    // AUTHORED: one edge per author-paper row, never one per resolved person.
    // -----------------------------------------------------------------------
    val authoredEdges: RDD[AuthoredEdge] = paperIndex
      .leftOuterJoin(mentionIndex)
      .flatMap { case (mentionId, (paper, mentionOption)) =>
        mentionOption match {
          case None => Iterator.empty
          case Some(mention) =>
            val resolved = mention.resolvedIdentityId
            Iterator.single(
              AuthoredEdge(
                edgeId = StableId.of(AuthoredEdgeIdKind, Vector(mentionId, paper.workId)),
                mentionId = mentionId,
                authorKind =
                  if (resolved.isDefined) AuthorKind.Researcher
                  else AuthorKind.UnresolvedMention,
                authorId = resolved.getOrElse(mentionId),
                workId = paper.workId,
                position = paper.position,
                year = paper.year,
                source = paper.source,
                provenance = paper.provenance,
                window = window
              )
            )
        }
      }

    val authoredEdgesWithoutMention = paperIndex
      .leftOuterJoin(mentionIndex)
      .filter { case (_, (_, mention)) => mention.isEmpty }
      .count()

    // -----------------------------------------------------------------------
    // Source-carried nodes.
    // -----------------------------------------------------------------------
    val works: RDD[Work] = inputs.works.records.map { record =>
      Work(
        workId = record.workId,
        source = record.source,
        sourceRecordId = record.sourceRecordId,
        title = record.title,
        normalizedTitle = record.normalizedTitle,
        year = record.year,
        venueId = record.venueId,
        doi = record.doi,
        arxivId = record.arxivId,
        abstractTextRef = record.abstractTextRef,
        provenance = record.provenance,
        window = window
      )
    }

    val venues: RDD[Venue] = inputs.venues.records.map { record =>
      Venue(
        venueId = record.venueId,
        name = record.name,
        normalizedName = record.normalizedName,
        issn = record.issn,
        venueType = record.venueType,
        publisher = record.publisher,
        provenance = record.provenance,
        window = window
      )
    }

    val institutions: RDD[Institution] = inputs.institutions.records.map { record =>
      Institution(
        institutionId = record.institutionId,
        name = record.name,
        normalizedName = record.normalizedName,
        countryCode = record.countryCode,
        rorId = record.rorId,
        provenance = record.provenance,
        window = window
      )
    }

    // The Phase 4 widened export carries no topic entity tree, so this is an empty table with an
    // explicit schema rather than a table inferred from titles.
    val topics: RDD[Topic] = session.sparkContext.emptyRDD[Topic]

    // -----------------------------------------------------------------------
    // Real counters, then the typed tables.
    // -----------------------------------------------------------------------
    val authorMentionCount = mentionIndex.count()
    // Each side of each partition is counted by its own predicate over the same frame; neither is
    // the remainder of the other (review finding MINOR-3).
    val resolvedMentionCount =
      mentionIndex.filter { case (_, mention) => mention.isResolved }.count()
    val unresolvedMentionCount =
      mentionIndex.filter { case (_, mention) => !mention.isResolved }.count()
    // Each researcher number is measured by its own action: the total is not a re-labelled sum, so
    // an accidental double union or a lost node shows up as a disagreement between the counters.
    val resolvedResearcherCount = researchers.count()
    val provisionalResearcherCount = provisionalResearchers.count()
    val researcherNodeCount = researcherNodes.count()
    val authoredEdgeCount = authoredEdges.count()
    val resolvedEdgeCount = authoredEdges
      .filter(edge => edge.authorKind == AuthorKind.Researcher)
      .count()
    val unresolvedEdgeCount = authoredEdges
      .filter(edge => edge.authorKind == AuthorKind.UnresolvedMention)
      .count()
    // Counted, not assumed: an empty table still has to be measured before it is reported as zero.
    val topicCount = topics.count()

    val counters = CanonicalCounters(
      identityClusters = identityClusterCount,
      conflictedClusterNoClaim = conflictedClusterNoClaim,
      duplicateClusterClaims = duplicateClusterClaims,
      claimedMentions = claimedMentions,
      resolvedResearcherNodes = resolvedResearcherCount,
      provisionalNodesCreated = provisionalResearcherCount,
      researcherNodes = researcherNodeCount,
      provisionalNodesSuppressedByResolvedClaim = provisionalNodesSuppressedByResolvedClaim,
      authorMentions = authorMentionCount,
      resolvedMentions = resolvedMentionCount,
      unresolvedMentions = unresolvedMentionCount,
      duplicateAuthorMentionIds = duplicateAuthorMentionIds,
      mentionsWithoutAuthorshipRecord = mentionsWithoutAuthorshipRecord,
      authoredEdges = authoredEdgeCount,
      authoredEdgesResolvedAuthor = resolvedEdgeCount,
      authoredEdgesUnresolvedAuthor = unresolvedEdgeCount,
      authoredEdgesWithoutMention = authoredEdgesWithoutMention,
      works = works.count(),
      venues = venues.count(),
      institutions = institutions.count(),
      topics = topicCount,
      rejectsByEntity = inputs.rejectsByEntity
    )

    // Enforced by the build, not only by a test: a counter that is not a partition fails here
    // instead of being quoted by a later report.
    counters.requirePartitioned()

    CanonicalTables(
      window = window,
      researchers =
        toFrame(session, researchers.map(CanonicalRows.researcher), CanonicalSchemas.Researcher),
      provisionalResearchers = toFrame(
        session,
        provisionalResearchers.map(CanonicalRows.researcher),
        CanonicalSchemas.Researcher
      ),
      researcherNodes = toFrame(
        session,
        researcherNodes.map(CanonicalRows.researcher),
        CanonicalSchemas.Researcher
      ),
      works = toFrame(session, works.map(CanonicalRows.work), CanonicalSchemas.Work),
      venues = toFrame(session, venues.map(CanonicalRows.venue), CanonicalSchemas.Venue),
      institutions =
        toFrame(session, institutions.map(CanonicalRows.institution), CanonicalSchemas.Institution),
      topics = toFrame(session, topics.map(CanonicalRows.topic), CanonicalSchemas.Topic),
      mentions = toFrame(
        session,
        mentionIndex.map(entry => CanonicalRows.mention(entry._2)),
        CanonicalSchemas.AuthorMention
      ),
      authoredEdges = toFrame(
        session,
        authoredEdges.map(CanonicalRows.authoredEdge),
        CanonicalSchemas.AuthoredEdge
      ),
      counters = counters
    )
  }

  /** Create a table from rows and an explicit schema. */
  private def toFrame(
      session: SparkSession,
      rows: RDD[Row],
      schema: StructType
  ): DataFrame =
    session.createDataFrame(rows, schema)
}
