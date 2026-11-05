package dev.scholarchain.spark.graph

import org.apache.spark.rdd.RDD
import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.Row
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.collect_set
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.explode
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.min
import org.apache.spark.sql.functions.size
import org.apache.spark.sql.functions.slice
import org.apache.spark.sql.functions.sort_array
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.StringType
import org.apache.spark.storage.StorageLevel

import scala.util.Try

import dev.scholarchain.core.domain.CoauthorPair
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.spark.export.BoundedEvidence
import dev.scholarchain.spark.model.AuthorKind
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus

/** Builds the temporal weighted coauthorship graph from the canonical table layer.
  *
  * The coauthorship evidence is the `AUTHORED` relation, grouped per work: the coauthors of a work
  * are the endpoints its authorship facts map to. There is no name comparison anywhere in this file
  *   - a mention maps to a node only through a Phase 5 `identity-cluster` decision that
  *     [[CanonicalTablesBuilder]] already applied - and no pair is ever derived from equal display
  *     or normalized names, nor from a Phase 5 candidate pair.
  *
  * **Endpoint mapping (human decision D1(b)).** Each authorship fact gets an endpoint and an
  * endpoint status, from two sources only:
  *
  *   1. `authorKind = RESEARCHER` → the resolved identity id carried by the fact, status
  *      `resolved`;
  *   2. `authorKind = UNRESOLVED_MENTION` **and** a `provisional` node exists for that mention in
  *      [[CanonicalTables.provisionalResearchers]] → that node's derived id, status `provisional`;
  *   3. otherwise → no endpoint at all: an unresolved mention that no conflicted cluster named
  *      remains a mention row and never becomes an endpoint.
  *
  * The provisional branch reads the node table rather than re-deriving an id, so S1 stays the
  * single owner of the derivation. A provisional node is one disputed mention; it is never a claim
  * that two mentions are one person, and it is never merged with another node.
  *
  * Classification of one **pair observation** (one unordered pair of authorship facts on one work)
  * is fixed and is recorded in [[CoauthorshipCounters.inclusionRule]]:
  *
  *   1. an endpoint with no node is `unresolved-endpoint-dropped` and produces no edge; the mention
  *      rows themselves are never touched;
  *   2. two endpoints that are the same node are `self-pairs-dropped` (this covers "one resolved
  *      mention listed twice on a work", "two mentions that resolved into one identity", and "one
  *      provisional mention listed twice on a work");
  *   3. a work with no year cannot be placed in a window and is `year-unknown-dropped`;
  *   4. a work year outside `[windowStartYear, windowEndYear]` is `out-of-window-dropped`, measured
  *      by its own predicate;
  *   5. the remainder is aggregated into one row per canonical pair, and each row is labelled with
  *      the identity provenance of its two endpoints.
  *
  * **Equal `edgeId` pairs are counted, not lost.** Two authorship facts that share an `edgeId` are
  * the same mention recorded twice on the same work, so the `edgeIdA < edgeIdB` pairing rule can
  * never see them. They are counted (`equal-edge-id-pair-observations`) and split by their endpoint
  * (`equal-edge-id-self-pairs`, `equal-edge-id-unresolved-pairs`), and those two parts are folded
  * into `self-pairs-dropped` and `unresolved-endpoint-dropped` respectively. No observation is
  * silently excluded from the pool.
  *
  * An edge is `resolved`, `provisional` or `mixed` ([[IdentityProvenance]]) and carries both
  * endpoint statuses. A `provisional` or `mixed` edge is never a verified researcher-level match:
  * it records that a real work shows those mentions authoring together, which is a different
  * statement.
  *
  * The build is distributed: the year join, the per-work pair self-join, the `(pair, work)`
  * occurrence aggregation and the pair aggregation are all Spark shuffles. No node or edge set is
  * collected; the only driver-side reads are counter actions and three bounded `take(1)` reads of
  * single-row aggregates (the per-work pool, the duplicate-`edgeId` split and the per-pair extra
  * work facts), each stated where it happens.
  */
