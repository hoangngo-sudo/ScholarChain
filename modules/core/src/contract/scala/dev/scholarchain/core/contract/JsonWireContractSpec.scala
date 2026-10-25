package dev.scholarchain.core.contract

import dev.scholarchain.core.domain._
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.json.JsonImplicits.instantReadWriter
import dev.scholarchain.core.validation.ValidationError
import dev.scholarchain.core.version.SchemaVersion

/** Frozen wire examples and closed-vocabulary assertions.
  *
  * These strings are the contract. If a field is renamed, reordered, or retyped, the exact-string
  * assertions fail before any downstream module can misinterpret the change. The examples contain
  * no `Map`, so byte equality is meaningful here; `Map`-bearing records are covered by
  * [[RecordRoundTripContractSpec]] with canonical (sorted-key) comparison instead.
  */
class JsonWireContractSpec extends munit.FunSuite {

  private val runId = ContractFixtures.RunId
  private val checksum = ContractFixtures.Checksum

  /** A JSON string literal. */
  private def q(value: String): String = "\"" + value + "\""

  /** `"name":"value"`. */
  private def s(name: String, value: String): String = q(name) + ":" + q(value)

  /** `"name":<raw json>` (number, null, array or object). */
  private def raw(name: String, value: String): String = q(name) + ":" + value

  private val provenanceJson = "{" +
    s("sourceName", "dblp") + "," +
    s("sourceRecordId", "conf/fixture/2026") + "," +
    s("snapshotId", "dblp-2026-10-24") + "," +
    s("snapshotDate", "2026-10-24") + "," +
    s("pipelineRunId", runId) + "," +
    s("retrievedAtUtc", "2026-10-24T00:00:00Z") + "," +
    s("transformVersion", "transform-1.0.0") + "," +
    s("checksum", checksum) +
    "}"

  private val mentionJson = "{" +
    s("authorMentionId", ContractFixtures.id('m')) + "," +
    s("workId", ContractFixtures.id('1')) + "," +
    s("displayName", "Ada Lovelace") + "," +
    s("normalizedName", "ada lovelace") + "," +
    raw("position", "0") + "," +
    raw("orcid", "null") + "," +
    raw("dblpAuthorId", "null") + "," +
    raw("openalexAuthorId", "null") + "," +
    raw("affiliationInstitutionIds", "[]") + "," +
    s("schemaVersion", "1.0.0") + "," +
    raw("provenance", provenanceJson) +
    "}"

  private val coauthorEdgeJson = "{" +
    s("edgeId", ContractFixtures.id('e')) + "," +
    s("researcherA", ContractFixtures.id('a')) + "," +
    s("researcherB", ContractFixtures.id('b')) + "," +
    raw("jointPublicationCount", "3") + "," +
    raw("firstCollaborationYear", "2018") + "," +
    raw("lastCollaborationYear", "2026") + "," +
    raw(
      "representativeWorkIds",
      "[" + q(ContractFixtures.id('w')) + "," + q(ContractFixtures.id('x')) + "]"
    ) + "," +
    raw(
      "graphWindow",
      "{" + raw("startYear", "2015") + "," + raw("endYear", "2026") + "}"
    ) + "," +
    s("policyVersion", "coauthor-policy-1.0.0") + "," +
    s("schemaVersion", "1.0.0") + "," +
    raw("provenance", provenanceJson) +
    "}"

  private val workRecordJson = "{" +
    s("workId", ContractFixtures.id('1')) + "," +
    s("source", "DBLP") + "," +
    s("sourceRecordId", "conf/fixture/2026") + "," +
    s("title", "A Fixture Paper") + "," +
    s("normalizedTitle", "fixture paper") + "," +
    raw("year", "2026") + "," +
    s("venueId", ContractFixtures.id('v')) + "," +
    s("doi", "10.1000/fixture") + "," +
    raw("arxivId", "null") + "," +
    raw("authors", "[" + mentionJson + "]") + "," +
    raw("abstractTextRef", "null") + "," +
    s("schemaVersion", "1.0.0") + "," +
    raw("provenance", provenanceJson) +
    "}"

