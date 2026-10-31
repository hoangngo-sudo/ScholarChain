package dev.scholarchain.entityresolution.features

import dev.scholarchain.core.domain.SourceType

/** Behavioural specification for [[WorkFeatures]] and the work half of [[FeatureModel]].
  *
  * Expected values are literals so a rule, rounding or availability change fails a test. Every case
  * also checks symmetry, because a work feature may not depend on argument order.
  */
class WorkFeaturesSpec extends munit.FunSuite {

  private def work(
      title: String,
      year: Option[Int] = None,
      venue: Option[String] = None,
      doi: Option[String] = None,
      arxiv: Option[String] = None,
      openalex: Option[String] = None,
      authors: Vector[String] = Vector.empty[String],
      source: SourceType = SourceType.Crossref
  ): WorkProfile =
    WorkProfile.of(
      workId = "work:" + title,
      title = title,
      year = year,
      venue = venue,
      doi = doi,
      arxivId = arxiv,
      openalexWorkId = openalex,
      authorNames = authors,
      source = source
    )

  private def assertSymmetric(left: WorkProfile, right: WorkProfile): Unit = {
    val forward = WorkFeatures.features(left, right)
    val backward = WorkFeatures.features(right, left)
    assert(
      forward.sameAs(backward),
      "feature vector is not symmetric: " + forward.toString + " vs " + backward.toString
    )
  }

  test("the fixed order matches the published work feature names") {
    assertEquals(
      FeatureNames.WorkFixedOrder,
      Vector(
        "title-similarity",
        "work-year-proximity",
        "author-overlap",
        "work-identifier-agreement",
        "work-venue-compatibility",
        "work-source-reliability"
      )
    )
  }

