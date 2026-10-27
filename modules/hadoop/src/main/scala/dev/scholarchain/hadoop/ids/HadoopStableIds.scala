package dev.scholarchain.hadoop.ids

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId

/** The deterministic identifier formulas Phase 4 owns.
  *
  * Every id is built with [[dev.scholarchain.core.ids.StableId]], i.e.
  * `"sch1:" + lowercaseHex(SHA-256(payload))` over length-prefixed UTF-8 fields separated by
  * U+001F. No function here reads a clock, a random source, a locale or a host name, so the same
  * logical input always produces the same id.
  *
  * Inputs are caller-validated (exactly like `StableId.of`): these functions never trim, lower-case
  * or reorder, because the caller owns canonicalisation.
  */
object HadoopStableIds {

  /** Identity-rule version hashed into a ScholarChain-owned researcher id. */
  val IdentityVersion: String = "phase-4-orcid-identity-1"

  /** Node kind for an author mention. */
  val AuthorMentionKind: String = "author-mention"

  /** Node kind for a coauthorship observation. */
  val CoauthorPairObservationKind: String = "coauthor-pair-observation"

  /** Node kind for a publication team. */
  val PublicationTeamKind: String = "publication-team"

  /** Node kind for a venue. */
  val VenueKind: String = "venue"

  /** Author-mention id.
    *
    * {{{
    * StableId.of("author-mention", Vector(workId, position.toString, normalizedName))
    * }}}
    *
    * `position` is the zero-based printed position and `normalizedName` is
    * [[dev.scholarchain.hadoop.ids.NameNormalizer.normalizeName]] output. Two authors of the same
    * work at different positions get different ids even when they share a name.
    */
  def authorMentionId(workId: String, position: Int, normalizedName: String): String =
    StableId.of(AuthorMentionKind, Vector(workId, position.toString, normalizedName))

  /** Coauthorship-pair-observation id.
    *
    * {{{
    * StableId.of("coauthor-pair-observation", Vector(canonicalA, canonicalB, workId))
    * }}}
    *
    * `canonicalA` and `canonicalB` are the pair's mention ids in ascending lexicographic order; use
    * [[canonicalPair]] to obtain them. The logical pair is undirected, and the work id is part of
    * the payload so the same two people collaborating twice are two observations, not one.
    */
  def coauthorPairObservationId(canonicalA: String, canonicalB: String, workId: String): String =
    StableId.of(CoauthorPairObservationKind, Vector(canonicalA, canonicalB, workId))

  /** Publication-team id.
    *
    * {{{
    * StableId.of("publication-team", Vector(workId, orderedAuthorMentionIds.mkString("\u001f")))
    * }}}
    *
    * The inner U+001F join is unambiguous because [[StableId]] length-prefixes the whole second
    * field. Order is preserved: reordering the author list produces a different team id, because a
    * different author order is a different observation.
    */
  def publicationTeamId(workId: String, orderedAuthorMentionIds: Vector[String]): String =
    StableId.of(PublicationTeamKind, Vector(workId, orderedAuthorMentionIds.mkString("\u001f")))

  /** Venue id for a normalised venue name.
    *
    * {{{
    * StableId.of("venue", Vector(source.code, normalizedVenueName))
    * }}}
    *
    * This is an additional Phase 4 formula, not one of the three mandated author/team/pair
    * formulas. The source code is part of the payload so two datasets naming the same journal
    * resolve to different venue ids until entity resolution decides they are the same venue.
    */
  def venueId(source: SourceType, normalizedVenueName: String): String =
    StableId.of(VenueKind, Vector(source.code, normalizedVenueName))

  /** Canonical ascending pair of ids. */
  def canonicalPair(first: String, second: String): (String, String) =
    if (first.compareTo(second) <= 0) (first, second) else (second, first)
}
