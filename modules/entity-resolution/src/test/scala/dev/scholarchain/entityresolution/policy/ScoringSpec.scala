package dev.scholarchain.entityresolution.policy

import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.features.FeatureValue
import dev.scholarchain.entityresolution.features.FeatureVector

/** Behavioural specification for [[MatchPolicy]] and [[Scoring]].
  *
  * Every expected score is a literal that a reader can recompute from the weights and the feature
  * values in the test, so a change to the arithmetic, the rounding step or the availability rule
  * fails a test instead of silently moving the accept boundary.
  */
class ScoringSpec extends munit.FunSuite {

  private val authorWeights: Map[String, Double] = MatchPolicy.V1.authorWeights

  private def measured(name: String, value: Double): FeatureValue =
    FeatureValue(name = name, value = value, available = true)

  private def absent(name: String): FeatureValue =
    FeatureValue(name = name, value = 0.0, available = false)

  private def vector(values: Vector[FeatureValue]): FeatureVector =
    FeatureVector(values)

  // ---------------------------------------------------------------------------
  // Availability
  // ---------------------------------------------------------------------------

  test("an unavailable feature is absent evidence, not a measured zero") {
    val withCitation = vector(
      Vector(
        measured(FeatureNames.IdentifierAgreement, 0.0),
        measured(FeatureNames.NameSimilarity, 1.0),
        absent(FeatureNames.CitationNeighbourhood),
        measured(FeatureNames.SourceReliability, 0.85)
      )
    )
    val withoutCitation = vector(
      Vector(
        measured(FeatureNames.IdentifierAgreement, 0.0),
        measured(FeatureNames.NameSimilarity, 1.0),
        measured(FeatureNames.SourceReliability, 0.85)
      )
    )
    val scoredWith = Scoring.score(withCitation, authorWeights)
    val scoredWithout = Scoring.score(withoutCitation, authorWeights)

    assertEquals(scoredWith.score, scoredWithout.score)
    assertEquals(scoredWith.usedWeight, scoredWithout.usedWeight)
    assertEquals(scoredWith.score, 0.408824)
    assert(!scoredWith.availableFeatures.contains(FeatureNames.CitationNeighbourhood))
  }

  test("a measured zero counts against the pair while an absent feature does not") {
    val measuredZero = Scoring.score(
      vector(
        Vector(
          measured(FeatureNames.IdentifierAgreement, 0.0),
          measured(FeatureNames.NameSimilarity, 1.0)
        )
      ),
      authorWeights
    )
    val absentIdentifier = Scoring.score(
      vector(
        Vector(
          absent(FeatureNames.IdentifierAgreement),
          measured(FeatureNames.NameSimilarity, 1.0)
        )
      ),
      authorWeights
    )

    assertEquals(measuredZero.usedWeight, 0.5)
    assertEquals(measuredZero.score, 0.4)
    assertEquals(absentIdentifier.usedWeight, 0.2)
    assertEquals(absentIdentifier.score, 1.0)
  }

  test("no weighted evidence scores zero and stays unresolved") {
    val result = Scoring.score(
      vector(
        Vector(
          absent(FeatureNames.NameSimilarity),
          absent(FeatureNames.CitationNeighbourhood)
        )
      ),
      authorWeights
    )

    assertEquals(result.score, 0.0)
    assertEquals(result.band, ScoreBand.Unresolved: ScoreBand)
    assertEquals(result.usedWeight, 0.0)
    assertEquals(result.availableFeatures, Vector.empty[String])
  }

  test("a null vector or null weights score no evidence instead of raising") {
    assertEquals(Scoring.score(null, authorWeights).usedWeight, 0.0)
    assertEquals(Scoring.score(vector(Vector.empty[FeatureValue]), null).score, 0.0)
  }

