package dev.scholarchain.hadoop.contract

/** The closed set of Phase 4 reject reason codes.
  *
  * A code is never reused for a different meaning: `reject/.../reason=<code>/` is part of the
  * on-disk contract and downstream tooling counts these values. Adding a code is compatible;
  * renaming one is a contract change.
  *
  * Naming convention: `<SOURCE>_<STAGE>_<CONDITION>` in SCREAMING_SNAKE_CASE.
  */
object ReasonCodes {

  // --- DBLP byte decoding -------------------------------------------------
  /** The XML declaration names an encoding this phase does not support. */
  val DblpDecodeUnknownEncoding = "DBLP_DECODE_UNKNOWN_ENCODING"

  /** The declared encoding exists but the byte sequence is not valid in it. */
  val DblpDecodeInvalidBytes = "DBLP_DECODE_INVALID_BYTES"

  /** The input was null or empty. */
  val DblpDecodeEmptyInput = "DBLP_DECODE_EMPTY_INPUT"

  // --- DBLP record parsing ------------------------------------------------
  /** The record element has no `key` attribute, or it is blank. */
  val DblpMissingKey = "DBLP_MISSING_KEY"

  /** The record has no `title` element, or its text is blank. */
  val DblpMissingTitle = "DBLP_MISSING_TITLE"

  /** The record has no `author` element.
    *
    * Two record types are exempt: a `proceedings` or `book` entry is a container credited to
    * editors, so an empty author list is accepted when at least one `editor` element exists. Every
    * other supported type still needs at least one author.
    */
  val DblpNoAuthors = "DBLP_NO_AUTHORS"

  /** The record has no `year` element. */
  val DblpMissingYear = "DBLP_MISSING_YEAR"

  /** The `year` element is present but is not a four-digit year in 1000..2999. */
  val DblpMalformedYear = "DBLP_MALFORMED_YEAR"

  /** The record element name is not one of the supported DBLP record types. */
  val DblpUnsupportedRecordType = "DBLP_UNSUPPORTED_RECORD_TYPE"

  /** The element is not well-formed XML, or the reader failed. */
  val DblpMalformedXml = "DBLP_MALFORMED_XML"

  /** An undeclared entity reference was encountered. DTD and entity processing are disabled. */
  val DblpUndeclaredEntity = "DBLP_UNDECLARED_ENTITY"

  /** Reserved for a later dedup stage; NOT emitted anywhere in Phase 4.
    *
    * Phase 4 does not deduplicate DBLP keys. Its duplicate detection happens at two other places
    * and is counted, not rejected: `IdentifierJoinPrepJob` detects duplicate identifier claims for
    * one key and counts them in `DUPLICATE_RECORDS`, and `PublicationTeamJob` detects the same work
    * id delivered more than once and counts those extra observations in `DUPLICATE_RECORDS` too. A
    * record that repeats a key therefore produces no reject record and no
    * `reject/.../reason=DBLP_DUPLICATE_KEY/` directory. This code exists only so a future dedup
    * stage can name the condition without renaming an existing code; it is declared and reserved,
    * and intentionally unreachable in this phase.
    */
  val DblpDuplicateKey = "DBLP_DUPLICATE_KEY"

  // --- DBLP boundary scanning ---------------------------------------------
  /** The document ended inside an open record element. */
  val DblpTruncatedRecord = "DBLP_TRUNCATED_RECORD"

  /** A closing tag did not match the currently open element. */
  val DblpMismatchedTags = "DBLP_MISMATCHED_TAGS"

  /** One record exceeded the configured character bound and was not buffered. */
  val DblpRecordOversize = "DBLP_RECORD_OVERSIZE"

  // --- DBLP normalisation --------------------------------------------------
  /** The parsed record has no usable key. */
  val DblpNormalizeMissingKey = "DBLP_NORMALIZE_MISSING_KEY"

  /** The parsed record has no usable title. */
  val DblpNormalizeMissingTitle = "DBLP_NORMALIZE_MISSING_TITLE"

  /** The parsed record has no usable author name.
    *
    * The same editor-only exemption as `DBLP_NO_AUTHORS` applies: a `proceedings` or `book` with at
    * least one editor normalises to a work with an empty author list instead of being rejected.
    */
  val DblpNormalizeNoAuthors = "DBLP_NORMALIZE_NO_AUTHORS"

  /** An `author` element carries an `orcid` attribute that is not a valid ORCID shape. */
  val DblpNormalizeMalformedOrcid = "DBLP_NORMALIZE_MALFORMED_ORCID"

  /** An `ee` link looks like a DOI but is not a valid DOI. */
  val DblpNormalizeMalformedDoi = "DBLP_NORMALIZE_MALFORMED_DOI"

  /** An `ee` link looks like an arXiv id but is not a valid arXiv id. */
  val DblpNormalizeMalformedArxiv = "DBLP_NORMALIZE_MALFORMED_ARXIV"

  // --- OpenAlex ------------------------------------------------------------
  /** The line is not valid JSON. */
  val OpenAlexMalformedJson = "OPENALEX_MALFORMED_JSON"

