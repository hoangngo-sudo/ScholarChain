package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.VertexSpec

/** The Neptune schema Phase 7 defines: five vertex labels and eight relationship types.
  *
  * ## Only two relationship types have Phase 6 source rows today
  *
  * The Phase 6 export produces `authored-edges` (`AUTHORED`) and `coauthored-with`
  * (`COAUTHORED_WITH`). The other six relationship types are **defined here** so the loader can
  * accept them the moment a source table exists, and so the assignment's eight-type requirement is
  * met in the schema rather than claimed in prose. Phase 7 does not invent rows for them; the S9
  * report records which types have source data and which do not. This is stated, not hidden.
  */
object NeptuneSchema {

  val ResearcherNode: VertexSpec = VertexSpec(
    label = "Researcher",
    idColumn = "identityId",
    properties = Vector(
      "identityStatus",
      "clusterId",
      "memberCount",
      "clusterPolicyVersion",
      "windowStartYear",
      "windowEndYear"
    ),
    requiredNonEmpty = Vector("identityStatus")
  )

  val WorkNode: VertexSpec = VertexSpec(
    label = "Work",
    idColumn = "workId",
    properties = Vector(
      "source",
      "sourceRecordId",
      "title",
      "year",
      "venueId",
      "doi",
      "arxivId"
    ),
    requiredNonEmpty = Vector("source", "sourceRecordId", "title")
  )

  val VenueNode: VertexSpec = VertexSpec(
    label = "Venue",
    idColumn = "venueId",
    properties = Vector("name", "issn", "venueType", "publisher"),
    requiredNonEmpty = Vector("name")
  )

  val InstitutionNode: VertexSpec = VertexSpec(
    label = "Institution",
    idColumn = "institutionId",
    properties = Vector("name", "countryCode", "rorId"),
    requiredNonEmpty = Vector("name")
  )

  val TopicNode: VertexSpec = VertexSpec(
    label = "Topic",
    idColumn = "topicId",
    properties = Vector("name", "source"),
    requiredNonEmpty = Vector("name", "source")
  )

  /** `COAUTHORED_WITH` carries the coauthor-edge properties the assignment names, plus the evidence
    * pointer (`evidenceWorkIds`) that makes the edge traceable to supporting work.
    */
  val CoauthorEdge: EdgeSpec = EdgeSpec(
    relType = "COAUTHORED_WITH",
    idColumn = "pairKey",
    fromColumn = "researcherA",
    toColumn = "researcherB",
    properties = Vector(
      "jointPublicationCount",
      "firstCollaborationYear",
      "lastCollaborationYear",
      "identityProvenance",
      "windowStartYear",
      "windowEndYear",
      "evidenceWorkIds",
      "evidenceSnapshotIds",
      "evidenceTruncated",
      "observationCount"
    ),
    requiredNonEmpty = Vector(
      "jointPublicationCount",
      "firstCollaborationYear",
      "lastCollaborationYear",
      "evidenceWorkIds",
      "windowStartYear",
      "windowEndYear"
    ),
    stableIdListProperties = Vector("evidenceWorkIds"),
    stableIdColumns = Vector("pairKey", "researcherA", "researcherB")
  )

  val AuthoredEdge: EdgeSpec = EdgeSpec(
    relType = "AUTHORED",
    idColumn = "edgeId",
    fromColumn = "authorId",
    toColumn = "workId",
    properties = Vector("authorKind", "position", "year", "source"),
    requiredNonEmpty = Vector("authorKind", "position", "source"),
    stableIdColumns = Vector("edgeId", "authorId", "workId")
  )

  val PublishedInEdge: EdgeSpec = EdgeSpec(
    relType = "PUBLISHED_IN",
    idColumn = "edgeId",
    fromColumn = "workId",
    toColumn = "venueId",
    properties = Vector("source"),
    requiredNonEmpty = Vector("source")
  )

  val AffiliatedWithEdge: EdgeSpec = EdgeSpec(
    relType = "AFFILIATED_WITH",
    idColumn = "edgeId",
    fromColumn = "researcherId",
    toColumn = "institutionId",
    properties = Vector("source", "observedYear"),
    requiredNonEmpty = Vector("source")
  )

  val HasTopicEdge: EdgeSpec = EdgeSpec(
    relType = "HAS_TOPIC",
    idColumn = "edgeId",
    fromColumn = "fromId",
    toColumn = "topicId",
    properties = Vector("source", "fromLabel"),
    requiredNonEmpty = Vector("source")
  )

  val ResolvesToEdge: EdgeSpec = EdgeSpec(
    relType = "RESOLVES_TO",
    idColumn = "edgeId",
    fromColumn = "mentionId",
    toColumn = "resolvedIdentityId",
    properties = Vector("resolutionStatus", "source"),
    requiredNonEmpty = Vector("resolutionStatus")
  )

  val DerivedFromEdge: EdgeSpec = EdgeSpec(
    relType = "DERIVED_FROM",
    idColumn = "edgeId",
    fromColumn = "derivedId",
    toColumn = "sourceRecordId",
    properties = Vector("source", "transformVersion"),
    requiredNonEmpty = Vector("source"),
    // `sourceRecordId` is the upstream source's own record key (for example a DBLP or DOI
    // identifier), not a ScholarChain `sch1:` id. It is a provenance reference, so it is exempt
    // explicitly rather than silently failing stable-id validation when a source table exists.
    opaqueEndpointColumns = Vector("sourceRecordId")
  )

  val SupportedByEdge: EdgeSpec = EdgeSpec(
    relType = "SUPPORTED_BY",
    idColumn = "edgeId",
    fromColumn = "claimId",
    toColumn = "evidenceId",
    properties = Vector("source", "evidenceType"),
    requiredNonEmpty = Vector("source", "evidenceType")
  )

  /** Every edge spec, in assignment order. */
  val AllEdgeSpecs: Vector[EdgeSpec] = Vector(
    AuthoredEdge,
    CoauthorEdge,
    PublishedInEdge,
    AffiliatedWithEdge,
    HasTopicEdge,
    ResolvesToEdge,
    DerivedFromEdge,
    SupportedByEdge
  )

  /** Every vertex spec. */
  val AllVertexSpecs: Vector[VertexSpec] =
    Vector(ResearcherNode, WorkNode, VenueNode, InstitutionNode, TopicNode)

  /** Assert the defined types cover the assignment's eight relationship names exactly. */
  def definesAllRequiredTypes: Boolean =
    AllEdgeSpecs.map(_.relType).toSet == StorageNames.NeptuneRelationshipTypes.toSet
}