object CoauthorshipGraphBuilder {

  /** The coauthorship policy this phase implements.
    *
    * It is part of every `pairKey` and every row, so a change to the derivation rule produces new
    * ids instead of silently reinterpreting existing ones. R1b changes what an edge row is - it now
    * carries two endpoint statuses and an identity provenance, and a provisional node can be an
    * endpoint - so the policy version is bumped rather than reusing S2's.
    */
  val PolicyVersion: String = "phase-06-r1b-coauthorship-2"

  /** The classification order and the window test, written into the counters.
    *
    * Two windows are only comparable when this string is identical, because it states what was
    * dropped before the window was applied.
    */
  val InclusionRule: String =
    "(1) an authorship fact whose endpoint has no node (neither a resolved identity nor a " +
      "provisional node) -> unresolved-endpoint-dropped, " +
      "(2) both endpoints the same node -> self-pairs-dropped, " +
      "(3) work.year is null -> year-unknown-dropped, " +
      "(4) work.year outside [windowStartYear, windowEndYear] -> out-of-window-dropped, " +
      "(5) remainder aggregated into one row per canonical pair " +
      "(counts are distinct work ids); pairs of facts sharing an edgeId are counted as " +
      "equal-edge-id-pair-observations and folded into (1) or (2) by their endpoint"

  /** The columns the aggregated frame carries into the row conversion, in schema order (the pair
    * key is derived from the two endpoint columns during the conversion).
    */
  private val AggregatedColumns: Vector[String] = Vector(
    "researcherA",
    "researcherB",
    "researcherAStatus",
    "researcherBStatus",
    "identityProvenance",
    "jointPublicationCount",
    "firstCollaborationYear",
    "lastCollaborationYear",
    "evidenceWorkIds",
    "evidenceSnapshotIds",
    "evidenceTruncated",
    "observationCount"
  )

