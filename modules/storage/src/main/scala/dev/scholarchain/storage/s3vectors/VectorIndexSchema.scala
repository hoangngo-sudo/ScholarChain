package dev.scholarchain.storage.s3vectors

import dev.scholarchain.storage.config.StorageNames

/** One vector index's metadata contract.
  *
  * `allowedMetadataKeys` is the closed set of filterable metadata keys the index accepts. The
  * assignment permits filters for researcher, year window, source, topic, institution, community
  * and document type; each index declares the subset it actually carries. An unknown key is a
  * rejected vector, so a filter can never silently match nothing because of a typo'd key.
  *
  * `requiresTextRef` marks indexes whose payload is long text (a profile or an abstract). For those
  * the long text lives in ordinary S3 and only `textRef` travels in metadata; a record with no
  * `textRef` is rejected, which is how the gate's "long text is not stuffed into vector metadata"
  * is enforced in code.
  *
  * Phase 8 added the embedding-identity keys (`modelVersion`, `textHash`, `runId`), the optional
  * filter keys (`source`, `yearStart`, `yearEnd`, `topicId`, `institutionId`, `pathId`) and the
  * ordinary-S3 text pointer (`textRef`) to the allow-lists below. The index names,
  * `requiresTextRef` flags and document types are unchanged, and every allow-list stays at or below
  * [[dev.scholarchain.storage.model.VectorMetadataPolicy.MaxKeys]].
  */
final case class IndexDefinition(
    name: String,
    allowedMetadataKeys: Set[String],
    requiresTextRef: Boolean,
    documentType: String
)

/** The five required vector indexes and their metadata contracts. */
object VectorIndexSchema {

  val ResearcherProfile: IndexDefinition = IndexDefinition(
    name = "researcher-profile-v1",
    allowedMetadataKeys = Set(
      "researcherId",
      "identityScope",
      "source",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "yearStart",
      "yearEnd",
      "topicId",
      "institutionId",
      "textRef"
    ),
    requiresTextRef = true,
    documentType = "researcher-profile"
  )

  val CollaborationCommunity: IndexDefinition = IndexDefinition(
    name = "collaboration-community-v1",
    allowedMetadataKeys = Set(
      "communityId",
      "identityScope",
      "yearStart",
      "yearEnd",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "source",
      "topicId",
      "institutionId",
      "textRef"
    ),
    requiresTextRef = false,
    documentType = "collaboration-community"
  )

  val PaperAbstract: IndexDefinition = IndexDefinition(
    name = "paper-abstract-v1",
    allowedMetadataKeys = Set(
      "workId",
      "source",
      "yearStart",
      "yearEnd",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "topicId",
      "institutionId",
      "textRef"
    ),
    requiresTextRef = true,
    documentType = "paper-abstract"
  )

  val CollaborationPath: IndexDefinition = IndexDefinition(
    name = "collaboration-path-v1",
    allowedMetadataKeys = Set(
      "researcherId",
      "communityId",
      "yearStart",
      "yearEnd",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "source",
      "topicId",
      "pathId",
      "textRef"
    ),
    requiresTextRef = false,
    documentType = "collaboration-path"
  )

  val TopicInstitutionSummary: IndexDefinition = IndexDefinition(
    name = "topic-institution-summary-v1",
    allowedMetadataKeys = Set(
      "topicId",
      "institutionId",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "source",
      "yearStart",
      "yearEnd",
      "textRef"
    ),
    requiresTextRef = false,
    documentType = "topic-institution-summary"
  )

  val All: Vector[IndexDefinition] =
    Vector(
      ResearcherProfile,
      CollaborationCommunity,
      PaperAbstract,
      CollaborationPath,
      TopicInstitutionSummary
    )

  /** True when [[All]] covers exactly the assignment's five index names. */
  def definesAllRequiredIndexes: Boolean =
    All.map(_.name).toSet == StorageNames.RequiredVectorIndexes.toSet

  /** The definition for a name, if it is one of the five. */
  def byName(name: String): Option[IndexDefinition] = All.find(_.name == name)
}
