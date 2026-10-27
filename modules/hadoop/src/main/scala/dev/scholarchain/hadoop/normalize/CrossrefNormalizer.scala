package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer

/** Maps Crossref work objects onto the core and Phase 4 contracts.
  *
  * Two document shapes are accepted, matching `datasets/schemas/crossref.md`:
  *
  *   - an API list envelope (`{"message": {"items": [...]}}`), which expands to one normalised
  *     record per item; and
  *   - a bare work object, as published in the Crossref public data file, which is a single record.
  *
  * [[normalize]] is atomic: the first malformed item rejects the whole document. A job that needs
  * per-item reject granularity should call [[items]] itself and then [[normalizeValue]] per item.
  *
  * Identifier policy: `DOI` is the primary key. It may arrive bare (`10.x/...`), with a `doi:`
  * prefix, or as a resolver URL; all three normalise to the same lower-case bare form, which is
  * used both as the work-id authority and as `WorkRecord.doi`. The source record id is the same
  * DOI, because Crossref has no other record key.
  *
  * `title` is an array even for a single title. `issued.date-parts` is partial; only the year is
  * read. `author` is ordered, and the array index is the author position.
  *
  * Affiliation policy: an entry of `author[].affiliation[]` that carries a non-blank `name` becomes
  * one core `Institution` with
  * `institutionId = StableId.of("institution", Vector("crossref-name", normalizedTitle(name)))` and
  * its id is added to that mention's `affiliationInstitutionIds`. Crossref names an affiliation but
  * publishes no ROR or country for it, so `rorId` and `countryCode` stay `None`: a ROR is never
  * invented and never inferred from a name. Equal names collapse to one institution in
  * first-appearance order, because the same normalised name is the whole identity Crossref gives.
  * Topics are always empty here: a Crossref work carries neither `topics` nor `concepts`.
  */
object CrossrefNormalizer {

  /** Work types Phase 4 accepts. */
  val SupportedTypes: Set[String] = Set(
    "book",
    "book-chapter",
    "book-part",
    "book-section",
    "book-series",
    "book-set",
    "component",
    "dataset",
    "dissertation",
    "edited-book",
    "journal-article",
    "journal-issue",
    "journal-volume",
    "monograph",
    "posted-content",
    "proceedings-article",
    "reference-book",
    "report",
    "standard"
  )