  /** Neither `id` nor `doi` supplies an identifier. */
  val OpenAlexMissingId = "OPENALEX_MISSING_ID"

  /** `id` is present but is not an OpenAlex work id. */
  val OpenAlexMalformedId = "OPENALEX_MALFORMED_ID"

  /** `author.id` is present but is not an OpenAlex author id. */
  val OpenAlexMalformedAuthorId = "OPENALEX_MALFORMED_AUTHOR_ID"

  /** `institutions[].id` is present but is not an OpenAlex institution id. */
  val OpenAlexMalformedInstitutionId = "OPENALEX_MALFORMED_INSTITUTION_ID"

  /** `doi` is present but is not a valid DOI. */
  val OpenAlexMalformedDoi = "OPENALEX_MALFORMED_DOI"

  /** `author.orcid` is present but is not a valid ORCID shape. */
  val OpenAlexMalformedOrcid = "OPENALEX_MALFORMED_ORCID"

  /** `title` is missing, null or blank. */
  val OpenAlexMissingTitle = "OPENALEX_MISSING_TITLE"

  /** `authorships` is missing, empty, or carries no usable author name. */
  val OpenAlexNoAuthors = "OPENALEX_NO_AUTHORS"

  /** `publication_year` is present but is not an integer year in 1000..2999. */
  val OpenAlexMalformedYear = "OPENALEX_MALFORMED_YEAR"

  /** `type` is missing or outside the Phase 4 supported work-type set. */
  val OpenAlexUnsupportedType = "OPENALEX_UNSUPPORTED_TYPE"

  // --- ORCID ---------------------------------------------------------------
  /** The document is not well-formed XML, or the reader failed. */
  val OrcidMalformedXml = "ORCID_MALFORMED_XML"

  /** No ORCID iD could be read from the record path or the record identifier. */
  val OrcidMissingId = "ORCID_MISSING_ID"

  /** The ORCID iD is present but does not have the canonical 16-character shape. */
  val OrcidMalformedId = "ORCID_MALFORMED_ID"

  /** The record publishes no given name, family name or credit name. */
  val OrcidMissingName = "ORCID_MISSING_NAME"

  /** The root element is not an ORCID person record. */
  val OrcidUnsupportedDocument = "ORCID_UNSUPPORTED_DOCUMENT"

  // --- Crossref ------------------------------------------------------------
  /** The document is not valid JSON. */
  val CrossrefMalformedJson = "CROSSREF_MALFORMED_JSON"

  /** The envelope contains no work items. */
  val CrossrefEmptyDocument = "CROSSREF_EMPTY_DOCUMENT"

  /** The work has no `DOI` field. */
  val CrossrefMissingDoi = "CROSSREF_MISSING_DOI"

  /** The `DOI` field is present but is not a valid DOI. */
  val CrossrefMalformedDoi = "CROSSREF_MALFORMED_DOI"

  /** `title` is missing, empty, or carries no non-blank entry. */
  val CrossrefMissingTitle = "CROSSREF_MISSING_TITLE"

  /** `author` is missing or carries no usable author name. */
  val CrossrefNoAuthors = "CROSSREF_NO_AUTHORS"

  /** `issued.date-parts` carries a year that is not an integer year in 1000..2999. */
  val CrossrefMalformedYear = "CROSSREF_MALFORMED_YEAR"

  /** `type` is missing or outside the Phase 4 supported work-type set. */
  val CrossrefUnsupportedType = "CROSSREF_UNSUPPORTED_TYPE"

  /** `author[].ORCID` is present but is not a valid ORCID shape. */
  val CrossrefMalformedOrcid = "CROSSREF_MALFORMED_ORCID"

  // --- OpenCitations -------------------------------------------------------
  /** The document is not valid JSON. */
  val OpenCitationsMalformedJson = "OPENCITATIONS_MALFORMED_JSON"

  /** The document contains no records. */
  val OpenCitationsEmptyDocument = "OPENCITATIONS_EMPTY_DOCUMENT"

  /** The record carries no DOI, OpenAlex or OMID token. */
  val OpenCitationsMissingId = "OPENCITATIONS_MISSING_ID"

  /** A DOI, OpenAlex or OMID token is present but is not valid. */
  val OpenCitationsMalformedId = "OPENCITATIONS_MALFORMED_ID"

  /** The record has no `title`, or the title is blank. */
  val OpenCitationsMissingTitle = "OPENCITATIONS_MISSING_TITLE"

  /** The `author` display string is missing or yields no usable name. */
  val OpenCitationsNoAuthors = "OPENCITATIONS_NO_AUTHORS"

  /** `pub_date` is present but is not a `YYYY`, `YYYY-MM` or `YYYY-MM-DD` date. */
  val OpenCitationsMalformedYear = "OPENCITATIONS_MALFORMED_YEAR"

  /** The record is an OpenCitations Index citation edge, not a bibliographic entity. */
  val OpenCitationsUnsupportedCitationEdge = "OPENCITATIONS_UNSUPPORTED_CITATION_EDGE"