  test("feature names are reported in the core validator's order") {
    val result = Scoring.score(
      vector(
        Vector(
          measured(FeatureNames.SourceReliability, 0.9),
          measured(FeatureNames.NameSimilarity, 1.0),
          measured(FeatureNames.IdentifierAgreement, 1.0)
        )
      ),
      authorWeights
    )

    assertEquals(
      result.availableFeatures,
      Vector("identifier-agreement", "name-similarity", "source-reliability")
    )
    assert(Scoring.compareFeatureKeys(null, "a") < 0)
    assert(Scoring.compareFeatureKeys("a", null) > 0)
    assertEquals(Scoring.compareFeatureKeys(null, null), 0)
    assertEquals(Scoring.compareFeatureKeys("a", "a"), 0)
  }

  test("scoring is deterministic") {
    val input = vector(
      Vector(
        measured(FeatureNames.NameSimilarity, 0.75),
        measured(FeatureNames.YearProximity, 0.5),
        measured(FeatureNames.SourceReliability, 0.85)
      )
    )

    assertEquals(Scoring.score(input, authorWeights), Scoring.score(input, authorWeights))
  }

  // ---------------------------------------------------------------------------
  // Bands
  // ---------------------------------------------------------------------------

  test("the accepted band starts exactly at the accept threshold") {
    assertEquals(Scoring.bandOf(MatchPolicy.V1, 0.86), ScoreBand.Accepted: ScoreBand)
    assertEquals(Scoring.bandOf(MatchPolicy.V1, 0.859999), ScoreBand.Unresolved: ScoreBand)
  }

  test("the unresolved band includes the reject threshold and excludes the accept threshold") {
    assertEquals(Scoring.bandOf(MatchPolicy.V1, 0.45), ScoreBand.Unresolved: ScoreBand)
    assertEquals(Scoring.bandOf(MatchPolicy.V1, 0.449999), ScoreBand.Rejected: ScoreBand)
    assert(MatchPolicy.isInUnresolvedBand(MatchPolicy.V1, 0.45))
    assert(MatchPolicy.isInUnresolvedBand(MatchPolicy.V1, 0.859999))
    assert(!MatchPolicy.isInUnresolvedBand(MatchPolicy.V1, 0.86))
    assert(!MatchPolicy.isInUnresolvedBand(MatchPolicy.V1, 0.449999))
  }

  test("a null policy has no band and no grid") {
    assertEquals(Scoring.bandOf(null, 0.99), ScoreBand.Unresolved: ScoreBand)
    assertEquals(
      Scoring.sensitivityGrid(null, Vector(0.8), Vector(0.4)),
      Vector.empty[(Double, Double)]
    )
  }

  // ---------------------------------------------------------------------------
  // Policy invariants
  // ---------------------------------------------------------------------------

  test("the published work weights total exactly one") {
    assertEqualsDouble(MatchPolicy.weightTotal(MatchPolicy.V1.workWeights), 1.0, 1e-9)
  }

  test("the published V1 author weight table totals 0.90 and validate reports it") {
    assertEqualsDouble(MatchPolicy.weightTotal(MatchPolicy.V1.authorWeights), 0.9, 1e-9)
    MatchPolicy.validate(MatchPolicy.V1) match {
      case Right(_) =>
        fail("the published author weights total 0.90, so validate must report a weight-sum error")
      case Left(message) =>
        assert(message.contains("weights.author must sum to 1.0"), message)
    }
  }

  test("validate rejects a work weight table that sums to 0.99") {
    val policy = MatchPolicy.V1.copy(
      workWeights = MatchPolicy.V1.workWeights.updated(FeatureNames.TitleSimilarity, 0.44)
    )
    MatchPolicy.validate(policy) match {
      case Right(_) => fail("a weight total of 0.99 must be rejected")
      case Left(message) =>
        assert(message.contains("weights.work must sum to 1.0"), message)
    }
  }

  test("validate rejects a negative weight") {
    val policy = MatchPolicy.V1.copy(
      authorWeights = MatchPolicy.V1.authorWeights.updated(FeatureNames.IdentifierAgreement, -0.30)
    )
    MatchPolicy.validate(policy) match {
      case Right(_) => fail("a negative weight must be rejected")
      case Left(message) =>
        assert(message.contains("finite, non-negative"), message)
    }
  }

