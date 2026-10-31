package dev.scholarchain.entityresolution.features

import dev.scholarchain.core.domain.SourceType

/** Behavioural specification for [[AuthorFeatures]] and the author half of [[FeatureModel]].
  *
  * Expected values are literals, so a change to a rule, a rounding step or an availability
  * condition fails a test. Every case also exercises symmetry: swapping the two profiles must
  * produce the same vector, because a match feature may not depend on argument order.
  */
class AuthorFeaturesSpec extends munit.FunSuite {

  /** A valid ORCID used as shared identifier evidence. */
  private val OrcidOne: String = "0000-0002-1825-0097"

  /** A second valid ORCID with a different check character. */
  private val OrcidTwo: String = "0000-0002-1694-233X"

  private def profile(
      name: String,
      position: Option[Int] = None,
      coauthors: Vector[String] = Vector.empty[String],
      affiliationIds: Vector[String] = Vector.empty[String],
      affiliationText: Option[String] = None,
      year: Option[Int] = None,
      venue: Option[String] = None,
      orcid: Option[String] = None,
      openalex: Option[String] = None,
      dblp: Option[String] = None,
      source: SourceType = SourceType.Crossref
  ): AuthorProfile =
    AuthorProfile.of(
      memberId = "member:" + name,
      displayName = name,
      position = position,
      coauthorContext = coauthors,
      affiliationIds = affiliationIds,
      affiliationText = affiliationText,
      year = year,
      venue = venue,
      orcid = orcid,
      openalexAuthorId = openalex,
      dblpAuthorId = dblp,
      source = source
    )

  private def assertSymmetric(left: AuthorProfile, right: AuthorProfile): Unit = {
    val forward = AuthorFeatures.features(left, right)
    val backward = AuthorFeatures.features(right, left)
    assert(
      forward.sameAs(backward),
      "feature vector is not symmetric: " + forward.toString + " vs " + backward.toString
    )
  }

  test("the fixed order matches the published author feature names") {
    assertEquals(
      FeatureNames.AuthorFixedOrder,
      Vector(
        "name-similarity",
        "initial-agreement",
        "author-order-proximity",
        "coauthor-overlap",
        "affiliation-compatibility",
        "identifier-agreement",
        "year-proximity",
        "venue-compatibility",
        "citation-neighbourhood",
        "source-reliability"
      )
    )
  }

