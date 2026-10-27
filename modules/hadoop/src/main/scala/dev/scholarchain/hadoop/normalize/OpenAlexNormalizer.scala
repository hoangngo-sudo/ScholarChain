package dev.scholarchain.hadoop.normalize

import java.util.Locale

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Topic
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

/** Maps one OpenAlex work record onto the core and Phase 4 contracts.
  *
  * Shape handling:
  *
  *   - `id` is a full URL (`https://openalex.org/W...`) and is normalised to the bare `W...` form;
  *   - `doi` is a resolver URL and is normalised, but it is optional;
  *   - `title` is nullable and may be absent;
  *   - `authorships` is ordered, and `position` is the array index (the `author_position` label is
  *     a coarse first/middle/last hint, not an index);
  *   - `author.id` is an `A...` id, and `institutions[].id` are `I...` ids; both are preserved in
  *     the normalised form;
  *   - `author.orcid` may be `null`.
  *
  * Affiliation policy: an entry of `authorship.institutions` that carries BOTH an `id` and a
  * `display_name` becomes one core `Institution` with
  * `institutionId = StableId.of("institution", Vector("openalex", id))`. `normalizedName` is the
  * normalised display name, `countryCode` is the entry's `country_code` and `rorId` is the entry's
  * `ror` reduced to its bare ROR id (a URL prefix and trailing slash are removed, and a value that
  * is not ROR-shaped yields `None` rather than a guessed id). An entry with an `id` but no
  * `display_name` still contributes its id to the mention's `affiliationInstitutionIds` - the
  * source did name that affiliation - but produces no `Institution`, because a record with no name
  * would be an invented one. Duplicates are collapsed by id in first-appearance order.
  *
  * A mention's `affiliationInstitutionIds` holds the BARE OpenAlex `I...` ids the authorship
  * stated, unchanged: that field is the source-faithful observation, and rewriting it into a
  * derived id would misreport what OpenAlex said. The corresponding `Institution` record carries
  * the derived `institutionId` over exactly that bare id, so the two can always be joined.
  *
  * Topic policy: `topics[]` (`id`, `display_name`, `subfield{id, display_name}`) is the primary
  * field and `concepts[]` is the fallback, used only when `topics` yields nothing. Each becomes a
  * core `Topic` with `topicId = StableId.of("topic", Vector("openalex", id))`, `openalexTopicId`
  * set to the bare id and `parentTopicId` set to the bare `subfield` id for a topic and to `None`
  * for a legacy concept, which carries no subfield. No topic, subfield or concept id is invented or
  * mapped to another id space.
  *
  * Abstract policy: OpenAlex publishes `abstract_inverted_index`, not plain text. A core
  * `WorkRecord` has no abstract text field, so the record keeps only a REFERENCE to the retained
  * raw snapshot: `abstractTextRef = Some(openAlexWorkId + "#abstract")` when the field is present
  * and `None` otherwise. The text itself is never reconstructed, guessed or copied into a curated
  * output.
  *
  * Work-id policy: a valid DOI, when present, is the authoritative cross-source identifier, so the
  * work id is `workId("doi", doi)`. Without a DOI the OpenAlex id is the authority, giving
  * `workId("openalex", "W...")`. The OpenAlex id is always preserved in `Provenance.sourceRecordId`
  * and in `WorkRecord.sourceRecordId`, so the source record is never lost.
  *
  * Type policy: OpenAlex `type` is a coarse enum that is not part of `WorkRecord`. Phase 4 accepts
  * the bibliographic work types listed in [[SupportedTypes]] and rejects the rest, so an
  * administrative or non-work entity cannot masquerade as a publication. The list is a Phase 4
  * ingestion policy, not a claim about the OpenAlex schema.
  */
object OpenAlexNormalizer {

