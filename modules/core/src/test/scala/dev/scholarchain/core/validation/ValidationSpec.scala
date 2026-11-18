package dev.scholarchain.core.validation

import dev.scholarchain.core.TestFixtures
import dev.scholarchain.core.domain._
import dev.scholarchain.core.version.SchemaVersion

class ValidationSpec extends munit.FunSuite {

  private def codes(result: Validators.Result): Vector[String] =
    result match {
      case Left(errors) => errors.map(_.code)
      case Right(_) => Vector.empty[String]
    }

  private def assertCode(result: Validators.Result, code: String): Unit =
    assert(codes(result).contains(code), "expected code " + code + ", got " + codes(result))

  /** A stable rendering of a validation result, used to compare repeated runs. */
  private def render(result: Validators.Result): String =
    result match {
      case Left(errors) => errors.map(error => error.code + ": " + error.message).mkString(" | ")
      case Right(_) => "OK"
    }

  test("confidence accepts the closed interval endpoints") {
    assertEquals(Validators.confidence("c", 0.0), Validators.ok)
    assertEquals(Validators.confidence("c", 1.0), Validators.ok)
    assertEquals(Validators.confidence("c", 0.5), Validators.ok)
  }

  test("confidence rejects values outside [0.0, 1.0]") {
    assertCode(Validators.confidence("c", -0.0001), "NUMBER_OUT_OF_RANGE")
    assertCode(Validators.confidence("c", 1.0001), "NUMBER_OUT_OF_RANGE")
  }

  test("confidence rejects NaN and both infinities") {
    assertCode(Validators.confidence("c", Double.NaN), "NON_FINITE_NUMBER")
    assertCode(Validators.confidence("c", Double.PositiveInfinity), "NON_FINITE_NUMBER")
    assertCode(Validators.confidence("c", Double.NegativeInfinity), "NON_FINITE_NUMBER")
  }

  test("time windows reject startYear > endYear and accept equality") {
    assertCode(Validators.timeWindow("w", 2026, 2015), "INVALID_TIME_WINDOW")
    assertEquals(Validators.timeWindow("w", 2020, 2020), Validators.ok)
    assertEquals(Validators.timeWindow("w", 2015, 2026), Validators.ok)
    assertCode(Validators.timeWindowOf("w", null), "MISSING_FIELD")
    assertCode(Validators.timeWindowOf("w", TimeWindow(2026, 2015)), "INVALID_TIME_WINDOW")
  }

  test("provenance is required and must be complete") {
    assertCode(Validators.provenance(null), "MISSING_FIELD")
    assertCode(Validators.provenance(TestFixtures.provenance(sourceName = "")), "BLANK_FIELD")
    assertCode(
      Validators.provenance(TestFixtures.provenance(sourceRecordId = "   ")),
      "BLANK_FIELD"
    )
    assertCode(
      Validators.provenance(TestFixtures.provenance(pipelineRunId = "")),
      "BLANK_FIELD"
    )
    assertCode(
      Validators.provenance(TestFixtures.provenance(snapshotId = "")),
      "BLANK_FIELD"
    )
    assertEquals(Validators.provenance(TestFixtures.provenance()), Validators.ok)
  }

  test("provenance rejects an impossible snapshot date") {
    val invalid = Vector("2026-02-30", "2026-13-01", "2026-1-1", "not-a-date")
    invalid.foreach { value =>
      assertCode(
        Validators.provenance(TestFixtures.provenance().copy(snapshotDate = value)),
        "MALFORMED_SNAPSHOT_DATE"
      )
    }
  }

  test("provenance rejects a malformed checksum") {
    assertCode(
      Validators.provenance(TestFixtures.provenance().copy(checksum = Some("sha256:abc"))),
      "MALFORMED_CHECKSUM"
    )
    assertEquals(
      Validators.provenance(TestFixtures.provenance().copy(checksum = None)),
      Validators.ok
    )
    assertEquals(
      Validators.provenance(TestFixtures.provenance().copy(checksum = Some("0" * 64))),
      Validators.ok
    )
  }