  test("validate rejects a blank policy version") {
    MatchPolicy.validate(MatchPolicy.V1.copy(policyVersion = "   ")) match {
      case Right(_) => fail("a blank policy version must be rejected")
      case Left(message) => assert(message.contains("policyVersion"), message)
    }
  }

  test("validate rejects an accept threshold that is not above the reject threshold") {
    val policy = MatchPolicy.V1.copy(acceptThreshold = 0.45, rejectThreshold = 0.45)
    MatchPolicy.validate(policy) match {
      case Right(_) => fail("accept <= reject must be rejected")
      case Left(message) => assert(message.contains("must be greater than"), message)
    }
  }

  test("validate rejects thresholds, the name floor and counts outside their domains") {
    val cases = Vector(
      MatchPolicy.V1.copy(acceptThreshold = 1.5),
      MatchPolicy.V1.copy(rejectThreshold = -0.1),
      MatchPolicy.V1.copy(nameFloor = 1.5),
      MatchPolicy.V1.copy(commonNameFrequency = 0),
      MatchPolicy.V1.copy(maxAdjudicationsPerRun = -1)
    )
    var index = 0
    while (index < cases.size) {
      assert(MatchPolicy.validate(cases(index)).isLeft, "case " + index + " must be rejected")
      index += 1
    }
  }

  test("validate rejects a null policy instead of raising") {
    assert(MatchPolicy.validate(null).isLeft)
  }

  test("weightsFor returns the table for the kind and nothing for an unknown kind") {
    assertEquals(MatchPolicy.weightsFor(MatchPolicy.V1, MatchEntityKind.Author), authorWeights)
    assertEquals(
      MatchPolicy.weightsFor(MatchPolicy.V1, MatchEntityKind.Work),
      MatchPolicy.V1.workWeights
    )
    assertEquals(MatchPolicy.weightsFor(null, MatchEntityKind.Author), Map.empty[String, Double])
    assertEquals(MatchPolicy.weightsFor(MatchPolicy.V1, null), Map.empty[String, Double])
  }

  test("the published vocabularies are stable") {
    assertEquals(
      MatchEntityKind.values.map(kind => kind.code),
      Vector("author", "work")
    )
    assertEquals(
      ScoreBand.values.map(band => band.code),
      Vector("accepted", "rejected", "unresolved")
    )
    assertEquals(
      MatchPath.values.map(path => path.code),
      Vector("exact-id", "deterministic-bibliographic", "probabilistic", "llm-adjudicated")
    )
    assertEquals(
      MatchEntityKind.fromCode("work"),
      Some(MatchEntityKind.Work): Option[MatchEntityKind]
    )
    assertEquals(MatchPath.fromCode("exact-id"), Some(MatchPath.ExactId): Option[MatchPath])
    assertEquals(ScoreBand.fromCode("rejected"), Some(ScoreBand.Rejected): Option[ScoreBand])
    assertEquals(MatchEntityKind.fromCode("unknown"), None: Option[MatchEntityKind])
    assertEquals(MatchPath.fromCode(null), None: Option[MatchPath])
  }

  // ---------------------------------------------------------------------------
  // Sensitivity grid
  // ---------------------------------------------------------------------------

  test("the sensitivity grid keeps accepted bands and sorts them deterministically") {
    val grid = Scoring.sensitivityGrid(
      MatchPolicy.V1,
      Vector(0.9, 0.8),
      Vector(0.5, 0.4)
    )

    assertEquals(
      grid,
      Vector((0.8, 0.4), (0.8, 0.5), (0.9, 0.4), (0.9, 0.5))
    )
  }

  test("the sensitivity grid drops empty bands and non-finite or out-of-range edges") {
    val grid = Scoring.sensitivityGrid(
      MatchPolicy.V1,
      Vector(0.4, 1.2, Double.NaN, 0.8),
      Vector(0.4, 0.5, Double.PositiveInfinity)
    )

    assertEquals(grid, Vector((0.8, 0.4), (0.8, 0.5)))
  }
}
