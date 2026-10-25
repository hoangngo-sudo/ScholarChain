package dev.scholarchain.core.contract

import upickle.default.ReadWriter
import upickle.default.read
import upickle.default.write

import dev.scholarchain.core.domain._
import dev.scholarchain.core.json.JsonCodecs

/** Round-trip assertions for every core record.
  *
  * A record is contract-complete only when `decode(encode(x)) == x`. For `Map`-bearing records the
  * assertion is also made on the canonical (recursively sorted-key) JSON, because a `Map` has no
  * wire-stable key order and byte equality would be a false contract.
  */
class RecordRoundTripContractSpec extends munit.FunSuite {

  private def roundTrip[A](name: String, value: A)(implicit rw: ReadWriter[A]): Unit = {
    val json = write(value)
    val decoded = read[A](json)
    assertEquals(decoded, value, name + " did not round-trip through " + json)
    val originalCanonical = JsonCodecs.canonicalJson(json)
    val decodedCanonical = JsonCodecs.canonicalJson(write(decoded))
    assertEquals(
      decodedCanonical,
      originalCanonical,
      name + " changed canonical form on round trip"
    )
  }

  test("Provenance round-trips") {
    roundTrip("Provenance", ContractFixtures.provenance)
  }

  test("TimeWindow round-trips") {
    roundTrip("TimeWindow", TimeWindow(2015, 2026))
  }

  test("CoauthorPair round-trips and decodes to canonical order") {
    val pair = CoauthorPair.canonical(ContractFixtures.id('a'), ContractFixtures.id('b')) match {
      case Right(value) => value
      case Left(error) => fail("fixture pair is invalid: " + error)
    }
    roundTrip("CoauthorPair", pair)
    val reversedJson =
      "[\"" + ContractFixtures.id('b') + "\",\"" + ContractFixtures.id('a') + "\"]"
    assertEquals(JsonCodecs.decodeEither[CoauthorPair](reversedJson), Right(pair))
  }

  test("WorkRecord round-trips") {
    roundTrip("WorkRecord", ContractFixtures.workRecord)
  }

  test("AuthorMention round-trips") {
    roundTrip("AuthorMention", ContractFixtures.workRecord.authors.head)
  }

  test("CanonicalResearcher round-trips") {
    roundTrip("CanonicalResearcher", ContractFixtures.canonicalResearcher)
  }

  test("AuthorshipRecord round-trips") {
    roundTrip("AuthorshipRecord", ContractFixtures.authorship)
  }

  test("PublicationTeam round-trips") {
    roundTrip("PublicationTeam", ContractFixtures.publicationTeam)
  }

  test("CoauthorPairCandidate round-trips") {
    roundTrip("CoauthorPairCandidate", ContractFixtures.coauthorPairCandidate)
  }

  test("CoauthorEdge round-trips") {
    roundTrip("CoauthorEdge", ContractFixtures.coauthorEdge)
  }

  test("ResearcherMetrics round-trips") {
    roundTrip("ResearcherMetrics", ContractFixtures.researcherMetrics)
  }

  test("Venue round-trips") {
    roundTrip("Venue", ContractFixtures.venue)
  }

  test("Institution round-trips") {
    roundTrip("Institution", ContractFixtures.institution)
  }

  test("Topic round-trips") {
    roundTrip("Topic", ContractFixtures.topic)
  }

  test("MatchDecision round-trips") {
    roundTrip("MatchDecision", ContractFixtures.matchDecision)
  }

  test("GraphNode round-trips") {
    roundTrip("GraphNode", ContractFixtures.graphNode)
  }

  test("GraphEdge round-trips") {
    roundTrip("GraphEdge", ContractFixtures.graphEdge)
  }

  test("EvidenceItem round-trips") {
    roundTrip("EvidenceItem", ContractFixtures.evidenceItem)
  }

  test("EvidenceBundle round-trips") {
    roundTrip("EvidenceBundle", ContractFixtures.evidenceBundle)
  }

  test("QueryPlan round-trips") {
    roundTrip("QueryPlan", ContractFixtures.queryPlan)
  }

  test("AnswerClaim round-trips") {
    roundTrip("AnswerClaim", ContractFixtures.answerClaim)
  }

  test("AnswerResponse round-trips") {
    roundTrip("AnswerResponse", ContractFixtures.answerResponse)
  }

  test("Map-bearing records compare on canonical JSON, not byte order") {
    val forward = ContractFixtures.matchDecisionWith(
      Map("nameSimilarity" -> 0.91, "yearDistance" -> 0.0)
    )
    val reversed = ContractFixtures.matchDecisionWith(
      Map("yearDistance" -> 0.0, "nameSimilarity" -> 0.91)
    )
    val forwardJson = write(forward)
    val reversedJson = write(reversed)
    assertEquals(
      JsonCodecs.canonicalJson(forwardJson),
      JsonCodecs.canonicalJson(reversedJson),
      "Map key order must not change the canonical wire form"
    )
    assertEquals(read[MatchDecision](forwardJson), read[MatchDecision](reversedJson))
  }

  test("property maps compare on canonical JSON, not byte order") {
    val nodeForward = ContractFixtures.graphNode
    val nodeReversed = ContractFixtures.graphNode.copy(
      properties = Map("componentId" -> "component-1")
    )
    assertEquals(
      JsonCodecs.canonicalJson(write(nodeForward)),
      JsonCodecs.canonicalJson(write(nodeReversed))
    )

    val edgeForward = ContractFixtures.graphEdge
    val edgeReversed = ContractFixtures.graphEdge.copy(
      properties = Map("jointPublicationCount" -> "3")
    )
    assertEquals(
      JsonCodecs.canonicalJson(write(edgeForward)),
      JsonCodecs.canonicalJson(write(edgeReversed))
    )
  }
}