  /** Normalise a document (envelope or bare work). */
  def normalize(
      json: String,
      provenance: Provenance
  ): Either[RejectReason, Vector[NormalizedWork]] =
    items(json).flatMap { values =>
      if (values.isEmpty) {
        Left(RejectReason.of(ReasonCodes.CrossrefEmptyDocument, "no work items"))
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

  /** The work values in a document, in document order. Public so a job can reject per item. */
  def items(json: String): Either[RejectReason, Vector[ujson.Value]] =
    JsonSupport.parse(json, ReasonCodes.CrossrefMalformedJson).map { value =>
      value match {
        case obj: ujson.Obj =>
          JsonSupport.field(obj, "message") match {
            case Some(message: ujson.Obj) => JsonSupport.array(message, "items")
            case Some(other) => Vector(other)
            case None => Vector(obj)
          }
        case ujson.Arr(values) => values.toVector
        case other => Vector(other)
      }
    }

  /** Normalise one work object. */
  def normalizeValue(
      value: ujson.Value,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    JsonSupport.asObject(value) match {
      case None =>
        Left(RejectReason.of(ReasonCodes.CrossrefMalformedJson, "work is not an object"))
      case Some(obj) => normalizeObject(obj, provenance)
    }

  private final case class ParsedAuthor(
      displayName: String,
      orcid: Option[String],
      affiliationInstitutionIds: Vector[String],
      institutions: Vector[Institution]
  )

  private def normalizeObject(
      obj: ujson.Obj,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    for {
      _ <- JsonSupport.requireSupportedType(
        obj,
        SupportedTypes,
        ReasonCodes.CrossrefUnsupportedType
      )
      doi <- requiredDoi(obj)
      title <- requiredTitle(obj)
      year <- optionalYear(obj)
      // Affiliations are parsed here, before the work is built, so they receive the same
      // source-record-scoped provenance the work will carry.
      authors <- authors(obj, provenance.copy(sourceRecordId = doi))
      workId <- workId(doi)
    } yield build(obj, workId, doi, title, year, authors, provenance)

  private def build(
      obj: ujson.Obj,
      workId: String,
      doi: String,
      title: String,
      year: Option[Int],
      authors: Vector[ParsedAuthor],
      provenance: Provenance
  ): NormalizedWork = {
    val recordProvenance = provenance.copy(sourceRecordId = doi)
    val normalizedTitle = NameNormalizer.normalizeTitle(title)
    val venueId = JsonSupport
      .field(obj, "container-title")
      .flatMap(JsonSupport.asString)
      .orElse(containerTitleArray(obj))
      .map(name =>
        HadoopStableIds.venueId(SourceType.Crossref, NameNormalizer.normalizeTitle(name))
      )
    val mentions = authors.zipWithIndex.map { case (author, position) =>
      val normalizedName = NameNormalizer.normalizeName(author.displayName)
      AuthorMention(
        authorMentionId = HadoopStableIds.authorMentionId(workId, position, normalizedName),
        workId = workId,
        displayName = author.displayName,
        normalizedName = normalizedName,
        position = position,
        orcid = author.orcid,
        dblpAuthorId = None,
        openalexAuthorId = None,
        affiliationInstitutionIds = author.affiliationInstitutionIds,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    val work = WorkRecord(
      workId = workId,
      source = SourceType.Crossref,
      sourceRecordId = doi,
      title = title,
      normalizedTitle = normalizedTitle,
      year = year,
      venueId = venueId,
      doi = Some(doi),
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
        sourceRecordId = doi,
        orcid = author.orcid,
        openalexAuthorId = None,
        dblpAuthorId = None,
        affiliationInstitutionIds = author.affiliationInstitutionIds,
        source = SourceType.Crossref,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    NormalizedWork(
      work = work,
      authorMentions = mentions,
      sourceAuthors = sourceAuthors,
      institutions = dedupeInstitutions(authors.flatMap(_.institutions)),
      topics = Vector.empty
    )
  }

  /** Collapse records sharing an institution id, keeping the first occurrence. */
  private def dedupeInstitutions(values: Vector[Institution]): Vector[Institution] =
    values.foldLeft(Vector.empty[Institution]) { (accumulated, value) =>
      if (accumulated.exists(_.institutionId == value.institutionId)) accumulated
      else accumulated :+ value
    }

  private def containerTitleArray(obj: ujson.Obj): Option[String] =
    JsonSupport
      .array(obj, "container-title")
      .iterator
      .flatMap(JsonSupport.asString)
      .toSeq
      .headOption

  private def requiredDoi(obj: ujson.Obj): Either[RejectReason, String] =
    JsonSupport.firstString(obj, Vector("DOI", "doi")) match {
      case None => Left(RejectReason.of(ReasonCodes.CrossrefMissingDoi, "DOI is absent"))
      case Some(raw) =>
        IdentifierNormalizer.doi(raw) match {
          case Right(identifier) => Right(identifier.value)
          case Left(_) =>
            Left(RejectReason.of(ReasonCodes.CrossrefMalformedDoi, JsonSupport.bounded(raw)))
        }
    }

  private def workId(doi: String): Either[RejectReason, String] =
    StableIdentifiers.workId("doi", doi) match {
      case Right(value) => Right(value)
      case Left(error) => Left(RejectReason.of(ReasonCodes.CrossrefMalformedDoi, error.message))
    }

  private def requiredTitle(obj: ujson.Obj): Either[RejectReason, String] = {
    val fromArray =
      JsonSupport.array(obj, "title").iterator.flatMap(JsonSupport.asString).toSeq.headOption
    fromArray.orElse(JsonSupport.string(obj, "title")) match {
      case Some(value) => Right(value)
      case None =>
        Left(RejectReason.of(ReasonCodes.CrossrefMissingTitle, "title is absent or blank"))
    }
  }

  private def optionalYear(obj: ujson.Obj): Either[RejectReason, Option[Int]] = {
    val parts = JsonSupport.nested(obj, Vector("issued", "date-parts"))
    parts match {
      case None => Right(None)
      case Some(ujson.Arr(rows)) =>
        rows.headOption match {
          case Some(ujson.Arr(columns)) =>
            columns.headOption match {
              case None => Right(None)
              case Some(ujson.Null) => Right(None)
              case Some(value) =>
                JsonSupport.int(value) match {
                  case Some(year) if year >= 1000 && year <= 2999 => Right(Some(year))
                  case _ =>
                    Left(RejectReason.of(ReasonCodes.CrossrefMalformedYear, "date-parts year"))
                }
            }
          case _ => Left(RejectReason.of(ReasonCodes.CrossrefMalformedYear, "date-parts shape"))
        }
      case Some(_) => Left(RejectReason.of(ReasonCodes.CrossrefMalformedYear, "date-parts shape"))
    }
  }

  private def authors(
      obj: ujson.Obj,
      provenance: Provenance
  ): Either[RejectReason, Vector[ParsedAuthor]] = {
    val values = JsonSupport.array(obj, "author")
    val results = values.zipWithIndex.map { case (value, position) =>
      parseAuthor(value, position, provenance)
    }
    results
      .foldLeft[Either[RejectReason, Vector[ParsedAuthor]]](Right(Vector.empty)) {
        (accumulated, next) =>
          for {
            authors <- accumulated
            author <- next
          } yield authors :+ author
      }
      .flatMap { authors =>
        if (authors.isEmpty) {
          Left(RejectReason.of(ReasonCodes.CrossrefNoAuthors, "author is empty"))
        } else {
          Right(authors)
        }
      }
  }

  private def parseAuthor(
      value: ujson.Value,
      position: Int,
      provenance: Provenance
  ): Either[RejectReason, ParsedAuthor] =
    JsonSupport.asObject(value) match {
      case None =>
        Left(
          RejectReason.of(ReasonCodes.CrossrefNoAuthors, "author " + position + " is not an object")
        )
      case Some(authorObj) =>
        val displayName = JsonSupport.string(authorObj, "name").orElse {
          val givenName = JsonSupport.string(authorObj, "given")
          val familyName = JsonSupport.string(authorObj, "family")
          val joined = Vector(givenName, familyName).flatten.mkString(" ").trim
          if (joined.isEmpty) None else Some(joined)
        }
        val orcidRaw = JsonSupport.firstString(authorObj, Vector("ORCID", "orcid"))
        for {
          name <- displayName match {
            case Some(value) => Right(value)
            case None =>
              Left(
                RejectReason.of(
                  ReasonCodes.CrossrefNoAuthors,
                  "author " + position + " has no usable name"
                )
              )
          }
          orcid <- orcidRaw match {
            case None => Right(None)
            case Some(raw) =>
              IdentifierNormalizer.orcid(raw) match {
                case Right(identifier) => Right(Some(identifier.value))
                case Left(_) =>
                  Left(
                    RejectReason.of(ReasonCodes.CrossrefMalformedOrcid, JsonSupport.bounded(raw))
                  )
              }
          }
        } yield {
          val (institutionIds, institutions) = affiliations(authorObj, provenance)
          ParsedAuthor(name, orcid, institutionIds, institutions)
        }
    }

  /** The institution ids and records named by one Crossref author, in document order.
    *
    * Crossref gives an affiliation a free-text `name` only, so the id is the Phase 4
    * `crossref-name` formula over the normalised name and the record keeps no ROR and no country:
    * both would have to be guessed. An entry with no usable name is skipped rather than stored
    * under an invented identifier.
    */
  private def affiliations(
      authorObj: ujson.Obj,
      provenance: Provenance
  ): (Vector[String], Vector[Institution]) = {
    val records = JsonSupport
      .array(authorObj, "affiliation")
      .flatMap(value => JsonSupport.asObject(value).flatMap(obj => JsonSupport.string(obj, "name")))
      .map { name =>
        Institution(
          institutionId = StableId
            .of("institution", Vector("crossref-name", NameNormalizer.normalizeTitle(name))),
          name = name,
          normalizedName = NameNormalizer.normalizeTitle(name),
          countryCode = None,
          rorId = None,
          schemaVersion = SchemaVersion.Current,
          provenance = provenance
        )
      }
    val deduped = dedupeInstitutions(records)
    (deduped.map(_.institutionId), deduped)
  }
}