  test("identical titles reach full title similarity") {
    val left = work("Graph Neural Networks")
    val right = work("graph neural networks")
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.TitleSimilarity))
    assertEquals(vector(FeatureNames.TitleSimilarity), 1.0)
    assertEquals(vector.names, FeatureNames.WorkFixedOrder)
    assertSymmetric(left, right)
  }

  test("a title prefix earns the 0.05 bonus") {
    val left = work("Graph Neural Networks")
    val right = work("Graph Neural Networks for Chemistry")
    // 3 shared of 5 union = 0.6, plus the 0.05 prefix bonus.
    assertEquals(
      WorkFeatures.features(left, right)(FeatureNames.TitleSimilarity),
      0.65
    )
    assertSymmetric(left, right)
  }

  test("year proximity is 1 for a zero delta and 0.2 for four years") {
    val same = WorkFeatures.features(
      work("A Study", year = Some(2020)),
      work("A Study", year = Some(2020))
    )
    assertEquals(same(FeatureNames.WorkYearProximity), 1.0)

    val fourYears = WorkFeatures.features(
      work("A Study", year = Some(2020)),
      work("A Study", year = Some(2024))
    )
    assertEquals(fourYears(FeatureNames.WorkYearProximity), 0.2)

    val absent = WorkFeatures.features(
      work("A Study", year = Some(2020)),
      work("A Study")
    )
    assert(!absent.isAvailable(FeatureNames.WorkYearProximity))
    assertEquals(absent(FeatureNames.WorkYearProximity), 0.0)
  }

  test("author overlap is the Jaccard ratio of the normalised author-name sets") {
    val subset = WorkFeatures.features(
      work("A Study", authors = Vector("Eve Jensen")),
      work("A Study", authors = Vector("Eve Jensen", "Adam Smith"))
    )
    assert(subset.isAvailable(FeatureNames.AuthorOverlap))
    assertEquals(subset(FeatureNames.AuthorOverlap), 0.5)

    val identical = WorkFeatures.features(
      work("A Study", authors = Vector("Eve Jensen", "Adam  Smith")),
      work("A Study", authors = Vector("adam smith", "eve jensen"))
    )
    assertEquals(identical(FeatureNames.AuthorOverlap), 1.0)

    val absent = WorkFeatures.features(work("A Study"), work("A Study"))
    assert(!absent.isAvailable(FeatureNames.AuthorOverlap))
  }

  test("a shared DOI is work identifier agreement") {
    val left = work("A Study", doi = Some("10.1000/XYZ"))
    val right = work("A Study", doi = Some("https://doi.org/10.1000/xyz"))
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 1.0)
    assertSymmetric(left, right)
  }

  test("a shared arXiv id is work identifier agreement") {
    val left = work("A Study", arxiv = Some("arXiv:2101.00001"))
    val right = work("A Study", arxiv = Some("2101.00001"))
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 1.0)
    assertSymmetric(left, right)
  }

  test("a shared OpenAlex work id is work identifier agreement") {
    val left = work("A Study", openalex = Some("W123456789"))
    val right = work("A Study", openalex = Some("https://openalex.org/W123456789"))
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 1.0)
    assertSymmetric(left, right)
  }

  test("different DOIs are a disagreement, not an absent identifier") {
    val left = work("A Study", doi = Some("10.1000/abc"))
    val right = work("A Study", doi = Some("10.1000/def"))
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 0.0)
    assertSymmetric(left, right)
  }

  test("cross-scheme identifiers are not agreement") {
    val left = work("A Study", doi = Some("10.1000/abc"))
    val right = work("A Study", arxiv = Some("2101.00001"))
    val vector = WorkFeatures.features(left, right)
    assert(vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 0.0)
    assertSymmetric(left, right)
  }

  test("work identifier agreement is unavailable when neither work carries an identifier") {
    val vector = WorkFeatures.features(work("A Study"), work("A Study"))
    assert(!vector.isAvailable(FeatureNames.WorkIdentifierAgreement))
    assertEquals(vector(FeatureNames.WorkIdentifierAgreement), 0.0)
  }

  test("venue compatibility distinguishes equal, different and absent venues") {
    val equal = WorkFeatures.features(
      work("A Study", venue = Some("NeurIPS")),
      work("A Study", venue = Some("neurips"))
    )
    assert(equal.isAvailable(FeatureNames.WorkVenueCompatibility))
    assertEquals(equal(FeatureNames.WorkVenueCompatibility), 1.0)

    val different = WorkFeatures.features(
      work("A Study", venue = Some("NeurIPS")),
      work("A Study", venue = Some("ICML"))
    )
    assert(different.isAvailable(FeatureNames.WorkVenueCompatibility))
    assertEquals(different(FeatureNames.WorkVenueCompatibility), 0.0)

    val absent = WorkFeatures.features(
      work("A Study", venue = Some("NeurIPS")),
      work("A Study")
    )
    assert(!absent.isAvailable(FeatureNames.WorkVenueCompatibility))
  }

  test("work source reliability is the rounded mean and is always available") {
    val vector = WorkFeatures.features(
      work("A Study", source = SourceType.Orcid),
      work("A Study", source = SourceType.Crossref)
    )
    assert(vector.isAvailable(FeatureNames.WorkSourceReliability))
    assertEquals(vector(FeatureNames.WorkSourceReliability), 0.925)
  }

  test("features are symmetric for every evidence combination") {
    val works = Vector(
      work("Graph Neural Networks"),
      work("Graph Neural Networks", year = Some(2020), authors = Vector("Eve Jensen")),
      work(
        "Graph Neural Networks for Chemistry",
        year = Some(2024),
        venue = Some("NeurIPS"),
        doi = Some("10.1000/abc"),
        authors = Vector("Eve Jensen", "Adam Smith"),
        source = SourceType.OpenAlex
      ),
      work(
        "A Different Title",
        year = Some(2021),
        venue = Some("ICML"),
        arxiv = Some("2101.00001"),
        openalex = Some("W123456789"),
        authors = Vector("Bob Jones"),
        source = SourceType.OpenCitations
      )
    )
    var leftIndex = 0
    while (leftIndex < works.length) {
      var rightIndex = 0
      while (rightIndex < works.length) {
        assertSymmetric(works(leftIndex), works(rightIndex))
        rightIndex += 1
      }
      leftIndex += 1
    }
  }

  test("features are deterministic") {
    val left = work("Graph Neural Networks", year = Some(2020), authors = Vector("Eve Jensen"))
    val right = work("Graph Neural Network", year = Some(2022), authors = Vector("E. Jensen"))
    val first = WorkFeatures.features(left, right)
    val second = WorkFeatures.features(left, right)
    assert(first.sameAs(second))
    assertEquals(first, second)
  }
}
