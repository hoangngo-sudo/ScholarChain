package dev.scholarchain.entityresolution.input

import java.time.Instant
import java.time.format.DateTimeParseException

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson

/** One rejected export line, addressed by entity, file and line. */
final case class WireError(path: String, detail: String) {

  /** `path: detail`, the form written to the run's rejects report. */
  def message: String = path + ": " + detail
}

/** One block membership record copied from the accepted Phase 4 export.
  *
  * The record mirrors `dev.scholarchain.hadoop.contract.BlockFeature` field by field, but it is
  * declared here rather than imported: `entityResolution` may not depend on `modules/hadoop`, so
  * the versioned JSON Lines export is the integration boundary. The five identifier fields are
  * optional because Phase 4 omits them when the source record carries none.
  *
  * @param blockKey
  *   the blocking key that produced the membership
  * @param memberId
  *   the stable member id: an author observation id or a work id
  * @param memberKind
  *   `author` or `work`
  * @param source
  *   the catalogue the member came from
  * @param displayName
  *   the author name, or the work title for a work member
  * @param normalizedName
  *   the folded name, or the folded title for a work member
  * @param initials
  *   the member's coarse blocking initials
  * @param coauthorContext
  *   the coauthors recorded for an author member, or the authors recorded for a work member
  * @param title
  *   the work title associated with the member
  * @param year
  *   the publication year, when known
  * @param venue
  *   the venue as observed, when known
  * @param affiliation
  *   the affiliation string as observed, when known
  * @param workId
  *   the work the member belongs to
  * @param position
  *   the author position, when the member is an author and the source states one
  * @param orcid
  *   the ORCID copied onto the member, when present
  * @param openalexAuthorId
  *   the OpenAlex author id copied onto the member, when present
  * @param dblpAuthorId
  *   the DBLP author key copied onto the member, when present
  * @param doi
  *   the work DOI copied onto the member, when present. Not author-identity evidence.
  * @param arxivId
  *   the work arXiv id copied onto the member, when present. Not author-identity evidence.
  * @param schemaVersion
  *   the record schema version
  * @param provenance
  *   where the member was observed
  */
final case class WireBlockMember(
    blockKey: String,
    memberId: String,
    memberKind: String,
    source: SourceType,
    displayName: String,
    normalizedName: String,
    initials: String,
    coauthorContext: Vector[String],
    title: String,
    year: Option[Int],
    venue: Option[String],
    affiliation: Option[String],
    workId: String,
    position: Option[Int],
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    schemaVersion: SchemaVersion,
    provenance: Provenance
) {

  /** True when this membership describes an author observation. */
  def isAuthor: Boolean = memberKind == Phase4Wire.MemberKindAuthor

  /** True when this membership describes a bibliographic work. */
  def isWork: Boolean = memberKind == Phase4Wire.MemberKindWork
}

/** One candidate pair produced by the Phase 4 blocking stage.
  *
  * `features` and `policyVersion` are Phase 4's own preliminary scoring, not Phase 5 evidence. The
  * adapter keeps them so the run report can state what Phase 4 proposed, and the Phase 5 decision
  * engine recomputes every feature from the member records; neither the values nor the policy are
  * reused.
  *
  * @param candidateAId
  *   the lower member id
  * @param candidateBId
  *   the higher member id
  * @param blockKey
  *   the block key that generated the pair
  * @param featureNames
  *   Phase 4's feature names, in wire order
  * @param policyVersion
  *   Phase 4's policy version
  * @param schemaVersion
  *   the record schema version
  * @param provenance
  *   where the candidate was observed
  */