  /** Work types Phase 4 accepts. */
  val SupportedTypes: Set[String] = Set(
    "article",
    "book",
    "book-chapter",
    "conference-paper",
    "dataset",
    "dissertation",
    "editorial",
    "letter",
    "preprint",
    "report",
    "review",
    "standard",
    "thesis"
  )

  /** Normalise one JSON line holding an OpenAlex work. */
  def normalize(
      json: String,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    JsonSupport.parse(json, ReasonCodes.OpenAlexMalformedJson).flatMap { value =>
      normalizeValue(value, provenance)
    }

  /** Normalise an already-parsed OpenAlex work object. */
  def normalizeValue(
      value: ujson.Value,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    JsonSupport.asObject(value) match {
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenAlexMalformedJson, "record is not an object"))
      case Some(obj) => normalizeObject(obj, provenance)
    }

  private def normalizeObject(
      obj: ujson.Obj,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] =
    for {
      _ <- JsonSupport.requireSupportedType(
        obj,
        SupportedTypes,
        ReasonCodes.OpenAlexUnsupportedType
      )
      openAlexWorkId <- openAlexWorkId(obj)
      doi <- optionalDoi(obj)
      title <- requiredTitle(obj)
      year <- optionalYear(obj)
      // Affiliations are parsed here, before the work is built, so they receive the same
      // source-record-scoped provenance the work will carry. A template with a blank
      // `sourceRecordId` would make an institution record unattributable to the record that named
      // it.
      authors <- authorships(obj, provenance.copy(sourceRecordId = openAlexWorkId))
      workId <- workId(doi, openAlexWorkId)
    } yield build(obj, workId, openAlexWorkId, doi, title, year, authors, provenance)

  private final case class ParsedAuthor(
      displayName: String,
      openAlexAuthorId: Option[String],
      orcid: Option[String],
      institutionIds: Vector[String],
      institutions: Vector[Institution]
  )

  private def build(
      obj: ujson.Obj,
      workId: String,
      openAlexWorkId: String,
      doi: Option[String],
      title: String,
      year: Option[Int],
      authors: Vector[ParsedAuthor],
      provenance: Provenance
  ): NormalizedWork = {
    val recordProvenance = provenance.copy(sourceRecordId = openAlexWorkId)
    val normalizedTitle = NameNormalizer.normalizeTitle(title)
    val venueId = JsonSupport
      .nested(obj, Vector("primary_location", "source", "display_name"))
      .flatMap(JsonSupport.asString)
      .map(name =>
        HadoopStableIds.venueId(SourceType.OpenAlex, NameNormalizer.normalizeTitle(name))
      )
    val institutions = dedupeById(authors.flatMap(_.institutions))(_.institutionId)
    val topicRecords = dedupeById(topics(obj, recordProvenance))(_.topicId)
    val abstractTextRef =
      if (JsonSupport.field(obj, "abstract_inverted_index").isDefined) {
        Some(openAlexWorkId + "#abstract")
      } else {
        None
      }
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
        openalexAuthorId = author.openAlexAuthorId,
        affiliationInstitutionIds = author.institutionIds,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    val work = WorkRecord(
      workId = workId,
      source = SourceType.OpenAlex,
      sourceRecordId = openAlexWorkId,
      title = title,
      normalizedTitle = normalizedTitle,
      year = year,
      venueId = venueId,
      doi = doi,
      arxivId = None,
      authors = mentions,
      abstractTextRef = abstractTextRef,
      schemaVersion = SchemaVersion.Current,
      provenance = recordProvenance
    )
    val sourceAuthors = mentions.zip(authors).map { case (mention, author) =>
      SourceAuthorRecord(
        workId = workId,
        position = mention.position,
        displayName = author.displayName,
        normalizedName = mention.normalizedName,
        sourceRecordId = openAlexWorkId,
        orcid = author.orcid,
        openalexAuthorId = author.openAlexAuthorId,
        dblpAuthorId = None,
        affiliationInstitutionIds = author.institutionIds,
        source = SourceType.OpenAlex,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    NormalizedWork(
      work = work,
      authorMentions = mentions,
      sourceAuthors = sourceAuthors,
      institutions = institutions,
      topics = topicRecords
    )
  }

  private def workId(
      doi: Option[String],
      openAlexWorkId: String
  ): Either[RejectReason, String] = {
    val attempt = doi match {
      case Some(value) => StableIdentifiers.workId("doi", value)
      case None => StableIdentifiers.workId("openalex", openAlexWorkId)
    }
    attempt match {
      case Right(value) => Right(value)
      case Left(error) =>
        Left(RejectReason.of(ReasonCodes.OpenAlexMissingId, error.message))
    }
  }

  private def openAlexWorkId(obj: ujson.Obj): Either[RejectReason, String] =
    JsonSupport.string(obj, "id") match {
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenAlexMissingId, "id is absent"))
      case Some(raw) =>
        IdentifierNormalizer.openAlex(raw) match {
          case Right(identifier) if identifier.value.startsWith("W") => Right(identifier.value)
          case Right(identifier) =>
            Left(
              RejectReason.of(ReasonCodes.OpenAlexMalformedId, "not a work id: " + identifier.value)
            )
          case Left(_) =>
            Left(RejectReason.of(ReasonCodes.OpenAlexMalformedId, JsonSupport.bounded(raw)))
        }
    }