  test("schema version must be present and supported") {
    assertEquals(Validators.schemaVersion("v", SchemaVersion.V1_0_0), Validators.ok)
    assertCode(Validators.schemaVersion("v", null), "MISSING_FIELD")
  }

  test("a configuration schema version is not a record schema version") {
    assertCode(Validators.schemaVersion("v", SchemaVersion.V1_1_0), "UNSUPPORTED_SCHEMA_VERSION")
  }

  test("a stable id must have the documented shape") {
    assertEquals(Validators.stableId("id", TestFixtures.id('a')), Validators.ok)
    assertCode(Validators.stableId("id", "sch1:abc"), "MALFORMED_STABLE_ID")
    assertCode(Validators.stableId("id", "not-an-id"), "MALFORMED_STABLE_ID")
  }

  test("an undirected pair must be canonical") {
    assertEquals(
      Validators.canonicalPair("p", TestFixtures.id('a'), TestFixtures.id('b')),
      Validators.ok
    )
    assertCode(
      Validators.canonicalPair("p", TestFixtures.id('b'), TestFixtures.id('a')),
      "NON_CANONICAL_PAIR_ORDER"
    )
  }

  test("every fixture record is valid") {
    val results: Vector[Validators.Result] = Vector(
      Validators.provenance(TestFixtures.provenance()),
      Validators.workRecord(TestFixtures.workRecord),
      Validators.authorMention(TestFixtures.authorMention('m', TestFixtures.id('1'), 0, "Ada")),
      Validators.canonicalResearcher(TestFixtures.canonicalResearcher),
      Validators.authorshipRecord(TestFixtures.authorship),
      Validators.publicationTeam(TestFixtures.publicationTeam),
      Validators.coauthorPairCandidate(TestFixtures.coauthorPairCandidate),
      Validators.coauthorEdge(TestFixtures.coauthorEdge),
      Validators.researcherMetrics(TestFixtures.researcherMetrics),
      Validators.venue(TestFixtures.venue),
      Validators.institution(TestFixtures.institution),
      Validators.topic(TestFixtures.topic),
      Validators.matchDecision(TestFixtures.matchDecision),
      Validators.graphNode(TestFixtures.graphNode),
      Validators.graphEdge(TestFixtures.graphEdge),
      Validators.evidenceItem(TestFixtures.evidenceItem),
      Validators.evidenceBundle(TestFixtures.evidenceBundle),
      Validators.queryPlan(TestFixtures.queryPlan),
      Validators.answerClaim(TestFixtures.answerClaim),
      Validators.answerResponse(TestFixtures.answerResponse)
    )
    results.foreach { result =>
      assertEquals(result, Validators.ok, "a fixture record failed validation: " + result)
    }
  }

  test("workRecord rejects a null provenance and a mismatched author work id") {
    assertCode(
      Validators.workRecord(TestFixtures.workRecord.copy(provenance = null)),
      "MISSING_FIELD"
    )
    val mismatch = TestFixtures.workRecord
      .copy(authors = Vector(TestFixtures.authorMention('m', TestFixtures.id('9'), 0, "Ada")))
    assertCode(Validators.workRecord(mismatch), "INCONSISTENT_VALUE")
  }

  test("coauthorEdge rejects a non-canonical pair, a bad edge id and an inverted window") {
    assertCode(
      Validators.coauthorEdge(
        TestFixtures.coauthorEdge
          .copy(researcherA = TestFixtures.id('b'), researcherB = TestFixtures.id('a'))
      ),
      "NON_CANONICAL_PAIR_ORDER"
    )
    assertCode(
      Validators.coauthorEdge(TestFixtures.coauthorEdge.copy(edgeId = "edge-1")),
      "MALFORMED_STABLE_ID"
    )
    assertCode(
      Validators.coauthorEdge(
        TestFixtures.coauthorEdge.copy(firstCollaborationYear = 2026, lastCollaborationYear = 2015)
      ),
      "INVALID_TIME_WINDOW"
    )
  }

