package dev.scholarchain.core.domain

import dev.scholarchain.core.TestFixtures
import dev.scholarchain.core.validation.ValidationError

class CoauthorPairSpec extends munit.FunSuite {

  private val a = TestFixtures.id('a')
  private val b = TestFixtures.id('b')

  private def candidate(
      researcherA: String,
      researcherB: String,
      count: Long,
      firstYear: Int,
      lastYear: Int,
      workSeeds: Vector[Char],
      window: TimeWindow,
      policyVersion: String,
      snapshotId: String
  ): CoauthorPairCandidate =
    CoauthorPairCandidate(
      researcherA,
      researcherB,
      count,
      firstYear,
      lastYear,
      workSeeds.map(TestFixtures.id),
      window,
      policyVersion,
      TestFixtures.V1,
      TestFixtures.provenance(snapshotId = snapshotId)
    )

  private def right(
      value: Either[ValidationError, Vector[CoauthorPairCandidate]]
  ): Vector[CoauthorPairCandidate] =
    value match {
      case Right(candidates) => candidates
      case Left(error) => fail("expected consolidation, got " + error)
    }

  test("canonical orders the pair lexicographically in both directions") {
    assertEquals(CoauthorPair.canonical(a, b), CoauthorPair.canonical(b, a))
    CoauthorPair.canonical(b, a) match {
      case Right(pair) =>
        assertEquals(pair.researcherA, a)
        assertEquals(pair.researcherB, b)
      case Left(error) => fail("expected a canonical pair, got " + error)
    }
  }

  test("canonical rejects identical and blank endpoints") {
    assertEquals(CoauthorPair.canonical(a, a), Left(ValidationError.IdenticalPair(a)))
    assert(CoauthorPair.canonical("", b).isLeft)
    assert(CoauthorPair.canonical(a, null).isLeft)
  }

  test("requireCanonical rejects a reversed pair") {
    assertEquals(CoauthorPair.requireCanonical(a, b), Right(()))
    CoauthorPair.requireCanonical(b, a) match {
      case Left(error: ValidationError.NonCanonicalPairOrdering) =>
        assertEquals(error.code, "NON_CANONICAL_PAIR_ORDER")
      case other => fail("expected NonCanonicalPairOrdering, got " + other)
    }
    assert(CoauthorPair.requireCanonical(a, a).isLeft)
  }

  test("consolidate merges duplicates with the documented tie-break") {
    val first = candidate(
      a,
      b,
      2L,
      2018,
      2026,
      Vector('w', 'x'),
      TimeWindow(2015, 2026),
      "policy-1",
      "snap-2"
    )
    val second = candidate(
      a,
      b,
      1L,
      2019,
      2024,
      Vector('y'),
      TimeWindow(2010, 2020),
      "policy-2",
      "snap-1"
    )
    val merged = right(CoauthorPair.consolidate(Vector(first, second)))
    assertEquals(merged.size, 1)
    val edge = merged.head
    assertEquals(edge.researcherA, a)
    assertEquals(edge.researcherB, b)
    assertEquals(edge.jointPublicationCount, 3L)
    assertEquals(edge.firstCollaborationYear, 2018)
    assertEquals(edge.lastCollaborationYear, 2026)
    assertEquals(edge.representativeWorkIds, Vector('w', 'x', 'y').map(TestFixtures.id))
    assertEquals(edge.graphWindow, TimeWindow(2010, 2026))
    assertEquals(edge.policyVersion, "policy-2")
    assertEquals(edge.provenance.snapshotId, "snap-1")
  }

  test("consolidate is order independent and returns canonical pair order") {
    val ab = candidate(a, b, 1L, 2020, 2020, Vector('w'), TimeWindow(2020, 2020), "p", "s1")
    val cd = candidate(
      TestFixtures.id('c'),
      TestFixtures.id('d'),
      2L,
      2021,
      2021,
      Vector('x'),
      TimeWindow(2021, 2021),
      "p",
      "s2"
    )
    val forward = right(CoauthorPair.consolidate(Vector(ab, cd)))
    val backward = right(CoauthorPair.consolidate(Vector(cd, ab)))
    assertEquals(forward, backward)
    assertEquals(forward.map(_.researcherA), Vector(a, TestFixtures.id('c')))
  }

  test("consolidate rejects a non-canonical pair") {
    val reversed = candidate(b, a, 1L, 2020, 2020, Vector('w'), TimeWindow(2020, 2020), "p", "s1")
    CoauthorPair.consolidate(Vector(reversed)) match {
      case Left(error: ValidationError.NonCanonicalPairOrdering) => ()
      case other => fail("expected NonCanonicalPairOrdering, got " + other)
    }
  }

  test("consolidate rejects an inverted collaboration window") {
    val inverted = candidate(a, b, 1L, 2024, 2020, Vector('w'), TimeWindow(2015, 2026), "p", "s1")
    CoauthorPair.consolidate(Vector(inverted)) match {
      case Left(error: ValidationError.InvalidTimeWindow) => ()
      case other => fail("expected InvalidTimeWindow, got " + other)
    }
  }

  test("consolidate rejects an inverted graph window") {
    val inverted = candidate(a, b, 1L, 2020, 2020, Vector('w'), TimeWindow(2026, 2015), "p", "s1")
    CoauthorPair.consolidate(Vector(inverted)) match {
      case Left(error: ValidationError.InvalidTimeWindow) => ()
      case other => fail("expected InvalidTimeWindow, got " + other)
    }
  }

  test("consolidate rejects a negative count") {
    val negative = candidate(a, b, -1L, 2020, 2020, Vector('w'), TimeWindow(2020, 2020), "p", "s1")
    CoauthorPair.consolidate(Vector(negative)) match {
      case Left(error: ValidationError.NegativeValue) => ()
      case other => fail("expected NegativeValue, got " + other)
    }
  }

  test("consolidate of an empty vector is empty, never a fabricated pair") {
    assertEquals(CoauthorPair.consolidate(Vector.empty), Right(Vector.empty))
    assert(CoauthorPair.consolidate(null).isLeft)
  }
}
