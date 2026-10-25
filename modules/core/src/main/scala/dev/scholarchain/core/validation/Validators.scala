package dev.scholarchain.core.validation

import java.time.LocalDate
import java.time.format.DateTimeParseException

import dev.scholarchain.core.domain._
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.version.SchemaVersion

/** Pure validators for the core contracts.
  *
  * Every validator returns `Either[Vector[ValidationError], Unit]`: all failures are collected, so
  * a caller sees every problem in one pass. Nothing throws and nothing mutates. The validators
  * enforce the invariants the assignment makes mandatory: provenance presence, confidence bounds
  * (including NaN and infinity), supported schema versions, stable-id shape, canonical undirected
  * pair order, and inclusive time windows.
  */
object Validators {

  type Result = Either[Vector[ValidationError], Unit]

  /** A successful validation. */
  def ok: Result = Right(())

  private val DatePattern = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"
  private val ChecksumPattern = "^(sha256:)?[0-9a-f]{64}$"

  // ---------------------------------------------------------------------------
  // Primitives
  // ---------------------------------------------------------------------------

  /** A required text field must be non-null and non-blank. */
  def requiredText(field: String, value: String): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else if (value.trim.isEmpty) fail(ValidationError.BlankField(field))
    else ok
  }

  /** An optional text field may be absent, but must be non-blank when present. */
  def optionalText(field: String, value: Option[String]): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else {
      value match {
        case None => ok
        case Some(raw) => requiredText(field, raw)
      }
    }
  }

  /** A required stable id must have the exact `sch1:` + 64 lowercase-hex shape. */
  def stableId(field: String, value: String): Result = {
    StableId.validate(field, value) match {
      case Left(error) => fail(error)
      case Right(_) => ok
    }
  }

  /** An optional stable id must be well formed when present. */
  def optionalStableId(field: String, value: Option[String]): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else {
      value match {
        case None => ok
        case Some(raw) => stableId(field, raw)
      }
    }
  }

  /** Confidence must be finite and inside the inclusive `[0.0, 1.0]` range. NaN and both infinities
    * are rejected explicitly, because `Double` comparisons would otherwise let NaN pass silently.
    */
  def confidence(field: String, value: Double): Result = {
    if (value.isNaN || value.isInfinity) {
      fail(ValidationError.NonFiniteNumber(field, value))
    } else if (value < 0.0 || value > 1.0) {
      fail(ValidationError.NumberOutOfRange(field, value, 0.0, 1.0))
    } else {
      ok
    }
  }

  /** A score or measure must be finite and non-negative. */
  def finiteNonNegative(field: String, value: Double): Result = {
    if (value.isNaN || value.isInfinity) {
      fail(ValidationError.NonFiniteNumber(field, value))
    } else if (value < 0.0) {
      fail(ValidationError.NumberOutOfRange(field, value, 0.0, Double.MaxValue))
    } else {
      ok
    }
  }

  /** An optional non-negative finite measure. */
  def optionalFiniteNonNegative(field: String, value: Option[Double]): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else {
      value match {
        case None => ok
        case Some(raw) => finiteNonNegative(field, raw)
      }
    }
  }

  /** A count must be non-negative. */
  def nonNegative(field: String, value: Long): Result = {
    if (value < 0L) fail(ValidationError.NegativeValue(field, value)) else ok
  }

  /** An optional count must be non-negative. */
  def optionalNonNegativeInt(field: String, value: Option[Int]): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else {
      value match {
        case None => ok
        case Some(raw) =>
          if (raw < 0) fail(ValidationError.NegativeValue(field, raw.toLong)) else ok
      }
    }
  }

  /** An inclusive year window requires `startYear <= endYear`. */
  def timeWindow(field: String, startYear: Int, endYear: Int): Result = {
    if (startYear > endYear) {
      fail(ValidationError.InvalidTimeWindow(startYear, endYear))
    } else {
      ok
    }
  }

  /** A required [[TimeWindow]] must be non-null and closed (`startYear <= endYear`). */
  def timeWindowOf(field: String, value: TimeWindow): Result = {
    if (value == null) {
      fail(ValidationError.MissingField(field))
    } else {
      timeWindow(field, value.startYear, value.endYear)
    }
  }

  /** A positioned index (author position, ordinal) must be non-negative. */
  def nonNegativeIndex(field: String, value: Int): Result = {
    if (value < 0) fail(ValidationError.NegativeValue(field, value.toLong)) else ok
  }

  /** A schema version must be one of [[SchemaVersion.supported]]. */
  def schemaVersion(field: String, value: SchemaVersion): Result = {
    if (value == null) {
      fail(ValidationError.MissingField(field))
    } else if (value.version == null || value.version.trim.isEmpty) {
      fail(ValidationError.MalformedSchemaVersion(String.valueOf(value.version)))
    } else {
      var found = false
      var index = 0
      while (index < SchemaVersion.supported.size && !found) {
        if (SchemaVersion.supported(index).version == value.version) found = true
        index += 1
      }
      if (found) ok else fail(ValidationError.UnsupportedSchemaVersion(value.version))
    }
  }

  /** An undirected pair must already be in canonical order. */
  def canonicalPair(field: String, researcherA: String, researcherB: String): Result = {
    CoauthorPair.requireCanonical(researcherA, researcherB) match {
      case Left(error) => fail(error)
      case Right(_) => ok
    }
  }

  /** A sequence of ids must be sorted ascending and contain no duplicates. */
  def canonicalSequence(field: String, values: Vector[String]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else {
      val duplicate = firstDuplicate(values)
      duplicate match {
        case Some(value) => fail(ValidationError.DuplicateElement(field, value))
        case None =>
          if (values.exists(element => element == null)) {
            fail(ValidationError.MissingField(field))
          } else if (values != values.sorted) {
            fail(ValidationError.NonCanonicalSequence(field))
          } else {
            ok
          }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Provenance
  // ---------------------------------------------------------------------------

  /** Provenance must identify the source, the source record, the snapshot, the pipeline run and the
    * transformation version; the checksum, when present, must be a SHA-256.
    */
  def provenance(value: Provenance): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("provenance"))
    } else {
      all(
        Vector(
          requiredText("provenance.sourceName", value.sourceName),
          requiredText("provenance.sourceRecordId", value.sourceRecordId),
          requiredText("provenance.snapshotId", value.snapshotId),
          snapshotDate("provenance.snapshotDate", value.snapshotDate),
          requiredText("provenance.pipelineRunId", value.pipelineRunId),
          check(
            value.retrievedAtUtc != null,
            ValidationError.MissingField("provenance.retrievedAtUtc")
          ),
          requiredText("provenance.transformVersion", value.transformVersion),
          optionalChecksum("provenance.checksum", value.checksum)
        )
      )
    }
  }

  /** A snapshot date must be a real ISO-8601 `YYYY-MM-DD` calendar date. */
  def snapshotDate(field: String, value: String): Result = {
    if (value == null) {
      fail(ValidationError.MissingField(field))
    } else if (!DatePattern.r.pattern.matcher(value).matches()) {
      fail(ValidationError.MalformedSnapshotDate(value))
    } else {
      try {
        LocalDate.parse(value)
        ok
      } catch {
        case _: DateTimeParseException => fail(ValidationError.MalformedSnapshotDate(value))
      }
    }
  }

  /** A checksum must be 64 lowercase hex characters, optionally prefixed with `sha256:`. */
  def optionalChecksum(field: String, value: Option[String]): Result = {
    if (value == null) {
      fail(ValidationError.MissingField(field))
    } else {
      value match {
        case None => ok
        case Some(raw) =>
          if (raw == null) {
            fail(ValidationError.MissingField(field))
          } else if (!ChecksumPattern.r.pattern.matcher(raw).matches()) {
            fail(ValidationError.MalformedChecksum(field, raw))
          } else {
            ok
          }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Records
  // ---------------------------------------------------------------------------

  def authorMention(value: AuthorMention): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("authorMention"))
    } else {
      all(
        Vector(
          stableId("authorMention.authorMentionId", value.authorMentionId),
          stableId("authorMention.workId", value.workId),
          requiredText("authorMention.displayName", value.displayName),
          requiredText("authorMention.normalizedName", value.normalizedName),
          nonNegativeIndex("authorMention.position", value.position),
          optionalText("authorMention.orcid", value.orcid),
          optionalText("authorMention.dblpAuthorId", value.dblpAuthorId),
          optionalText("authorMention.openalexAuthorId", value.openalexAuthorId),
          eachText("authorMention.affiliationInstitutionIds", value.affiliationInstitutionIds),
          schemaVersion("authorMention.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def workRecord(value: WorkRecord): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("workRecord"))
    } else {
      val authorChecks = eachAuthorMentionFor(value.workId, value.authors)
      all(
        Vector(
          stableId("workRecord.workId", value.workId),
          check(value.source != null, ValidationError.MissingField("workRecord.source")),
          requiredText("workRecord.sourceRecordId", value.sourceRecordId),
          requiredText("workRecord.title", value.title),
          requiredText("workRecord.normalizedTitle", value.normalizedTitle),
          optionalNonNegativeInt("workRecord.year", value.year),
          optionalText("workRecord.venueId", value.venueId),
          optionalText("workRecord.doi", value.doi),
          optionalText("workRecord.arxivId", value.arxivId),
          authorChecks,
          optionalText("workRecord.abstractTextRef", value.abstractTextRef),
          schemaVersion("workRecord.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def canonicalResearcher(value: CanonicalResearcher): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("canonicalResearcher"))
    } else {
      all(
        Vector(
          stableId("canonicalResearcher.researcherId", value.researcherId),
          requiredText("canonicalResearcher.canonicalName", value.canonicalName),
          requiredText("canonicalResearcher.normalizedName", value.normalizedName),
          optionalText("canonicalResearcher.orcid", value.orcid),
          optionalText("canonicalResearcher.openalexAuthorId", value.openalexAuthorId),
          optionalText("canonicalResearcher.dblpAuthorId", value.dblpAuthorId),
          requiredText("canonicalResearcher.identityVersion", value.identityVersion),
          eachText("canonicalResearcher.aliases", value.aliases),
          eachText(
            "canonicalResearcher.affiliationInstitutionIds",
            value.affiliationInstitutionIds
          ),
          optionalNonNegativeInt("canonicalResearcher.activeStartYear", value.activeStartYear),
          optionalNonNegativeInt("canonicalResearcher.activeEndYear", value.activeEndYear),
          activeYears(value.activeStartYear, value.activeEndYear),
          schemaVersion("canonicalResearcher.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def authorshipRecord(value: AuthorshipRecord): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("authorshipRecord"))
    } else {
      all(
        Vector(
          stableId("authorshipRecord.authorshipId", value.authorshipId),
          stableId("authorshipRecord.workId", value.workId),
          stableId("authorshipRecord.researcherId", value.researcherId),
          nonNegativeIndex("authorshipRecord.authorPosition", value.authorPosition),
          optionalStableId("authorshipRecord.matchDecisionId", value.matchDecisionId),
          eachText(
            "authorshipRecord.affiliationInstitutionIds",
            value.affiliationInstitutionIds
          ),
          schemaVersion("authorshipRecord.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def publicationTeam(value: PublicationTeam): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("publicationTeam"))
    } else {
      all(
        Vector(
          stableId("publicationTeam.teamId", value.teamId),
          stableId("publicationTeam.workId", value.workId),
          eachStableId("publicationTeam.researcherIds", value.researcherIds),
          check(
            value.researcherIds != null && value.teamSize == value.researcherIds.size,
            ValidationError.InconsistentCount(
              "publicationTeam.teamSize",
              value.teamSize,
              if (value.researcherIds == null) 0 else value.researcherIds.size
            )
          ),
          check(
            value.researcherIds != null && value.researcherIds.distinct.size == value.researcherIds.size,
            ValidationError.DuplicateElement("publicationTeam.researcherIds", "duplicate id")
          ),
          optionalNonNegativeInt("publicationTeam.year", value.year),
          schemaVersion("publicationTeam.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def coauthorPairCandidate(value: CoauthorPairCandidate): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("coauthorPairCandidate"))
    } else {
      all(
        Vector(
          canonicalPair("coauthorPairCandidate", value.researcherA, value.researcherB),
          nonNegative("coauthorPairCandidate.jointPublicationCount", value.jointPublicationCount),
          timeWindow(
            "coauthorPairCandidate.collaborationYears",
            value.firstCollaborationYear,
            value.lastCollaborationYear
          ),
          canonicalSequence(
            "coauthorPairCandidate.representativeWorkIds",
            value.representativeWorkIds
          ),
          timeWindowOf("coauthorPairCandidate.graphWindow", value.graphWindow),
          requiredText("coauthorPairCandidate.policyVersion", value.policyVersion),
          schemaVersion("coauthorPairCandidate.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def coauthorEdge(value: CoauthorEdge): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("coauthorEdge"))
    } else {
      all(
        Vector(
          stableId("coauthorEdge.edgeId", value.edgeId),
          canonicalPair("coauthorEdge", value.researcherA, value.researcherB),
          nonNegative("coauthorEdge.jointPublicationCount", value.jointPublicationCount),
          timeWindow(
            "coauthorEdge.collaborationYears",
            value.firstCollaborationYear,
            value.lastCollaborationYear
          ),
          canonicalSequence("coauthorEdge.representativeWorkIds", value.representativeWorkIds),
          timeWindowOf("coauthorEdge.graphWindow", value.graphWindow),
          requiredText("coauthorEdge.policyVersion", value.policyVersion),
          schemaVersion("coauthorEdge.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def researcherMetrics(value: ResearcherMetrics): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("researcherMetrics"))
    } else {
      all(
        Vector(
          stableId("researcherMetrics.researcherId", value.researcherId),
          nonNegative("researcherMetrics.publicationCount", value.publicationCount),
          nonNegative("researcherMetrics.distinctCoauthorCount", value.distinctCoauthorCount),
          nonNegative("researcherMetrics.totalCoauthorOccurrences", value.totalCoauthorOccurrences),
          finiteNonNegative(
            "researcherMetrics.averageCoauthorsPerPaper",
            value.averageCoauthorsPerPaper
          ),
          nonNegative(
            "researcherMetrics.maximumCoauthorsOnOnePaper",
            value.maximumCoauthorsOnOnePaper
          ),
          finiteNonNegative("researcherMetrics.weightedDegree", value.weightedDegree),
          requiredText("researcherMetrics.componentId", value.componentId),
          optionalText("researcherMetrics.communityId", value.communityId),
          optionalFiniteNonNegative("researcherMetrics.bridgeScore", value.bridgeScore),
          optionalNonNegativeInt("researcherMetrics.coreness", value.coreness),
          timeWindow(
            "researcherMetrics.window",
            value.windowStartYear,
            value.windowEndYear
          ),
          schemaVersion("researcherMetrics.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def venue(value: Venue): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("venue"))
    } else {
      all(
        Vector(
          requiredText("venue.venueId", value.venueId),
          requiredText("venue.name", value.name),
          requiredText("venue.normalizedName", value.normalizedName),
          optionalText("venue.issn", value.issn),
          optionalText("venue.venueType", value.venueType),
          optionalText("venue.publisher", value.publisher),
          schemaVersion("venue.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def institution(value: Institution): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("institution"))
    } else {
      all(
        Vector(
          requiredText("institution.institutionId", value.institutionId),
          requiredText("institution.name", value.name),
          requiredText("institution.normalizedName", value.normalizedName),
          optionalText("institution.countryCode", value.countryCode),
          optionalText("institution.rorId", value.rorId),
          schemaVersion("institution.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def topic(value: Topic): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("topic"))
    } else {
      all(
        Vector(
          requiredText("topic.topicId", value.topicId),
          requiredText("topic.name", value.name),
          requiredText("topic.normalizedName", value.normalizedName),
          optionalText("topic.openalexTopicId", value.openalexTopicId),
          optionalText("topic.parentTopicId", value.parentTopicId),
          schemaVersion("topic.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def matchDecision(value: MatchDecision): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("matchDecision"))
    } else {
      all(
        Vector(
          requiredText("matchDecision.sourceId", value.sourceId),
          requiredText("matchDecision.targetId", value.targetId),
          featureMap(value.features),
          check(value.decision != null, ValidationError.MissingField("matchDecision.decision")),
          confidence("matchDecision.confidence", value.confidence),
          eachText("matchDecision.reasonCodes", value.reasonCodes),
          requiredText("matchDecision.policyVersion", value.policyVersion),
          stableId("matchDecision.runId", value.runId),
          eachText("matchDecision.rulesFired", value.rulesFired),
          optionalText("matchDecision.modelVersion", value.modelVersion),
          check(
            value.decidedAtUtc != null,
            ValidationError.MissingField("matchDecision.decidedAtUtc")
          ),
          schemaVersion("matchDecision.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def graphNode(value: GraphNode): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("graphNode"))
    } else {
      all(
        Vector(
          requiredText("graphNode.nodeId", value.nodeId),
          check(value.nodeType != null, ValidationError.MissingField("graphNode.nodeType")),
          requiredText("graphNode.label", value.label),
          propertyMap("graphNode.properties", value.properties),
          schemaVersion("graphNode.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def graphEdge(value: GraphEdge): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("graphEdge"))
    } else {
      all(
        Vector(
          stableId("graphEdge.edgeId", value.edgeId),
          requiredText("graphEdge.fromId", value.fromId),
          check(value.edgeType != null, ValidationError.MissingField("graphEdge.edgeType")),
          requiredText("graphEdge.toId", value.toId),
          propertyMap("graphEdge.properties", value.properties),
          undirectedGraphEndpoints(value),
          schemaVersion("graphEdge.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def evidenceItem(value: EvidenceItem): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("evidenceItem"))
    } else {
      all(
        Vector(
          stableId("evidenceItem.evidenceId", value.evidenceId),
          check(
            value.evidenceType != null,
            ValidationError.MissingField("evidenceItem.evidenceType")
          ),
          stableId("evidenceItem.workId", value.workId),
          requiredText("evidenceItem.sourceUri", value.sourceUri),
          optionalStableId("evidenceItem.chunkId", value.chunkId),
          optionalPath("evidenceItem.graphPath", value.graphPath),
          finiteNonNegative("evidenceItem.score", value.score),
          optionalText("evidenceItem.text", value.text),
          schemaVersion("evidenceItem.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def evidenceBundle(value: EvidenceBundle): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("evidenceBundle"))
    } else {
      all(
        Vector(
          requiredText("evidenceBundle.bundleId", value.bundleId),
          requiredText("evidenceBundle.queryId", value.queryId),
          each("evidenceBundle.items", value.items)(evidenceItem),
          check(
            value.createdAtUtc != null,
            ValidationError.MissingField("evidenceBundle.createdAtUtc")
          ),
          schemaVersion("evidenceBundle.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def queryPlan(value: QueryPlan): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("queryPlan"))
    } else {
      all(
        Vector(
          requiredText("queryPlan.queryPlanId", value.queryPlanId),
          requiredText("queryPlan.question", value.question),
          eachOperation("queryPlan.operations", value.operations),
          timeWindowOf("queryPlan.graphWindow", value.graphWindow),
          eachStableId("queryPlan.researcherIds", value.researcherIds),
          eachText("queryPlan.institutionIds", value.institutionIds),
          eachText("queryPlan.topicIds", value.topicIds),
          check(
            value.maxHops > 0,
            ValidationError
              .NumberOutOfRange("queryPlan.maxHops", value.maxHops.toDouble, 1.0, Double.MaxValue)
          ),
          check(
            value.resultLimit > 0,
            ValidationError.NumberOutOfRange(
              "queryPlan.resultLimit",
              value.resultLimit.toDouble,
              1.0,
              Double.MaxValue
            )
          ),
          requiredText("queryPlan.policyVersion", value.policyVersion),
          schemaVersion("queryPlan.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def answerClaim(value: AnswerClaim): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("answerClaim"))
    } else {
      all(
        Vector(
          requiredText("answerClaim.claimId", value.claimId),
          requiredText("answerClaim.text", value.text),
          eachStableId("answerClaim.evidenceIds", value.evidenceIds),
          check(
            value.verificationStatus != null,
            ValidationError.MissingField("answerClaim.verificationStatus")
          ),
          optionalText("answerClaim.uncertainty", value.uncertainty),
          optionalConfidence("answerClaim.confidence", value.confidence),
          schemaVersion("answerClaim.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  def answerResponse(value: AnswerResponse): Result = {
    if (value == null) {
      fail(ValidationError.MissingField("answerResponse"))
    } else {
      all(
        Vector(
          requiredText("answerResponse.answerId", value.answerId),
          requiredText("answerResponse.queryId", value.queryId),
          requiredText("answerResponse.question", value.question),
          each("answerResponse.claims", value.claims)(answerClaim),
          eachStableId("answerResponse.usedEvidenceIds", value.usedEvidenceIds),
          timeWindowOf("answerResponse.graphWindow", value.graphWindow),
          check(
            value.generatedAtUtc != null,
            ValidationError.MissingField("answerResponse.generatedAtUtc")
          ),
          requiredText("answerResponse.modelId", value.modelId),
          schemaVersion("answerResponse.schemaVersion", value.schemaVersion),
          provenance(value.provenance)
        )
      )
    }
  }

  /** An optional confidence must be finite and inside `[0.0, 1.0]`. */
  def optionalConfidence(field: String, value: Option[Double]): Result = {
    if (value == null) fail(ValidationError.MissingField(field))
    else {
      value match {
        case None => ok
        case Some(raw) => confidence(field, raw)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Internal helpers
  // ---------------------------------------------------------------------------

  private def fail(error: ValidationError): Result = Left(Vector(error))

  private def check(condition: Boolean, error: => ValidationError): Result =
    if (condition) ok else fail(error)

  private def all(results: Vector[Result]): Result = {
    val errors = Vector.newBuilder[ValidationError]
    var index = 0
    while (index < results.size) {
      results(index) match {
        case Left(value) => errors ++= value
        case Right(_) => ()
      }
      index += 1
    }
    val collected = errors.result()
    if (collected.isEmpty) ok else Left(collected)
  }

  private def each[A](field: String, values: Vector[A])(validate: A => Result): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else if (values.isEmpty) {
      fail(ValidationError.EmptyCollection(field))
    } else {
      val results = Vector.newBuilder[Result]
      var index = 0
      while (index < values.size) {
        results += validate(values(index))
        index += 1
      }
      all(results.result())
    }
  }

  private def eachText(field: String, values: Vector[String]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else {
      var index = 0
      var error: Option[ValidationError] = None
      while (index < values.size && error.isEmpty) {
        requiredText(field + "[" + index + "]", values(index)) match {
          case Left(value) => error = Some(value.head)
          case Right(_) => ()
        }
        index += 1
      }
      error match {
        case Some(value) => fail(value)
        case None => ok
      }
    }
  }

  private def eachStableId(field: String, values: Vector[String]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else if (values.isEmpty) {
      fail(ValidationError.EmptyCollection(field))
    } else {
      var index = 0
      var error: Option[ValidationError] = None
      while (index < values.size && error.isEmpty) {
        StableId.validate(field + "[" + index + "]", values(index)) match {
          case Left(value) => error = Some(value)
          case Right(_) => ()
        }
        index += 1
      }
      error match {
        case Some(value) => fail(value)
        case None => ok
      }
    }
  }

  private def eachAuthorMentionFor(workId: String, values: Vector[AuthorMention]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField("workRecord.authors"))
    } else if (values.isEmpty) {
      fail(ValidationError.EmptyCollection("workRecord.authors"))
    } else {
      val results = Vector.newBuilder[Result]
      var index = 0
      while (index < values.size) {
        val mention = values(index)
        if (mention == null) {
          results += fail(ValidationError.MissingField("workRecord.authors"))
        } else {
          results += all(
            Vector(
              authorMention(mention),
              check(
                mention.workId == workId,
                ValidationError.InconsistentValue("authors.workId", workId, mention.workId)
              )
            )
          )
        }
        index += 1
      }
      all(results.result())
    }
  }

  private def eachOperation(field: String, values: Vector[QueryOperation]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else if (values.isEmpty) {
      fail(ValidationError.EmptyCollection(field))
    } else {
      var index = 0
      var error: Option[ValidationError] = None
      while (index < values.size && error.isEmpty) {
        if (values(index) == null) {
          error = Some(ValidationError.MissingField(field + "[" + index + "]"))
        }
        index += 1
      }
      error match {
        case Some(value) => fail(value)
        case None => ok
      }
    }
  }

  /** Validates the feature map and reports the FIRST invalid feature in a documented order.
    *
    * A `Map` has no iteration order, so validating in hash order would make the reported key depend
    * on hashing. Keys are therefore sorted before the first failure is chosen:
    *
    *   1. a `null` key first, then
    *   2. ascending `String.compareTo` order (UTF-16 code-unit lexicographic), which is
    *      locale-independent and identical under Scala 2.12 and Scala 3.
    *
    * With several invalid features the same configuration always reports the same one.
    */
  private def featureMap(values: Map[String, Double]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField("matchDecision.features"))
    } else if (values.isEmpty) {
      fail(ValidationError.EmptyCollection("matchDecision.features"))
    } else {
      val keys = values.keys.toVector.sortWith((left, right) => compareFeatureKeys(left, right) < 0)
      var index = 0
      var error: Option[ValidationError] = None
      while (index < keys.size && error.isEmpty) {
        val key = keys(index)
        val feature = values(key)
        if (key == null || key.trim.isEmpty) {
          error = Some(ValidationError.BlankField("matchDecision.features.key"))
        } else if (feature.isNaN || feature.isInfinity) {
          error = Some(ValidationError.NonFiniteNumber("matchDecision.features." + key, feature))
        }
        index += 1
      }
      error match {
        case Some(value) => fail(value)
        case None => ok
      }
    }
  }

  /** Total order over feature keys: `null` sorts before every non-null key, and non-null keys use
    * `String.compareTo`, which is locale-independent (`String.CASE_INSENSITIVE_ORDER` and
    * `Collator` would not be).
    */
  private def compareFeatureKeys(left: String, right: String): Int = {
    if (left == null) {
      if (right == null) 0 else -1
    } else if (right == null) {
      1
    } else {
      left.compareTo(right)
    }
  }

  private def propertyMap(field: String, values: Map[String, String]): Result = {
    if (values == null) {
      fail(ValidationError.MissingField(field))
    } else {
      var error: Option[ValidationError] = None
      values.foreach { case (key, value) =>
        if (error.isEmpty) {
          if (key == null || key.trim.isEmpty) {
            error = Some(ValidationError.BlankField(field + ".key"))
          } else if (value == null) {
            error = Some(ValidationError.MissingField(field + "." + key))
          }
        }
      }
      error match {
        case Some(value) => fail(value)
        case None => ok
      }
    }
  }

  private def optionalPath(field: String, value: Option[Vector[String]]): Result = {
    if (value == null) {
      fail(ValidationError.MissingField(field))
    } else {
      value match {
        case None => ok
        case Some(path) => eachText(field, path)
      }
    }
  }

  private def activeYears(start: Option[Int], end: Option[Int]): Result = {
    if (start == null || end == null) {
      ok
    } else {
      start match {
        case None => ok
        case Some(first) =>
          end match {
            case None => ok
            case Some(last) =>
              if (first > last) {
                fail(ValidationError.InvalidTimeWindow(first, last))
              } else {
                ok
              }
          }
      }
    }
  }

  private def undirectedGraphEndpoints(value: GraphEdge): Result = {
    if (value.edgeType == null) {
      ok
    } else if (!value.edgeType.undirected) {
      ok
    } else {
      canonicalPair("graphEdge.undirectedEndpoints", value.fromId, value.toId)
    }
  }

  private def firstDuplicate(values: Vector[String]): Option[String] = {
    val seen = scala.collection.mutable.HashSet.empty[String]
    var index = 0
    var duplicate: Option[String] = None
    while (index < values.size && duplicate.isEmpty) {
      val value = values(index)
      if (seen.contains(value)) duplicate = Some(value)
      else seen += value
      index += 1
    }
    duplicate
  }
}