final case class WireMatchCandidate(
    candidateAId: String,
    candidateBId: String,
    blockKey: String,
    featureNames: Vector[String],
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

/** One identifier key claim. Deliberately provenance-free and unversioned, as Phase 4 shipped it.
  */
final case class WireIdentifierKey(
    normalizedKey: String,
    scheme: String,
    source: String,
    sourceRecordId: String
)

/** One identifier-to-entity link. */
final case class WireIdentityLink(
    normalizedKey: String,
    scheme: String,
    entityKind: String,
    entityId: String,
    source: String,
    sourceRecordId: String,
    conflict: Boolean,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

/** Strict decoders for the Phase 4 JSON Lines export.
  *
  * Every decoder is pinned to wire schema `1.0.0` and is closed: a line carrying a field this
  * version does not define is rejected instead of silently accepted, so an export produced by a
  * different contract cannot be read as if it were this one. A rejection names the entity, the
  * offset of the line in its source file and the exact field, so a report can point at evidence.
  *
  * No decoder reads a clock, the environment or a file, and every one returns a [[WireError]]
  * rather than raising.
  */
object Phase4Wire {

  /** The only accepted wire schema version. */
  val WireSchemaVersion: String = "1.0.0"

  /** The export directory name for block memberships. */
  val EntityBlockMember: String = "block-member"

  /** The export directory name for candidate pairs. */
  val EntityMatchCandidate: String = "match-candidate"

  /** The export directory name for identifier keys. */
  val EntityIdentifierKey: String = "identifier-key"

  /** The export directory name for identity links. */
  val EntityIdentityLink: String = "identity-link"

  /** The `memberKind` value of an author observation. */
  val MemberKindAuthor: String = "author"

  /** The `memberKind` value of a work. */
  val MemberKindWork: String = "work"

  private val BlockMemberFields: Vector[String] =
    Vector(
      "blockKey",
      "memberId",
      "memberKind",
      "source",
      "displayName",
      "normalizedName",
      "initials",
      "coauthorContext",
      "title",
      "year",
      "venue",
      "affiliation",
      "workId",
      "position",
      "schemaVersion",
      "provenance",
      "orcid",
      "openalexAuthorId",
      "dblpAuthorId",
      "doi",
      "arxivId"
    )

  private val MatchCandidateFields: Vector[String] =
    Vector(
      "candidateAId",
      "candidateBId",
      "blockKey",
      "features",
      "policyVersion",
      "schemaVersion",
      "provenance"
    )

  private val IdentityLinkFields: Vector[String] =
    Vector(
      "identifierKey",
      "entityKind",
      "entityId",
      "source",
      "sourceRecordId",
      "conflict",
      "schemaVersion",
      "provenance"
    )

  private val IdentifierKeyFields: Vector[String] =
    Vector("normalizedKey", "scheme", "source", "sourceRecordId")

  private val ProvenanceFields: Vector[String] =
    Vector(
      "sourceName",
      "sourceRecordId",
      "snapshotId",
      "snapshotDate",
      "pipelineRunId",
      "retrievedAtUtc",
      "transformVersion",
      "checksum"
    )

  /** Decode one `block-member` line. */
  def decodeBlockMember(line: String, path: String = "$"): Either[WireError, WireBlockMember] =
    for {
      fields <- fieldsOf(line, path)
      _ <- close(fields, BlockMemberFields, path)
      blockKey <- requiredString(fields, "blockKey", path)
      memberId <- requiredString(fields, "memberId", path)
      memberKind <- requiredString(fields, "memberKind", path)
      _ <- memberKindOf(memberKind, path)
      source <- sourceOf(fields, "source", path)
      displayName <- requiredString(fields, "displayName", path)
      normalizedName <- requiredString(fields, "normalizedName", path)
      initials <- optionalString(fields, "initials", path)
      coauthors <- stringArray(fields, "coauthorContext", path)
      title <- optionalString(fields, "title", path)
      year <- optionalInt(fields, "year", path)
      venue <- optionalString(fields, "venue", path)
      affiliation <- optionalString(fields, "affiliation", path)
      workId <- requiredString(fields, "workId", path)
      position <- optionalInt(fields, "position", path)
      orcid <- optionalString(fields, "orcid", path)
      openalex <- optionalString(fields, "openalexAuthorId", path)
      dblp <- optionalString(fields, "dblpAuthorId", path)
      doi <- optionalString(fields, "doi", path)
      arxiv <- optionalString(fields, "arxivId", path)
      schemaVersion <- schemaVersionOf(fields, path)
      provenance <- provenanceOf(fields, path)
    } yield WireBlockMember(
      blockKey = blockKey,
      memberId = memberId,
      memberKind = memberKind,
      source = source,
      displayName = displayName,
      normalizedName = normalizedName,
      initials = initials.getOrElse(""),
      coauthorContext = coauthors,
      title = title.getOrElse(""),
      year = year,
      venue = venue,
      affiliation = affiliation,
      workId = workId,
      position = position,
      orcid = orcid,
      openalexAuthorId = openalex,
      dblpAuthorId = dblp,
      doi = doi,
      arxivId = arxiv,
      schemaVersion = schemaVersion,
      provenance = provenance
    )

  /** Decode one `match-candidate` line. */
  def decodeMatchCandidate(
      line: String,
      path: String = "$"
  ): Either[WireError, WireMatchCandidate] =
    for {
      fields <- fieldsOf(line, path)
      _ <- close(fields, MatchCandidateFields, path)
      candidateAId <- requiredString(fields, "candidateAId", path)
      candidateBId <- requiredString(fields, "candidateBId", path)
      blockKey <- requiredString(fields, "blockKey", path)
      featureNames <- featureNamesOf(fields, path)
      policyVersion <- requiredString(fields, "policyVersion", path)
      schemaVersion <- schemaVersionOf(fields, path)
      provenance <- provenanceOf(fields, path)
    } yield WireMatchCandidate(
      candidateAId = candidateAId,
      candidateBId = candidateBId,
      blockKey = blockKey,
      featureNames = featureNames,
      policyVersion = policyVersion,
      schemaVersion = schemaVersion,
      provenance = provenance
    )

  /** Decode one `identifier-key` line. */
  def decodeIdentifierKey(
      line: String,
      path: String = "$"
  ): Either[WireError, WireIdentifierKey] =
    for {
      fields <- fieldsOf(line, path)
      _ <- close(fields, IdentifierKeyFields, path)
      normalizedKey <- requiredString(fields, "normalizedKey", path)
      scheme <- requiredString(fields, "scheme", path)
      source <- requiredString(fields, "source", path)
      sourceRecordId <- requiredString(fields, "sourceRecordId", path)
    } yield WireIdentifierKey(normalizedKey, scheme, source, sourceRecordId)

  /** Decode one `identity-link` line. */
  def decodeIdentityLink(line: String, path: String = "$"): Either[WireError, WireIdentityLink] =
    for {
      fields <- fieldsOf(line, path)
      _ <- close(fields, IdentityLinkFields, path)
      key <- nested(fields, "identifierKey", path)
      _ <- close(key, IdentifierKeyFields, path + ".identifierKey")
      normalizedKey <- requiredString(key, "normalizedKey", path + ".identifierKey")
      scheme <- requiredString(key, "scheme", path + ".identifierKey")
      entityKind <- requiredString(fields, "entityKind", path)
      entityId <- requiredString(fields, "entityId", path)
      source <- requiredString(fields, "source", path)
      sourceRecordId <- requiredString(fields, "sourceRecordId", path)
      conflict <- booleanOf(fields, "conflict", path)
      schemaVersion <- schemaVersionOf(fields, path)
      provenance <- provenanceOf(fields, path)
    } yield WireIdentityLink(
      normalizedKey = normalizedKey,
      scheme = scheme,
      entityKind = entityKind,
      entityId = entityId,
      source = source,
      sourceRecordId = sourceRecordId,
      conflict = conflict,
      schemaVersion = schemaVersion,
      provenance = provenance
    )

  private def fieldsOf(
      line: String,
      path: String
  ): Either[WireError, Vector[(String, JsonValue)]] =
    StrictJson.parse(line) match {
      case Left(error) => Left(WireError(path, error.message))
      case Right(value) =>
        StrictJson.Shape.asObject(value, path) match {
          case Left(error) => Left(WireError(path, error.message))
          case Right(fields) => Right(fields)
        }
    }

  private def close(
      fields: Vector[(String, JsonValue)],
      allowed: Vector[String],
      path: String
  ): Either[WireError, Unit] =
    StrictJson.Shape.rejectUnknownKeys(fields, allowed, path) match {
      case Left(error) => Left(WireError(path, error.message))
      case Right(_) => Right(())
    }

  private def nested(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, Vector[(String, JsonValue)]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(WireError(path + "." + name, "missing field"))
      case Some(value) =>
        StrictJson.Shape.asObject(value, path + "." + name) match {
          case Left(error) => Left(WireError(path + "." + name, error.message))
          case Right(inner) => Right(inner)
        }
    }

  private def requiredString(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, String] =
    optionalString(fields, name, path) match {
      case Left(error) => Left(error)
      case Right(Some(text)) => Right(text)
      case Right(None) => Left(WireError(path + "." + name, "missing field"))
    }

  private def optionalString(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, Option[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asString(value, path + "." + name) match {
          case Left(error) => Left(WireError(path + "." + name, error.message))
          case Right(text) => Right(Some(text))
        }
    }

  private def optionalInt(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, Option[Int]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(None)
      case Some(JsonValue.JNull) => Right(None)
      case Some(value) =>
        StrictJson.Shape.asNumber(value, path + "." + name) match {
          case Left(error) => Left(WireError(path + "." + name, error.message))
          case Right(number) =>
            if (number != Math.floor(number) || number < Int.MinValue || number > Int.MaxValue) {
              Left(WireError(path + "." + name, "expected a 32-bit integer"))
            } else Right(Some(number.toInt))
        }
    }

  private def booleanOf(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, Boolean] =
    StrictJson.Shape.field(fields, name) match {
      case None => Left(WireError(path + "." + name, "missing field"))
      case Some(JsonValue.JBool(flag)) => Right(flag)
      case Some(_) => Left(WireError(path + "." + name, "expected a boolean"))
    }

  private def stringArray(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, Vector[String]] =
    StrictJson.Shape.field(fields, name) match {
      case None => Right(Vector.empty[String])
      case Some(JsonValue.JNull) => Right(Vector.empty[String])
      case Some(value) =>
        StrictJson.Shape.asArray(value, path + "." + name) match {
          case Left(error) => Left(WireError(path + "." + name, error.message))
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[WireError] = None
            while (index < values.length && failure.isEmpty) {
              val itemPath = path + "." + name + "[" + index.toString + "]"
              StrictJson.Shape.asString(values(index), itemPath) match {
                case Left(error) => failure = Some(WireError(itemPath, error.message))
                case Right(text) => val _ = builder += text
              }
              index += 1
            }
            failure match {
              case Some(error) => Left(error)
              case None => Right(builder.result())
            }
        }
    }

  private def featureNamesOf(
      fields: Vector[(String, JsonValue)],
      path: String
  ): Either[WireError, Vector[String]] =
    StrictJson.Shape.field(fields, "features") match {
      case None => Left(WireError(path + ".features", "missing field"))
      case Some(value) =>
        StrictJson.Shape.asArray(value, path + ".features") match {
          case Left(error) => Left(WireError(path + ".features", error.message))
          case Right(values) =>
            val builder = Vector.newBuilder[String]
            var index = 0
            var failure: Option[WireError] = None
            while (index < values.length && failure.isEmpty) {
              val itemPath = path + ".features[" + index.toString + "]"
              StrictJson.Shape.asObject(values(index), itemPath) match {
                case Left(error) => failure = Some(WireError(itemPath, error.message))
                case Right(entries) =>
                  close(entries, Vector("name", "value"), itemPath) match {
                    case Left(error) => failure = Some(error)
                    case Right(_) =>
                      requiredString(entries, "name", itemPath) match {
                        case Left(error) => failure = Some(error)
                        case Right(name) => val _ = builder += name
                      }
                  }
              }
              index += 1
            }
            failure match {
              case Some(error) => Left(error)
              case None => Right(builder.result())
            }
        }
    }

  private def schemaVersionOf(
      fields: Vector[(String, JsonValue)],
      path: String
  ): Either[WireError, SchemaVersion] =
    for {
      raw <- requiredString(fields, "schemaVersion", path)
      _ <-
        if (raw == WireSchemaVersion) Right(())
        else {
          Left(
            WireError(
              path + ".schemaVersion",
              "unsupported wire schema " + raw + ", this adapter reads " + WireSchemaVersion
            )
          )
        }
      parsed <- SchemaVersion.parse(raw) match {
        case Right(version) => Right(version)
        case Left(error) => Left(WireError(path + ".schemaVersion", error.message))
      }
    } yield parsed

  private def sourceOf(
      fields: Vector[(String, JsonValue)],
      name: String,
      path: String
  ): Either[WireError, SourceType] =
    for {
      raw <- requiredString(fields, name, path)
      parsed <- SourceType.fromCode(raw) match {
        case Right(source) => Right(source)
        case Left(error) => Left(WireError(path + "." + name, error.message))
      }
    } yield parsed

  private def memberKindOf(kind: String, path: String): Either[WireError, Unit] =
    if (kind == MemberKindAuthor || kind == MemberKindWork) Right(())
    else Left(WireError(path + ".memberKind", "unknown member kind '" + kind + "'"))

  private def provenanceOf(
      fields: Vector[(String, JsonValue)],
      path: String
  ): Either[WireError, Provenance] = {
    val provenancePath = path + ".provenance"
    for {
      inner <- nested(fields, "provenance", path)
      _ <- close(inner, ProvenanceFields, provenancePath)
      sourceName <- requiredString(inner, "sourceName", provenancePath)
      sourceRecordId <- requiredString(inner, "sourceRecordId", provenancePath)
      snapshotId <- requiredString(inner, "snapshotId", provenancePath)
      snapshotDate <- requiredString(inner, "snapshotDate", provenancePath)
      pipelineRunId <- requiredString(inner, "pipelineRunId", provenancePath)
      retrievedAt <- requiredString(inner, "retrievedAtUtc", provenancePath)
      instant <- instantOf(retrievedAt, provenancePath + ".retrievedAtUtc")
      transformVersion <- requiredString(inner, "transformVersion", provenancePath)
      checksum <- optionalString(inner, "checksum", provenancePath)
    } yield Provenance(
      sourceName = sourceName,
      sourceRecordId = sourceRecordId,
      snapshotId = snapshotId,
      snapshotDate = snapshotDate,
      pipelineRunId = pipelineRunId,
      retrievedAtUtc = instant,
      transformVersion = transformVersion,
      checksum = checksum
    )
  }

  private def instantOf(raw: String, path: String): Either[WireError, Instant] =
    try {
      Right(Instant.parse(raw))
    } catch {
      case _: DateTimeParseException =>
        Left(WireError(path, "expected an ISO-8601 instant, found '" + raw + "'"))
    }
}
