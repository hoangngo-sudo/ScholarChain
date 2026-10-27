package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes

class CrossrefNormalizerSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance()

  private def code(json: String): String =
    CrossrefNormalizer.normalize(json, provenance).left.toOption.map(_.code).getOrElse("NO-REJECT")

  test("normalises a list envelope into one work") {
    val result = CrossrefNormalizer.normalize(TestFixtures.CrossrefEnvelope, provenance)
    assert(result.isRight, result.toString)
    val works = result.toOption.get
    assertEquals(works.size, 1)
    val work = works.head
    assertEquals(work.work.source, SourceType.Crossref)
    assertEquals(work.work.doi, Some("10.1016/s0021-9258(19)52451-6"))
    assertEquals(work.work.sourceRecordId, "10.1016/s0021-9258(19)52451-6")
    assertEquals(work.work.year, Some(1951))
    assertEquals(work.authorMentions.size, 4)
    assertEquals(work.authorMentions.head.displayName, "OliverH. Lowry")
    assertEquals(work.authorMentions.map(_.position), Vector(0, 1, 2, 3))
    assert(work.work.venueId.isDefined)
    assert(StableId.isValid(work.work.workId))
    assertEquals(work.work.provenance.sourceRecordId, "10.1016/s0021-9258(19)52451-6")
  }

  test("normalises a bare work object") {
    val bare =
      """{"DOI":"10.5555/abc","title":["Bare Work"],"type":"journal-article",
        |"issued":{"date-parts":[[2020]]},"author":[{"given":"A","family":"B"}]}""".stripMargin
    val works = CrossrefNormalizer.normalize(bare, provenance).toOption.get
    assertEquals(works.size, 1)
    assertEquals(works.head.work.doi, Some("10.5555/abc"))
    assertEquals(works.head.work.year, Some(2020))
  }

  test("normalises a DOI supplied as a resolver URL") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "\"DOI\":\"10.1016\\/s0021-9258(19)52451-6\"",
      "\"DOI\":\"https://doi.org/10.1016/S0021-9258(19)52451-6\""
    )
    val works = CrossrefNormalizer.normalize(json, provenance).toOption.get
    assertEquals(works.head.work.doi, Some("10.1016/s0021-9258(19)52451-6"))
  }

  test("rejects a missing DOI") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "\"DOI\":\"10.1016\\/s0021-9258(19)52451-6\",",
      ""
    )
    assertEquals(code(json), ReasonCodes.CrossrefMissingDoi)
  }

  test("rejects a malformed DOI") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "10.1016\\/s0021-9258(19)52451-6",
      "not-a-doi"
    )
    assertEquals(code(json), ReasonCodes.CrossrefMalformedDoi)
  }

  test("rejects a missing title") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "\"title\":[\"PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT\"],",
      ""
    )
    assertEquals(code(json), ReasonCodes.CrossrefMissingTitle)
  }

  test("rejects an empty author list") {
    val json = TestFixtures.CrossrefEnvelope
      .replace(
        """{"given":"OliverH.","family":"Lowry","sequence":"first","affiliation":[]},
          |{"given":"NiraJ.","family":"Rosebrough","sequence":"additional","affiliation":[]},
          |{"given":"A. Lewis","family":"Farr","sequence":"additional","affiliation":[]},
          |{"given":"RoseJ.","family":"Randall","sequence":"additional","affiliation":[]}""".stripMargin,
        ""
      )
    assertEquals(code(json), ReasonCodes.CrossrefNoAuthors)
  }

  test("rejects a malformed year") {
    val json = TestFixtures.CrossrefEnvelope.replace("[[1951,11]]", "[[\"abcd\"]]")
    assertEquals(code(json), ReasonCodes.CrossrefMalformedYear)
  }

  test("rejects an unsupported work type") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "\"type\":\"journal-article\"",
      "\"type\":\"peer-review\""
    )
    assertEquals(code(json), ReasonCodes.CrossrefUnsupportedType)
  }

  test("rejects an empty envelope") {
    val json = """{"status":"ok","message":{"items":[]}}"""
    assertEquals(code(json), ReasonCodes.CrossrefEmptyDocument)
  }

  test("rejects malformed JSON") {
    assertEquals(code("{not json"), ReasonCodes.CrossrefMalformedJson)
  }

  test("exposes items so a job can reject per item") {
    val items = CrossrefNormalizer.items(TestFixtures.CrossrefEnvelope).toOption.get
    assertEquals(items.size, 1)
    assert(CrossrefNormalizer.normalizeValue(items.head, provenance).isRight)
  }

  test("preserves an author ORCID and rejects a malformed one") {
    val withOrcid = TestFixtures.CrossrefEnvelope.replace(
      "\"given\":\"OliverH.\",\"family\":\"Lowry\"",
      "\"given\":\"OliverH.\",\"family\":\"Lowry\",\"ORCID\":\"https://orcid.org/0000-0002-6814-660X\""
    )
    val works = CrossrefNormalizer.normalize(withOrcid, provenance).toOption.get
    assertEquals(works.head.authorMentions.head.orcid, Some("0000-0002-6814-660X"))

    val invalid = TestFixtures.CrossrefEnvelope.replace(
      "\"given\":\"OliverH.\",\"family\":\"Lowry\"",
      "\"given\":\"OliverH.\",\"family\":\"Lowry\",\"ORCID\":\"0000-0002-6814-660x\""
    )
    assertEquals(code(invalid), ReasonCodes.CrossrefMalformedOrcid)
  }

  test("normalises Unicode author names deterministically") {
    val json =
      TestFixtures.CrossrefEnvelope.replace("\"family\":\"Lowry\"", "\"family\":\"Álvarez\"")
    val works = CrossrefNormalizer.normalize(json, provenance).toOption.get
    assertEquals(works.head.authorMentions.head.normalizedName, "oliverh alvarez")
  }

  test("maps author affiliations to core institutions without inventing a ROR") {
    val json = TestFixtures.CrossrefEnvelope.replace(
      "\"given\":\"OliverH.\",\"family\":\"Lowry\",\"sequence\":\"first\",\"affiliation\":[]",
      "\"given\":\"OliverH.\",\"family\":\"Lowry\",\"sequence\":\"first\",\"affiliation\":[" +
        "{\"name\":\"Example University\"},{\"name\":\"Example  University\"}," +
        "{\"name\":\"Second Institute\"}]"
    )
    val work = CrossrefNormalizer.normalize(json, provenance).toOption.get.head

    // Two distinct institutions: the two spellings collapse because the normalised name is the
    // whole identity Crossref supplies. Order is first appearance.
    assertEquals(work.institutions.size, 2)
    assertEquals(
      work.institutions.map(_.name),
      Vector("Example University", "Second Institute")
    )
    assertEquals(
      work.institutions.map(_.normalizedName),
      Vector("example university", "second institute")
    )
    assertEquals(
      work.institutions.map(_.institutionId),
      Vector(
        StableId.of("institution", Vector("crossref-name", "example university")),
        StableId.of("institution", Vector("crossref-name", "second institute"))
      )
    )
    work.institutions.foreach { institution =>
      assert(StableId.isValid(institution.institutionId), institution.institutionId)
      assertEquals(institution.rorId, None)
      assertEquals(institution.countryCode, None)
      assertEquals(institution.provenance.sourceRecordId, "10.1016/s0021-9258(19)52451-6")
    }

    assertEquals(
      work.authorMentions.head.affiliationInstitutionIds,
      work.institutions.map(_.institutionId)
    )
    assertEquals(
      work.sourceAuthors.head.affiliationInstitutionIds,
      work.institutions.map(_.institutionId)
    )
    // The other three authors declare no affiliation.
    assertEquals(
      work.authorMentions.drop(1).map(_.affiliationInstitutionIds),
      Vector(Vector.empty, Vector.empty, Vector.empty)
    )
    assertEquals(work.topics, Vector.empty[dev.scholarchain.core.domain.Topic])
  }
}
