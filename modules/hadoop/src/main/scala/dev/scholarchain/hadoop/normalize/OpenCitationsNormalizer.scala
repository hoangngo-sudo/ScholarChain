package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer

/** Maps OpenCitations Meta records onto the core and Phase 4 contracts.
  *
  * ## What OpenCitations actually publishes
  *
  * OpenCitations ships two products (see `datasets/schemas/opencitations.md`):
  *
  *   - the '''Index''', whose records are citation edges (`oci`, `citing`, `cited`);
  *   - the '''Meta''' API, whose records describe bibliographic resources (they carry `id`,
  *     `title`, `author`, `pub_date`, `venue`).
  *
  * A Meta record is therefore a bibliographic entity and Phase 4 emits it as a `WorkRecord`. An
  * Index citation edge is not a work, has no title and no authorship, and is rejected with
  * [[ReasonCodes.OpenCitationsUnsupportedCitationEdge]]. This distinction is deliberate: an edge is
  * a relation between two works, and Phase 4 ingests works, not citation relations.
  *
  * ## Field shapes
  *
  *   - `id` is one space-separated string of prefixed identifiers (`doi:... openalex:W...
  *     omid:br/...`). It is split on whitespace, and each token keeps its scheme. The work-id
  *     authority is DOI, then OpenAlex, then OMID, because that is the cross-source precedence
  *     recorded in `identifier-normalisation.md`.
  *   - `author` is one semicolon-separated display string of `Name [omid:ra/...]` entries. The name
  *     is a display string, not structured authorship; the position is the entry index and is
  *     therefore a '''derived''' value. The agent OMID is preserved as
  *     `SourceAuthorRecord.sourceRecordId`.
  *   - `venue` and `publisher` embed bracketed identifier blocks (`Journal [doi:... issn:...
  *     omid:...]`). Phase 4 keeps only the display name before `[` and derives the venue id from
  *     it; the embedded venue OMID is not projected because no Phase 4 record has a
  *     venue-identifier field (see KNOWN_LIMITS in the order report).
  *   - `pub_date` is partial (`1951-11`); only the year is read.
  *   - `editor` is an empty string when absent, not `null`.
  */
object OpenCitationsNormalizer {

  /** Normalise a document: a JSON array of Meta records, or a single Meta object. */
  def normalize(
      json: String,
      provenance: Provenance
  ): Either[RejectReason, Vector[NormalizedWork]] =
    records(json).flatMap { values =>
      if (values.isEmpty) {
        Left(RejectReason.of(ReasonCodes.OpenCitationsEmptyDocument, "no records"))
      } else {
        values.foldLeft[Either[RejectReason, Vector[NormalizedWork]]](Right(Vector.empty)) {
          (accumulated, value) =>
            for {
              works <- accumulated
              work <- normalizeValue(value, provenance)
            } yield works :+ work
        }
      }
    }

  /** The record values in a document, in document order. */
  def records(json: String): Either[RejectReason, Vector[ujson.Value]] =
    JsonSupport.parse(json, ReasonCodes.OpenCitationsMalformedJson).map {
      case ujson.Arr(values) => values.toVector
      case obj: ujson.Obj => Vector(obj)
      case other => Vector(other)
    }

