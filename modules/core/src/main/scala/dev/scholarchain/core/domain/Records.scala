package dev.scholarchain.core.domain

import java.time.Instant

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.json.JsonImplicits._
import dev.scholarchain.core.version.SchemaVersion

/** Where an observed or derived value came from.
  *
  * Provenance is mandatory on every record that describes observed or derived data. The fields
  * answer the five questions the assignment requires for every transformation: which source, which
  * record in that source, which immutable snapshot, which pipeline run, and which transformation
  * version produced the value. `checksum` optionally pins the exact bytes that were read.
  *
  * `snapshotDate` is an ISO-8601 calendar date (`YYYY-MM-DD`); `retrievedAtUtc` is the instant at
  * which the source was read. Neither is used to derive any stable identifier.
  */
final case class Provenance(
    sourceName: String,
    sourceRecordId: String,
    snapshotId: String,
    snapshotDate: String,
    pipelineRunId: String,
    retrievedAtUtc: Instant,
    transformVersion: String,
    checksum: Option[String]
)

object Provenance {

  implicit val rw: ReadWriter[Provenance] = macroRW
}

/** A closed year window used by graph analytics.
  *
  * `startYear` and `endYear` are inclusive. The constructor does not throw; callers validate with
  * `Validators.timeWindow`, which rejects a window whose start exceeds its end.
  */
final case class TimeWindow(startYear: Int, endYear: Int) {

  /** True when `year` lies inside the inclusive window. */
  def contains(year: Int): Boolean = year >= startYear && year <= endYear
}

object TimeWindow {

  implicit val rw: ReadWriter[TimeWindow] = macroRW
}

/** A schema-versioned record supplied by a dataset adapter.
  *
  * This is the canonical representation used by entity resolution after normalisation. `source` is
  * the dataset the record came from; `sourceRecordId` is that dataset's own identifier.
  */
