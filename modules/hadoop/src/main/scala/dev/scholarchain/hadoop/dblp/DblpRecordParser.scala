package dev.scholarchain.hadoop.dblp

import java.util.Locale

import scala.util.control.NonFatal

import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.xml.SecureXml

/** One `author` element of a DBLP record. */
final case class ParsedDblpAuthor(
    displayName: String,
    orcid: Option[String]
)

/** One complete DBLP record, reduced to the fields Phase 4 needs.
  *
  * `recordType` is the element name (`article`, `inproceedings`, ...). `venue` is a convenience
  * projection with the documented precedence `journal`, `booktitle`, `school`, `publisher`; the
  * four raw fields are kept so a downstream owner can apply its own precedence later.
  *
  * `eeLinks` preserves every `ee` element in document order. `urls` preserves every `url` element
  * in document order and is deliberately NOT merged with `eeLinks`: DBLP uses both, they are
  * different elements, and Phase 4 derives a DOI or arXiv id from `ee` only. `urls` is parsed for
  * completeness, but no Phase 4 output persists it (see [[DblpNormalizer]]). `mdate` and `publtype`
  * are carried as source metadata; neither is used to derive an id.
  */
final case class ParsedDblpRecord(
    recordType: String,
    key: String,
    title: String,
    authors: Vector[ParsedDblpAuthor],
    editors: Vector[String],
    year: Int,
    journal: Option[String],
    booktitle: Option[String],
    school: Option[String],
    publisher: Option[String],
    venue: Option[String],
    eeLinks: Vector[String],
    urls: Vector[String],
    mdate: Option[String],
    publtype: Option[String]
)

/** A pure, hardened parser for one complete DBLP record element.
  *
  * Supported element names: `article`, `inproceedings`, `proceedings`, `book`, `incollection`,
  * `phdthesis`, `mastersthesis`, `www`. `person` and `data` are declared by the DTD but are not
  * publication records for Phase 4, so they produce [[ReasonCodes.DblpUnsupportedRecordType]].
  *
  * The reader is created by [[SecureXml.dblpFactory]], which disables DTD support, external-entity
  * resolution and entity replacement. Under that configuration the JDK StAX provider never emits an
  * `ENTITY_REFERENCE` event for an undeclared entity: the reader fails while advancing, so the
  * classification is applied to the thrown `XMLStreamException`:
  *
  *   - an entity failure in a record that declared no DTD is [[ReasonCodes.DblpUndeclaredEntity]]:
  *     nothing in the input declares the entity, so the reference really is undeclared;
  *   - an entity failure after a `DTD` event is [[ReasonCodes.DblpMalformedXml]]: the entity may be
  *     declared in a subset this pipeline refuses to process, so calling it undeclared would be an
  *     unsupported claim, and the DTD-bearing document is the offending construct;
  *   - every other reader failure is [[ReasonCodes.DblpMalformedXml]].
  *
  * An undeclared entity is therefore typed, counted and preserved - never expanded, never silently
  * dropped, and never mislabelled as plain malformed XML. A structural failure such as an
  * unterminated element matches none of the entity markers and stays malformed. The
  * `ENTITY_REFERENCE` branch in `parseReader` is retained only as a defensive path for a provider
  * that does emit the event; with the bundled provider the exception path is the live one.
  *
  * Field text is whitespace-normalised: every run of XML whitespace (plus U+00A0) becomes one ASCII
  * space and the result is trimmed. Nested markup inside `title` (`sub`, `sup`, `i`, `tt`, `ref`)
  * contributes its text; CDATA contributes its text because the reader coalesces.
  */
object DblpRecordParser {

  /** Record element names this phase parses, in DTD order. */
  val SupportedTypes: Vector[String] =
    Vector(
      "article",
      "inproceedings",
      "proceedings",
      "book",
      "incollection",
      "phdthesis",
      "mastersthesis",
      "www"
    )

  /** Record types whose DBLP entry is a container credited to editors rather than authors.
    *
    * A `proceedings` volume or a `book` legitimately carries `editor` elements and no `author`
    * element, so an empty author list is not a defect for these two types. Every other supported
    * type is an authored publication and still needs at least one `author`.
    */
  val EditorOnlyTypes: Vector[String] = Vector("proceedings", "book")