  test("SchemaVersion encodes as a bare version string") {
    assertEquals(JsonCodecs.encode(SchemaVersion.V1_0_0), "\"1.0.0\"")
    assertEquals(
      JsonCodecs.decodeEither[SchemaVersion]("\"1.0.0\""),
      Right(SchemaVersion.V1_0_0)
    )
  }

  test("Instant encodes as an ISO-8601 UTC string") {
    assertEquals(JsonCodecs.encode(ContractFixtures.FixedInstant), "\"2026-10-24T00:00:00Z\"")
  }

  test("Provenance has a frozen exact wire example") {
    assertEquals(JsonCodecs.encode(ContractFixtures.provenance), provenanceJson)
    assertEquals(
      JsonCodecs.decodeEither[Provenance](provenanceJson),
      Right(ContractFixtures.provenance)
    )
  }

  test("CoauthorEdge has a frozen exact wire example") {
    assertEquals(JsonCodecs.encode(ContractFixtures.coauthorEdge), coauthorEdgeJson)
    assertEquals(
      JsonCodecs.decodeEither[CoauthorEdge](coauthorEdgeJson),
      Right(ContractFixtures.coauthorEdge)
    )
  }

  test("WorkRecord has a frozen exact wire example") {
    assertEquals(JsonCodecs.encode(ContractFixtures.workRecord), workRecordJson)
    assertEquals(
      JsonCodecs.decodeEither[WorkRecord](workRecordJson),
      Right(ContractFixtures.workRecord)
    )
  }

