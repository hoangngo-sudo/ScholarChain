package dev.scholarchain.spark.io

import dev.scholarchain.spark.model.ProvenanceRef

/** One `author-mention` record from the Phase 4 export.
  *
  * This is the observed author position. It carries no identity: whether the mention resolves to a
  * person is decided only by the Phase 5 `identity-cluster` input.
  */
final case class Phase4AuthorMention(
    authorMentionId: String,
    workId: String,
    displayName: String,
    normalizedName: String,
    position: Int,
    orcid: Option[String],
    dblpAuthorId: Option[String],
    openalexAuthorId: Option[String],
    affiliationInstitutionIds: Seq[String],
    provenance: ProvenanceRef
)

/** One `author-paper` record: the authorship fact used to build `AUTHORED` edges. */
final case class Phase4AuthorPaper(
    authorMentionId: String,
    workId: String,
    position: Int,
    year: Option[Int],
    source: String,
    provenance: ProvenanceRef
)

/** One `team` record: the ordered authormentions of one work. */
final case class Phase4Team(
    teamId: String,
    workId: String,
    orderedAuthorMentionIds: Seq[String],
    teamSize: Int,
    year: Option[Int],
    source: String,
    provenance: ProvenanceRef
)

/** One `work` record, flat. The embedded `authors` array is deliberately not decoded: it is a copy
  * of `author-mention` rows, and reading authorship twice would create two authorities for one
  * fact.
  */
final case class Phase4Work(
    workId: String,
    source: String,
    sourceRecordId: String,
    title: String,
    normalizedTitle: String,
    year: Option[Int],
    venueId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    abstractTextRef: Option[String],
    provenance: ProvenanceRef
)

/** One `venue` record. */
final case class Phase4Venue(
    venueId: String,
    name: String,
    normalizedName: String,
    issn: Option[String],
    venueType: Option[String],
    publisher: Option[String],
    provenance: ProvenanceRef
)

/** One `institution` record. */
final case class Phase4Institution(
    institutionId: String,
    name: String,
    normalizedName: String,
    countryCode: Option[String],
    rorId: Option[String],
    provenance: ProvenanceRef
)

/** One `source-author` record: a per-source author entry, before any identity claim. */
final case class Phase4SourceAuthor(
    workId: String,
    position: Int,
    displayName: String,
    normalizedName: String,
    sourceRecordId: String,
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    affiliationInstitutionIds: Seq[String],
    source: String,
    provenance: ProvenanceRef
)

/** One Phase 4 `researcher` record.
  *
  * These are Phase 4's own identifier-only researcher nodes, read for completeness of the export
  * contract. They are NOT a source of Phase 6 person identity: only a Phase 5 `identity-cluster`
  * record may claim two mentions are the same person.
  */
final case class Phase4Researcher(
    researcherId: String,
    canonicalName: String,
    normalizedName: String,
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    identityVersion: String,
    aliases: Seq[String],
    affiliationInstitutionIds: Seq[String],
    activeStartYear: Option[Int],
    activeEndYear: Option[Int],
    provenance: ProvenanceRef
)

/** One `pair-observation` record: two author mentions observed on the same work. */
final case class Phase4PairObservation(
    pairObservationId: String,
    mentionAId: String,
    mentionBId: String,
    workId: String,
    year: Option[Int],
    positionA: Int,
    positionB: Int,
    source: String,
    provenance: ProvenanceRef
)

/** Strict, closed decoders for the Phase 4 export entities that `Phase4Wire` does not cover.
  *
  * `Phase4Wire` (in `entityResolution`) decodes `block-member`, `match-candidate`, `identifier-key`
  * and `identity-link`; this object covers the remaining entity trees and delegates nothing it
  * could reuse. Every decoder is pinned to wire schema `1.0.0`, closes its schema, and returns the
  * decoder message rather than raising.
  */
object Phase4Decoders {

  private val AuthorMentionFields: Vector[String] = Vector(
    "authorMentionId",
    "workId",
    "displayName",
    "normalizedName",
    "position",
    "orcid",
    "dblpAuthorId",
    "openalexAuthorId",
    "affiliationInstitutionIds",
    "schemaVersion",
    "provenance"
  )

  private val AuthorPaperFields: Vector[String] = Vector(
    "authorMentionId",
    "workId",
    "position",
    "year",
    "source",
    "schemaVersion",
    "provenance"
  )

  private val TeamFields: Vector[String] = Vector(
    "teamId",
    "workId",
    "orderedAuthorMentionIds",
    "teamSize",
    "year",
    "source",
    "schemaVersion",
    "provenance"
  )

  private val WorkFields: Vector[String] = Vector(
    "workId",
    "source",
    "sourceRecordId",
    "title",
    "normalizedTitle",
    "year",
    "venueId",
    "doi",
    "arxivId",
    "authors",
    "abstractTextRef",
    "schemaVersion",
    "provenance"
  )