  /** True when an empty author list is legitimate: an editor-only type with at least one editor. */
  def acceptsWithoutAuthors(recordType: String, editorCount: Int): Boolean =
    editorCount > 0 && EditorOnlyTypes.contains(recordType)

  private val KnownFieldNames: Set[String] = Set(
    "author",
    "editor",
    "title",
    "booktitle",
    "year",
    "journal",
    "school",
    "publisher",
    "ee",
    "url"
  )

  /** Parse one complete record element.
    *
    * `recordXml` must contain exactly one record element; a document wrapper such as `<dblp>` is an
    * unsupported record type. Trailing text after the record is ignored.
    */
  def parse(recordXml: String): Either[RejectReason, ParsedDblpRecord] = {
    if (recordXml == null || recordXml.trim.isEmpty) {
      Left(RejectReason.of(ReasonCodes.DblpMalformedXml, "input is null or blank"))
    } else {
      parseReader(recordXml)
    }
  }

  /** Decode bytes with [[DblpXmlDecoder]] and parse the resulting element. */
  def parseBytes(bytes: Array[Byte]): Either[RejectReason, ParsedDblpRecord] =
    DblpXmlDecoder.decode(bytes).flatMap(parse)

  private final class Accumulator {
    var rootName: String = null
    var key: Option[String] = None
    var mdate: Option[String] = None
    var publtype: Option[String] = None
    var title: Option[String] = None
    var yearText: Option[String] = None
    var journal: Option[String] = None
    var booktitle: Option[String] = None
    var school: Option[String] = None
    var publisher: Option[String] = None
    val authors: scala.collection.mutable.ArrayBuffer[ParsedDblpAuthor] =
      scala.collection.mutable.ArrayBuffer.empty
    val editors: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty
    val eeLinks: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty
    val urls: scala.collection.mutable.ArrayBuffer[String] =
      scala.collection.mutable.ArrayBuffer.empty
  }

  private def parseReader(recordXml: String): Either[RejectReason, ParsedDblpRecord] = {
    val factory = SecureXml.dblpFactory()
    val reader = SecureXml.reader(factory, recordXml)
    val accumulator = new Accumulator
    val text = new StringBuilder(64)
    var depth = 0
    var currentField: String = null
    var pendingAuthorOrcid: Option[String] = None
    var sawDtd = false
    var failure: Option[RejectReason] = None
    var done = false

    try {
      while (!done && failure.isEmpty && reader.hasNext) {
        reader.next() match {
          case XMLStreamConstants.START_ELEMENT =>
            val name = reader.getLocalName
            if (depth == 0) {
              if (!SupportedTypes.contains(name)) {
                failure = Some(
                  RejectReason.of(ReasonCodes.DblpUnsupportedRecordType, bounded(name))
                )
              } else {
                accumulator.rootName = name
                accumulator.key = attribute(reader, "key")
                accumulator.mdate = attribute(reader, "mdate")
                accumulator.publtype = attribute(reader, "publtype")
                depth = 1
              }
            } else {
              if (depth == 1 && KnownFieldNames.contains(name)) {
                currentField = name
                text.setLength(0)
                if (name == "author") {
                  pendingAuthorOrcid = attribute(reader, "orcid")
                }
              }
              depth += 1
            }

          case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA =>
            if (currentField != null && depth >= 2) {
              text.append(reader.getText)
            }

          case XMLStreamConstants.ENTITY_REFERENCE =>
            // Defensive path, not the live one: the hardened configuration makes the JDK provider
            // throw instead (see `isUndeclaredEntityFailure`). With a DTD in scope the provider
            // cannot know whether the entity was declared in the subset this pipeline refuses to
            // process, so that case reports the weaker, supportable code.
            failure = Some(
              if (sawDtd) {
                RejectReason.of(ReasonCodes.DblpMalformedXml, DtdEntityDetail)
              } else {
                RejectReason.of(
                  ReasonCodes.DblpUndeclaredEntity,
                  "entity reference '" + bounded(reader.getLocalName) + "' is not declared"
                )
              }
            )

          case XMLStreamConstants.DTD =>
            // An internal subset is never processed (SUPPORT_DTD=false). Remember that the record
            // declared a DTD, because that changes how an entity failure must be classified.
            sawDtd = true
            ()

          case XMLStreamConstants.END_ELEMENT =>
            depth -= 1
            if (depth == 1 && currentField != null) {
              flush(accumulator, currentField, normalizeText(text.toString), pendingAuthorOrcid)
              currentField = null
              pendingAuthorOrcid = None
            } else if (depth == 0) {
              done = true
            }

          case _ => ()
        }
      }
    } catch {
      case stream: XMLStreamException =>
        failure =
          if (!isUndeclaredEntityFailure(stream)) {
            Some(RejectReason.of(ReasonCodes.DblpMalformedXml, "XMLStreamException"))
          } else if (sawDtd) {
            // The DTD may have declared the entity; this pipeline cannot read that subset, so the
            // record is malformed rather than provably undeclared.
            Some(RejectReason.of(ReasonCodes.DblpMalformedXml, DtdEntityDetail))
          } else {
            Some(RejectReason.of(ReasonCodes.DblpUndeclaredEntity, UndeclaredEntityDetail))
          }
      case NonFatal(error) =>
        failure = Some(
          RejectReason.of(ReasonCodes.DblpMalformedXml, error.getClass.getSimpleName)
        )
    } finally {
      try reader.close()
      catch {
        case NonFatal(_) => ()
      }
    }

    failure match {
      case Some(reason) => Left(reason)
      case None =>
        if (accumulator.rootName == null) {
          Left(RejectReason.of(ReasonCodes.DblpMalformedXml, "no record element"))
        } else {
          build(accumulator)
        }
    }
  }

