package dev.scholarchain.hadoop.normalize

import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.ids.NameNormalizer
import dev.scholarchain.hadoop.xml.SecureXml

/** Maps one ORCID person record onto [[dev.scholarchain.core.domain.CanonicalResearcher]].
  *
  * The parser is namespace-aware, because ORCID XML is namespace-heavy and tag-name-only matching
  * is wrong for it. The namespaces this phase understands are:
  *
  *   - `http://www.orcid.org/ns/person` (root `person`, `name`, `credit-name`);
  *   - `http://www.orcid.org/ns/personal-details` (`given-names`, `family-name`);
  *   - `http://www.orcid.org/ns/other-name` (`other-names`, `other-name`, `content`);
  *   - `http://www.orcid.org/ns/common` (`path`).
  *
  * What is emitted:
  *
  *   - `researcherId` from `StableIdentifiers.researcherId("orcid:<id>")`, so an ORCID-backed
  *     identity id is stable across runs;
  *   - `canonicalName` from `given-names` + `family-name`, falling back to `credit-name`;
  *   - `normalizedName` from [[NameNormalizer]];
  *   - `aliases` from every `other-name` entry;
  *   - `openalexAuthorId` and `dblpAuthorId` stay `None`: the committed sample publishes no
  *     external identifiers, and Phase 4 does not guess one from a name.
  *
  * What is rejected: a non-person document, a record with no ORCID id, an id that fails the ORCID
  * shape rule, a record with no name, and malformed XML. The ORCID check digit (ISO 7064 MOD 11-2)
  * is '''not''' verified in Phase 4.
  */
object OrcidNormalizer {

  private val PersonNamespace = "http://www.orcid.org/ns/person"
  private val PersonalDetailsNamespace = "http://www.orcid.org/ns/personal-details"
  private val OtherNameNamespace = "http://www.orcid.org/ns/other-name"
  private val CommonNamespace = "http://www.orcid.org/ns/common"

  /** Normalise one ORCID person XML document. */
  def normalize(xml: String, provenance: Provenance): Either[RejectReason, CanonicalResearcher] = {
    if (xml == null || xml.trim.isEmpty) {
      Left(RejectReason.of(ReasonCodes.OrcidMalformedXml, "input is null or blank"))
    } else {
      read(xml, provenance)
    }
  }

  private final class Captured {
    var givenName: Option[String] = None
    var familyName: Option[String] = None
    var creditName: Option[String] = None
    var commonPath: Option[String] = None
    val otherNames: ArrayBuffer[String] = ArrayBuffer.empty
    var rootPath: Option[String] = None
  }

  private def read(
      xml: String,
      provenance: Provenance
  ): Either[RejectReason, CanonicalResearcher] = {
    val factory = SecureXml.namespaceAwareFactory()
    val reader = SecureXml.reader(factory, xml)
    val captured = new Captured
    val stack = new ArrayBuffer[(String, String)](8)
    val text = new StringBuilder(64)
    var captureElement: Option[(String, String)] = None
    var captureDepth = -1
    var failure: Option[RejectReason] = None
    var rootSeen = false
    var done = false

    try {
      while (!done && failure.isEmpty && reader.hasNext) {
        reader.next() match {
          case XMLStreamConstants.START_ELEMENT =>
            val namespace = safeNamespace(reader)
            val local = reader.getLocalName
            if (!rootSeen) {
              if (local == "person" && namespace == PersonNamespace) {
                rootSeen = true
                captured.rootPath = attribute(reader, "path")
              } else {
                failure = Some(
                  RejectReason.of(
                    ReasonCodes.OrcidUnsupportedDocument,
                    "root element is not an ORCID person record"
                  )
                )
              }
            }
            stack += ((namespace, local))
            if (failure.isEmpty && captureElement.isEmpty) {
              captureFor(namespace, local) match {
                case Some(_) =>
                  captureElement = Some((namespace, local))
                  captureDepth = stack.length
                  text.setLength(0)
                case None => ()
              }
            }

          case XMLStreamConstants.CHARACTERS | XMLStreamConstants.CDATA =>
            if (captureElement.nonEmpty) text.append(reader.getText)

          case XMLStreamConstants.END_ELEMENT =>
            if (
              captureElement.exists { case (namespace, local) =>
                namespace == safeNamespace(reader) && local == reader.getLocalName &&
                stack.length == captureDepth
              }
            ) {
              val value = normalizeText(text.toString)
              store(captured, captureElement.get, value)
              captureElement = None
              captureDepth = -1
              text.setLength(0)
            }
            if (stack.nonEmpty) stack.dropRightInPlace(1)
            if (stack.isEmpty) done = true

          case _ => ()
        }
      }
    } catch {
      case _: XMLStreamException =>
        failure = Some(RejectReason.of(ReasonCodes.OrcidMalformedXml, "XMLStreamException"))
      case NonFatal(error) =>
        failure = Some(RejectReason.of(ReasonCodes.OrcidMalformedXml, error.getClass.getSimpleName))
    } finally {
      try reader.close()
      catch {
        case NonFatal(_) => ()
      }
    }

    failure match {
      case Some(reason) => Left(reason)
      case None =>
        if (!rootSeen) {
          Left(RejectReason.of(ReasonCodes.OrcidUnsupportedDocument, "no person root element"))
        } else {
          build(captured, provenance)
        }
    }
  }

