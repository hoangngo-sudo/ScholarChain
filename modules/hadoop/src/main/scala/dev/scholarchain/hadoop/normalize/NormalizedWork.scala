package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.Topic
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord

/** The normalised projection of one source record.
  *
  * Every normalizer returns this bundle so the job layer never has to re-derive the parts:
  *
  *   - `work` is the core [[dev.scholarchain.core.domain.WorkRecord]], including its ordered
  *     [[dev.scholarchain.core.domain.AuthorMention]] vector;
  *   - `authorMentions` is the same vector, hoisted for direct writing to `author-mention/`;
  *   - `sourceAuthors` is the source-faithful observation of each author position, including the
  *     source record id and every source-specific identifier;
  *   - `institutions` is every affiliation the source record actually named, deduplicated by
  *     `institutionId` in first-appearance order, hoisted for writing to `institution/`;
  *   - `topics` is every topic the source record actually named, deduplicated by `topicId` in
  *     first-appearance order, hoisted for writing to `topic/`.
  *
  * `institutions` and `topics` are EMPTY for a source that carries neither (DBLP, ORCID and
  * OpenCitations in Phase 4). An empty vector therefore means "the source said nothing", never "the
  * value was dropped": no id is invented to fill the gap.
  */
final case class NormalizedWork(
    work: WorkRecord,
    authorMentions: Vector[AuthorMention],
    sourceAuthors: Vector[SourceAuthorRecord],
    institutions: Vector[Institution] = Vector.empty,
    topics: Vector[Topic] = Vector.empty
)

/** Transform versions recorded in `Provenance.transformVersion`.
  *
  * A change to a normalisation rule must change the version string, because
  * `reject/.../reason=<code>/` and every derived record carry it. None of these values is a
  * timestamp; they are stable literals.
  */
object NormalizerVersions {

  val Dblp: String = "phase-4-b1/dblp-1"

  val OpenAlex: String = "phase-4-b1/openalex-1"

  val Orcid: String = "phase-4-b1/orcid-1"

  val Crossref: String = "phase-4-b1/crossref-1"

  val OpenCitations: String = "phase-4-b1/opencitations-1"
}