  private val VenueFields: Vector[String] = Vector(
    "venueId",
    "name",
    "normalizedName",
    "issn",
    "venueType",
    "publisher",
    "schemaVersion",
    "provenance"
  )

  private val InstitutionFields: Vector[String] = Vector(
    "institutionId",
    "name",
    "normalizedName",
    "countryCode",
    "rorId",
    "schemaVersion",
    "provenance"
  )

  private val SourceAuthorFields: Vector[String] = Vector(
    "workId",
    "position",
    "displayName",
    "normalizedName",
    "sourceRecordId",
    "orcid",
    "openalexAuthorId",
    "dblpAuthorId",
    "affiliationInstitutionIds",
    "source",
    "schemaVersion",
    "provenance"
  )

  private val ResearcherFields: Vector[String] = Vector(
    "researcherId",
    "canonicalName",
    "normalizedName",
    "orcid",
    "openalexAuthorId",
    "dblpAuthorId",
    "identityVersion",
    "aliases",
    "affiliationInstitutionIds",
    "activeStartYear",
    "activeEndYear",
    "schemaVersion",
    "provenance"
  )

  private val PairObservationFields: Vector[String] = Vector(
    "pairObservationId",
    "mentionAId",
    "mentionBId",
    "workId",
    "year",
    "positionA",
    "positionB",
    "source",
    "schemaVersion",
    "provenance"
  )

