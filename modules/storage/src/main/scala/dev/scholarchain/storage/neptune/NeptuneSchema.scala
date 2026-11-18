package dev.scholarchain.storage.neptune

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.port.EdgeSpec
import dev.scholarchain.storage.port.VertexSpec

/** The Neptune schema Phase 7 defines: six vertex labels and eight relationship types.
  *
  * ## Only two relationship types have Phase 6 source rows today
  *
  * The Phase 6 export produces `authored-edges` (`AUTHORED`) and `coauthored-with`
  * (`COAUTHORED_WITH`). The other six relationship types are **defined here** so the loader can
  * accept them the moment a source table exists, and so the assignment's eight-type requirement is
  * met in the schema rather than claimed in prose. Phase 7 does not invent rows for them; the S9
  * report records which types have source data and which do not. This is stated, not hidden.
  *
  * ## The sixth label is decided, not pending
  *
  * The human architect ratified Option C1 — an explicit `SourceRecord` vertex — on 2026-11-12
  * (`phase-11/derived-from-schema-decision.md`). This file **implements that existing decision**;
  * it is not requesting the label again. The label exists so a `DERIVED_FROM` edge can target a
  * real vertex instead of a dangling upstream key.
  *
  * **No Phase 6 job emits `SourceRecord` vertices yet, so the label is defined and empty.** It is
  * not evidence that the graph is populated; it is the schema a future load must satisfy.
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

  /** The upstream source record a curated artefact was derived from (Option C1, ratified
    * 2026-11-12).
    *
    * The vertex id is **minted**, not copied: `sch1:` followed by
    * `sha256(source ␀ sourceRecordId)`. Because that digest is a pure function of the two values, a
    * reload of the same upstream record produces the same id and merges onto the same vertex — the
    * loader stays idempotent.
    *
    * The raw upstream key (`sourceRecordId`, for example a DBLP or DOI identifier) is retained as a
    * **property** rather than used as the id. That keeps provenance readable and survives
    * re-derivation: the graph can still say which upstream record a node came from even though the
    * id itself is opaque hex. `ingestedRunId` records the run that minted the vertex so a load is
    * traceable to its manifest. No Phase 6 job emits these vertices yet — the label is defined and
    * empty (see the object comment).
    */
  val SourceRecordNode: VertexSpec = VertexSpec(
    label = "SourceRecord",
    idColumn = "sourceRecordVertexId",
    properties = Vector("source", "sourceRecordId", "ingestedRunId"),
    requiredNonEmpty = Vector("source", "sourceRecordId")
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

  /** Targets the `SourceRecord` vertex, so both endpoints are real ScholarChain vertices.
    *
    * Option C1 (ratified 2026-11-12) replaced the earlier opaque-endpoint exemption. Previously
    * `~to` was the raw upstream `sourceRecordId` (for example `dblp:conf/...`) — an identifier that
    * is not a vertex — which would have produced a **dangling edge** once rows existed. Now `~to`
    * is `sourceRecordVertexId`, the minted `sch1:` id of a `SourceRecord` node, so stable-id
    * validation applies to it exactly as it does to every other endpoint. The raw key remains a
    * property of that node, not of this edge.
    */
  val DerivedFromEdge: EdgeSpec = EdgeSpec(
    relType = "DERIVED_FROM",
    idColumn = "edgeId",
    fromColumn = "derivedId",
    toColumn = "sourceRecordVertexId",
    properties = Vector("source", "transformVersion"),
    requiredNonEmpty = Vector("source")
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

  /** Every vertex spec, in assignment order with `SourceRecord` appended as the sixth label. */
  val AllVertexSpecs: Vector[VertexSpec] =
    Vector(ResearcherNode, WorkNode, VenueNode, InstitutionNode, TopicNode, SourceRecordNode)

  /** Assert the defined types cover the assignment's eight relationship names exactly. */
  def definesAllRequiredTypes: Boolean =
    AllEdgeSpecs.map(_.relType).toSet == StorageNames.NeptuneRelationshipTypes.toSet
}