  private def optionalDoi(obj: ujson.Obj): Either[RejectReason, Option[String]] =
    JsonSupport.string(obj, "doi") match {
      case None => Right(None)
      case Some(raw) =>
        IdentifierNormalizer.doi(raw) match {
          case Right(identifier) => Right(Some(identifier.value))
          case Left(_) =>
            Left(RejectReason.of(ReasonCodes.OpenAlexMalformedDoi, JsonSupport.bounded(raw)))
        }
    }

  private def requiredTitle(obj: ujson.Obj): Either[RejectReason, String] =
    JsonSupport.firstString(obj, Vector("title", "display_name")) match {
      case Some(value) => Right(value)
      case None =>
        Left(RejectReason.of(ReasonCodes.OpenAlexMissingTitle, "title is absent or blank"))
    }

  private def optionalYear(obj: ujson.Obj): Either[RejectReason, Option[Int]] =
    JsonSupport.field(obj, "publication_year") match {
      case None => Right(None)
      case Some(value) =>
        JsonSupport.int(value) match {
          case Some(year) if year >= 1000 && year <= 2999 => Right(Some(year))
          case _ => Left(RejectReason.of(ReasonCodes.OpenAlexMalformedYear, "publication_year"))
        }
    }

  private def authorships(
      obj: ujson.Obj,
      provenance: Provenance
  ): Either[RejectReason, Vector[ParsedAuthor]] = {
    val values = JsonSupport.array(obj, "authorships")
    val results = values.zipWithIndex.map { case (value, position) =>
      parseAuthor(value, position, provenance)
    }
    val folded = results.foldLeft[Either[RejectReason, Vector[ParsedAuthor]]](Right(Vector.empty)) {
      (accumulated, next) =>
        for {
          authors <- accumulated
          author <- next
        } yield authors :+ author
    }
    folded.flatMap { authors =>
      if (authors.isEmpty) {
        Left(RejectReason.of(ReasonCodes.OpenAlexNoAuthors, "authorships is empty"))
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
          RejectReason.of(
            ReasonCodes.OpenAlexNoAuthors,
            "authorship " + position + " is not an object"
          )
        )
      case Some(authorship) =>
        val authorObj = JsonSupport.field(authorship, "author").flatMap(JsonSupport.asObject)
        val displayName = authorObj
          .flatMap(obj => JsonSupport.firstString(obj, Vector("display_name")))
          .orElse(JsonSupport.firstString(authorship, Vector("raw_author_name")))
        val authorId = authorObj.flatMap(obj => JsonSupport.string(obj, "id"))
        val orcidRaw = authorObj
          .flatMap(obj => JsonSupport.firstString(obj, Vector("orcid")))
          .orElse(JsonSupport.firstString(authorship, Vector("raw_orcid")))
        for {
          name <- displayName match {
            case Some(value) => Right(value)
            case None =>
              Left(
                RejectReason.of(
                  ReasonCodes.OpenAlexNoAuthors,
                  "authorship " + position + " has no display name"
                )
              )
          }
          normalisedAuthorId <- authorId match {
            case None => Right(None)
            case Some(raw) =>
              IdentifierNormalizer.openAlex(raw) match {
                case Right(identifier) if identifier.value.startsWith("A") =>
                  Right(Some(identifier.value))
                case _ =>
                  Left(
                    RejectReason.of(
                      ReasonCodes.OpenAlexMalformedAuthorId,
                      JsonSupport.bounded(raw)
                    )
                  )
              }
          }
          normalisedOrcid <- orcidRaw match {
            case None => Right(None)
            case Some(raw) =>
              IdentifierNormalizer.orcid(raw) match {
                case Right(identifier) => Right(Some(identifier.value))
                case Left(_) =>
                  Left(
                    RejectReason.of(ReasonCodes.OpenAlexMalformedOrcid, JsonSupport.bounded(raw))
                  )
              }
          }
          affiliations <- affiliations(authorship, position, provenance)
        } yield ParsedAuthor(
          name,
          normalisedAuthorId,
          normalisedOrcid,
          affiliations._1,
          affiliations._2
        )
    }

  /** The ids and core institutions named by one authorship, both in document order.
    *
    * The first component keeps EVERY valid institution id the authorship named, including an entry
    * that carried no `display_name`, because the source did claim that affiliation. The second
    * component holds only the entries that can become a real `Institution` record, i.e. those that
    * carry both an id and a display name. A malformed institution id is a typed reject, exactly as
    * before: a source-specific id is never silently dropped.
    */
  private def affiliations(
      authorship: ujson.Obj,
      position: Int,
      provenance: Provenance
  ): Either[RejectReason, (Vector[String], Vector[Institution])] = {
    val institutions = JsonSupport.array(authorship, "institutions")
    val results = institutions.map { value =>
      val entry = JsonSupport.asObject(value)
      entry.flatMap(obj => JsonSupport.string(obj, "id")) match {
        case None => Right(None)
        case Some(raw) =>
          IdentifierNormalizer.openAlex(raw) match {
            case Right(identifier) if identifier.value.startsWith("I") =>
              val institution = entry
                .flatMap(obj => JsonSupport.string(obj, "display_name"))
                .map { name =>
                  Institution(
                    institutionId = institutionId(identifier.value),
                    name = name,
                    normalizedName = NameNormalizer.normalizeTitle(name),
                    countryCode = entry.flatMap(obj => JsonSupport.string(obj, "country_code")),
                    rorId = entry
                      .flatMap(obj => JsonSupport.string(obj, "ror"))
                      .flatMap(OpenAlexNormalizer.rorId),
                    schemaVersion = SchemaVersion.Current,
                    provenance = provenance
                  )
                }
              Right(Some((identifier.value, institution)))
            case _ =>
              Left(
                RejectReason.of(
                  ReasonCodes.OpenAlexMalformedInstitutionId,
                  "authorship " + position + ": " + JsonSupport.bounded(raw)
                )
              )
          }
      }
    }
    results.foldLeft[Either[RejectReason, (Vector[String], Vector[Institution])]](
      Right((Vector.empty, Vector.empty))
    ) { (accumulated, next) =>
      for {
        values <- accumulated
        value <- next
      } yield value match {
        case None => values
        case Some((id, institution)) =>
          val ids = if (values._1.contains(id)) values._1 else values._1 :+ id
          val records = institution match {
            case None => values._2
            case Some(record) => dedupeById(values._2 :+ record)(_.institutionId)
          }
          (ids, records)
      }
    }
  }

  /** The core `Topic` records named by one work, `topics[]` first and `concepts[]` as fallback. */
  private def topics(obj: ujson.Obj, provenance: Provenance): Vector[Topic] = {
    val fromTopics = JsonSupport
      .array(obj, "topics")
      .flatMap(value => parseTopic(value, Some("subfield"), provenance))
    if (fromTopics.nonEmpty) {
      fromTopics
    } else {
      JsonSupport
        .array(obj, "concepts")
        .flatMap(value => parseTopic(value, None, provenance))
    }
  }

  /** One `Topic` from a `topics[]` or `concepts[]` entry; `None` when the entry lacks a usable id
    * or display name, because a topic with a guessed id or name would be fabricated.
    */
  private def parseTopic(
      value: ujson.Value,
      parentField: Option[String],
      provenance: Provenance
  ): Option[Topic] =
    JsonSupport.asObject(value).flatMap { entry =>
      val id = JsonSupport.string(entry, "id").map(bareOpenAlexId).filter(_.nonEmpty)
      val name = JsonSupport.string(entry, "display_name")
      for {
        openAlexId <- id
        displayName <- name
      } yield Topic(
        topicId = StableId.of("topic", Vector("openalex", openAlexId)),
        name = displayName,
        normalizedName = NameNormalizer.normalizeTitle(displayName),
        openalexTopicId = Some(openAlexId),
        parentTopicId = parentField
          .flatMap(field => JsonSupport.nested(value, Vector(field, "id")))
          .flatMap(JsonSupport.asString)
          .map(bareOpenAlexId)
          .filter(_.nonEmpty),
        schemaVersion = SchemaVersion.Current,
        provenance = provenance
      )
    }

  private def institutionId(openAlexInstitutionId: String): String =
    StableId.of("institution", Vector("openalex", openAlexInstitutionId))

  /** A bare OpenAlex id: the documented URL prefix and any trailing slash removed, nothing else. */
  private def bareOpenAlexId(raw: String): String = {
    val trimmed = raw.trim
    val lower = trimmed.toLowerCase(Locale.ROOT)
    val stripped = OpenAlexIdPrefixes
      .find(prefix => lower.startsWith(prefix))
      .map(prefix => trimmed.substring(prefix.length))
      .getOrElse(trimmed)
    stripped.stripSuffix("/").trim
  }

  private val OpenAlexIdPrefixes: Vector[String] =
    Vector("https://openalex.org/", "http://openalex.org/", "openalex:")

  /** A ROR id in its bare nine-character form, or `None` when the value is not ROR-shaped.
    *
    * The value is a URL (`https://ror.org/01yc7t268`) in the OpenAlex dump, so a known prefix and a
    * trailing slash are removed and the result is lower-cased. A value outside the ROR id shape
    * yields `None`: storing it would present a non-ROR string as a ROR id.
    */
  private[normalize] def rorId(raw: String): Option[String] = {
    val trimmed = raw.trim
    val lower = trimmed.toLowerCase(Locale.ROOT)
    val stripped = RorPrefixes
      .find(prefix => lower.startsWith(prefix))
      .map(prefix => trimmed.substring(prefix.length))
      .getOrElse(trimmed)
    val canonical = stripped.stripSuffix("/").toLowerCase(Locale.ROOT)
    if (canonical.matches("^[0-9a-z]{9}$")) Some(canonical) else None
  }

  private val RorPrefixes: Vector[String] =
    Vector("https://ror.org/", "http://ror.org/", "ror:")

  /** Collapse records sharing an id, keeping the first occurrence so the order is document order.
    */
  private def dedupeById[A](values: Vector[A])(id: A => String): Vector[A] =
    values.foldLeft(Vector.empty[A]) { (accumulated, value) =>
      val key = id(value)
      if (accumulated.exists(existing => id(existing) == key)) accumulated else accumulated :+ value
    }
}