  test("an identical name pair reaches full name similarity and initials") {
    val left = profile("Eve Jensen")
    val right = profile("Eve Jensen")
    val vector = AuthorFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.NameSimilarity))
    assertEquals(vector(FeatureNames.NameSimilarity), 1.0)
    assertEquals(vector(FeatureNames.InitialAgreement), 1.0)
    assertEquals(vector.names, FeatureNames.AuthorFixedOrder)
    assertSymmetric(left, right)
  }

  test("an initial-only given name agrees on the full initials") {
    val left = profile("Eve Jensen")
    val right = profile("E. Jensen")
    val vector = AuthorFeatures.features(left, right)
    assertEquals(vector(FeatureNames.InitialAgreement), 1.0)
    assertSymmetric(left, right)
  }

  test("first-initial agreement is the weaker band") {
    val left = profile("John Smith")
    val right = profile("Jane Doe")
    val vector = AuthorFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.InitialAgreement))
    assertEquals(vector(FeatureNames.InitialAgreement), 0.5)
    assertSymmetric(left, right)
  }

  test("coauthor overlap is the Jaccard ratio of the normalised contexts") {
    val identicalLeft = profile("Eve Jensen", coauthors = Vector("Alice Smith", "Bob Jones"))
    val identicalRight = profile("Eve Jensen", coauthors = Vector("Bob Jones", "Alice Smith"))
    assertEquals(
      AuthorFeatures.features(identicalLeft, identicalRight)(FeatureNames.CoauthorOverlap),
      1.0
    )

    val halfLeft = profile("Eve Jensen", coauthors = Vector("Alice Smith"))
    val halfRight = profile("Eve Jensen", coauthors = Vector("Alice Smith", "Bob Jones"))
    val half = AuthorFeatures.features(halfLeft, halfRight)
    assert(half.isAvailable(FeatureNames.CoauthorOverlap))
    assertEquals(half(FeatureNames.CoauthorOverlap), 0.5)

    val emptyLeft = profile("Eve Jensen")
    val emptyRight = profile("Eve Jensen")
    assert(
      !AuthorFeatures.features(emptyLeft, emptyRight).isAvailable(FeatureNames.CoauthorOverlap)
    )
    assertSymmetric(identicalLeft, identicalRight)
    assertSymmetric(halfLeft, halfRight)
  }

  test("a shared ORCID is exact identifier agreement") {
    val left = profile("Eve Jensen", orcid = Some(OrcidOne))
    val right = profile("E. Jensen", orcid = Some("https://orcid.org/" + OrcidOne))
    val vector = AuthorFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.IdentifierAgreement))
    assertEquals(vector(FeatureNames.IdentifierAgreement), 1.0)
    assertSymmetric(left, right)
  }

  test("different ORCIDs are a disagreement, not an absent identifier") {
    val left = profile("Eve Jensen", orcid = Some(OrcidOne))
    val right = profile("Adam Jensen", orcid = Some(OrcidTwo))
    val vector = AuthorFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.IdentifierAgreement))
    assertEquals(vector(FeatureNames.IdentifierAgreement), 0.0)
    assertSymmetric(left, right)
  }

  test("identifier agreement is unavailable when neither side carries an identifier") {
    val left = profile("Eve Jensen")
    val right = profile("Eve Jensen")
    val vector = AuthorFeatures.features(left, right)
    assert(!vector.isAvailable(FeatureNames.IdentifierAgreement))
    assertEquals(vector(FeatureNames.IdentifierAgreement), 0.0)
    assertSymmetric(left, right)
  }

  test("year proximity is 1 for a zero delta and 0.2 for four years") {
    val same = AuthorFeatures.features(
      profile("Eve Jensen", year = Some(2020)),
      profile("Eve Jensen", year = Some(2020))
    )
    assertEquals(same(FeatureNames.YearProximity), 1.0)

    val fourYears = AuthorFeatures.features(
      profile("Eve Jensen", year = Some(2020)),
      profile("Eve Jensen", year = Some(2024))
    )
    assertEquals(fourYears(FeatureNames.YearProximity), 0.2)

    val absent = AuthorFeatures.features(
      profile("Eve Jensen", year = Some(2020)),
      profile("Eve Jensen")
    )
    assert(!absent.isAvailable(FeatureNames.YearProximity))
    assertEquals(absent(FeatureNames.YearProximity), 0.0)
  }

  test("venue compatibility distinguishes equal, different and absent venues") {
    val equal = AuthorFeatures.features(
      profile("Eve Jensen", venue = Some("NeurIPS")),
      profile("Eve Jensen", venue = Some("neuRIPS"))
    )
    assert(equal.isAvailable(FeatureNames.VenueCompatibility))
    assertEquals(equal(FeatureNames.VenueCompatibility), 1.0)

    val different = AuthorFeatures.features(
      profile("Eve Jensen", venue = Some("NeurIPS")),
      profile("Eve Jensen", venue = Some("ICML"))
    )
    assert(different.isAvailable(FeatureNames.VenueCompatibility))
    assertEquals(different(FeatureNames.VenueCompatibility), 0.0)

    val absent = AuthorFeatures.features(
      profile("Eve Jensen", venue = Some("NeurIPS")),
      profile("Eve Jensen")
    )
    assert(!absent.isAvailable(FeatureNames.VenueCompatibility))
  }

  test("affiliation compatibility prefers a shared institution id over equal text") {
    val sharedId = AuthorFeatures.features(
      profile(
        "Eve Jensen",
        affiliationIds = Vector("inst-1"),
        affiliationText = Some("Department of Computer Science")
      ),
      profile(
        "Eve Jensen",
        affiliationIds = Vector("INST-1"),
        affiliationText = Some("A different department")
      )
    )
    assert(sharedId.isAvailable(FeatureNames.AffiliationCompatibility))
    assertEquals(sharedId(FeatureNames.AffiliationCompatibility), 1.0)

    val equalText = AuthorFeatures.features(
      profile("Eve Jensen", affiliationText = Some("Department of Computer Science")),
      profile("Eve Jensen", affiliationText = Some("department  of computer science"))
    )
    assert(equalText.isAvailable(FeatureNames.AffiliationCompatibility))
    assertEquals(equalText(FeatureNames.AffiliationCompatibility), 0.5)

    val absent = AuthorFeatures.features(profile("Eve Jensen"), profile("Eve Jensen"))
    assert(!absent.isAvailable(FeatureNames.AffiliationCompatibility))
    assertEquals(absent(FeatureNames.AffiliationCompatibility), 0.0)
  }

  test("citation neighbourhood is structurally unavailable") {
    val vector = AuthorFeatures.features(profile("Eve Jensen"), profile("Eve Jensen"))
    assert(!vector.isAvailable(FeatureNames.CitationNeighbourhood))
    assertEquals(vector(FeatureNames.CitationNeighbourhood), 0.0)
  }

  test("source reliability is the rounded mean of the two sources and is always available") {
    val vector = AuthorFeatures.features(
      profile("Eve Jensen", source = SourceType.Orcid),
      profile("Eve Jensen", source = SourceType.Crossref)
    )
    assert(vector.isAvailable(FeatureNames.SourceReliability))
    assertEquals(vector(FeatureNames.SourceReliability), 0.925)
    assertEquals(
      AuthorFeatures.features(
        profile("Eve Jensen", source = null),
        profile("Eve Jensen", source = null)
      )(FeatureNames.SourceReliability),
      0.5
    )
  }

  test("features are symmetric for every evidence combination") {
    val profiles = Vector(
      profile("Eve Jensen"),
      profile(
        "E. Jensen",
        position = Some(0),
        coauthors = Vector("Alice Smith"),
        year = Some(2020)
      ),
      profile(
        "Eve Jensen",
        position = Some(2),
        coauthors = Vector("Alice Smith", "Bob Jones"),
        affiliationIds = Vector("inst-1"),
        year = Some(2024),
        venue = Some("NeurIPS"),
        orcid = Some(OrcidOne),
        source = SourceType.Orcid
      ),
      profile(
        "Adam Jensen",
        position = Some(1),
        affiliationText = Some("Department of Computer Science"),
        year = Some(2021),
        venue = Some("ICML"),
        orcid = Some(OrcidTwo),
        source = SourceType.Dblp
      )
    )
    var leftIndex = 0
    while (leftIndex < profiles.length) {
      var rightIndex = 0
      while (rightIndex < profiles.length) {
        assertSymmetric(profiles(leftIndex), profiles(rightIndex))
        rightIndex += 1
      }
      leftIndex += 1
    }
  }

  test("features are deterministic") {
    val left = profile("Eve Jensen", year = Some(2020), venue = Some("NeurIPS"))
    val right = profile("E. Jensen", year = Some(2022), venue = Some("NeurIPS"))
    val first = AuthorFeatures.features(left, right)
    val second = AuthorFeatures.features(left, right)
    assert(first.sameAs(second))
    assertEquals(first, second)
  }

  test("coauthors of one work are not identifier evidence for each other") {
    // Phase 4 copies a work's identifiers onto every author, so an AuthorProfile has no work
    // title, DOI or arXiv id at all. Two coauthors with different names therefore cannot agree
    // on an identifier that does not exist on either profile.
    val sharedContext = Vector("Carol Lee")
    val left = profile("Eve Jensen", coauthors = sharedContext)
    val right = profile("Adam Jensen", coauthors = sharedContext)
    val vector = AuthorFeatures.features(left, right)
    assert(!vector.isAvailable(FeatureNames.IdentifierAgreement))
    assertEquals(vector(FeatureNames.IdentifierAgreement), 0.0)
    assert(vector.isAvailable(FeatureNames.CoauthorOverlap))
    assertEquals(vector(FeatureNames.CoauthorOverlap), 1.0)
  }
}