  /** Decode one `author-mention` line. */
  def authorMention(line: String, path: String): Either[String, Phase4AuthorMention] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, AuthorMentionFields, path)
      mentionId <- JsonFields.requiredId(fields, "authorMentionId", path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      displayName <- JsonFields.requiredString(fields, "displayName", path)
      normalizedName <- JsonFields.requiredString(fields, "normalizedName", path)
      position <- JsonFields.requiredInt(fields, "position", path)
      orcid <- JsonFields.optionalString(fields, "orcid", path)
      dblp <- JsonFields.optionalString(fields, "dblpAuthorId", path)
      openalex <- JsonFields.optionalString(fields, "openalexAuthorId", path)
      affiliations <- JsonFields.stringArray(fields, "affiliationInstitutionIds", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4AuthorMention(
      authorMentionId = mentionId,
      workId = workId,
      displayName = displayName,
      normalizedName = normalizedName,
      position = position,
      orcid = orcid,
      dblpAuthorId = dblp,
      openalexAuthorId = openalex,
      affiliationInstitutionIds = affiliations,
      provenance = provenance
    )

  /** Decode one `author-paper` line. */
  def authorPaper(line: String, path: String): Either[String, Phase4AuthorPaper] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, AuthorPaperFields, path)
      mentionId <- JsonFields.requiredId(fields, "authorMentionId", path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      position <- JsonFields.requiredInt(fields, "position", path)
      year <- JsonFields.optionalInt(fields, "year", path)
      source <- JsonFields.sourceCode(fields, "source", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4AuthorPaper(
      authorMentionId = mentionId,
      workId = workId,
      position = position,
      year = year,
      source = source,
      provenance = provenance
    )

  /** Decode one `team` line. */
  def team(line: String, path: String): Either[String, Phase4Team] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, TeamFields, path)
      teamId <- JsonFields.requiredId(fields, "teamId", path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      members <- JsonFields.stringArray(fields, "orderedAuthorMentionIds", path)
      teamSize <- JsonFields.requiredInt(fields, "teamSize", path)
      year <- JsonFields.optionalInt(fields, "year", path)
      source <- JsonFields.sourceCode(fields, "source", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4Team(
      teamId = teamId,
      workId = workId,
      orderedAuthorMentionIds = members,
      teamSize = teamSize,
      year = year,
      source = source,
      provenance = provenance
    )

  /** Decode one `work` line, ignoring the embedded `authors` copy. */
  def work(line: String, path: String): Either[String, Phase4Work] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, WorkFields, path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      source <- JsonFields.sourceCode(fields, "source", path)
      sourceRecordId <- JsonFields.requiredString(fields, "sourceRecordId", path)
      title <- JsonFields.requiredString(fields, "title", path)
      normalizedTitle <- JsonFields.requiredString(fields, "normalizedTitle", path)
      year <- JsonFields.optionalInt(fields, "year", path)
      venueId <- JsonFields.optionalString(fields, "venueId", path)
      doi <- JsonFields.optionalString(fields, "doi", path)
      arxivId <- JsonFields.optionalString(fields, "arxivId", path)
      abstractTextRef <- JsonFields.optionalString(fields, "abstractTextRef", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4Work(
      workId = workId,
      source = source,
      sourceRecordId = sourceRecordId,
      title = title,
      normalizedTitle = normalizedTitle,
      year = year,
      venueId = venueId,
      doi = doi,
      arxivId = arxivId,
      abstractTextRef = abstractTextRef,
      provenance = provenance
    )

  /** Decode one `venue` line. */
  def venue(line: String, path: String): Either[String, Phase4Venue] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, VenueFields, path)
      venueId <- JsonFields.requiredId(fields, "venueId", path)
      name <- JsonFields.requiredString(fields, "name", path)
      normalizedName <- JsonFields.requiredString(fields, "normalizedName", path)
      issn <- JsonFields.optionalString(fields, "issn", path)
      venueType <- JsonFields.optionalString(fields, "venueType", path)
      publisher <- JsonFields.optionalString(fields, "publisher", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4Venue(
      venueId = venueId,
      name = name,
      normalizedName = normalizedName,
      issn = issn,
      venueType = venueType,
      publisher = publisher,
      provenance = provenance
    )

  /** Decode one `institution` line. */
  def institution(line: String, path: String): Either[String, Phase4Institution] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, InstitutionFields, path)
      institutionId <- JsonFields.requiredId(fields, "institutionId", path)
      name <- JsonFields.requiredString(fields, "name", path)
      normalizedName <- JsonFields.requiredString(fields, "normalizedName", path)
      countryCode <- JsonFields.optionalString(fields, "countryCode", path)
      rorId <- JsonFields.optionalString(fields, "rorId", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4Institution(
      institutionId = institutionId,
      name = name,
      normalizedName = normalizedName,
      countryCode = countryCode,
      rorId = rorId,
      provenance = provenance
    )

  /** Decode one `source-author` line. */
  def sourceAuthor(line: String, path: String): Either[String, Phase4SourceAuthor] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, SourceAuthorFields, path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      position <- JsonFields.requiredInt(fields, "position", path)
      displayName <- JsonFields.requiredString(fields, "displayName", path)
      normalizedName <- JsonFields.requiredString(fields, "normalizedName", path)
      sourceRecordId <- JsonFields.requiredString(fields, "sourceRecordId", path)
      orcid <- JsonFields.optionalString(fields, "orcid", path)
      openalex <- JsonFields.optionalString(fields, "openalexAuthorId", path)
      dblp <- JsonFields.optionalString(fields, "dblpAuthorId", path)
      affiliations <- JsonFields.stringArray(fields, "affiliationInstitutionIds", path)
      source <- JsonFields.sourceCode(fields, "source", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4SourceAuthor(
      workId = workId,
      position = position,
      displayName = displayName,
      normalizedName = normalizedName,
      sourceRecordId = sourceRecordId,
      orcid = orcid,
      openalexAuthorId = openalex,
      dblpAuthorId = dblp,
      affiliationInstitutionIds = affiliations,
      source = source,
      provenance = provenance
    )

  /** Decode one Phase 4 `researcher` line. */
  def researcher(line: String, path: String): Either[String, Phase4Researcher] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, ResearcherFields, path)
      researcherId <- JsonFields.requiredId(fields, "researcherId", path)
      canonicalName <- JsonFields.requiredString(fields, "canonicalName", path)
      normalizedName <- JsonFields.requiredString(fields, "normalizedName", path)
      orcid <- JsonFields.optionalString(fields, "orcid", path)
      openalex <- JsonFields.optionalString(fields, "openalexAuthorId", path)
      dblp <- JsonFields.optionalString(fields, "dblpAuthorId", path)
      identityVersion <- JsonFields.requiredString(fields, "identityVersion", path)
      aliases <- JsonFields.stringArray(fields, "aliases", path)
      affiliations <- JsonFields.stringArray(fields, "affiliationInstitutionIds", path)
      activeStartYear <- JsonFields.optionalInt(fields, "activeStartYear", path)
      activeEndYear <- JsonFields.optionalInt(fields, "activeEndYear", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4Researcher(
      researcherId = researcherId,
      canonicalName = canonicalName,
      normalizedName = normalizedName,
      orcid = orcid,
      openalexAuthorId = openalex,
      dblpAuthorId = dblp,
      identityVersion = identityVersion,
      aliases = aliases,
      affiliationInstitutionIds = affiliations,
      activeStartYear = activeStartYear,
      activeEndYear = activeEndYear,
      provenance = provenance
    )

  /** Decode one `pair-observation` line. */
  def pairObservation(line: String, path: String): Either[String, Phase4PairObservation] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, PairObservationFields, path)
      pairId <- JsonFields.requiredId(fields, "pairObservationId", path)
      mentionAId <- JsonFields.requiredId(fields, "mentionAId", path)
      mentionBId <- JsonFields.requiredId(fields, "mentionBId", path)
      workId <- JsonFields.requiredId(fields, "workId", path)
      year <- JsonFields.optionalInt(fields, "year", path)
      positionA <- JsonFields.requiredInt(fields, "positionA", path)
      positionB <- JsonFields.requiredInt(fields, "positionB", path)
      source <- JsonFields.sourceCode(fields, "source", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
    } yield Phase4PairObservation(
      pairObservationId = pairId,
      mentionAId = mentionAId,
      mentionBId = mentionBId,
      workId = workId,
      year = year,
      positionA = positionA,
      positionB = positionB,
      source = source,
      provenance = provenance
    )
}
