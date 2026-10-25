package dev.scholarchain.core.ids

import dev.scholarchain.core.domain.EvidenceType
import dev.scholarchain.core.domain.GraphEdgeType
import dev.scholarchain.core.validation.ValidationError

class StableIdentifiersSpec extends munit.FunSuite {

  private val hexA = "a" * 64
  private val hexB = "b" * 64
  private val stableA = StableId.of("fixture", Vector("a"))
  private val stableB = StableId.of("fixture", Vector("b"))

  private def right(value: Either[ValidationError, String]): String =
    value match {
      case Right(id) => id
      case Left(error) => fail("expected a stable id, got " + error)
    }

  test("workId is deterministic and namespace-scoped") {
    val first = right(StableIdentifiers.workId("doi", "10.1000/fixture"))
    val second = right(StableIdentifiers.workId("doi", "10.1000/fixture"))
    val otherNamespace = right(StableIdentifiers.workId("dblp", "10.1000/fixture"))
    val swapped = right(StableIdentifiers.workId("10.1000/fixture", "doi"))
    assertEquals(first, second)
    assertNotEquals(first, otherNamespace)
    assertNotEquals(first, swapped)
    assert(StableId.isValid(first))
  }

  test("workId rejects blank inputs") {
    assert(StableIdentifiers.workId(null, "10.1000/x").isLeft)
    assert(StableIdentifiers.workId("doi", null).isLeft)
    assert(StableIdentifiers.workId("doi", "   ").isLeft)
  }

  test("workIdFromContentHash requires a sha256 digest") {
    val valid = right(StableIdentifiers.workIdFromContentHash("dblp", hexA))
    assertEquals(valid, right(StableIdentifiers.workIdFromContentHash("dblp", hexA)))
    assertNotEquals(valid, right(StableIdentifiers.workIdFromContentHash("dblp", hexB)))
    assert(StableIdentifiers.workIdFromContentHash("dblp", "short").isLeft)
    assert(StableIdentifiers.workIdFromContentHash("dblp", "A" * 64).isLeft)
  }

  test("researcherId accepts a canonical external identifier") {
    val orcid = right(StableIdentifiers.researcherId("orcid:0000-0002-1825-0097"))
    val openalex = right(StableIdentifiers.researcherId("openalex:A123456789"))
    assert(StableId.isValid(orcid))
    assertNotEquals(orcid, openalex)
  }

  test("researcherId rejects malformed external identifiers") {
    val malformed = Vector(
      null,
      "",
      "orcid",
      "Orcid:0000-0002-1825-0097",
      "orcid:0000-0002-1825-009",
      "openalex:",
      "1openalex:A1"
    )
    malformed.foreach { value =>
      StableIdentifiers.researcherId(value) match {
        case Left(_: ValidationError.MalformedExternalId) => ()
        case Left(_: ValidationError.BlankField) => ()
        case Left(_: ValidationError.MissingField) => ()
        case other => fail("expected a typed rejection for " + value + ", got " + other)
      }
    }
  }

  test("researcherIdFromIdentity includes the identity version") {
    val v1 = right(StableIdentifiers.researcherIdFromIdentity("scholarchain", "person-1", "1.0.0"))
    val v2 = right(StableIdentifiers.researcherIdFromIdentity("scholarchain", "person-1", "1.1.0"))
    assertNotEquals(v1, v2)
    assert(
      StableIdentifiers.researcherIdFromIdentity("scholarchain", "person-1", "").isLeft
    )
  }

  test("coauthorEdgeId is symmetric over the canonical pair") {
    val forward = right(StableIdentifiers.coauthorEdgeId(hexA, hexB, 2015, 2026, "policy-1"))
    val reverse = right(StableIdentifiers.coauthorEdgeId(hexB, hexA, 2015, 2026, "policy-1"))
    assertEquals(forward, reverse)
    assert(
      StableIdentifiers.coauthorEdgeId(hexA, hexB, 2026, 2015, "policy-1").isLeft,
      "an inverted window must be rejected"
    )
    assert(StableIdentifiers.coauthorEdgeId(hexA, hexA, 2015, 2026, "policy-1").isLeft)
    assert(StableIdentifiers.coauthorEdgeId(hexA, hexB, 2015, 2026, " ").isLeft)
  }