  test("coauthorEdge rejects unsorted representative work ids") {
    val unsorted = TestFixtures.coauthorEdge.copy(
      representativeWorkIds = Vector(TestFixtures.id('x'), TestFixtures.id('w'))
    )
    assertCode(Validators.coauthorEdge(unsorted), "NON_CANONICAL_SEQUENCE")
  }

  test("graphEdge rejects a reversed undirected endpoint pair") {
    val reversed =
      TestFixtures.graphEdge.copy(fromId = TestFixtures.id('b'), toId = TestFixtures.id('a'))
    assertCode(Validators.graphEdge(reversed), "NON_CANONICAL_PAIR_ORDER")
    val directed = reversed.copy(edgeType = GraphEdgeType.DerivedFrom)
    assertEquals(Validators.graphEdge(directed), Validators.ok)
  }

  test("matchDecision rejects a confidence outside the unit interval") {
    assertCode(
      Validators.matchDecision(TestFixtures.matchDecision.copy(confidence = 1.5)),
      "NUMBER_OUT_OF_RANGE"
    )
    assertCode(
      Validators.matchDecision(TestFixtures.matchDecision.copy(confidence = Double.NaN)),
      "NON_FINITE_NUMBER"
    )
  }

  test("matchDecision requires features") {
    assertCode(
      Validators.matchDecision(TestFixtures.matchDecision.copy(features = Map.empty)),
      "EMPTY_COLLECTION"
    )
    assertCode(
      Validators.matchDecision(
        TestFixtures.matchDecision.copy(features = Map("f" -> Double.NaN))
      ),
      "NON_FINITE_NUMBER"
    )
  }

  test("featureMap reports the first invalid feature in a stable, documented key order") {
    // Documented order: a null key first, then ascending String.compareTo. Four invalid features
    // make the reported key depend entirely on that order, so an unordered Map iteration would
    // show up as more than one distinct rendering across repeated runs.
    val invalid: Map[String, Double] = Map(
      "zeta-last" -> Double.NaN,
      "alpha-first" -> Double.NaN,
      "mike-middle" -> Double.PositiveInfinity,
      "bravo-second" -> Double.NaN
    )
    val renderings = Vector.fill(50)(
      render(Validators.matchDecision(TestFixtures.matchDecision.copy(features = invalid)))
    )
    assertEquals(renderings.distinct.size, 1, "feature validation must be deterministic")
    assert(
      renderings.head.contains("matchDecision.features.alpha-first"),
      "expected the lexicographically first invalid key, got " + renderings.head
    )
    assert(!renderings.head.contains("zeta-last"))

    // A blank key sorts before any letter, and a null key sorts before everything.
    assertCode(
      Validators.matchDecision(
        TestFixtures.matchDecision.copy(features = Map("alpha-first" -> Double.NaN, "   " -> 0.5))
      ),
      "BLANK_FIELD"
    )
    val withNullKey: Map[String, Double] =
      Map(null.asInstanceOf[String] -> Double.NaN, "alpha-first" -> Double.NaN)
    assertCode(
      Validators.matchDecision(TestFixtures.matchDecision.copy(features = withNullKey)),
      "BLANK_FIELD"
    )
  }

  test("researcherMetrics rejects an inverted window and negative counts") {
    assertCode(
      Validators.researcherMetrics(
        TestFixtures.researcherMetrics.copy(windowStartYear = 2026, windowEndYear = 2015)
      ),
      "INVALID_TIME_WINDOW"
    )
    assertCode(
      Validators.researcherMetrics(TestFixtures.researcherMetrics.copy(publicationCount = -1L)),
      "NEGATIVE_VALUE"
    )
  }

  test("publicationTeam rejects a declared size that disagrees with its members") {
    assertCode(
      Validators.publicationTeam(TestFixtures.publicationTeam.copy(teamSize = 2)),
      "INCONSISTENT_COUNT"
    )
  }
}
