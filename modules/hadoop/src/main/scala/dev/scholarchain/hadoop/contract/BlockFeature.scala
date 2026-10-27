package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion

/** One blocking member with every field a later match-feature job needs.
  *
  * This record is deliberately self-contained. A member is emitted once per assigned block bucket,
  * carrying the name, initials, co-author context, title, year, venue and affiliation it was
  * blocked on, so the match-feature job can compare two members of a bucket without re-reading
  * `source-author`, `work` or any other job's output. Re-reading those outputs would let a second
  * job depend on the exact shape of a third, and a re-run of one job would silently change the
  * inputs of another.
  *
  * Field contract:
  *
  *   - `blockKey` is the BUCKET key, not the base key: it ends in `#<bucketIndex>` when the base
  *     block was split, and equals the base key only for a single-bucket block;
  *   - `memberId` is a stable id, never a position in a list: an author-mention id
  *     ([[dev.scholarchain.hadoop.ids.HadoopStableIds.authorMentionId]]) for a member of kind
  *     [[BlockFeature.MemberKindAuthor]] and the work id for a member of kind
  *     [[BlockFeature.MemberKindWork]];
  *   - `memberKind` is one of the two closed values above; a future member class adds a value and a
  *     schema version, it never reuses a string;
  *   - `displayName` is preserved exactly as the source published it, because the normalised form
  *     is for blocking and matching, never for display;
  *   - `normalizedName` and `initials` are [[dev.scholarchain.hadoop.ids.NameNormalizer]] output,
  *     so a consumer never re-normalises;
  *   - `coauthorContext` is a sorted, distinct vector of normalised co-author names. It is empty
  *     when the input record did not carry the other authors of the work;
  *   - `title`, `year`, `venue` and `affiliation` are `null`-free: an absent value is `None` /
  *     `""`, never a placeholder string;
  *   - `workId` is the work the member was observed on, and `position` is the zero-based author
  *     position, `None` for a work member;
  *   - `orcid`, `openalexAuthorId` and `dblpAuthorId` are the author identifiers the observation
  *     actually carried, and `doi` / `arxivId` are the work identifiers the observation actually
  *     carried. No identifier is ever inferred from a name, and an absent identifier is `None`,
  *     never `""`. The fields are the last five constructor parameters and default to `None`, so a
  *     record written before they existed still decodes: a missing field reads back as `None` and
  *     never as a silent empty identifier;
  *   - `schemaVersion` and `provenance` are mandatory and copied from the input record. No job
  *     reads a clock, so a re-run of the same manifest writes byte-identical provenance.
  *
  * Ordering: two features of the same member differ only in `blockKey`, so a consumer sorting by
  * `(blockKey, memberId)` gets a deterministic order for a fixed input and configuration.
  */
final case class BlockFeature(
    blockKey: String,
    memberId: String,
    memberKind: String,
    source: SourceType,
    displayName: String,
    normalizedName: String,
    initials: String,
    coauthorContext: Vector[String],
    title: String,
    year: Option[Int],
    venue: Option[String],
    affiliation: Option[String],
    workId: String,
    position: Option[Int],
    schemaVersion: SchemaVersion,
    provenance: Provenance,
    orcid: Option[String] = None,
    openalexAuthorId: Option[String] = None,
    dblpAuthorId: Option[String] = None,
    doi: Option[String] = None,
    arxivId: Option[String] = None
)

object BlockFeature {

  /** The member kind of one author observation. */
  val MemberKindAuthor: String = "author"

  /** The member kind of one bibliographic work. */
  val MemberKindWork: String = "work"

  /** The closed member-kind vocabulary, in a fixed order. */
  val memberKinds: Vector[String] = Vector(MemberKindAuthor, MemberKindWork)

  /** True when `memberKind` is one of [[memberKinds]]. */
  def isMemberKind(candidate: String): Boolean = memberKinds.contains(candidate)

  implicit val rw: ReadWriter[BlockFeature] = macroRW
}