  test("exact field names are present in every record encoding") {
    val cases: Vector[(String, String, Vector[String])] = Vector(
      (
        "Provenance",
        JsonCodecs.encode(ContractFixtures.provenance),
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
      ),
      (
        "WorkRecord",
        JsonCodecs.encode(ContractFixtures.workRecord),
        Vector(
          "workId",
          "source",
          "sourceRecordId",
          "title",
          "normalizedTitle",
          "year",
          "venueId",
          "doi",
          "arxivId",
          "authors",
          "abstractTextRef",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "AuthorMention",
        JsonCodecs.encode(ContractFixtures.workRecord.authors.head),
        Vector(
          "authorMentionId",
          "workId",
          "displayName",
          "normalizedName",
          "position",
          "orcid",
          "dblpAuthorId",
          "openalexAuthorId",
          "affiliationInstitutionIds",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "CanonicalResearcher",
        JsonCodecs.encode(ContractFixtures.canonicalResearcher),
        Vector(
          "researcherId",
          "canonicalName",
          "normalizedName",
          "orcid",
          "openalexAuthorId",
          "dblpAuthorId",
          "identityVersion",
          "aliases",
          "affiliationInstitutionIds",
          "activeStartYear",
          "activeEndYear",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "AuthorshipRecord",
        JsonCodecs.encode(ContractFixtures.authorship),
        Vector(
          "authorshipId",
          "workId",
          "researcherId",
          "authorPosition",
          "isCorresponding",
          "matchDecisionId",
          "affiliationInstitutionIds",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "PublicationTeam",
        JsonCodecs.encode(ContractFixtures.publicationTeam),
        Vector(
          "teamId",
          "workId",
          "researcherIds",
          "teamSize",
          "year",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "CoauthorPairCandidate",
        JsonCodecs.encode(ContractFixtures.coauthorPairCandidate),
        Vector(
          "researcherA",
          "researcherB",
          "jointPublicationCount",
          "firstCollaborationYear",
          "lastCollaborationYear",
          "representativeWorkIds",
          "graphWindow",
          "policyVersion",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "CoauthorEdge",
        JsonCodecs.encode(ContractFixtures.coauthorEdge),
        Vector(
          "edgeId",
          "researcherA",
          "researcherB",
          "jointPublicationCount",
          "firstCollaborationYear",
          "lastCollaborationYear",
          "representativeWorkIds",
          "graphWindow",
          "policyVersion",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "ResearcherMetrics",
        JsonCodecs.encode(ContractFixtures.researcherMetrics),
        Vector(
          "researcherId",
          "publicationCount",
          "distinctCoauthorCount",
          "totalCoauthorOccurrences",
          "averageCoauthorsPerPaper",
          "maximumCoauthorsOnOnePaper",
          "weightedDegree",
          "componentId",
          "communityId",
          "bridgeScore",
          "coreness",
          "windowStartYear",
          "windowEndYear",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "Venue",
        JsonCodecs.encode(ContractFixtures.venue),
        Vector(
          "venueId",
          "name",
          "normalizedName",
          "issn",
          "venueType",
          "publisher",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "Institution",
        JsonCodecs.encode(ContractFixtures.institution),
        Vector(
          "institutionId",
          "name",
          "normalizedName",
          "countryCode",
          "rorId",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "Topic",
        JsonCodecs.encode(ContractFixtures.topic),
        Vector(
          "topicId",
          "name",
          "normalizedName",
          "openalexTopicId",
          "parentTopicId",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "MatchDecision",
        JsonCodecs.encode(ContractFixtures.matchDecision),
        Vector(
          "sourceId",
          "targetId",
          "features",
          "decision",
          "confidence",
          "reasonCodes",
          "policyVersion",
          "runId",
          "rulesFired",
          "modelVersion",
          "decidedAtUtc",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "GraphNode",
        JsonCodecs.encode(ContractFixtures.graphNode),
        Vector("nodeId", "nodeType", "label", "properties", "schemaVersion", "provenance")
      ),
      (
        "GraphEdge",
        JsonCodecs.encode(ContractFixtures.graphEdge),
        Vector(
          "edgeId",
          "fromId",
          "edgeType",
          "toId",
          "properties",
          "directed",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "EvidenceItem",
        JsonCodecs.encode(ContractFixtures.evidenceItem),
        Vector(
          "evidenceId",
          "evidenceType",
          "workId",
          "sourceUri",
          "chunkId",
          "graphPath",
          "score",
          "text",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "EvidenceBundle",
        JsonCodecs.encode(ContractFixtures.evidenceBundle),
        Vector("bundleId", "queryId", "items", "createdAtUtc", "schemaVersion", "provenance")
      ),
      (
        "QueryPlan",
        JsonCodecs.encode(ContractFixtures.queryPlan),
        Vector(
          "queryPlanId",
          "question",
          "operations",
          "graphWindow",
          "researcherIds",
          "institutionIds",
          "topicIds",
          "maxHops",
          "resultLimit",
          "policyVersion",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "AnswerClaim",
        JsonCodecs.encode(ContractFixtures.answerClaim),
        Vector(
          "claimId",
          "text",
          "evidenceIds",
          "verificationStatus",
          "uncertainty",
          "confidence",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "AnswerResponse",
        JsonCodecs.encode(ContractFixtures.answerResponse),
        Vector(
          "answerId",
          "queryId",
          "question",
          "claims",
          "usedEvidenceIds",
          "graphWindow",
          "generatedAtUtc",
          "modelId",
          "schemaVersion",
          "provenance"
        )
      ),
      (
        "TimeWindow",
        JsonCodecs.encode(TimeWindow(2015, 2026)),
        Vector("startYear", "endYear")
      )
    )

    cases.foreach { case (name, json, fields) =>
      fields.foreach { field =>
        assert(
          json.contains("\"" + field + "\":"),
          name + " is missing field '" + field + "': " + json
        )
      }
    }
  }

  test("closed vocabularies encode stable codes and reject unknown codes") {
    assertEquals(JsonCodecs.encode[SourceType](SourceType.Dblp), "\"DBLP\"")
    assertEquals(JsonCodecs.encode[MatchOutcome](MatchOutcome.Conflict), "\"CONFLICT\"")
    assertEquals(JsonCodecs.encode[EvidenceType](EvidenceType.GraphPath), "\"GRAPH_PATH\"")
    assertEquals(
      JsonCodecs.encode[CollaborationMetric](CollaborationMetric.WeightedDegree),
      "\"WEIGHTED_DEGREE\""
    )
    assertEquals(
      JsonCodecs.encode[QueryOperation](QueryOperation.ShortestPath),
      "\"SHORTEST_PATH\""
    )
    assertEquals(
      JsonCodecs.encode[VerificationStatus](VerificationStatus.PartiallyVerified),
      "\"PARTIALLY_VERIFIED\""
    )
    assertEquals(
      JsonCodecs.encode[GraphNodeType](GraphNodeType.DatasetSnapshot),
      "\"DATASET_SNAPSHOT\""
    )
    assertEquals(
      JsonCodecs.encode[GraphEdgeType](GraphEdgeType.CoauthoredWith),
      "\"COAUTHORED_WITH\""
    )

    assert(SourceType.fromCode("NOT_A_SOURCE").isLeft)
    assert(MatchOutcome.fromCode("maybe").isLeft)
    assert(EvidenceType.fromCode("TEXT").isLeft)
    assert(CollaborationMetric.fromCode("PAGERANK").isLeft)
    assert(QueryOperation.fromCode("DROP_TABLE").isLeft)
    assert(VerificationStatus.fromCode("TRUST_ME").isLeft)
    assert(GraphNodeType.fromCode("PAPER").isLeft)
    assert(GraphEdgeType.fromCode("CITED").isLeft)

    assert(JsonCodecs.decodeEither[SourceType]("\"NOT_A_SOURCE\"").isLeft)
    assert(JsonCodecs.decodeEither[MatchOutcome]("\"MAYBE\"").isLeft)
  }

  test("every vocabulary code is unique within its vocabulary") {
    assertEquals(SourceType.values.map(_.code).distinct.size, SourceType.values.size)
    assertEquals(MatchOutcome.values.map(_.code).distinct.size, MatchOutcome.values.size)
    assertEquals(EvidenceType.values.map(_.code).distinct.size, EvidenceType.values.size)
    assertEquals(
      CollaborationMetric.values.map(_.code).distinct.size,
      CollaborationMetric.values.size
    )
    assertEquals(QueryOperation.values.map(_.code).distinct.size, QueryOperation.values.size)
    assertEquals(
      VerificationStatus.values.map(_.code).distinct.size,
      VerificationStatus.values.size
    )
    assertEquals(GraphNodeType.values.map(_.code).distinct.size, GraphNodeType.values.size)
    assertEquals(GraphEdgeType.values.map(_.code).distinct.size, GraphEdgeType.values.size)
  }

  test("malformed JSON is reported as a typed error") {
    JsonCodecs.decodeEither[Provenance]("{not json") match {
      case Left(error) => assertEquals(error.code, "MALFORMED_JSON")
      case Right(value) => fail("expected MALFORMED_JSON, got " + value)
    }
  }

  test("a malformed JSON detail never echoes the input payload") {
    val sentinel = "SENTINEL-PAYLOAD-4f1c9a"
    val payload = "{\"sourceName\":\"" + sentinel + "\", \"checksum\": ["

    JsonCodecs.decodeEither[Provenance](payload) match {
      case Left(error) =>
        assertEquals(error.code, "MALFORMED_JSON")
        assert(!error.message.contains(sentinel), "the typed error echoed the input payload")
        error match {
          case ValidationError.MalformedJson(detail) =>
            assert(!detail.contains(sentinel), "the malformed detail echoed the input payload")
            assert(detail.nonEmpty)
          case other => fail("expected MalformedJson, got " + other)
        }
      case Right(value) => fail("expected MALFORMED_JSON, got " + value)
    }

    JsonCodecs.canonicalJson(payload) match {
      case Left(error) =>
        assert(!error.message.contains(sentinel), "canonicalJson echoed the input payload")
      case Right(value) => fail("expected MALFORMED_JSON, got " + value)
    }
  }
}