  private def build(accumulator: Accumulator): Either[RejectReason, ParsedDblpRecord] = {
    val key = accumulator.key.map(_.trim).filter(_.nonEmpty)
    val title = accumulator.title.filter(_.nonEmpty)
    val authors = accumulator.authors.toVector.filter(_.displayName.nonEmpty)
    val editors = accumulator.editors.toVector.filter(_.nonEmpty)
    val year = accumulator.yearText.map(_.trim)

    key match {
      case None =>
        Left(RejectReason.of(ReasonCodes.DblpMissingKey, "key attribute is absent or blank"))
      case Some(validKey) if title.isEmpty =>
        Left(RejectReason.of(ReasonCodes.DblpMissingTitle, "title is absent or blank"))
      case Some(validKey)
          if authors.isEmpty && !acceptsWithoutAuthors(
            accumulator.rootName,
            editors.size
          ) =>
        Left(RejectReason.of(ReasonCodes.DblpNoAuthors, noAuthorsDetail(accumulator.rootName)))
      case Some(validKey) =>
        year match {
          case None =>
            Left(RejectReason.of(ReasonCodes.DblpMissingYear, "year element is absent"))
          case Some(raw) =>
            parseYear(raw) match {
              case None =>
                Left(RejectReason.of(ReasonCodes.DblpMalformedYear, bounded(raw)))
              case Some(validYear) =>
                val journal = accumulator.journal.filter(_.nonEmpty)
                val booktitle = accumulator.booktitle.filter(_.nonEmpty)
                val school = accumulator.school.filter(_.nonEmpty)
                val publisher = accumulator.publisher.filter(_.nonEmpty)
                Right(
                  ParsedDblpRecord(
                    recordType = accumulator.rootName,
                    key = validKey,
                    title = title.getOrElse(""),
                    authors = authors,
                    editors = editors,
                    year = validYear,
                    journal = journal,
                    booktitle = booktitle,
                    school = school,
                    publisher = publisher,
                    venue = journal.orElse(booktitle).orElse(school).orElse(publisher),
                    eeLinks = accumulator.eeLinks.toVector.filter(_.nonEmpty),
                    urls = accumulator.urls.toVector.filter(_.nonEmpty),
                    mdate = accumulator.mdate.map(_.trim).filter(_.nonEmpty),
                    publtype = accumulator.publtype.map(_.trim).filter(_.nonEmpty)
                  )
                )
            }
        }
    }
  }

