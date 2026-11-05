package dev.scholarchain.spark.graph

import org.apache.spark.sql.Column
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.StringType

import dev.scholarchain.core.domain.GraphEdgeType
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.model.IdentityStatus

/** The closed set of identity provenance values a coauthorship edge may carry.
  *
  * Human decision **D1(b)** requires that a coauthorship edge supported by a real work survives
  * even when one of its endpoints is a `provisional` node, and that the row says so. The value is
  * derived from the two endpoint statuses, never from a threshold, a name or a Phase 5 decision:
  *
  *   - [[Resolved]] — both endpoints are `resolved` nodes, i.e. both are Phase 5 identity claims.
  *   - [[Provisional]] — both endpoints are `provisional` nodes, i.e. two disputed mentions that a
  *     real work shows authoring together. This is **not** a claim that two real people
  *     collaborated: it says two disputed mentions co-occur on one work.
  *   - [[Mixed]] — exactly one endpoint is `resolved` and the other is `provisional`.
  *
  * No reader may present a `provisional` or `mixed` edge as a verified researcher-level match. Only
  * `resolved` edges relate two Phase 5 identity claims; the other two relate a claim to a disputed
  * mention, or two disputed mentions to each other.
  *
  * These are plain `val`s in an `object`, not a Scala 3 `enum`, because `sparkAnalytics` is Scala
  * 2.12.21 only.
  */
object IdentityProvenance {

  /** Both endpoints are Phase 5 identity claims. */
  val Resolved: String = "resolved"

  /** Both endpoints are disputed mentions; no researcher-level match is implied. */
  val Provisional: String = "provisional"

  /** One resolved and one provisional endpoint. */
  val Mixed: String = "mixed"

  /** Every value, in a fixed order, so counters and reports are deterministic. */
  val values: Vector[String] = Vector(Resolved, Provisional, Mixed)

  /** True when `value` is one of [[values]]; a caller that sees `false` reports, it never guesses.
    */
  def isDefined(value: String): Boolean = values.contains(value)

  /** **The** definition of the edge-level value: the provenance of every pair of endpoint statuses.
    *
    * [[of]] answers this table for two status strings and [[columnOf]] compiles it into a Spark
    * expression, so the builder that writes `identityProvenance` and the invariants that check it
    * cannot hold two restatements of the rule (review finding MINOR-2).
    */
  val derivation: Vector[(String, String, String)] =
    Vector(
      (IdentityStatus.Resolved, IdentityStatus.Resolved, Resolved),
      (IdentityStatus.Provisional, IdentityStatus.Provisional, Provisional),
      (IdentityStatus.Resolved, IdentityStatus.Provisional, Mixed),
      (IdentityStatus.Provisional, IdentityStatus.Resolved, Mixed)
    )

  /** The provenance implied by two endpoint statuses, or `None` when the pair is not in
    * [[derivation]].
    */
  def of(researcherAStatus: String, researcherBStatus: String): Option[String] =
    derivation.collectFirst {
      case (left, right, provenance) if left == researcherAStatus && right == researcherBStatus =>
        provenance
    }

  /** [[derivation]] as a Spark expression over two status columns.
    *
    * Both call sites restrict the input to [[IdentityStatus.values]] first, so every legal pair has
    * a row in [[derivation]]; a pair outside it yields null and is reported as an invalid
    * provenance rather than guessed.
    */
  def columnOf(statusA: Column, statusB: Column): Column =
    derivation.foldLeft(lit(null).cast(StringType)) { (fallback, entry) =>
      when(statusA === entry._1 && statusB === entry._2, lit(entry._3)).otherwise(fallback)
    }
}

