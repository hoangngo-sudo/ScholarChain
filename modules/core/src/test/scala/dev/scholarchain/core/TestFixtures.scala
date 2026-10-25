package dev.scholarchain.core

import java.time.Instant

import dev.scholarchain.core.domain._
import dev.scholarchain.core.version.SchemaVersion

/** Deterministic fixtures shared by the core unit suites.
  *
  * Every stable id is a syntactically valid `sch1:` value with a repeated hex character, so the
  * fixtures are reproducible without depending on the hashing implementation. Provenance is
  * identical everywhere except where a suite deliberately varies it.
  */
object TestFixtures {

  val V1: SchemaVersion = SchemaVersion.V1_0_0

  val FixedInstant: Instant = Instant.parse("2026-10-24T00:00:00Z")

  /** A syntactically valid stable id derived from `seed`.
    *
    * The seed character's UTF-16 code becomes the first hex octet, so ids stay distinct and their
    * ascending order follows the seed order (`id('a') < id('b')`). The remaining characters are
    * zero padding, which keeps the value a legal 64-character lowercase-hex `sch1:` id.
    */
  def id(seed: Char): String = {
    val prefix = Integer.toHexString(seed.toInt)
    "sch1:" + prefix + ("0" * (64 - prefix.length))
  }

  val Checksum: String = "sha256:" + ("d" * 64)

  def provenance(
      sourceName: String = "dblp",
      sourceRecordId: String = "conf/fixture/2026",
      snapshotId: String = "dblp-2026-10-24",
      pipelineRunId: String = id('r')
  ): Provenance =
    Provenance(
      sourceName,
      sourceRecordId,
      snapshotId,
      "2026-10-24",
      pipelineRunId,
      FixedInstant,
      "transform-1.0.0",
      Some(Checksum)
    )

  def authorMention(
      mentionSeed: Char,
      workId: String,
      position: Int,
      displayName: String
  ): AuthorMention =
    AuthorMention(
      id(mentionSeed),
      workId,
      displayName,
      displayName.toLowerCase,
      position,
      None,
      None,
      None,
      Vector.empty[String],
      V1,
      provenance()
    )

  def workRecord: WorkRecord = {
    val workId = id('1')
    WorkRecord(
      workId,
      SourceType.Dblp,
      "conf/fixture/2026",
      "A Fixture Paper",
      "fixture paper",
      Some(2026),
      Some(id('v')),
      Some("10.1000/fixture"),
      None,
      Vector(authorMention('m', workId, 0, "Ada Lovelace")),
      None,
      V1,
      provenance()
    )
  }

  def canonicalResearcher: CanonicalResearcher =
    CanonicalResearcher(
      id('R'),
      "Ada Lovelace",
      "ada lovelace",
      Some("0000-0002-1825-0097"),
      None,
      None,
      "identity-1.0.0",
      Vector("A. Lovelace"),
      Vector(id('I')),
      Some(2015),
      Some(2026),
      V1,
      provenance()
    )

  def authorship: AuthorshipRecord =
    AuthorshipRecord(
      id('s'),
      id('1'),
      id('R'),
      0,
      isCorresponding = true,
      Some(id('d')),
      Vector(id('I')),
      V1,
      provenance()
    )

  def publicationTeam: PublicationTeam =
    PublicationTeam(id('P'), id('1'), Vector(id('R')), 1, Some(2026), V1, provenance())

  def coauthorPairCandidate: CoauthorPairCandidate =
    CoauthorPairCandidate(
      id('a'),
      id('b'),
      3L,
      2018,
      2026,
      Vector(id('w'), id('x')),
      TimeWindow(2015, 2026),
      "coauthor-policy-1.0.0",
      V1,
      provenance()
    )

  def coauthorEdge: CoauthorEdge =
    CoauthorEdge(
      id('e'),
      id('a'),
      id('b'),
      3L,
      2018,
      2026,
      Vector(id('w'), id('x')),
      TimeWindow(2015, 2026),
      "coauthor-policy-1.0.0",
      V1,
      provenance()
    )

  def researcherMetrics: ResearcherMetrics =
    ResearcherMetrics(
      id('R'),
      12L,
      9L,
      20L,
      1.5,
      4L,
      7.25,
      "component-1",
      Some("community-2"),
      Some(0.42),
      Some(3),
      2015,
      2026,
      V1,
      provenance()
    )

  def venue: Venue =
    Venue(
      id('V'),
      "Journal of Fixtures",
      "journal of fixtures",
      Some("1234-5678"),
      Some("journal"),
      Some("Fixture Press"),
      V1,
      provenance()
    )

  def institution: Institution =
    Institution(
      id('I'),
      "Fixture University",
      "fixture university",
      Some("US"),
      Some("ror:fixture"),
      V1,
      provenance()
    )

  def topic: Topic =
    Topic(id('T'), "Graph Retrieval", "graph retrieval", Some("T123"), None, V1, provenance())

  def matchDecision: MatchDecision =
    MatchDecision(
      "dblp:conf/fixture/2026",
      id('R'),
      Map("nameSimilarity" -> 0.91, "yearDistance" -> 0.0),
      MatchOutcome.Accepted,
      0.94,
      Vector("EXACT_ORCID"),
      "linkage-policy-1.0.0",
      id('r'),
      Vector("exact_orcid"),
      Some("prompt-1.0.0"),
      FixedInstant,
      V1,
      provenance()
    )

  def graphNode: GraphNode =
    GraphNode(
      id('R'),
      GraphNodeType.Researcher,
      "Ada Lovelace",
      Map("componentId" -> "component-1"),
      V1,
      provenance()
    )

  def graphEdge: GraphEdge =
    GraphEdge(
      id('g'),
      id('a'),
      GraphEdgeType.CoauthoredWith,
      id('b'),
      Map("jointPublicationCount" -> "3"),
      directed = false,
      V1,
      provenance()
    )

  def evidenceItem: EvidenceItem =
    EvidenceItem(
      id('E'),
      EvidenceType.Bibliographic,
      id('1'),
      "s3://scholarchain-raw/dblp/snapshot_date=2026-10-24/records.jsonl",
      Some(id('c')),
      Some(Vector(id('1'), id('a'))),
      0.87,
      Some("Ada Lovelace coauthored with Charles Babbage."),
      V1,
      provenance()
    )

  def evidenceBundle: EvidenceBundle =
    EvidenceBundle(id('B'), id('q'), Vector(evidenceItem), FixedInstant, V1, provenance())

  def queryPlan: QueryPlan =
    QueryPlan(
      id('Q'),
      "Who coauthored with Ada Lovelace between 2015 and 2026?",
      Vector(QueryOperation.DirectCollaboration, QueryOperation.EvidenceLookup),
      TimeWindow(2015, 2026),
      Vector(id('R')),
      Vector(id('I')),
      Vector(id('T')),
      2,
      50,
      "query-policy-1.0.0",
      V1,
      provenance()
    )

  def answerClaim: AnswerClaim =
    AnswerClaim(
      id('K'),
      "Ada Lovelace coauthored with Charles Babbage.",
      Vector(id('E')),
      VerificationStatus.Verified,
      None,
      Some(0.95),
      V1,
      provenance()
    )

  def answerResponse: AnswerResponse =
    AnswerResponse(
      id('A'),
      id('q'),
      "Who coauthored with Ada Lovelace between 2015 and 2026?",
      Vector(answerClaim),
      Vector(id('E')),
      TimeWindow(2015, 2026),
      FixedInstant,
      "deepseek-flash",
      V1,
      provenance()
    )
}
