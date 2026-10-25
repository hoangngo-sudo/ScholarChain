package dev.scholarchain.core.ids

import dev.scholarchain.core.domain.CoauthorPair
import dev.scholarchain.core.domain.EvidenceType
import dev.scholarchain.core.domain.GraphEdgeType
import dev.scholarchain.core.validation.ValidationError

/** Deterministic, documented stable-identifier formulas.
  *
  * Every function validates its inputs before hashing and returns a typed
  * [[dev.scholarchain.core.validation.ValidationError]] rather than throwing. No function reads a
  * clock, a random source, a locale, or a host name, so the same logical input produces the same id
  * on every machine and every run.
  *
  * All ids are built with [[StableId]], i.e. `sch1:` + lowercase-hex SHA-256 over length-prefixed
  * UTF-8 fields separated by U+001F (see [[StableId]] for the exact byte layout).
  */
object StableIdentifiers {

  // ---------------------------------------------------------------------------
  // Work
  // ---------------------------------------------------------------------------

  /** Work id for a record that has an authoritative source identifier.
    *
    * {{{
    * payload = field("work") 0x1F field("authoritative") 0x1F field(namespace) 0x1F
    *           0x1F field(authoritativeSourceId)
    * }}}
    *
    * `namespace` names the identifier system (for example `doi`, `dblp`, `openalex`).
    */
  def workId(namespace: String, authoritativeSourceId: String): Either[ValidationError, String] = {
    for {
      ns <- requireText("namespace", namespace)
      sourceId <- requireText("authoritativeSourceId", authoritativeSourceId)
    } yield StableId.of("work", Vector("authoritative", ns, sourceId))
  }

  /** Work id fallback for a record with no authoritative identifier.
    *
    * The caller supplies a SHA-256 of the canonicalised record content. Hashing that digest (rather
    * than the record text) keeps this function's input contract small and explicit.
    *
    * {{{
    * payload = field("work") 0x1F field("content") 0x1F field(namespace) 0x1F
    *           0x1F field(contentSha256)
    * }}}
    */
  def workIdFromContentHash(
      namespace: String,
      contentSha256: String
  ): Either[ValidationError, String] = {
    for {
      ns <- requireText("namespace", namespace)
      digest <- StableId.validateSha256Hex("contentSha256", contentSha256)
    } yield StableId.of("work", Vector("content", ns, contentSha256))
  }

  // ---------------------------------------------------------------------------
  // Researcher
  // ---------------------------------------------------------------------------

  /** Researcher id for a validated canonical external identifier.
    *
    * A canonical external id is `"<system>:<value>"`, where `<system>` is a lowercase identifier
    * system (`orcid`, `openalex`, `dblp`, `crossref`, ...) and `<value>` is non-empty. ORCID values
    * are additionally checked against the 16-digit `0000-0000-0000-000X` shape.
    *
    * {{{
    * payload = field("researcher") 0x1F field("external") 0x1F field(canonicalExternalId)
    * }}}
    */
  def researcherId(canonicalExternalId: String): Either[ValidationError, String] =
    for {
      canonical <- validateCanonicalExternalId(canonicalExternalId)
    } yield StableId.of("researcher", Vector("external", canonical))

  /** Researcher id for a ScholarChain-owned identity when no external identifier is available.
    *
    * `identityVersion` is part of the payload, so changing the identity rule is a new id rather
    * than a silent reinterpretation of an existing one.
    *
    * {{{
    * payload = field("researcher") 0x1F field("identity") 0x1F field(namespace) 0x1F
    *           0x1F field(identityId) 0x1F field(identityVersion)
    * }}}
    */
  def researcherIdFromIdentity(
      namespace: String,
      identityId: String,
      identityVersion: String
  ): Either[ValidationError, String] = {
    for {
      ns <- requireText("namespace", namespace)
      id <- requireText("identityId", identityId)
      version <- requireText("identityVersion", identityVersion)
    } yield StableId.of("researcher", Vector("identity", ns, id, version))
  }

  // ---------------------------------------------------------------------------
  // Coauthorship edge
  // ---------------------------------------------------------------------------

  /** Undirected coauthorship edge id.
    *
    * Inputs are canonicalised with [[CoauthorPair.canonical]], so argument order never changes the
    * result. `windowStart`/`windowEnd` are the inclusive graph window and `policyVersion` pins the
    * coauthorship policy.
    *
    * {{{
    * payload = field("coauthor-edge") 0x1F field(researcherA) 0x1F field(researcherB) 0x1F
    *           0x1F field(windowStart) 0x1F field(windowEnd) 0x1F field(policyVersion)
    * }}}
    *
    * where `researcherA < researcherB` lexicographically.
    */
  def coauthorEdgeId(
      researcherA: String,
      researcherB: String,
      windowStart: Int,
      windowEnd: Int,
      policyVersion: String
  ): Either[ValidationError, String] = {
    for {
      pair <- CoauthorPair.canonical(researcherA, researcherB)
      _ <- validateWindow(windowStart, windowEnd)
      policy <- requireText("policyVersion", policyVersion)
    } yield StableId.of(
      "coauthor-edge",
      Vector(
        pair.researcherA,
        pair.researcherB,
        windowStart.toString,
        windowEnd.toString,
        policy
      )
    )
  }