/** One aggregated `COAUTHORED_WITH` edge of the temporal coauthorship graph.
  *
  * The pair is undirected and has exactly one identity: `researcherA` is strictly less than
  * `researcherB` under Java `String.compareTo`, and `pairKey` is the repository's `coauthor-edge`
  * stable id over that ordered pair, the inclusive window and
  * [[CoauthorshipGraphBuilder.PolicyVersion]] (see `StableIdentifiers.coauthorEdgeId`). A pair
  * observed as `(b, a)` therefore produces the same row as `(a, b)`, byte for byte.
  *
  * Counts are over **distinct works**: `jointPublicationCount` is the number of distinct work ids
  * that support the pair inside the window, never the number of observations. Work nodes are per
  * Phase 4 source record (RR4), so "distinct work" here never implies a merged work.
  *
  * An edge exists only where a real work supports the authorship pair. It is never created from a
  * Phase 5 candidate pair, and its endpoint statuses say whether the endpoints are Phase 5 identity
  * claims (`resolved`) or disputed mentions (`provisional`). A `provisional` or `mixed` edge is
  * never a verified researcher-level match and must never be reported as one.
  *
  * @param pairKey
  *   the `coauthor-edge` stable id; the row identity and the sort key
  * @param researcherA
  *   the lexicographically smaller canonical researcher id
  * @param researcherB
  *   the lexicographically larger canonical researcher id
  * @param researcherAStatus
  *   `resolved` or `provisional`: the identity status of `researcherA` in the node table
  * @param researcherBStatus
  *   `resolved` or `provisional`: the identity status of `researcherB` in the node table
  * @param identityProvenance
  *   [[IdentityProvenance.Resolved]], [[IdentityProvenance.Provisional]] or
  *   [[IdentityProvenance.Mixed]], derived from the two endpoint statuses
  * @param jointPublicationCount
  *   distinct work ids supporting the pair inside the window
  * @param firstCollaborationYear
  *   the smallest supporting work year inside the window
  * @param lastCollaborationYear
  *   the largest supporting work year inside the window
  * @param evidenceWorkIds
  *   sorted, distinct supporting work ids, capped at the configured limit
  * @param evidenceSnapshotIds
  *   sorted, distinct snapshot ids of the supporting authorship records, capped at the same limit
  * @param evidenceTruncated
  *   true when a cap was applied to either evidence list, so a consumer never mistakes a capped
  *   list for a complete one
  * @param observationCount
  *   how many distinct-mention pair observations on in-window works folded into this row; the sum
  *   over all rows is the builder's `coauthor-observations` counter
  * @param policyVersion
  *   the coauthorship policy that produced the row
  * @param window
  *   the inclusive year window the row belongs to
  */
final case class CoauthorEdge(
    pairKey: String,
    researcherA: String,
    researcherB: String,
    researcherAStatus: String,
    researcherBStatus: String,
    identityProvenance: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    evidenceWorkIds: Seq[String],
    evidenceSnapshotIds: Seq[String],
    evidenceTruncated: Boolean,
    observationCount: Long,
    policyVersion: String,
    window: GraphWindow
) {

  /** The storage edge id. Identical to [[pairKey]] by construction, never a second identity. */
  def edgeId: String = pairKey
}

/** The configuration of one coauthorship build.
  *
  * Every field is required, so no call site inherits a default: the window is configuration and
  * never a literal, and the partition count is an explicit number rather than whatever the session
  * or the machine happens to use.
  *
  * @param window
  *   the inclusive year window applied to the work year
  * @param partitionCount
  *   the exact number of output partitions of the edge table
  * @param evidenceWorkIdLimit
  *   the cap on the supporting work-id and snapshot-id lists carried on one row
  */
final case class CoauthorshipConfig(
    window: GraphWindow,
    partitionCount: Int,
    evidenceWorkIdLimit: Int,
    giantTeamAuthorCap: Int = CoauthorshipConfig.DefaultGiantTeamAuthorCap
)

object CoauthorshipConfig {

  /** A cap large enough for a hand-checkable fixture and small enough to stay readable in a row. It
    * is a default for tests, not for a job: `build` receives the value it is given.
    */
  val DefaultEvidenceWorkIdLimit: Int = 32

  /** A work with more authorship facts than this contributes **no** pairwise evidence. The ordering
    * on a work with $k$ authors is $k(k-1)/2$ rows, so an uncapped join is quadratic in the largest
    * team in the corpus. This cap is applied **in the pair join itself** (review finding B-1): a
    * cap that lives only on the export path suppresses output without removing the work.
    */
  val DefaultGiantTeamAuthorCap: Int = 50
}