  test("coauthorEdgeId changes with the window and the policy version") {
    val base = right(StableIdentifiers.coauthorEdgeId(hexA, hexB, 2015, 2026, "policy-1"))
    val window = right(StableIdentifiers.coauthorEdgeId(hexA, hexB, 2014, 2026, "policy-1"))
    val policy = right(StableIdentifiers.coauthorEdgeId(hexA, hexB, 2015, 2026, "policy-2"))
    assertNotEquals(base, window)
    assertNotEquals(base, policy)
  }

  test("graphEdgeId treats undirected endpoints and the evidence set as unordered") {
    val first = right(
      StableIdentifiers.graphEdgeId(
        GraphEdgeType.CoauthoredWith,
        stableA,
        stableB,
        "policy-1",
        Vector(stableA, stableB)
      )
    )
    val reversedEndpoints = right(
      StableIdentifiers.graphEdgeId(
        GraphEdgeType.CoauthoredWith,
        stableB,
        stableA,
        "policy-1",
        Vector(stableB, stableA)
      )
    )
    assertEquals(first, reversedEndpoints)
  }

  test("graphEdgeId preserves direction for a directed edge type") {
    val forward =
      right(
        StableIdentifiers.graphEdgeId(
          GraphEdgeType.Authored,
          stableA,
          stableB,
          "policy-1",
          Vector.empty
        )
      )
    val reverse =
      right(
        StableIdentifiers.graphEdgeId(
          GraphEdgeType.Authored,
          stableB,
          stableA,
          "policy-1",
          Vector.empty
        )
      )
    assertNotEquals(forward, reverse)
  }

  test("graphEdgeId rejects malformed evidence ids") {
    assert(
      StableIdentifiers
        .graphEdgeId(GraphEdgeType.SupportedBy, stableA, stableB, "policy-1", Vector("not-an-id"))
        .isLeft
    )
  }

  test("evidenceId, chunkId and profileId are deterministic and distinct") {
    val textHash = StableId.sha256Hex("Ada Lovelace coauthored with Charles Babbage.")
    val evidence =
      right(StableIdentifiers.evidenceId(hexA, "1.0.0", EvidenceType.TextChunk, 3, textHash))
    assertEquals(
      evidence,
      right(StableIdentifiers.evidenceId(hexA, "1.0.0", EvidenceType.TextChunk, 3, textHash))
    )
    val chunk = right(StableIdentifiers.chunkId(hexA, "1.0.0", 3, textHash))
    val profile = right(StableIdentifiers.profileId(hexA, "1.0.0", "researcher_profile", "1.0.0"))
    assertNotEquals(evidence, chunk)
    assertNotEquals(evidence, profile)
    assert(StableId.isValid(evidence))
    assert(StableId.isValid(chunk))
    assert(StableId.isValid(profile))
  }

  test("evidenceId and chunkId reject bad ordinals and bad text hashes") {
    val textHash = StableId.sha256Hex("text")
    assert(StableIdentifiers.evidenceId(hexA, "1.0.0", EvidenceType.TextChunk, -1, textHash).isLeft)
    assert(StableIdentifiers.chunkId(hexA, "1.0.0", -1, textHash).isLeft)
    assert(StableIdentifiers.chunkId(hexA, "1.0.0", 0, "abc").isLeft)
    assert(StableIdentifiers.evidenceId(hexA, "1.0.0", null, 0, textHash).isLeft)
  }

  test("runId is derived from the immutable manifest content, not from a clock") {
    val manifest =
      "{\"dataset\":\"dblp\",\"snapshotId\":\"dblp-2026-10-24\",\"codeRevision\":\"dd1b9dc\"}"
    val first = right(StableIdentifiers.runId(manifest))
    val second = right(StableIdentifiers.runId(manifest))
    val different = right(StableIdentifiers.runId(manifest + " "))
    assertEquals(first, second)
    assertNotEquals(first, different)
    assert(StableId.isValid(first))
    assert(StableIdentifiers.runId("").isLeft)
    assert(StableIdentifiers.runId(null).isLeft)
  }
}