  /** The detail of a `DBLP_NO_AUTHORS` reject, naming the editor-only rule when it applies.
    *
    * The detail is fixed text, so it never echoes source input.
    */
  private def noAuthorsDetail(recordType: String): String =
    if (EditorOnlyTypes.contains(recordType)) {
      "no author element and no editor element to stand in for one"
    } else {
      "no author element"
    }

  private def flush(
      accumulator: Accumulator,
      field: String,
      value: String,
      authorOrcid: Option[String]
  ): Unit =
    field match {
      case "author" => accumulator.authors += ParsedDblpAuthor(value, authorOrcid.map(_.trim))
      case "editor" => accumulator.editors += value
      case "title" if accumulator.title.isEmpty => accumulator.title = Some(value)
      case "year" if accumulator.yearText.isEmpty => accumulator.yearText = Some(value)
      case "journal" if accumulator.journal.isEmpty => accumulator.journal = Some(value)
      case "booktitle" if accumulator.booktitle.isEmpty => accumulator.booktitle = Some(value)
      case "school" if accumulator.school.isEmpty => accumulator.school = Some(value)
      case "publisher" if accumulator.publisher.isEmpty => accumulator.publisher = Some(value)
      case "ee" => accumulator.eeLinks += value
      case "url" => accumulator.urls += value
      case _ => ()
    }

  /** A DBLP year is exactly four digits and lies in 1000..2999. */
  private def parseYear(raw: String): Option[Int] =
    if (raw.length == 4 && raw.forall(character => character >= '0' && character <= '9')) {
      val value = raw.toInt
      if (value >= 1000 && value <= 2999) Some(value) else None
    } else {
      None
    }

  private def attribute(reader: XMLStreamReader, name: String): Option[String] = {
    var index = 0
    var found: Option[String] = None
    while (index < reader.getAttributeCount && found.isEmpty) {
      if (reader.getAttributeLocalName(index) == name) {
        found = Option(reader.getAttributeValue(index))
      }
      index += 1
    }
    found
  }

  private def normalizeText(raw: String): String = {
    val builder = new StringBuilder(raw.length)
    var index = 0
    while (index < raw.length) {
      val character = raw.charAt(index)
      if (
        character == '\u00a0' || character == ' ' || character == '\t' || character == '\n' ||
        character == '\r'
      ) {
        builder.append(' ')
      } else {
        builder.append(character)
      }
      index += 1
    }
    builder.toString.trim.split(' ').filter(_.nonEmpty).mkString(" ")
  }

  private def bounded(value: String): String =
    if (value == null) "" else if (value.length <= 120) value else value.substring(0, 120) + "..."

  /** Fixed detail text: deterministic and free of any input-derived or provider-derived value. */
  private val UndeclaredEntityDetail: String =
    "entity reference is not declared and is not expanded (DTD processing disabled)"

  /** Detail for an entity failure inside a record that declared a DTD. */
  private val DtdEntityDetail: String =
    "entity reference in a DTD-bearing record cannot be resolved (DTD processing disabled)"

  /** Lower-case message markers that identify an entity failure, not a structural failure. */
  private val EntityProblemMarkers: Vector[String] =
    Vector("not declared", "undeclared", "referenced", "expand")

  /** True when an `XMLStreamException` reports an entity failure rather than malformed structure.
    *
    * With the hardened reader, `<article key="u"><title>a &foo; b</title>...` fails while the
    * reader advances with `The entity "foo" was referenced, but not declared.`; no
    * `ENTITY_REFERENCE` event is emitted. A structural failure such as a truncated element says
    * `XML document structures must start and end within the same entity.`, which contains `entity`
    * but none of [[EntityProblemMarkers]], so it stays malformed. Matching is ASCII-lower-cased
    * with `Locale.ROOT`, so the result does not depend on the host locale.
    */
  private def isUndeclaredEntityFailure(error: Throwable): Boolean = {
    var current: Throwable = error
    var matched = false
    var depth = 0
    while (current != null && !matched && depth < 8) {
      current match {
        case stream: XMLStreamException =>
          val message =
            if (stream.getMessage == null) "" else stream.getMessage.toLowerCase(Locale.ROOT)
          if (message.contains("entity")) {
            matched = EntityProblemMarkers.exists(marker => message.contains(marker))
          }
        case _ => ()
      }
      current = current.getCause
      depth += 1
    }
    matched
  }
}