  /** Build the coauthorship edge table for one window.
    *
    * @param session
    *   the Spark session the frame is created in
    * @param tables
    *   the canonical tables of order S1; read only, never modified
    * @param config
    *   the window, the exact output partition count and the evidence cap
    * @return
    *   the edge table plus the counters that produced it
    */
  def build(
      session: SparkSession,
      tables: CanonicalTables,
      config: CoauthorshipConfig
  ): CoauthorshipGraph = {
    require(
      config.partitionCount > 0,
      "coauthorship partition count must be positive, found " + config.partitionCount
    )
    require(
      config.evidenceWorkIdLimit > 0,
      "coauthorship evidence limit must be positive, found " + config.evidenceWorkIdLimit
    )
    require(
      config.giantTeamAuthorCap >= 2,
      "coauthorship giant-team author cap must be at least 2, found " +
        config.giantTeamAuthorCap.toString + "; a cap below 2 would exclude every work"
    )
    val window = config.window
    if (!window.isValid) {
      throw new IllegalArgumentException(
        "invalid coauthorship window: " + window.problems.getOrElse("")
      )
    }

    // -----------------------------------------------------------------------
    // 1. Authorship facts, each mapped to its node endpoint, then joined to
    //    the year of its work node. The endpoint comes from S1 only: a resolved
    //    identity, the provisional node S1 created for this mention, or nothing
    //    at all. The year is the work node's year, not the author-paper row's,
    //    because the window is defined over the work.
    // -----------------------------------------------------------------------
    val authored: DataFrame = tables.authoredEdges
      .select(
        col("edgeId"),
        col("mentionId"),
        col("authorKind"),
        col("authorId"),
        col("workId"),
        col("snapshotId")
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val authoredEdgesRead = authored.count()

    // One row per (provisional node, member mention). S1 writes exactly one member mention per
    // provisional node; `explode` keeps the mapping right even if that ever changed.
    val provisionalNodes: DataFrame = tables.provisionalResearchers
      .select(
        explode(col("memberMentionIds")).as("provisionalMentionId"),
        col("identityId").as("provisionalNodeId")
      )

    val facts: DataFrame = authored
      .join(provisionalNodes, col("mentionId") === col("provisionalMentionId"), "left")
      .withColumn(
        "endpointId",
        when(col("authorKind") === AuthorKind.Researcher, col("authorId"))
          .when(col("provisionalNodeId").isNotNull, col("provisionalNodeId"))
          .otherwise(lit(null).cast(StringType))
      )
      .withColumn(
        "endpointStatus",
        when(col("authorKind") === AuthorKind.Researcher, lit(IdentityStatus.Resolved))
          .when(col("provisionalNodeId").isNotNull, lit(IdentityStatus.Provisional))
          .otherwise(lit(null).cast(StringType))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    // Measured separately, so the split between disputed-mention endpoints and facts with no node at
    // all is visible rather than inferred (identity rule 1a).
    val authoredEdgesProvisionalEndpoint =
      facts.filter(col("endpointStatus") === IdentityStatus.Provisional).count()
    val authoredEdgesWithoutEndpointNode = facts.filter(col("endpointId").isNull).count()

    val workNodes: DataFrame =
      tables.works.select(col("workId").as("nodeWorkId"), col("year").as("workYear"))

    val factsWithWork: DataFrame = facts
      .join(workNodes, col("workId") === col("nodeWorkId"), "left")
      .persist(StorageLevel.MEMORY_AND_DISK)

    // A missing work node and a work with no year are both "no year to place this in a window".
    // They are counted separately at the level they can be distinguished: edges without a node
    // here, pair observations without a year below.
    val authoredEdgesWithoutWorkNode =
      factsWithWork.filter(col("nodeWorkId").isNull).count()
    // Measured on the UNCAPPED fact table (review round S14-2, MN-1). It is a count of works the
    // job looked at, not of works that contributed pairs: a work above `giantTeamAuthorCap` is
    // still considered here and then excluded from the pool. Relating it to
    // `workAuthorPairObservations` therefore requires the excluded count; see
    // `giantTeamWorksExcluded` and the `capped pool + giant-team excluded = uncapped pool` identity.
    val worksConsidered = factsWithWork.select(col("workId")).distinct().count()

    // -----------------------------------------------------------------------
    // 2. The measured pool: every unordered pair of authorship facts on one
    //    work, Σ n(n−1)/2. Every identity below is stated against this number,
    //    and this number is measured from the facts per work - never from the
    //    pair join and never by adding up the classes it is compared to.
    // -----------------------------------------------------------------------
    val factsPerWork: DataFrame = factsWithWork
      .groupBy(col("workId"))
      .agg(count(lit(1L)).as("factCount"))

    val workAuthorPairObservationsUncapped =
      aggregateCounts(factsPerWork, Vector("total" -> sum(combinationsInGroup)))("total")

    // -----------------------------------------------------------------------
    // 2a. Giant-team cap (review finding B-1). A work with more than
    //     `giantTeamAuthorCap` authorship facts contributes NO pairwise
    //     evidence. This is applied to the pair join itself, not to the export:
    //     a cap that suppresses only the output leaves the quadratic join and
    //     its shuffle in the job, which is the cost M3 named.
    //
    //     Both the excluded works and the observations they would have
    //     contributed are measured before the exclusion, so the report can state
    //     the size of the omission instead of asserting it is zero.
    // -----------------------------------------------------------------------
    val giantTeamWorks: DataFrame = factsPerWork
      .withColumn("teamClass", BoundedEvidence.teamClass("factCount", config.giantTeamAuthorCap))
      .filter(col("teamClass") === lit("giant-suppressed"))

    val giantTeamWorksExcluded = giantTeamWorks.count()
    val giantTeamPairObservationsExcluded =
      aggregateCounts(giantTeamWorks, Vector("total" -> sum(combinationsInGroup)))("total")

    // The pool the identities close over. The cap is applied by removing the giant works from the
    // fact table **before** the pool is measured, so `workAuthorPairObservations` describes exactly
    // the population whose classes are then counted. Measuring the pool first and subtracting the
    // exclusion afterwards would leave two numbers that no longer refer to the same set - which is
    // what `requireReconciled` caught when the cap was first added here.
    val cappedFacts: DataFrame = factsWithWork
      .join(
        giantTeamWorks.select(col("workId").as("giantWorkId")),
        col("workId") === col("giantWorkId"),
        "left_anti"
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val cappedFactsPerWork: DataFrame = cappedFacts
      .groupBy(col("workId"))
      .agg(count(lit(1L)).as("factCount"))

    val cappedPoolObservations =
      aggregateCounts(cappedFactsPerWork, Vector("total" -> sum(combinationsInGroup)))("total")

    // The pool every identity below closes over: the observations that survived the cap.
    val workAuthorPairObservations = cappedPoolObservations

    // Two facts sharing an `edgeId` are one mention recorded twice on the same work, so the
    // `edgeIdA < edgeIdB` pairing rule can never see that pair. They are measured by their own
    // predicate (review finding m1) and folded into the class their endpoint belongs to.
    //
    // Grouped from `cappedFacts`, NOT `factsWithWork` (review round S14-2, MJ-R1). The pool and
    // `classified` are both measured on the capped population, so measuring this class on the
    // uncapped one put two different populations into identity 1 and identity 2. That is not a
    // cosmetic mismatch: a giant work containing two facts that share an `edgeId` - a mention
    // recorded twice on one work, a legitimate input - would have made `requireReconciled` throw
    // on real data while the fixture, whose giant works happen to have distinct `edgeId`s, passed.
    val duplicateFactGroups: DataFrame = cappedFacts
      .groupBy(col("edgeId"))
      .agg(count(lit(1L)).as("factCount"), count(col("endpointId")).as("nodeEndpointCount"))
      .filter(col("factCount") > lit(1L))

    val duplicateFacts = aggregateCounts(
      duplicateFactGroups,
      Vector(
        "equalEdgeIdPairObservations" -> sum(combinationsInGroup),
        "equalEdgeIdSelfPairs" -> sum(
          when(col("nodeEndpointCount") === col("factCount"), combinationsInGroup)
            .otherwise(lit(0L))
        ),
        "equalEdgeIdUnresolvedPairs" -> sum(
          when(col("nodeEndpointCount") === lit(0L), combinationsInGroup).otherwise(lit(0L))
        ),
        "equalEdgeIdEndpointConflicts" -> sum(
          when(
            col("nodeEndpointCount") > lit(0L) && col("nodeEndpointCount") < col("factCount"),
            lit(1L)
          ).otherwise(lit(0L))
        )
      )
    )

    val equalEdgeIdPairObservations = duplicateFacts("equalEdgeIdPairObservations")
    val equalEdgeIdSelfPairs = duplicateFacts("equalEdgeIdSelfPairs")
    val equalEdgeIdUnresolvedPairs = duplicateFacts("equalEdgeIdUnresolvedPairs")

    if (duplicateFacts("equalEdgeIdEndpointConflicts") != 0L) {
      throw new IllegalStateException(
        "authorship facts sharing an edgeId disagree on their endpoint node; the endpoint must be a " +
          "function of the mention alone, found " +
          duplicateFacts("equalEdgeIdEndpointConflicts").toString + " conflicting edgeId group(s)"
      )
    }

    // -----------------------------------------------------------------------
    // 3. One observation per unordered pair of distinct authorship facts on a
    //    work. Pairing on `edgeId` ordering keeps each unordered pair once and
    //    is independent of author position, so a work written A-then-B and one
    //    written B-then-A produce the same observation set.
    // -----------------------------------------------------------------------
    val leftSide = cappedFacts.select(
      col("edgeId").as("edgeIdA"),
      col("endpointId").as("nodeA"),
      col("endpointStatus").as("statusA"),
      col("workId").as("workIdA"),
      col("workYear").as("workYearA"),
      col("snapshotId").as("snapshotIdA")
    )
    val rightSide = cappedFacts.select(
      col("edgeId").as("edgeIdB"),
      col("endpointId").as("nodeB"),
      col("endpointStatus").as("statusB"),
      col("workId").as("workIdB")
    )

    val classified: DataFrame = leftSide
      .join(
        rightSide,
        col("workIdA") === col("workIdB") && col("edgeIdA") < col("edgeIdB"),
        "inner"
      )
      .withColumn("bothNodes", col("nodeA").isNotNull && col("nodeB").isNotNull)
      .withColumn("sameNode", col("nodeA") === col("nodeB"))
      .withColumn(
        "distinctNodes",
        col("nodeA").isNotNull && col("nodeB").isNotNull && !(col("nodeA") === col("nodeB"))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val classifiedPairObservations = classified.count()
    val classifiedUnresolved = classified.filter(!col("bothNodes")).count()
    val classifiedSelfPairs = classified.filter(col("bothNodes") && col("sameNode")).count()

    // Every class is measured by its own predicate over the same frame. A predicate that overlaps
    // another, or that leaves an observation in no class, breaks the pool identity - which is why
    // `out-of-window-dropped` is no longer the remainder of a subtraction (review finding M1).
    val yearUnknownDropped =
      classified.filter(col("distinctNodes") && col("workYearA").isNull).count()
    val outOfWindowDropped = classified
      .filter(
        col("distinctNodes") && col("workYearA").isNotNull &&
          (col("workYearA") < window.startYear || col("workYearA") > window.endYear)
      )
      .count()
    val inWindowObservation: Column =
      col("distinctNodes") && col("workYearA").isNotNull &&
        col("workYearA") >= window.startYear && col("workYearA") <= window.endYear
    val inWindowPairObservations = classified.filter(inWindowObservation).count()

    val unresolvedEndpointDropped = classifiedUnresolved + equalEdgeIdUnresolvedPairs
    val selfPairsDropped = classifiedSelfPairs + equalEdgeIdSelfPairs

    // -----------------------------------------------------------------------
    // 4. Canonical order, endpoint statuses, identity provenance, distinct-work
    //    aggregation and bounded evidence.
    // -----------------------------------------------------------------------
    val orderedObservations: DataFrame = classified
      .filter(inWindowObservation)
      .withColumn(
        "researcherA",
        when(col("nodeA") < col("nodeB"), col("nodeA")).otherwise(col("nodeB"))
      )
      .withColumn(
        "researcherB",
        when(col("nodeA") < col("nodeB"), col("nodeB")).otherwise(col("nodeA"))
      )
      .withColumn(
        "researcherAStatus",
        when(col("nodeA") < col("nodeB"), col("statusA")).otherwise(col("statusB"))
      )
      .withColumn(
        "researcherBStatus",
        when(col("nodeA") < col("nodeB"), col("statusB")).otherwise(col("statusA"))
      )
      .withColumn(
        "identityProvenance",
        IdentityProvenance.columnOf(col("statusA"), col("statusB"))
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val pairWorkOccurrences: DataFrame = orderedObservations
      .groupBy(col("researcherA"), col("researcherB"), col("workIdA"))
      .agg(count(lit(1L)).as("occurrences"))

    val repeatPairWorkObservations =
      aggregateCounts(pairWorkOccurrences, Vector("total" -> sum(col("occurrences") - lit(1L))))(
        "total"
      )

    val distinctPairWorkFacts = orderedObservations
      .select(col("researcherA"), col("researcherB"), col("workIdA"))
      .distinct()
      .count()

    val limit = config.evidenceWorkIdLimit

    // -----------------------------------------------------------------------
    // 4a. Bounded evidence (review finding B-2). `collect_set` over a pair's
    //     work ids grows without bound in executor memory *before* any slice,
    //     so a pair sharing very many works can exhaust an executor before the
    //     limit is applied. The bound is applied before the collection: each
    //     pair's (workId, snapshotId) facts are ranked by their canonical
    //     ordering and only the first `limit` reach an array.
    //
    //     The per-pair total is aggregated separately from the same frame, so
    //     the true count is still known when the exported list is a prefix.
    //     `evidenceTruncated` is real: it compares the total with the limit.
    // -----------------------------------------------------------------------
    val pairEvidence: DataFrame = orderedObservations
      .select(col("researcherA"), col("researcherB"), col("workIdA"), col("snapshotIdA"))
      .distinct()

    val rankedEvidence: DataFrame = BoundedEvidence.topK(
      pairEvidence,
      "pairKey",
      Vector("workIdA", "snapshotIdA"),
      limit,
      keyColumns = Vector("researcherA", "researcherB")
    )

    val evidenceTotals: DataFrame = BoundedEvidence
      .groupTotals(
        pairEvidence,
        "pairKey",
        limit,
        keyColumns = Vector("researcherA", "researcherB")
      )
      .drop("truncated")
      .withColumnRenamed("itemCount", "evidenceItemCount")

    val boundedEvidence: DataFrame = rankedEvidence
      .groupBy(col("researcherA"), col("researcherB"))
      .agg(
        sort_array(collect_set(col("workIdA"))).as("evidenceWorkIds"),
        sort_array(collect_set(col("snapshotIdA"))).as("evidenceSnapshotIds")
      )

    val aggregated: DataFrame = orderedObservations
      .groupBy(col("researcherA"), col("researcherB"))
      .agg(
        min(col("identityProvenance")).as("identityProvenance"),
        countDistinct(col("identityProvenance")).as("provenanceVariants"),
        min(col("researcherAStatus")).as("researcherAStatus"),
        countDistinct(col("researcherAStatus")).as("statusAVariants"),
        min(col("researcherBStatus")).as("researcherBStatus"),
        countDistinct(col("researcherBStatus")).as("statusBVariants"),
        countDistinct(col("workIdA")).as("jointPublicationCount"),
        countDistinct(col("snapshotIdA")).as("snapshotIdCount"),
        min(col("workYearA")).as("firstCollaborationYear"),
        max(col("workYearA")).as("lastCollaborationYear"),
        count(lit(1L)).as("observationCount")
      )
      .join(boundedEvidence, Seq("researcherA", "researcherB"), "left")
      .join(evidenceTotals, Seq("researcherA", "researcherB"), "left")
      .withColumn(
        "evidenceTruncated",
        col("evidenceItemCount") > lit(limit.toLong)
      )
      .persist(StorageLevel.MEMORY_AND_DISK)

    val pairsEmitted = aggregated.count()

    // A pair's endpoint statuses and its provenance are functions of its two endpoint ids, so every
    // observation of one pair must agree. Disagreement is a defect, not a value: fail loudly.
    val identityProvenanceConflicts = aggregated
      .filter(
        col("provenanceVariants") > lit(1L) || col("statusAVariants") > lit(1L) ||
          col("statusBVariants") > lit(1L)
      )
      .count()

    if (identityProvenanceConflicts != 0L) {
      throw new IllegalStateException(
        "coauthorship identity provenance is not a function of the pair: " +
          identityProvenanceConflicts.toString + " pair(s) carry conflicting endpoint statuses"
      )
    }

    // One measured count per provenance class, never a subtraction, so a reader can compute
    // resolved-only and resolved+provisional values independently (identity rule 1a).
    val pairsEmittedResolvedOnly =
      aggregated.filter(col("identityProvenance") === IdentityProvenance.Resolved).count()
    val pairsEmittedProvisionalOnly =
      aggregated.filter(col("identityProvenance") === IdentityProvenance.Provisional).count()
    val pairsEmittedMixed =
      aggregated.filter(col("identityProvenance") === IdentityProvenance.Mixed).count()

    val additionalPairWorkFacts =
      aggregateCounts(
        aggregated,
        Vector("total" -> sum(col("jointPublicationCount") - lit(1L)))
      )("total")

    // -----------------------------------------------------------------------
    // 4. Rows. The pair key is the repository's `coauthor-edge` stable id, so
    //    the row identity is derived by the same formula the rest of the
    //    project uses: it is independent of argument order and it includes the
    //    window, so the same pair in two windows can never share a key.
    // -----------------------------------------------------------------------
    val projected = aggregated.select(AggregatedColumns.map(name => col(name)): _*)

    val edgeRows: RDD[Row] = projected.rdd.mapPartitions { partition =>
      partition.map(row => CoauthorshipRows.coauthorEdge(toEdge(row, window)))
    }

    val unordered: DataFrame = session.createDataFrame(edgeRows, CoauthorshipSchemas.CoauthorEdge)
    val edges: DataFrame = unordered
      .repartitionByRange(config.partitionCount, col("pairKey"))
      .sortWithinPartitions(col("pairKey"))

    val counters = CoauthorshipCounters(
      authoredEdgesRead = authoredEdgesRead,
      authoredEdgesProvisionalEndpoint = authoredEdgesProvisionalEndpoint,
      authoredEdgesWithoutEndpointNode = authoredEdgesWithoutEndpointNode,
      authoredEdgesWithoutWorkNode = authoredEdgesWithoutWorkNode,
      worksConsidered = worksConsidered,
      workAuthorPairObservations = workAuthorPairObservations,
      equalEdgeIdPairObservations = equalEdgeIdPairObservations,
      equalEdgeIdSelfPairs = equalEdgeIdSelfPairs,
      equalEdgeIdUnresolvedPairs = equalEdgeIdUnresolvedPairs,
      classifiedPairObservations = classifiedPairObservations,
      unresolvedEndpointDropped = unresolvedEndpointDropped,
      selfPairsDropped = selfPairsDropped,
      yearUnknownDropped = yearUnknownDropped,
      outOfWindowDropped = outOfWindowDropped,
      inWindowPairObservations = inWindowPairObservations,
      distinctPairWorkFacts = distinctPairWorkFacts,
      repeatPairWorkObservations = repeatPairWorkObservations,
      additionalPairWorkFacts = additionalPairWorkFacts,
      pairsEmitted = pairsEmitted,
      pairsEmittedResolvedOnly = pairsEmittedResolvedOnly,
      pairsEmittedProvisionalOnly = pairsEmittedProvisionalOnly,
      pairsEmittedMixed = pairsEmittedMixed,
      identityProvenanceConflicts = identityProvenanceConflicts,
      conflictedClusterNoClaim = tables.counters.conflictedClusterNoClaim,
      windowStartYear = window.startYear,
      windowEndYear = window.endYear,
      outputPartitionCount = edges.rdd.getNumPartitions,
      shufflePartitions = shufflePartitionsOf(session),
      evidenceWorkIdLimit = limit,
      inclusionRule = InclusionRule,
      giantTeamAuthorCap = config.giantTeamAuthorCap,
      giantTeamWorksExcluded = giantTeamWorksExcluded,
      giantTeamPairObservationsExcluded = giantTeamPairObservationsExcluded,
      workAuthorPairObservationsUncapped = workAuthorPairObservationsUncapped
    )

    // Enforced by the job, not only by a test: an observation that is counted twice, or not at all,
    // fails the build here instead of being absorbed into a report.
    counters.requireReconciled()

    // The aggregate is materialised above and stays cached for the caller's analytics; the
    // intermediate observation tables are not needed once the edge rows are built from it.
    release(authored)
    release(facts)
    release(factsWithWork)
    release(cappedFacts)
    release(classified)
    release(orderedObservations)

    CoauthorshipGraph(window = window, edges = edges, counters = counters)
  }

  /** The number of unordered pairs in a group of `k` facts, as a column: `k(k−1)/2`. */
  private def combinationsInGroup: Column =
    col("factCount") * (col("factCount") - lit(1L)) / lit(2L)

  /** Evaluate several single-row aggregates in one action and read the result with a bounded
    * `take(1)`.
    *
    * This is a driver read of **one row**, never of a node or edge set: the caller passes a
    * `groupBy(...).agg(...)` frame, so the Spark plan reduces before anything reaches the driver. A
    * requested name that is absent or null reads as `0`, because `sum` over an empty group is null
    * and a counter must be a number.
    */
  private def aggregateCounts(
      frame: DataFrame,
      expressions: Vector[(String, Column)]
  ): Map[String, Long] = {
    val head = expressions.head
    val aggregated = frame.agg(head._2.as(head._1), expressions.tail.map(e => e._2.as(e._1)): _*)
    val result = aggregated.take(1)
    if (result.isEmpty) expressions.map(entry => entry._1 -> 0L).toMap
    else {
      expressions.map { entry =>
        val value = result.head.getAs[Any](entry._1)
        val count = value match {
          case null => 0L
          case number: Number => number.longValue()
          case other =>
            throw new IllegalStateException(
              "aggregate " + entry._1 + " is not numeric: " + other.getClass.getName
            )
        }
        entry._1 -> count
      }.toMap
    }
  }

  /** Drop one intermediate cache. `unpersist` returns the frame it was called on, so the result is
    * bound here rather than discarded in statement position.
    */
  private def release(frame: DataFrame): Unit = {
    val _ = frame.unpersist()
  }

  /** Turn one aggregated row into an edge, ordering the endpoints with the repository's
    * `CoauthorPair.canonical` so the emitted columns and the key can never disagree.
    */
  private def toEdge(row: Row, window: GraphWindow): CoauthorEdge = {
    val first = row.getAs[String]("researcherA")
    val second = row.getAs[String]("researcherB")
    CoauthorPair.canonical(first, second) match {
      case Left(error) =>
        throw new IllegalStateException(
          "cannot canonicalise coauthorship pair " + first + " / " + second + ": " + error
        )
      case Right(pair) =>
        CoauthorEdge(
          pairKey = pairKeyOf(pair, window),
          researcherA = pair.researcherA,
          researcherB = pair.researcherB,
          researcherAStatus = row.getAs[String]("researcherAStatus"),
          researcherBStatus = row.getAs[String]("researcherBStatus"),
          identityProvenance = row.getAs[String]("identityProvenance"),
          jointPublicationCount = row.getAs[Long]("jointPublicationCount"),
          firstCollaborationYear = row.getAs[Int]("firstCollaborationYear"),
          lastCollaborationYear = row.getAs[Int]("lastCollaborationYear"),
          evidenceWorkIds = row.getAs[Seq[String]]("evidenceWorkIds").toVector,
          evidenceSnapshotIds = row.getAs[Seq[String]]("evidenceSnapshotIds").toVector,
          evidenceTruncated = row.getAs[Boolean]("evidenceTruncated"),
          observationCount = row.getAs[Long]("observationCount"),
          policyVersion = PolicyVersion,
          window = window
        )
    }
  }

  /** The `coauthor-edge` stable id of one canonical pair inside one window. */
  private def pairKeyOf(pair: CoauthorPair, window: GraphWindow): String =
    StableIdentifiers.coauthorEdgeId(
      pair.researcherA,
      pair.researcherB,
      window.startYear,
      window.endYear,
      PolicyVersion
    ) match {
      case Right(value) => value
      case Left(error) =>
        throw new IllegalStateException(
          "cannot derive a coauthorship pair key for " + pair.researcherA + " / " +
            pair.researcherB + ": " + error
        )
    }

  /** The session's shuffle width, recorded so a report can state it. `-1` means the session did not
    * expose a readable value, which is reported rather than guessed.
    */
  private def shufflePartitionsOf(session: SparkSession): Int =
    Try(session.conf.get("spark.sql.shuffle.partitions").toInt).getOrElse(-1)
}