/** Everything the coauthorship build counted, plus the window and partition facts a report needs.
  *
  * **Every counter is measured.** No counter is the subtraction of two others:
  * `out-of-window-dropped` is the sum of its own predicate (both endpoints are distinct nodes, the
  * work has a year, and that year is outside the window), the pool is measured from the authorship
  * facts per work, and every class of the pool is measured by its own predicate. This is what makes
  * the identities below real checks rather than algebra: a predicate that is mis-specified,
  * overlapping or gapped leaves an observation in no class or in two, and [[requireReconciled]]
  * then fails the job loudly.
  *
  * Six identities are checked, not assumed (see [[reconciliationFailures]]):
  *
  *   1. `workAuthorPairObservations = classifiedPairObservations + equalEdgeIdPairObservations`;
  *   1. `workAuthorPairObservations = unresolvedEndpointDropped + selfPairsDropped +
  *      yearUnknownDropped + outOfWindowDropped + inWindowPairObservations`;
  *   1. `inWindowPairObservations = repeatPairWorkObservations + distinctPairWorkFacts`;
  *   1. `distinctPairWorkFacts = additionalPairWorkFacts + pairsEmitted`;
  *   1. `pairsEmitted = pairsEmittedResolvedOnly + pairsEmittedProvisionalOnly + pairsEmittedMixed`;
  *   1. `equalEdgeIdPairObservations = equalEdgeIdSelfPairs + equalEdgeIdUnresolvedPairs`.
  *
  * Counters are counted in **pair observations** unless the name says otherwise: a pair observation
  * is one unordered pair of authorship facts on one work, so two mentions of one work are one
  * observation and three are three.
  *
  * @param authoredEdgesRead
  *   `AUTHORED` rows read from the canonical tables
  * @param authoredEdgesProvisionalEndpoint
  *   `AUTHORED` rows whose author endpoint is a `provisional` node; each such row is a disputed
  *   mention standing as its own endpoint, never a resolved person
  * @param authoredEdgesWithoutEndpointNode
  *   `AUTHORED` rows whose author endpoint is neither a resolved identity nor a provisional node;
  *   such a fact can never be an edge endpoint, and it is counted here so the residue is visible
  *   next to `authoredEdgesProvisionalEndpoint` (identity rule 1a)
  * @param authoredEdgesWithoutWorkNode
  *   `AUTHORED` rows whose `workId` has no work node; they carry no year and drop as year-unknown
  * @param worksConsidered
  *   distinct work ids appearing in the `AUTHORED` rows, measured on the **uncapped** fact table.
  *   It counts works the job looked at, not works that contributed pairs: a work above
  *   `giantTeamAuthorCap` is counted here and then excluded from the pool, so relating it to
  *   [[workAuthorPairObservations]] requires [[giantTeamWorksExcluded]]
  * @param workAuthorPairObservations
  *   **the measured pool, after the giant-team cap**: every unordered pair of authorship facts on
  *   the same work, including pairs of two facts that share an `edgeId`. Measured as `Σ n(n−1)/2`
  *   over the facts per work, on the fact table the cap has already filtered. The uncapped figure
  *   is [[workAuthorPairObservationsUncapped]]
  * @param equalEdgeIdPairObservations
  *   pool observations excluded from classification because both facts share an `edgeId` (the same
  *   mention recorded twice on the same work). They can never be paired by the classifier, so they
  *   are counted here rather than lost (review finding m1). Measured as `Σ k(k−1)/2` over the
  *   `edgeId` groups with `k > 1`
  * @param equalEdgeIdSelfPairs
  *   the part of [[equalEdgeIdPairObservations]] whose mention has an endpoint node; two records of
  *   one mention on one work are the same node twice on one work. Included in [[selfPairsDropped]]
  * @param equalEdgeIdUnresolvedPairs
  *   the part of [[equalEdgeIdPairObservations]] whose mention has no endpoint node. Included in
  *   [[unresolvedEndpointDropped]]
  * @param classifiedPairObservations
  *   observations the classifier actually examined, i.e. the `edgeIdA < edgeIdB` self-join count
  * @param unresolvedEndpointDropped
  *   observations with at least one endpoint that has no node (neither a resolved identity nor a
  *   provisional node). Measured as the classified count of that predicate plus
  *   [[equalEdgeIdUnresolvedPairs]]
  * @param selfPairsDropped
  *   observations whose two endpoints are the **same node**: two mentions resolved into one
  *   identity, one resolved mention listed twice on a work, or one provisional mention listed twice
  *   on a work. Measured as the classified count of that predicate plus [[equalEdgeIdSelfPairs]]
  * @param yearUnknownDropped
  *   observations with two distinct nodes whose work carries no year
  * @param outOfWindowDropped
  *   observations with two distinct nodes whose work year lies **outside** the configured window.
  *   Measured by its own predicate (`year < start || year > end`), never by subtraction (M1)
  * @param inWindowPairObservations
  *   observations with two distinct nodes whose work year lies **inside** the window, before the
  *   `(pair, work)` collapse
  * @param distinctPairWorkFacts
  *   distinct `(pair, work)` combinations inside the window: the maximum number of "this work
  *   supports this pair" facts
  * @param repeatPairWorkObservations
  *   in-window observations that repeat an already-counted `(pair, work)` fact. Measured as
  *   `Σ (occurrences − 1)` over the `(pair, work)` groups, never as a subtraction (this replaces
  *   the ambiguous `pairs-deduplicated` counter; review finding m3)
  * @param additionalPairWorkFacts
  *   `(pair, work)` facts beyond the first work of each emitted pair, i.e. the extra works that
  *   raise a pair's weight. Measured as `Σ (jointPublicationCount − 1)` over the emitted pairs
  * @param pairsEmitted
  *   rows written; one per canonical pair inside the window
  * @param pairsEmittedResolvedOnly
  *   emitted rows with `identityProvenance = resolved` (both endpoints are Phase 5 claims)
  * @param pairsEmittedProvisionalOnly
  *   emitted rows with `identityProvenance = provisional` (both endpoints are disputed mentions);
  *   never a verified researcher-level match
  * @param pairsEmittedMixed
  *   emitted rows with `identityProvenance = mixed` (one resolved and one provisional endpoint)
  * @param identityProvenanceConflicts
  *   emitted pairs whose observations disagreed on the endpoint status or on the identity
  *   provenance. Must be `0`; a non-zero value fails the build loudly
  * @param conflictedClusterNoClaim
  *   Phase 5 clusters with `conflicted = true`. Copied from the canonicalisation counters, which
  *   measured it on the cluster input: the canonical table layer has no cluster input by
  *   construction, so this value is carried and checked against S1, never recounted by re-reading a
  *   Phase 5 record
  * @param windowStartYear
  *   inclusive lower bound actually used
  * @param windowEndYear
  *   inclusive upper bound actually used
  * @param outputPartitionCount
  *   partitions of the returned edge table, measured on the frame rather than assumed from the
  *   configuration
  * @param shufflePartitions
  *   the session's `spark.sql.shuffle.partitions` at build time, recorded because it decides the
  *   width of every intermediate shuffle
  * @param evidenceWorkIdLimit
  *   the cap applied to the evidence lists
  * @param inclusionRule
  *   the classification order and window test, written into the counters so two windows are never
  *   compared under different rules without the difference being visible
  */