  /** Normalise one Meta record. */
  def normalizeValue(
      value: ujson.Value,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    JsonSupport.asObject(value) match {
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenCitationsMalformedJson, "record is not an object"))
      case Some(obj) => normalizeObject(obj, provenance)
    }

  private final case class ParsedIdentifiers(
      doi: Option[String],
      openAlex: Option[String],
      omid: Option[String]
  )

  private final case class ParsedAuthor(
      displayName: String,
      agentOmid: Option[String]
  )

  private def normalizeObject(
      obj: ujson.Obj,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] = {
    if (isCitationEdge(obj)) {
      Left(
        RejectReason.of(
          ReasonCodes.OpenCitationsUnsupportedCitationEdge,
          "citation edge records are not bibliographic works"
        )
      )
    } else {
      for {
        identifiers <- identifiers(obj)
        title <- requiredTitle(obj)
        year <- optionalYear(obj)
        authors <- authors(obj)
        workId <- workId(identifiers)
      } yield build(obj, workId, identifiers, title, year, authors, provenance)
    }
  }

  private def isCitationEdge(obj: ujson.Obj): Boolean = {
    val hasOci = JsonSupport.field(obj, "oci").nonEmpty
    val hasEndpoints =
      JsonSupport.field(obj, "citing").nonEmpty && JsonSupport.field(obj, "cited").nonEmpty
    val hasTitle = JsonSupport.string(obj, "title").nonEmpty
    (hasOci || hasEndpoints) && !hasTitle
  }

  private def build(
      obj: ujson.Obj,
      workId: String,
      identifiers: ParsedIdentifiers,
      title: String,
      year: Option[Int],
      authors: Vector[ParsedAuthor],
      provenance: Provenance
  ): NormalizedWork = {
    val sourceRecordId = identifiers.omid.getOrElse(primaryKey(identifiers))
    val recordProvenance = provenance.copy(sourceRecordId = sourceRecordId)
    val normalizedTitle = NameNormalizer.normalizeTitle(title)
    val venueId = JsonSupport.string(obj, "venue").map { raw =>
      val display = stripIdentifierBlock(raw)
      HadoopStableIds.venueId(SourceType.OpenCitations, NameNormalizer.normalizeTitle(display))
    }
    val mentions = authors.zipWithIndex.map { case (author, position) =>
      val normalizedName = NameNormalizer.normalizeName(author.displayName)
      AuthorMention(
        authorMentionId = HadoopStableIds.authorMentionId(workId, position, normalizedName),
        workId = workId,
        displayName = author.displayName,
        normalizedName = normalizedName,
        position = position,
        orcid = None,
        dblpAuthorId = None,
        openalexAuthorId = None,
        affiliationInstitutionIds = Vector.empty,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    val work = WorkRecord(
      workId = workId,
      source = SourceType.OpenCitations,
      sourceRecordId = sourceRecordId,
      title = title,
      normalizedTitle = normalizedTitle,
      year = year,
      venueId = venueId,
      doi = identifiers.doi,
      arxivId = None,
      authors = mentions,
      abstractTextRef = None,
      schemaVersion = SchemaVersion.Current,
      provenance = recordProvenance
    )
    val sourceAuthors = mentions.zip(authors).map { case (mention, author) =>
      SourceAuthorRecord(
        workId = workId,
        position = mention.position,
        displayName = author.displayName,
        normalizedName = mention.normalizedName,
        sourceRecordId = author.agentOmid.getOrElse(sourceRecordId + "#" + mention.position),
        orcid = None,
        openalexAuthorId = None,
        dblpAuthorId = None,
        affiliationInstitutionIds = Vector.empty,
        source = SourceType.OpenCitations,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    NormalizedWork(work, mentions, sourceAuthors)
  }

  private def identifiers(obj: ujson.Obj): Either[RejectReason, ParsedIdentifiers] =
    JsonSupport.string(obj, "id") match {
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenCitationsMissingId, "id is absent"))
      case Some(raw) =>
        val tokens = raw.split(' ').toVector.map(_.trim).filter(_.nonEmpty)
        val doiTokens = tokens.filter(_.toLowerCase.startsWith("doi:"))
        val openAlexTokens = tokens.filter(_.toLowerCase.startsWith("openalex:"))
        val omidTokens = tokens.filter(_.toLowerCase.startsWith("omid:"))
        for {
          doi <- normaliseSchemedTokens(doiTokens, IdentifierNormalizer.doi)
          openAlex <- normaliseSchemedTokens(openAlexTokens, IdentifierNormalizer.openAlex)
          omid <- normaliseOmidTokens(omidTokens)
          _ <-
            if (doi.isEmpty && openAlex.isEmpty && omid.isEmpty) {
              Left(
                RejectReason.of(
                  ReasonCodes.OpenCitationsMissingId,
                  "no DOI, OpenAlex or OMID token"
                )
              )
            } else {
              Right(())
            }
        } yield ParsedIdentifiers(doi, openAlex, omid)
    }

  /** Normalise tokens whose scheme prefix (`doi:`, `openalex:`) is not part of the canonical form.
    */
  private def normaliseSchemedTokens(
      tokens: Vector[String],
      parser: String => Either[RejectReason, IdentifierNormalizer.NormalizedIdentifier]
  ): Either[RejectReason, Option[String]] = {
    var result: Either[RejectReason, Option[String]] = Right(None)
    tokens.foreach { token =>
      if (result.isRight) {
        val value = token.substring(token.indexOf(':') + 1)
        parser(value) match {
          case Right(identifier) => result = Right(Some(identifier.value))
          case Left(_) =>
            result = Left(
              RejectReason.of(ReasonCodes.OpenCitationsMalformedId, JsonSupport.bounded(token))
            )
        }
      }
    }
    result
  }

  /** Normalise OMID tokens. The `omid:` prefix is part of the canonical identifier and is kept. */
  private def normaliseOmidTokens(
      tokens: Vector[String]
  ): Either[RejectReason, Option[String]] = {
    var result: Either[RejectReason, Option[String]] = Right(None)
    tokens.foreach { token =>
      if (result.isRight) {
        IdentifierNormalizer.omid(token) match {
          case Right(identifier) => result = Right(Some(identifier.key))
          case Left(_) =>
            result = Left(
              RejectReason.of(ReasonCodes.OpenCitationsMalformedId, JsonSupport.bounded(token))
            )
        }
      }
    }
    result
  }

  private def workId(identifiers: ParsedIdentifiers): Either[RejectReason, String] = {
    val attempt = identifiers.doi match {
      case Some(value) => StableIdentifiers.workId("doi", value)
      case None =>
        identifiers.openAlex match {
          case Some(value) => StableIdentifiers.workId("openalex", value)
          case None =>
            StableIdentifiers.workId("omid", identifiers.omid.getOrElse("").stripPrefix("omid:"))
        }
    }
    attempt match {
      case Right(value) => Right(value)
      case Left(error) =>
        Left(RejectReason.of(ReasonCodes.OpenCitationsMissingId, error.message))
    }
  }

  private def primaryKey(identifiers: ParsedIdentifiers): String =
    identifiers.doi
      .map(value => "doi:" + value)
      .orElse(identifiers.openAlex.map(value => "openalex:" + value))
      .orElse(identifiers.omid)
      .getOrElse("")

  private def requiredTitle(obj: ujson.Obj): Either[RejectReason, String] =
    JsonSupport.string(obj, "title") match {
      case Some(value) => Right(value)
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenCitationsMissingTitle, "title is absent or blank"))
    }

  private def optionalYear(obj: ujson.Obj): Either[RejectReason, Option[Int]] =
    JsonSupport.string(obj, "pub_date") match {
      case None => Right(None)
      case Some(raw) =>
        val yearPart = raw.take(4)
        val shape = raw.matches("^[0-9]{4}(-[0-9]{2}(-[0-9]{2})?)?$")
        if (shape) {
          val year = yearPart.toInt
          if (year >= 1000 && year <= 2999) Right(Some(year))
          else
            Left(RejectReason.of(ReasonCodes.OpenCitationsMalformedYear, JsonSupport.bounded(raw)))
        } else {
          Left(RejectReason.of(ReasonCodes.OpenCitationsMalformedYear, JsonSupport.bounded(raw)))
        }
    }

  private def authors(obj: ujson.Obj): Either[RejectReason, Vector[ParsedAuthor]] = {
    val raw = JsonSupport.string(obj, "author")
    val entries = raw.toVector.flatMap(_.split(';').toVector).map(_.trim).filter(_.nonEmpty)
    val parsed = entries
      .map { entry =>
        val bracket = entry.indexOf('[')
        if (bracket >= 0) {
          val name = entry.substring(0, bracket).trim
          val agent = entry.substring(bracket + 1).stripSuffix("]").trim
          ParsedAuthor(name, if (agent.nonEmpty) Some(agent) else None)
        } else {
          ParsedAuthor(entry, None)
        }
      }
      .filter(_.displayName.nonEmpty)
    if (parsed.isEmpty) {
      Left(RejectReason.of(ReasonCodes.OpenCitationsNoAuthors, "author is absent or blank"))
    } else {
      Right(parsed)
    }
  }

  /** `"Journal Of Biological Chemistry [doi:...]"` -> `"Journal Of Biological Chemistry"`. */
  private def stripIdentifierBlock(raw: String): String = {
    val bracket = raw.indexOf('[')
    if (bracket >= 0) raw.substring(0, bracket).trim else raw.trim
  }
}