  // ---------------------------------------------------------------------------
  // Graph edge
  // ---------------------------------------------------------------------------

  /** Graph edge id over canonical endpoints, the policy version, and the supporting evidence.
    *
    * For an undirected edge type the endpoints are sorted lexicographically; for a directed type
    * the caller's `from`/`to` order is preserved. Evidence ids are required to be well-formed
    * stable ids; they are sorted and de-duplicated before hashing, so the evidence set is treated
    * as an unordered set. The evidence count is included as its own field so a prefix of the set
    * can never collide with a superset.
    *
    * {{{
    * payload = field("graph-edge") 0x1F field(edgeTypeCode) 0x1F field(endpointA) 0x1F
    *           0x1F field(endpointB) 0x1F field(policyVersion) 0x1F field(evidenceCount)
    *           0x1F field(sorted evidence ids...)
    * }}}
    */
  def graphEdgeId(
      edgeType: GraphEdgeType,
      fromId: String,
      toId: String,
      policyVersion: String,
      evidenceIds: Vector[String]
  ): Either[ValidationError, String] = {
    if (edgeType == null) {
      Left(ValidationError.MissingField("edgeType"))
    } else if (evidenceIds == null) {
      Left(ValidationError.MissingField("evidenceIds"))
    } else {
      for {
        from <- requireText("fromId", fromId)
        to <- requireText("toId", toId)
        policy <- requireText("policyVersion", policyVersion)
        _ <- validateEvidenceIds(evidenceIds)
      } yield {
        val canonicalEndpoints =
          if (edgeType.undirected) {
            if (from.compareTo(to) <= 0) (from, to) else (to, from)
          } else {
            (from, to)
          }
        val sortedEvidence = evidenceIds.distinct.sorted
        val fields = Vector(
          edgeType.code,
          canonicalEndpoints._1,
          canonicalEndpoints._2,
          policy,
          sortedEvidence.size.toString
        ) ++ sortedEvidence
        StableId.of("graph-edge", fields)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Evidence, chunk and profile
  // ---------------------------------------------------------------------------

  /** Evidence id for one retrieved item, versioned by the source and the document type.
    *
    * {{{
    * payload = field("evidence") 0x1F field(entityId) 0x1F field(sourceVersion) 0x1F
    *           0x1F field(evidenceTypeCode) 0x1F field(ordinal) 0x1F field(textSha256)
    * }}}
    */
  def evidenceId(
      entityId: String,
      sourceVersion: String,
      evidenceType: EvidenceType,
      ordinal: Int,
      textSha256: String
  ): Either[ValidationError, String] = {
    if (evidenceType == null) {
      Left(ValidationError.MissingField("evidenceType"))
    } else {
      for {
        entity <- requireText("entityId", entityId)
        source <- requireText("sourceVersion", sourceVersion)
        _ <- validateOrdinal(ordinal)
        _ <- StableId.validateSha256Hex("textSha256", textSha256)
      } yield StableId.of(
        "evidence",
        Vector(entity, source, evidenceType.code, ordinal.toString, textSha256)
      )
    }
  }

  /** Text-chunk id: the document type is fixed to `TEXT_CHUNK`.
    *
    * {{{
    * payload = field("chunk") 0x1F field(entityId) 0x1F field(sourceVersion) 0x1F
    *           0x1F field(ordinal) 0x1F field(textSha256)
    * }}}
    */
  def chunkId(
      entityId: String,
      sourceVersion: String,
      ordinal: Int,
      textSha256: String
  ): Either[ValidationError, String] = {
    for {
      entity <- requireText("entityId", entityId)
      source <- requireText("sourceVersion", sourceVersion)
      _ <- validateOrdinal(ordinal)
      _ <- StableId.validateSha256Hex("textSha256", textSha256)
    } yield StableId.of("chunk", Vector(entity, source, ordinal.toString, textSha256))
  }

  /** Researcher-profile id: the doc type and the profile rule version are both hashed.
    *
    * {{{
    * payload = field("profile") 0x1F field(entityId) 0x1F field(sourceVersion) 0x1F
    *           0x1F field(docType) 0x1F field(profileVersion)
    * }}}
    */
  def profileId(
      entityId: String,
      sourceVersion: String,
      docType: String,
      profileVersion: String
  ): Either[ValidationError, String] = {
    for {
      entity <- requireText("entityId", entityId)
      source <- requireText("sourceVersion", sourceVersion)
      docTypeValue <- requireText("docType", docType)
      profileVersionValue <- requireText("profileVersion", profileVersion)
    } yield StableId.of(
      "profile",
      Vector(entity, source, docTypeValue, profileVersionValue)
    )
  }

  // ---------------------------------------------------------------------------
  // Run
  // ---------------------------------------------------------------------------

  /** Timestamp-independent run id, derived from an immutable run manifest.
    *
    * The caller passes the canonical text of the run manifest. That manifest MUST exclude volatile
    * fields (wall-clock start time, host name, attempt counter, temporary paths); it must describe
    * only immutable inputs: dataset snapshot ids, checksums, code revision, policy version and
    * configuration digest. The run manifest is stored alongside the run, and `runId` is its content
    * address:
    *
    * {{{
    * manifestDigest = lowercaseHex( SHA-256( utf8(manifestCanonicalText) ) )
    * payload        = field("run") 0x1F field("manifest-sha256") 0x1F field(manifestDigest)
    * runId          = "sch1:" + lowercaseHex( SHA-256( payload ) )
    * }}}
    *
    * The two hashes are intentional: the outer hash is the uniform stable-id encoding, the inner
    * hash lets a manifest be checked against its id without reimplementing the field encoding.
    */
  def runId(manifestCanonicalText: String): Either[ValidationError, String] = {
    for {
      text <- requireText("manifestCanonicalText", manifestCanonicalText)
    } yield {
      val manifestDigest = StableId.sha256Hex(text)
      StableId.of("run", Vector("manifest-sha256", manifestDigest))
    }
  }

  /** Lowercase-hex SHA-256 of a UTF-8 string. Exposed so producers and consumers can compute the
    * same document digest before calling [[evidenceId]] or [[chunkId]].
    */
  def sha256Hex(text: String): String = StableId.sha256Hex(text)

  // ---------------------------------------------------------------------------
  // Internal validation
  // ---------------------------------------------------------------------------

  private val ExternalIdPattern = "^[a-z][a-z0-9-]{0,31}:[A-Za-z0-9][A-Za-z0-9._:/-]*$"
  private val OrcidValuePattern = "^[0-9]{4}-[0-9]{4}-[0-9]{4}-[0-9]{3}[0-9X]$"

  private def requireText(field: String, value: String): Either[ValidationError, String] = {
    if (value == null) {
      Left(ValidationError.MissingField(field))
    } else if (value.trim.isEmpty) {
      Left(ValidationError.BlankField(field))
    } else {
      Right(value)
    }
  }

  private def validateWindow(startYear: Int, endYear: Int): Either[ValidationError, Unit] = {
    if (startYear > endYear) {
      Left(ValidationError.InvalidTimeWindow(startYear, endYear))
    } else {
      Right(())
    }
  }

  private def validateOrdinal(ordinal: Int): Either[ValidationError, Unit] = {
    if (ordinal < 0) {
      Left(ValidationError.NegativeValue("ordinal", ordinal.toLong))
    } else {
      Right(())
    }
  }

  private def validateEvidenceIds(evidenceIds: Vector[String]): Either[ValidationError, Unit] = {
    var error: Option[ValidationError] = None
    var index = 0
    while (index < evidenceIds.size && error.isEmpty) {
      StableId.validate("evidenceIds[" + index + "]", evidenceIds(index)) match {
        case Left(value) => error = Some(value)
        case Right(_) => ()
      }
      index += 1
    }
    error match {
      case Some(value) => Left(value)
      case None => Right(())
    }
  }

  /** Validate a `system:value` canonical external identifier. */
  def validateCanonicalExternalId(value: String): Either[ValidationError, String] = {
    if (value == null) {
      Left(ValidationError.MissingField("canonicalExternalId"))
    } else if (value.trim.isEmpty) {
      Left(ValidationError.BlankField("canonicalExternalId"))
    } else if (value.length > 256) {
      Left(ValidationError.MalformedExternalId(value, "longer than 256 characters"))
    } else if (!ExternalIdPattern.r.pattern.matcher(value).matches()) {
      Left(ValidationError.MalformedExternalId(value, "expected '<system>:<value>'"))
    } else {
      val colon = value.indexOf(':')
      val system = value.substring(0, colon)
      val body = value.substring(colon + 1)
      if (system == "orcid" && !OrcidValuePattern.r.pattern.matcher(body).matches()) {
        Left(ValidationError.MalformedExternalId(value, "ORCID value is not 0000-0000-0000-000X"))
      } else {
        Right(value)
      }
    }
  }
}
