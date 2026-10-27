package dev.scholarchain.hadoop.normalize

import java.util.Locale

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.ParsedDblpRecord
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer

/** Maps one parsed DBLP record onto the core and Phase 4 contracts.
  *
  * Identifier policy:
  *
  *   - the work id is `StableIdentifiers.workId("dblp", key)`, because a DBLP key is authoritative
  *     within DBLP;
  *   - a DOI is extracted from `ee` links only when the link is explicitly a DOI
  *     (`https://doi.org/...`, `http://dx.doi.org/...` or `doi:...`), never guessed from an
  *     arbitrary URL;
  *   - an arXiv id is extracted from an `ee` link that is an `arxiv.org/abs/` or `arxiv.org/pdf/`
  *     URL, or a bare `arXiv:` value;
  *   - a DBLP `author` element has no person key in the publication record, so `dblpAuthorId` stays
  *     `None`; the `orcid` attribute, when present, is validated and preserved. A malformed `orcid`
  *     attribute rejects the record instead of being silently dropped, because a source-specific
  *     identifier is never discarded.
  *
  * `WorkRecord.sourceRecordId` and `SourceAuthorRecord.sourceRecordId` both carry the DBLP key.
  * `Provenance.sourceRecordId` is rewritten to the same key, so the caller may pass a run-level
  * provenance template.
  *
  * URL limitation: [[ParsedDblpRecord.urls]] is populated by the parser, but no core work field
  * carries a free-form URL in Phase 4 (`WorkRecord` has `doi`, `arxivId` and `abstractTextRef` and
  * nothing else that could hold one). `urls` is therefore parsed and then NOT persisted here, and
  * it is never merged into `eeLinks`: a `url` element is not an `ee` element and only `ee` may
  * yield a DOI or arXiv id. That limitation is explicit so no downstream reader assumes the `url`
  * values reached an output.
  *
  * Author policy: an editor-only `proceedings` or `book` legitimately has no `author` element and
  * is accepted here. Its `WorkRecord` carries an EMPTY author list, and it produces no author
  * mention and no source-author observation: an editor is not an author of a work, and inventing
  * one would fabricate a coauthorship that the source never claimed. Every other record type still
  * needs at least one author.
  */
object DblpNormalizer {

  /** Normalise a parsed record. */
  def normalize(
      record: ParsedDblpRecord,
      provenance: Provenance
  ): Either[RejectReason, NormalizedWork] = {
    val key = record.key.trim
    val title = record.title.trim
    if (key.isEmpty) {
      Left(RejectReason.of(ReasonCodes.DblpNormalizeMissingKey, "key is blank"))
    } else if (title.isEmpty) {
      Left(RejectReason.of(ReasonCodes.DblpNormalizeMissingTitle, "title is blank"))
    } else if (!hasUsableAuthors(record)) {
      Left(RejectReason.of(ReasonCodes.DblpNormalizeNoAuthors, "no author element"))
    } else {
      workId(key) match {
        case Left(reason) => Left(reason)
        case Right(persistedWorkId) =>
          for {
            doi <- extractDoi(record)
            arxiv <- extractArxiv(record)
            orcids <- normalizeOrcids(record)
          } yield build(record, persistedWorkId, title, doi, arxiv, orcids, provenance)
      }
    }
  }

