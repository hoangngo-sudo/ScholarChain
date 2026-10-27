package dev.scholarchain.hadoop.contract

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.TestFixtures

class HadoopContractSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance("record-1")

  private def roundTrip[A: upickle.default.ReadWriter](
      value: A,
      label: String
  )(implicit loc: munit.Location): Unit = {
    val json = JsonCodecs.encode(value)
    assertEquals(JsonCodecs.decodeEither[A](json), Right(value), label)
  }

  test("SourceAuthorRecord round-trips through JsonCodecs") {
    val record = SourceAuthorRecord(
      workId = "sch1:work",
      position = 0,
      displayName = "José Álvarez",
      normalizedName = "jose alvarez",
      sourceRecordId = "journals/x/1",
      orcid = Some("0000-0002-6814-660X"),
      openalexAuthorId = Some("A123"),
      dblpAuthorId = Some("pid/1"),
      affiliationInstitutionIds = Vector("I1", "I2"),
      source = SourceType.Dblp,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    roundTrip(record, "SourceAuthorRecord")
  }

  test("AuthorPaperRecord round-trips through JsonCodecs") {
    val record = AuthorPaperRecord(
      authorMentionId = "sch1:mention",
      workId = "sch1:work",
      position = 2,
      year = Some(2021),
      source = SourceType.OpenAlex,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    roundTrip(record, "AuthorPaperRecord")
  }

  test("HadoopPublicationTeam round-trips through JsonCodecs") {
    val record = HadoopPublicationTeam(
      teamId = "sch1:team",
      workId = "sch1:work",
      orderedAuthorMentionIds = Vector("sch1:a", "sch1:b", "sch1:c"),
      teamSize = 3,
      year = Some(2021),
      source = SourceType.Dblp,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    roundTrip(record, "HadoopPublicationTeam")
  }

  test("CoauthorPairObservation round-trips through JsonCodecs") {
    val record = CoauthorPairObservation(
      pairObservationId = "sch1:pair",
      mentionAId = "sch1:a",
      mentionBId = "sch1:b",
      workId = "sch1:work",
      year = Some(2021),
      positionA = 0,
      positionB = 1,
      source = SourceType.Dblp,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    roundTrip(record, "CoauthorPairObservation")
  }

  test("BlockKey and BlockMember round-trip through JsonCodecs") {
    roundTrip(
      BlockKey("name:DBLP:alice smith", BlockKind.Name, SourceType.Dblp),
      "BlockKey"
    )
    roundTrip(
      BlockMember("name:DBLP:alice smith", "sch1:mention", "author-mention", SourceType.Dblp),
      "BlockMember"
    )
  }

  test("MatchCandidate round-trips through JsonCodecs") {
    val record = MatchCandidate(
      candidateAId = "sch1:a",
      candidateBId = "sch1:b",
      blockKey = "name:DBLP:alice smith",
      features = Vector(
        MatchFeature(MatchFeature.NameSimilarity, 0.9),
        MatchFeature(MatchFeature.YearDelta, 1.0)
      ),
      policyVersion = "policy-1",
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    roundTrip(record, "MatchCandidate")
  }

  test("IdentifierKey and IdentityLink round-trip through JsonCodecs") {
    val key = IdentifierKey("10.1016/x", IdentifierScheme.Doi, SourceType.Crossref, "10.1016/x")
    roundTrip(key, "IdentifierKey")
    roundTrip(
      IdentityLink(
        identifierKey = key,
        entityKind = "work",
        entityId = "sch1:work",
        source = SourceType.Crossref,
        sourceRecordId = "10.1016/x",
        conflict = false,
        schemaVersion = SchemaVersion.Current,
        provenance = provenance
      ),
      "IdentityLink"
    )
  }

  test("RejectRecord round-trips through JsonCodecs") {
    val record = RejectRecord.from(
      RejectReason.of(ReasonCodes.DblpMalformedXml, "detail"),
      sourceName = "DBLP",
      rawText = "<article>\n<unclosed>",
      recordOrdinal = 7L,
      provenance = provenance
    )
    roundTrip(record, "RejectRecord")
  }

  test("RejectRecord.from copies run identity and hashes the full raw text") {
    val raw = "line one\nline two"
    val record = RejectRecord.from(
      RejectReason.of(ReasonCodes.DblpMissingKey, "no key"),
      sourceName = "DBLP",
      rawText = raw,
      recordOrdinal = 3L,
      provenance = provenance
    )
    assertEquals(record.snapshotId, provenance.snapshotId)
    assertEquals(record.transformVersion, provenance.transformVersion)
    assertEquals(record.rawSha256, dev.scholarchain.core.ids.StableId.sha256Hex(raw))
    assertEquals(record.reasonCode, ReasonCodes.DblpMissingKey)
    assert(!record.rawExcerpt.contains('\n'), "excerpt must not contain a raw newline")
  }

  test("RejectRecord.boundAndEscape bounds a large input and marks truncation") {
    val raw = "x" * 5000
    val excerpt = RejectRecord.boundAndEscape(raw)
    assert(excerpt.length < raw.length)
    assert(excerpt.endsWith("...[truncated]"))
  }

  test("MatchCandidate.canonical orders the pair and the features") {
    val candidate = MatchCandidate.canonical(
      candidateAId = "sch1:z",
      candidateBId = "sch1:a",
      blockKey = "name:DBLP:x",
      features = Vector(
        MatchFeature(MatchFeature.IdentifierAgreement, 1.0),
        MatchFeature(MatchFeature.NameSimilarity, 0.5)
      ),
      policyVersion = "policy-1",
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    assertEquals(candidate.candidateAId, "sch1:a")
    assertEquals(candidate.candidateBId, "sch1:z")
    assertEquals(
      candidate.features.map(_.name),
      Vector(MatchFeature.NameSimilarity, MatchFeature.IdentifierAgreement)
    )
  }

  test("MatchFeature.FixedOrder is stable and has six entries") {
    assertEquals(MatchFeature.FixedOrder.size, 6)
    assertEquals(MatchFeature.FixedOrder.distinct.size, 6)
    assertEquals(MatchFeature.orderOf(MatchFeature.NameSimilarity), 0)
    assertEquals(MatchFeature.orderOf("unknown-feature"), MatchFeature.FixedOrder.size)
  }

  test("reason codes are unique") {
    assertEquals(ReasonCodes.All.distinct.size, ReasonCodes.All.size)
    assert(ReasonCodes.All.forall(code => code.nonEmpty && code == code.toUpperCase))
  }

  test("every contract carries the current schema version") {
    val record = AuthorPaperRecord(
      authorMentionId = "sch1:mention",
      workId = "sch1:work",
      position = 0,
      year = None,
      source = SourceType.Dblp,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
    assertEquals(record.schemaVersion, SchemaVersion.Current)
    assert(JsonCodecs.encode(record).contains("\"schemaVersion\":\"1.0.0\""))
  }
}
