package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.s3vectors.VectorIndexSchema

/** The five entity kinds a semantic document can describe.
  *
  * `wireName` is the vector key's first segment, `primaryIdAttribute` is the metadata key the
  * entity id travels under (each index names its identity differently), and `index` is the vector
  * index the document belongs to. The document type is not repeated here: it is read from the
  * storage layer's index schema by [[SemanticEntityKind.documentTypeOf]], so the two modules cannot
  * drift apart.
  */
sealed trait SemanticEntityKind extends Product with Serializable {

  /** The vector key's entity-kind segment. */
  def wireName: String

  /** The metadata key the entity id is written under. */
  def primaryIdAttribute: String

  /** The vector index name this kind belongs to. */
  def index: String
}

object SemanticEntityKind {

  case object Researcher extends SemanticEntityKind {
    val wireName: String = "researcher"
    val primaryIdAttribute: String = "researcherId"
    val index: String = "researcher-profile-v1"
  }

  case object Community extends SemanticEntityKind {
    val wireName: String = "community"
    val primaryIdAttribute: String = "communityId"
    val index: String = "collaboration-community-v1"
  }

  case object Paper extends SemanticEntityKind {
    val wireName: String = "paper"
    val primaryIdAttribute: String = "workId"
    val index: String = "paper-abstract-v1"
  }

  case object CollaborationPath extends SemanticEntityKind {
    val wireName: String = "collaboration-path"
    val primaryIdAttribute: String = "pathId"
    val index: String = "collaboration-path-v1"
  }

  case object TopicInstitutionSummary extends SemanticEntityKind {
    val wireName: String = "topic-institution-summary"
    val primaryIdAttribute: String = "topicId"
    val index: String = "topic-institution-summary-v1"
  }

  /** Every kind, in a fixed order. */
  val All: Vector[SemanticEntityKind] =
    Vector(Researcher, Community, Paper, CollaborationPath, TopicInstitutionSummary)

  /** The document type the storage layer declares for the kind's index.
    *
    * The lookup is authoritative: it comes from [[VectorIndexSchema]], so a rendered document can
    * never claim a document type the index contract does not carry. The wire name is used only as a
    * defensive fallback, and a test asserts the fallback never fires.
    */
  def documentTypeOf(kind: SemanticEntityKind): String =
    VectorIndexSchema.byName(kind.index).map(_.documentType).getOrElse(kind.wireName)

  /** The kind whose index declares `documentType`, if any.
    *
    * The mapping is derived from the same authoritative schema lookup as [[documentTypeOf]], so a
    * retrieved document type can never be resolved to a kind the index contract does not declare.
    * An unknown or null type is `None`; the caller drops the hit rather than inventing an identity.
    */
  def fromDocumentType(documentType: String): Option[SemanticEntityKind] =
    if (documentType == null) None
    else All.find(kind => documentTypeOf(kind) == documentType)
}

/** One hop of a rendered collaboration path.
  *
  * `fromName` and `toName` are names chosen by the metric store, not recomputed here. `years` and
  * `supportingWorkIds` are rendered sorted; hops themselves keep the path order they arrive in,
  * because a path is an ordered sequence.
  */
final case class PathHop(
    fromName: String,
    toName: String,
    weight: Int,
    years: Vector[Int],
    supportingWorkIds: Vector[String]
)

/** Closed input record for a researcher profile.
  *
  * Every metric field is optional: a metric the metric store did not supply is `None` and is
  * omitted from the rendered document entirely, never rendered as `0` or `null`.
  */
final case class ResearcherProfileInput(
    researcherId: String,
    displayName: String,
    identityScope: String,
    topics: Vector[String],
    institutions: Vector[String],
    coauthorNames: Vector[String],
    publicationCount: Option[Long],
    distinctCoauthorCount: Option[Long],
    maxTeamSize: Option[Int],
    weightedDegree: Option[Double],
    componentId: Option[String],
    yearStart: Option[Int],
    yearEnd: Option[Int],
    sourceDataset: String,
    evidenceWorkIds: Vector[String]
)

/** Closed input record for a collaboration community profile. */
final case class CommunityProfileInput(
    communityId: String,
    identityScope: String,
    memberCount: Int,
    topMemberNames: Vector[String],
    sharedTopics: Vector[String],
    institutions: Vector[String],
    yearStart: Option[Int],
    yearEnd: Option[Int],
    sourceDataset: String
)

/** Closed input record for one paper summary. */
final case class PaperSummaryInput(
    workId: String,
    title: String,
    abstractText: Option[String],
    year: Option[Int],
    venue: Option[String],
    authorNames: Vector[String],
    topics: Vector[String],
    sourceDataset: String
)

/** Closed input record for a collaboration path summary. */
final case class CollaborationPathInput(
    pathId: String,
    researcherId: String,
    hops: Vector[PathHop],
    yearStart: Option[Int],
    yearEnd: Option[Int],
    sourceDataset: String
)

/** Closed input record for a topic/institution summary.
  *
  * One summary describes a (topic, institution) pair, so the rendered document's entity id is the
  * composite `topicId + "@" + institutionId`; `topicId` alone would make two institutions of the
  * same topic indistinguishable.
  */
final case class TopicInstitutionSummaryInput(
    topicId: String,
    institutionId: String,
    topicLabel: String,
    institutionLabel: String,
    researcherCount: Int,
    representativeResearcherNames: Vector[String],
    yearStart: Option[Int],
    yearEnd: Option[Int],
    sourceDataset: String
)

/** One deterministic chunk of a rendered document.
  *
  * `chunkIndex` is 1-based and matches the numeric suffix of `chunkId` (`<documentId>-c<index>`),
  * so the two can never disagree. `textHash` is the lowercase-hex SHA-256 of exactly this chunk's
  * UTF-8 bytes.
  */
final case class SemanticChunk(chunkIndex: Int, chunkId: String, text: String, textHash: String)

/** A rendered semantic document, ready to be chunked, embedded and written.
  *
  * `body` is produced only by a deterministic renderer: no clock, locale, random source or
  * environment value enters it. `textHash` is the SHA-256 of the exact bytes of `body`, which is
  * what binds a vector key to a text.
  *
  * @param kind
  *   the entity kind the document describes
  * @param entityId
  *   the stable id of the described entity
  * @param documentType
  *   the document type declared by the index schema for `index`
  * @param index
  *   the vector index the document belongs to
  * @param title
  *   a short deterministic label
  * @param body
  *   the rendered text, ending with exactly one newline
  * @param chunks
  *   chunks when already produced; empty from a renderer
  * @param sourceDataset
  *   the dataset the evidence came from
  * @param yearStart
  *   optional first year of the document's window
  * @param yearEnd
  *   optional last year of the document's window
  * @param topicId
  *   optional topic identifier
  * @param institutionId
  *   optional institution identifier
  */
final case class SemanticDocument(
    kind: SemanticEntityKind,
    entityId: String,
    documentType: String,
    index: String,
    title: String,
    body: String,
    chunks: Vector[SemanticChunk],
    sourceDataset: String,
    yearStart: Option[Int],
    yearEnd: Option[Int],
    topicId: Option[String],
    institutionId: Option[String]
) {

  /** SHA-256 of the exact UTF-8 bytes of [[body]]. */
  def textHash: String = EmbeddingFingerprint.textHashOf(body)

  /** Whether `index` and `documentType` agree with the kind's declared index schema. */
  def matchesDeclaredSchema: Boolean =
    index == kind.index &&
      VectorIndexSchema.byName(index).exists(_.documentType == documentType)
}