final case class CoauthorshipCounters(
    authoredEdgesRead: Long,
    authoredEdgesProvisionalEndpoint: Long,
    authoredEdgesWithoutEndpointNode: Long,
    authoredEdgesWithoutWorkNode: Long,
    worksConsidered: Long,
    workAuthorPairObservations: Long,
    equalEdgeIdPairObservations: Long,
    equalEdgeIdSelfPairs: Long,
    equalEdgeIdUnresolvedPairs: Long,
    classifiedPairObservations: Long,
    unresolvedEndpointDropped: Long,
    selfPairsDropped: Long,
    yearUnknownDropped: Long,
    outOfWindowDropped: Long,
    inWindowPairObservations: Long,
    distinctPairWorkFacts: Long,
    repeatPairWorkObservations: Long,
    additionalPairWorkFacts: Long,
    pairsEmitted: Long,
    pairsEmittedResolvedOnly: Long,
    pairsEmittedProvisionalOnly: Long,
    pairsEmittedMixed: Long,
    identityProvenanceConflicts: Long,
    conflictedClusterNoClaim: Long,
    windowStartYear: Int,
    windowEndYear: Int,
    outputPartitionCount: Int,
    shufflePartitions: Int,
    evidenceWorkIdLimit: Int,
    inclusionRule: String,
    giantTeamAuthorCap: Int,
    giantTeamWorksExcluded: Long,
    giantTeamPairObservationsExcluded: Long,
    workAuthorPairObservationsUncapped: Long
) {

  /** Emitted pairs with at least one provisional endpoint. A sum of two measured counters, quoted
    * only next to its parts so a reader can still compute resolved-only and resolved+provisional
    * values independently (identity rule 1a).
    */
  def pairsEmittedWithProvisional: Long = pairsEmittedProvisionalOnly + pairsEmittedMixed

  /** The counters as a name-ordered vector, so a manifest or report is byte-stable. */
  def asMap: Vector[(String, Long)] =
    Vector(
      "additional-pair-work-facts" -> additionalPairWorkFacts,
      "authored-edges-provisional-endpoint" -> authoredEdgesProvisionalEndpoint,
      "authored-edges-read" -> authoredEdgesRead,
      "authored-edges-without-endpoint-node" -> authoredEdgesWithoutEndpointNode,
      "authored-edges-without-work-node" -> authoredEdgesWithoutWorkNode,
      "classified-pair-observations" -> classifiedPairObservations,
      "conflicted-cluster-no-claim" -> conflictedClusterNoClaim,
      "distinct-pair-work-facts" -> distinctPairWorkFacts,
      "equal-edge-id-pair-observations" -> equalEdgeIdPairObservations,
      "equal-edge-id-self-pairs" -> equalEdgeIdSelfPairs,
      "equal-edge-id-unresolved-pairs" -> equalEdgeIdUnresolvedPairs,
      "evidence-work-id-limit" -> evidenceWorkIdLimit.toLong,
      "giant-team-author-cap" -> giantTeamAuthorCap.toLong,
      "giant-team-pair-observations-excluded" -> giantTeamPairObservationsExcluded,
      "giant-team-works-excluded" -> giantTeamWorksExcluded,
      "identity-provenance-conflicts" -> identityProvenanceConflicts,
      "in-window-pair-observations" -> inWindowPairObservations,
      "out-of-window-dropped" -> outOfWindowDropped,
      "output-partitions" -> outputPartitionCount.toLong,
      "pairs-emitted" -> pairsEmitted,
      "pairs-emitted-mixed" -> pairsEmittedMixed,
      "pairs-emitted-provisional-only" -> pairsEmittedProvisionalOnly,
      "pairs-emitted-resolved-only" -> pairsEmittedResolvedOnly,
      "repeat-pair-work-observations" -> repeatPairWorkObservations,
      "self-pairs-dropped" -> selfPairsDropped,
      "shuffle-partitions" -> shufflePartitions.toLong,
      "unresolved-endpoint-dropped" -> unresolvedEndpointDropped,
      "window-end-year" -> windowEndYear.toLong,
      "window-start-year" -> windowStartYear.toLong,
      "work-author-pair-observations" -> workAuthorPairObservations,
      "work-author-pair-observations-uncapped" -> workAuthorPairObservationsUncapped,
      "works-considered" -> worksConsidered,
      "year-unknown-dropped" -> yearUnknownDropped
    ).sortBy(entry => entry._1)

  /** The counters as sorted `name=value` pairs plus the inclusion rule, for evidence files. */
  def render: String =
    asMap.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ") +
      " inclusion-rule=\"" + inclusionRule + "\""

  /** The six identities of the class documentation, each as `(name, left, right)`.
    *
    * Each side is a different measurement, so a disagreement is evidence and not an arithmetic
    * impossibility. [[reconciles]] is therefore a real check: it can be false.
    */
  def identities: Vector[(String, Long, Long)] =
    Vector(
      (
        "pool = classified + equal-edge-id-excluded",
        workAuthorPairObservations,
        classifiedPairObservations + equalEdgeIdPairObservations
      ),
      (
        "pool = unresolved + self + year-unknown + out-of-window + in-window",
        workAuthorPairObservations,
        unresolvedEndpointDropped + selfPairsDropped + yearUnknownDropped + outOfWindowDropped +
          inWindowPairObservations
      ),
      (
        "in-window = repeat + distinct-pair-work",
        inWindowPairObservations,
        repeatPairWorkObservations + distinctPairWorkFacts
      ),
      (
        "distinct-pair-work = additional + emitted",
        distinctPairWorkFacts,
        additionalPairWorkFacts + pairsEmitted
      ),
      (
        "emitted = resolved-only + provisional-only + mixed",
        pairsEmitted,
        pairsEmittedResolvedOnly + pairsEmittedProvisionalOnly + pairsEmittedMixed
      ),
      (
        "equal-edge-id-excluded = self + unresolved",
        equalEdgeIdPairObservations,
        equalEdgeIdSelfPairs + equalEdgeIdUnresolvedPairs
      ),
      // The giant-team cap must account for itself: the pool the graph was built over, plus the
      // observations the excluded works would have contributed, is the pool the fact table had
      // before the cap. This is what makes the suppression a measured omission rather than a
      // silent one, and it is the identity that failed when the cap was first added here with the
      // pool still measured before exclusion - which is why it exists.
      (
        "capped pool + giant-team excluded = uncapped pool",
        workAuthorPairObservations + giantTeamPairObservationsExcluded,
        workAuthorPairObservationsUncapped
      )
    )

  /** One line per identity that does not hold. Empty when every identity holds. */
  def reconciliationFailures: Vector[String] =
    identities.collect {
      case (name, left, right) if left != right =>
        name + ": " + left.toString + " != " + right.toString
    }

  /** True when every identity holds on the measured values. */
  def reconciles: Boolean = reconciliationFailures.isEmpty

  /** Fail loudly when an identity does not hold.
    *
    * `CoauthorshipGraphBuilder.build` calls this before it returns and
    * `CoauthorshipInvariants.check` re-runs the same identities on the graph it is given, so a
    * broken classification can never be reported as a successful build and silently absorbed by a
    * later report.
    */
  def requireReconciled(): Unit =
    if (!reconciles) {
      throw new IllegalStateException(
        "coauthorship counters do not reconcile: " + reconciliationFailures.mkString("; ") +
          " [" + render + "]"
      )
    }
}

/** The temporal coauthorship edge table of one window, with the counters that produced it.
  *
  * @param window
  *   the inclusive window every row carries
  * @param edges
  *   the edge table: range-partitioned by `pairKey` into the configured number of partitions and
  *   sorted by `pairKey` inside each partition, so the partitions concatenate into one globally
  *   `pairKey`-ordered stream and a bounded `take(n)` is the smallest `n` rows in that order
  * @param counters
  *   the measured counters
  */
final case class CoauthorshipGraph(
    window: GraphWindow,
    edges: DataFrame,
    counters: CoauthorshipCounters
) {

  /** The window-qualified table name, for example `coauthored-with_w1900-2026`. */
  def tableName: String = CoauthorshipGraph.TablePrefix + "_" + window.label

  /** The graph edge type code of these rows, taken from the repository vocabulary. */
  def edgeTypeCode: String = GraphEdgeType.CoauthoredWith.code
}

object CoauthorshipGraph {

  /** The relation name used in table names and manifests. */
  val TablePrefix: String = "coauthored-with"
}