  private def build(
      captured: Captured,
      provenance: Provenance
  ): Either[RejectReason, CanonicalResearcher] = {
    val rawId = captured.rootPath.flatMap(pathId).orElse(captured.commonPath)
    val name = canonicalName(captured)
    for {
      identifier <- rawId match {
        case None => Left(RejectReason.of(ReasonCodes.OrcidMissingId, "no ORCID id in the record"))
        case Some(raw) =>
          IdentifierNormalizer.orcid(raw) match {
            case Right(value) => Right(value.value)
            case Left(_) =>
              Left(RejectReason.of(ReasonCodes.OrcidMalformedId, JsonSupport.bounded(raw)))
          }
      }
      resolvedName <- name match {
        case Some(value) => Right(value)
        case None => Left(RejectReason.of(ReasonCodes.OrcidMissingName, "no name in the record"))
      }
      researcherId <- StableIdentifiers.researcherId("orcid:" + identifier) match {
        case Right(value) => Right(value)
        case Left(error) => Left(RejectReason.of(ReasonCodes.OrcidMalformedId, error.message))
      }
    } yield {
      val aliases = captured.otherNames.toVector.map(_.trim).filter(_.nonEmpty).distinct
      CanonicalResearcher(
        researcherId = researcherId,
        canonicalName = resolvedName,
        normalizedName = NameNormalizer.normalizeName(resolvedName),
        orcid = Some(identifier),
        openalexAuthorId = None,
        dblpAuthorId = None,
        identityVersion = HadoopStableIds.IdentityVersion,
        aliases = aliases,
        affiliationInstitutionIds = Vector.empty,
        activeStartYear = None,
        activeEndYear = None,
        schemaVersion = SchemaVersion.Current,
        provenance = provenance.copy(sourceRecordId = identifier)
      )
    }
  }

  private def canonicalName(captured: Captured): Option[String] = {
    val composed = Vector(captured.givenName, captured.familyName).flatten.mkString(" ").trim
    if (composed.nonEmpty) Some(composed) else captured.creditName
  }

  /** `/0000-0002-6814-660X/person` -> `0000-0002-6814-660X`. */
  private def pathId(raw: String): Option[String] = {
    val segments = raw.split('/').toVector.map(_.trim).filter(_.nonEmpty)
    segments.headOption
  }

  private def captureFor(namespace: String, local: String): Option[(String, String)] =
    (namespace, local) match {
      case (PersonalDetailsNamespace, "given-names") => Some((namespace, local))
      case (PersonalDetailsNamespace, "family-name") => Some((namespace, local))
      case (PersonNamespace, "credit-name") => Some((namespace, local))
      case (CommonNamespace, "path") => Some((namespace, local))
      case (OtherNameNamespace, "other-name") => Some((namespace, local))
      case _ => None
    }

  private def store(captured: Captured, element: (String, String), value: String): Unit =
    element match {
      case (PersonalDetailsNamespace, "given-names") if captured.givenName.isEmpty =>
        captured.givenName = Some(value).filter(_.nonEmpty)
      case (PersonalDetailsNamespace, "family-name") if captured.familyName.isEmpty =>
        captured.familyName = Some(value).filter(_.nonEmpty)
      case (PersonNamespace, "credit-name") if captured.creditName.isEmpty =>
        captured.creditName = Some(value).filter(_.nonEmpty)
      case (CommonNamespace, "path") if captured.commonPath.isEmpty =>
        captured.commonPath = Some(value).filter(identifierShape)
      case (OtherNameNamespace, "other-name") =>
        if (value.nonEmpty) captured.otherNames += value
      case _ => ()
    }

  private def identifierShape(value: String): Boolean =
    value.matches("^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$")

  private def attribute(reader: XMLStreamReader, name: String): Option[String] = {
    var index = 0
    var found: Option[String] = None
    while (index < reader.getAttributeCount && found.isEmpty) {
      if (reader.getAttributeLocalName(index) == name) {
        found = Option(reader.getAttributeValue(index)).map(_.trim).filter(_.nonEmpty)
      }
      index += 1
    }
    found
  }

  private def safeNamespace(reader: XMLStreamReader): String = {
    val namespace = reader.getNamespaceURI
    if (namespace == null) "" else namespace
  }

  private def normalizeText(raw: String): String = {
    val builder = new StringBuilder(raw.length)
    var index = 0
    while (index < raw.length) {
      val character = raw.charAt(index)
      if (
        character == ' ' || character == '\t' || character == '\n' || character == '\r' ||
        character == '\u00a0'
      ) {
        builder.append(' ')
      } else {
        builder.append(character)
      }
      index += 1
    }
    builder.toString.trim.split(' ').filter(_.nonEmpty).mkString(" ")
  }
}
