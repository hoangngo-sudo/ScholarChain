package dev.scholarchain.spark.model

/** One author observation, kept whether or not an identity claim covers it.
  *
  * The record is never dropped and never promoted. When a Phase 5 cluster with `conflicted = false`
  * claims this mention, `resolutionStatus` is `RESOLVED` and `resolvedIdentityId` carries the
  * cluster's identity. Otherwise the row stays `UNRESOLVED`, keeps its own source record id, and is
  * still the endpoint of any `AUTHORED` edge it has.
  *
  * @param authorMentionId
  *   the stable mention id from the Phase 4 export
  * @param workId
  *   the work the mention appears on
  * @param displayName
  *   the name exactly as observed
  * @param normalizedName
  *   the upstream folded name; never used here to decide an identity
  * @param position
  *   the zero-based author position as the source stated it
  * @param resolutionStatus
  *   [[ResolutionStatus.Resolved]] or [[ResolutionStatus.Unresolved]]
  * @param resolvedIdentityId
  *   the Phase 5 identity id, only when the status is resolved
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
    affiliationInstitutionIds: Seq[String],
    resolutionStatus: String,
    resolvedIdentityId: Option[String],
    provenance: ProvenanceRef,
    window: GraphWindow
) {

  /** True when a Phase 5 cluster claimed this mention. */
  def isResolved: Boolean = resolutionStatus == ResolutionStatus.Resolved
}

/** One `AUTHORED` relation: an author mention (or the researcher it resolved to) wrote a work.
  *
  * The edge is the authorship fact, not a coauthorship fact. Coauthorship is derived from two
  * `AUTHORED` edges on the same work in order S2, where self-pairs produced by identity resolution
  * are dropped and counted.
  *
  * @param edgeId
  *   a deterministic id over `(mentionId, workId)` produced by the repository's stable-id formula
  * @param mentionId
  *   the author-mention this edge is evidence for; always present, resolved or not
  * @param authorKind
  *   [[AuthorKind.Researcher]] when the endpoint is a person node, [[AuthorKind.UnresolvedMention]]
  *   otherwise
  * @param authorId
  *   the identity id for a researcher endpoint, the mention id for an unresolved endpoint
  */
final case class AuthoredEdge(
    edgeId: String,
    mentionId: String,
    authorKind: String,
    authorId: String,
    workId: String,
    position: Int,
    year: Option[Int],
    source: String,
    provenance: ProvenanceRef,
    window: GraphWindow
)