final case class WorkRecord(
    workId: String,
    source: SourceType,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    authors: Vector[AuthorMention],
    abstractTextRef: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object WorkRecord {

  implicit val rw: ReadWriter[WorkRecord] = macroRW
}

/** One author position on one work, as observed in a source record.
  *
  * An `AuthorMention` is explicitly NOT an identity claim. `position` is zero-based. The optional
  * external identifiers are carried so entity resolution can apply the identifier-first hierarchy
  * instead of guessing from names.
  */
final case class AuthorMention(
    authorMentionId: String,
    workId: String,
    displayName: String,
    normalizedName: String,
    position: Int,
    orcid: Option[String],
    dblpAuthorId: Option[String],
    openalexAuthorId: Option[String],
    affiliationInstitutionIds: Vector[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object AuthorMention {

  implicit val rw: ReadWriter[AuthorMention] = macroRW
}

/** A resolved researcher identity.
  *
  * `identityVersion` is the version of the ScholarChain identity rule that produced the fallback
  * identity id. It is mandatory even when an external canonical identifier exists, so a later
  * identity-rule change cannot silently reinterpret an existing id.
  */
final case class CanonicalResearcher(
    researcherId: String,
    canonicalName: String,
    normalizedName: String,
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    identityVersion: String,
    aliases: Vector[String],
    affiliationInstitutionIds: Vector[String],
    activeStartYear: Option[Int],
    activeEndYear: Option[Int],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object CanonicalResearcher {

  implicit val rw: ReadWriter[CanonicalResearcher] = macroRW
}

/** The link between one author position and the resolved researcher identity it was assigned to. */
final case class AuthorshipRecord(
    authorshipId: String,
    workId: String,
    researcherId: String,
    authorPosition: Int,
    isCorresponding: Boolean,
    matchDecisionId: Option[String],
    affiliationInstitutionIds: Vector[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object AuthorshipRecord {

  implicit val rw: ReadWriter[AuthorshipRecord] = macroRW
}

/** The distinct researcher set of one work, ordered by author position. */
final case class PublicationTeam(
    teamId: String,
    workId: String,
    researcherIds: Vector[String],
    teamSize: Int,
    year: Option[Int],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object PublicationTeam {

  implicit val rw: ReadWriter[PublicationTeam] = macroRW
}

/** One unconsolidated coauthorship observation for a canonical researcher pair.
  *
  * `researcherA` is strictly lexicographically less than `researcherB`; use
  * `CoauthorPair.canonical` to obtain that ordering. The pair is logically undirected.
  * `representativeWorkIds` is a sorted, distinct set.
  */
final case class CoauthorPairCandidate(
    researcherA: String,
    researcherB: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    representativeWorkIds: Vector[String],
    graphWindow: TimeWindow,
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object CoauthorPairCandidate {

  implicit val rw: ReadWriter[CoauthorPairCandidate] = macroRW
}

/** The consolidated, storage-ready undirected coauthorship edge.
  *
  * `edgeId` is produced by `StableIdentifiers.coauthorEdgeId` over the canonical ordered pair, the
  * inclusive graph window, and `policyVersion`, so it is stable across runs and independent of
  * timestamp or storage direction.
  */
final case class CoauthorEdge(
    edgeId: String,
    researcherA: String,
    researcherB: String,
    jointPublicationCount: Long,
    firstCollaborationYear: Int,
    lastCollaborationYear: Int,
    representativeWorkIds: Vector[String],
    graphWindow: TimeWindow,
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object CoauthorEdge {

  implicit val rw: ReadWriter[CoauthorEdge] = macroRW
}

/** The collaboration measures computed for one researcher over one window.
  *
  * `windowStartYear` and `windowEndYear` are inclusive and must satisfy start <= end. `bridgeScore`
  * and `coreness` are optional because they are only defined for the selected algorithms.
  */
final case class ResearcherMetrics(
    researcherId: String,
    publicationCount: Long,
    distinctCoauthorCount: Long,
    totalCoauthorOccurrences: Long,
    averageCoauthorsPerPaper: Double,
    maximumCoauthorsOnOnePaper: Long,
    weightedDegree: Double,
    componentId: String,
    communityId: Option[String],
    bridgeScore: Option[Double],
    coreness: Option[Int],
    windowStartYear: Int,
    windowEndYear: Int,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object ResearcherMetrics {

  implicit val rw: ReadWriter[ResearcherMetrics] = macroRW
}

/** A publication venue. */
final case class Venue(
    venueId: String,
    name: String,
    normalizedName: String,
    issn: Option[String],
    venueType: Option[String],
    publisher: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object Venue {

  implicit val rw: ReadWriter[Venue] = macroRW
}

/** An affiliated institution. */
final case class Institution(
    institutionId: String,
    name: String,
    normalizedName: String,
    countryCode: Option[String],
    rorId: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object Institution {

  implicit val rw: ReadWriter[Institution] = macroRW
}

/** A research topic. */
final case class Topic(
    topicId: String,
    name: String,
    normalizedName: String,
    openalexTopicId: Option[String],
    parentTopicId: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object Topic {

  implicit val rw: ReadWriter[Topic] = macroRW
}

/** An entity-resolution decision, with everything needed to audit it.
  *
  * The record preserves the source record id, the candidate target id, the feature map, the rules
  * that fired, the model or prompt version when one was used, the confidence, the outcome, the
  * reason codes, the decision instant, and the run id, as the linkage policy requires.
  */
final case class MatchDecision(
    sourceId: String,
    targetId: String,
    features: Map[String, Double],
    decision: MatchOutcome,
    confidence: Double,
    reasonCodes: Vector[String],
    policyVersion: String,
    runId: String,
    rulesFired: Vector[String],
    modelVersion: Option[String],
    decidedAtUtc: Instant,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object MatchDecision {

  implicit val rw: ReadWriter[MatchDecision] = macroRW
}

/** One node of the research graph. */
final case class GraphNode(
    nodeId: String,
    nodeType: GraphNodeType,
    label: String,
    properties: Map[String, String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object GraphNode {

  implicit val rw: ReadWriter[GraphNode] = macroRW
}

/** One edge of the research graph.
  *
  * `directed` records the physical representation. A logically undirected edge type
  * (`GraphEdgeType.undirected`) stores `fromId < toId` regardless of `directed`.
  */
final case class GraphEdge(
    edgeId: String,
    fromId: String,
    edgeType: GraphEdgeType,
    toId: String,
    properties: Map[String, String],
    directed: Boolean,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object GraphEdge {

  implicit val rw: ReadWriter[GraphEdge] = macroRW
}

/** One retrievable piece of evidence supporting an answer. */
final case class EvidenceItem(
    evidenceId: String,
    evidenceType: EvidenceType,
    workId: String,
    sourceUri: String,
    chunkId: Option[String],
    graphPath: Option[Vector[String]],
    score: Double,
    text: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object EvidenceItem {

  implicit val rw: ReadWriter[EvidenceItem] = macroRW
}

/** A container of evidence items gathered for one query.
  *
  * The bundle carries its own provenance for the retrieval run; each item carries the provenance of
  * the record it was derived from.
  */
final case class EvidenceBundle(
    bundleId: String,
    queryId: String,
    items: Vector[EvidenceItem],
    createdAtUtc: Instant,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object EvidenceBundle {

  implicit val rw: ReadWriter[EvidenceBundle] = macroRW
}

/** A deterministic plan of graph operations for one question. */
final case class QueryPlan(
    queryPlanId: String,
    question: String,
    operations: Vector[QueryOperation],
    graphWindow: TimeWindow,
    researcherIds: Vector[String],
    institutionIds: Vector[String],
    topicIds: Vector[String],
    maxHops: Int,
    resultLimit: Int,
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object QueryPlan {

  implicit val rw: ReadWriter[QueryPlan] = macroRW
}

/** One assertion in an answer, tied to the evidence that supports it.
  *
  * `verificationStatus` is closed so the answer contract cannot drift into free text, and
  * `uncertainty` is optional so an abstention or a caveat can be expressed without inventing a
  * second claim.
  */
final case class AnswerClaim(
    claimId: String,
    text: String,
    evidenceIds: Vector[String],
    verificationStatus: VerificationStatus,
    uncertainty: Option[String],
    confidence: Option[Double],
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object AnswerClaim {

  implicit val rw: ReadWriter[AnswerClaim] = macroRW
}

/** The complete answer to one question. */
final case class AnswerResponse(
    answerId: String,
    queryId: String,
    question: String,
    claims: Vector[AnswerClaim],
    usedEvidenceIds: Vector[String],
    graphWindow: TimeWindow,
    generatedAtUtc: Instant,
    modelId: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object AnswerResponse {

  implicit val rw: ReadWriter[AnswerResponse] = macroRW
}