  private def build(
      record: ParsedDblpRecord,
      workId: String,
      title: String,
      doi: Option[String],
      arxiv: Option[String],
      orcids: Vector[Option[String]],
      provenance: Provenance
  ): NormalizedWork = {
    val recordProvenance = provenance.copy(sourceRecordId = record.key.trim)
    val normalizedTitle = NameNormalizer.normalizeTitle(title)
    val venueId = record.venue.map { venue =>
      HadoopStableIds.venueId(SourceType.Dblp, NameNormalizer.normalizeTitle(venue))
    }
    val mentions = record.authors.zip(orcids).zipWithIndex.map { case ((author, orcid), position) =>
      val normalizedName = NameNormalizer.normalizeName(author.displayName)
      AuthorMention(
        authorMentionId = HadoopStableIds.authorMentionId(workId, position, normalizedName),
        workId = workId,
        displayName = author.displayName,
        normalizedName = normalizedName,
        position = position,
        orcid = orcid,
        dblpAuthorId = None,
        openalexAuthorId = None,
        affiliationInstitutionIds = Vector.empty,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    val work = WorkRecord(
      workId = workId,
      source = SourceType.Dblp,
      sourceRecordId = record.key.trim,
      title = title,
      normalizedTitle = normalizedTitle,
      year = Some(record.year),
      venueId = venueId,
      doi = doi,
      arxivId = arxiv,
      authors = mentions,
      abstractTextRef = None,
      schemaVersion = SchemaVersion.Current,
      provenance = recordProvenance
    )
    val sourceAuthors = mentions.zip(record.authors).map { case (mention, author) =>
      SourceAuthorRecord(
        workId = workId,
        position = mention.position,
        displayName = author.displayName,
        normalizedName = mention.normalizedName,
        sourceRecordId = record.key.trim,
        orcid = mention.orcid,
        openalexAuthorId = None,
        dblpAuthorId = None,
        affiliationInstitutionIds = Vector.empty,
        source = SourceType.Dblp,
        schemaVersion = SchemaVersion.Current,
        provenance = recordProvenance
      )
    }
    NormalizedWork(work, mentions, sourceAuthors)
  }

  private def hasUsableAuthors(record: ParsedDblpRecord): Boolean =
    record.authors.nonEmpty ||
      DblpRecordParser.acceptsWithoutAuthors(record.recordType, record.editors.size)

  private def workId(key: String): Either[RejectReason, String] =
    StableIdentifiers.workId("dblp", key) match {
      case Right(value) => Right(value)
      case Left(error) =>
        Left(RejectReason.of(ReasonCodes.DblpNormalizeMissingKey, error.message))
    }

  private def normalizeOrcids(
      record: ParsedDblpRecord
  ): Either[RejectReason, Vector[Option[String]]] = {
    val results = record.authors.map { author =>
      author.orcid.map(_.trim).filter(_.nonEmpty) match {
        case None => Right(None)
        case Some(raw) =>
          IdentifierNormalizer.orcid(raw) match {
            case Right(identifier) => Right(Some(identifier.value))
            case Left(_) =>
              Left(
                RejectReason.of(
                  ReasonCodes.DblpNormalizeMalformedOrcid,
                  "author orcid attribute is not a valid ORCID shape"
                )
              )
          }
      }
    }
    results.foldLeft[Either[RejectReason, Vector[Option[String]]]](Right(Vector.empty)) {
      (accumulated, next) =>
        for {
          values <- accumulated
          value <- next
        } yield values :+ value
    }
  }

  private def extractDoi(record: ParsedDblpRecord): Either[RejectReason, Option[String]] = {
    val candidates = record.eeLinks.filter(isDoiLink)
    var result: Either[RejectReason, Option[String]] = Right(None)
    candidates.foreach { link =>
      if (result.isRight) {
        IdentifierNormalizer.doi(link) match {
          case Right(identifier) => result = Right(Some(identifier.value))
          case Left(_) =>
            result = Left(RejectReason.of(ReasonCodes.DblpNormalizeMalformedDoi, bounded(link)))
        }
      }
    }
    result
  }

  private def extractArxiv(record: ParsedDblpRecord): Either[RejectReason, Option[String]] = {
    val candidates = record.eeLinks.filter(isArxivLink)
    var result: Either[RejectReason, Option[String]] = Right(None)
    candidates.foreach { link =>
      if (result.isRight) {
        IdentifierNormalizer.arxiv(link) match {
          case Right(identifier) => result = Right(Some(identifier.value))
          case Left(_) =>
            result = Left(RejectReason.of(ReasonCodes.DblpNormalizeMalformedArxiv, bounded(link)))
        }
      }
    }
    result
  }

  private def isDoiLink(link: String): Boolean = {
    val lower = link.trim.toLowerCase(Locale.ROOT)
    lower.startsWith("https://doi.org/") || lower.startsWith("http://doi.org/") ||
    lower.startsWith("https://dx.doi.org/") || lower.startsWith("http://dx.doi.org/") ||
    lower.startsWith("doi:")
  }

  private def isArxivLink(link: String): Boolean = {
    val lower = link.trim.toLowerCase(Locale.ROOT)
    lower.contains("arxiv.org/abs/") || lower.contains("arxiv.org/pdf/") || lower.startsWith(
      "arxiv:"
    )
  }

  private def bounded(value: String): String =
    if (value == null) "" else if (value.length <= 120) value else value.substring(0, 120) + "..."
}
