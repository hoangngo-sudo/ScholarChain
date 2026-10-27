package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** The identifier scheme names Phase 4 can emit. */
object IdentifierScheme {

  val Doi = "doi"
  val Arxiv = "arxiv"
  val Orcid = "orcid"
  val OpenAlex = "openalex"
  val Pmid = "pmid"
  val Omid = "omid"
  val Dblp = "dblp"

  val All: Vector[String] = Vector(Doi, Arxiv, Orcid, OpenAlex, Pmid, Omid, Dblp)
}

/** One normalised identifier plus the source record that produced it.
  *
  * `normalizedKey` is the canonical value in the scheme's own form: DOI lower-case without a
  * resolver prefix, ORCID in `dddd-dddd-dddd-dddX` shape, OpenAlex as bare `W...`/`A...`/`I...`,
  * OMID with its `br/`/`ra/` class prefix but without `omid:` (the `scheme` field carries that).
  *
  * `sourceRecordId` is preserved verbatim so a join result can always be traced back to the exact
  * source record.
  */
final case class IdentifierKey(
    normalizedKey: String,
    scheme: String,
    source: SourceType,
    sourceRecordId: String
)

object IdentifierKey {

  implicit val rw: ReadWriter[IdentifierKey] = macroRW
}

/** The claim "this source identifier refers to this entity", with an explicit conflict marker.
  *
  * `conflict` is set by the identifier join when one normalised key points at more than one entity
  * or one entity carries conflicting keys. A conflict is data, not an exception: the record is
  * still written, and the job counts it.
  */
final case class IdentityLink(
    identifierKey: IdentifierKey,
    entityKind: String,
    entityId: String,
    source: SourceType,
    sourceRecordId: String,
    conflict: Boolean,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object IdentityLink {

  implicit val rw: ReadWriter[IdentityLink] = macroRW
}