  // --- Identifiers ---------------------------------------------------------
  /** The identifier string is null or blank. */
  val IdentifierEmpty = "IDENTIFIER_EMPTY"

  /** The identifier does not match any scheme this phase recognises. */
  val IdentifierUnknownScheme = "IDENTIFIER_UNKNOWN_SCHEME"

  /** The value claims to be a DOI but fails the DOI shape rule. */
  val IdentifierInvalidDoi = "IDENTIFIER_INVALID_DOI"

  /** The value claims to be an arXiv id but fails the arXiv shape rule. */
  val IdentifierInvalidArxiv = "IDENTIFIER_INVALID_ARXIV"

  /** The value claims to be an ORCID iD but fails the ORCID shape rule. */
  val IdentifierInvalidOrcid = "IDENTIFIER_INVALID_ORCID"

  /** The value claims to be an OpenAlex id but fails the OpenAlex shape rule. */
  val IdentifierInvalidOpenAlex = "IDENTIFIER_INVALID_OPENALEX"

  /** The value claims to be a PMID but fails the PMID shape rule. */
  val IdentifierInvalidPmid = "IDENTIFIER_INVALID_PMID"

  /** The value claims to be an OMID but fails the OMID shape rule. */
  val IdentifierInvalidOmid = "IDENTIFIER_INVALID_OMID"

  // --- Blocking ------------------------------------------------------------
  /** A block key was requested for a blank normalised name. */
  val BlockingEmptyName = "BLOCKING_EMPTY_NAME"

  /** The configured maximum block size is not a positive integer. */
  val BlockingInvalidCap = "BLOCKING_INVALID_CAP"

  // --- Teams ---------------------------------------------------------------
  /** A work record carried no work id, so no team, author-paper or pair can be keyed by it. */
  val TeamMissingWorkId = "TEAM_MISSING_WORK_ID"

  /** A work's author team would expand into more pairs than `scholarchain.max.pairs.per.work`
    * allows. The team and its author-paper rows are still written; the pair expansion is not
    * attempted, and this reject records the work that was affected.
    */
  val TeamPairExpansionExceeded = "TEAM_PAIR_EXPANSION_EXCEEDED"

  // --- Identity links ------------------------------------------------------
  /** A source-author observation carried an author identifier but no author mention at its printed
    * position, so there is no entity id the link could truthfully name. Nothing is fabricated and
    * the link is not written.
    */
  val IdentityLinkMissingMention = "IDENTITY_LINK_MISSING_MENTION"

  /** All Phase 4 reason codes, in a fixed order. Used by tests and by the job report. */
  val All: Vector[String] = Vector(
    DblpDecodeUnknownEncoding,
    DblpDecodeInvalidBytes,
    DblpDecodeEmptyInput,
    DblpMissingKey,
    DblpMissingTitle,
    DblpNoAuthors,
    DblpMissingYear,
    DblpMalformedYear,
    DblpUnsupportedRecordType,
    DblpMalformedXml,
    DblpUndeclaredEntity,
    DblpDuplicateKey,
    DblpTruncatedRecord,
    DblpMismatchedTags,
    DblpRecordOversize,
    DblpNormalizeMissingKey,
    DblpNormalizeMissingTitle,
    DblpNormalizeNoAuthors,
    DblpNormalizeMalformedOrcid,
    DblpNormalizeMalformedDoi,
    DblpNormalizeMalformedArxiv,
    OpenAlexMalformedJson,
    OpenAlexMissingId,
    OpenAlexMalformedId,
    OpenAlexMalformedAuthorId,
    OpenAlexMalformedInstitutionId,
    OpenAlexMalformedDoi,
    OpenAlexMalformedOrcid,
    OpenAlexMissingTitle,
    OpenAlexNoAuthors,
    OpenAlexMalformedYear,
    OpenAlexUnsupportedType,
    OrcidMalformedXml,
    OrcidMissingId,
    OrcidMalformedId,
    OrcidMissingName,
    OrcidUnsupportedDocument,
    CrossrefMalformedJson,
    CrossrefEmptyDocument,
    CrossrefMissingDoi,
    CrossrefMalformedDoi,
    CrossrefMissingTitle,
    CrossrefNoAuthors,
    CrossrefMalformedYear,
    CrossrefUnsupportedType,
    CrossrefMalformedOrcid,
    OpenCitationsMalformedJson,
    OpenCitationsEmptyDocument,
    OpenCitationsMissingId,
    OpenCitationsMalformedId,
    OpenCitationsMissingTitle,
    OpenCitationsNoAuthors,
    OpenCitationsMalformedYear,
    OpenCitationsUnsupportedCitationEdge,
    IdentifierEmpty,
    IdentifierUnknownScheme,
    IdentifierInvalidDoi,
    IdentifierInvalidArxiv,
    IdentifierInvalidOrcid,
    IdentifierInvalidOpenAlex,
    IdentifierInvalidPmid,
    IdentifierInvalidOmid,
    BlockingEmptyName,
    BlockingInvalidCap,
    TeamMissingWorkId,
    TeamPairExpansionExceeded,
    IdentityLinkMissingMention
  )
}
