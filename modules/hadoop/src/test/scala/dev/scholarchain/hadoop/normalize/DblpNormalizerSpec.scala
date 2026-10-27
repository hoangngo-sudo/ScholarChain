package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.NameNormalizer

class DblpNormalizerSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance()

  private def parsed(xml: String) = DblpRecordParser.parse(xml).toOption.get

  test("normalises a valid record into core and hadoop contracts") {
    val result = DblpNormalizer.normalize(parsed(TestFixtures.dblpArticle()), provenance)
    assert(result.isRight, result.toString)
    val normalized = result.toOption.get
    assertEquals(normalized.work.source, SourceType.Dblp)
    assertEquals(normalized.work.sourceRecordId, "journals/synthetic/2021/one")
    assertEquals(normalized.work.year, Some(2021))
    assertEquals(
      normalized.work.normalizedTitle,
      "a title about things"
    )
    assertEquals(normalized.work.authors.size, 2)
    assertEquals(normalized.authorMentions.size, 2)
    assertEquals(normalized.sourceAuthors.size, 2)
    assertEquals(normalized.work.provenance.sourceRecordId, normalized.work.sourceRecordId)
    assert(StableId.isValid(normalized.work.workId))
    assert(normalized.authorMentions.forall(mention => StableId.isValid(mention.authorMentionId)))
  }

  test("extracts a DOI from a resolver ee link and lower-cases it") {
    val result = DblpNormalizer.normalize(parsed(TestFixtures.dblpArticle()), provenance)
    assertEquals(result.toOption.get.work.doi, Some("10.1016/s0021-9258(19)52451-6"))
  }

  test("ignores a non-identifier ee link") {
    val xml = TestFixtures
      .dblpArticle()
      .replace("https://doi.org/10.1016/S0021-9258(19)52451-6", "https://example.invalid/x")
    val result = DblpNormalizer.normalize(parsed(xml), provenance)
    assert(result.isRight, result.toString)
    assertEquals(result.toOption.get.work.doi, None)
  }

  test("extracts an arXiv id from an arxiv.org ee link") {
    val xml = TestFixtures.dblpArticle(extra = "<ee>https://arxiv.org/abs/2101.00001v2</ee>")
    val result = DblpNormalizer.normalize(parsed(xml), provenance)
    assertEquals(result.toOption.get.work.arxivId, Some("2101.00001"))
  }

  test("rejects a DOI-shaped ee link that is not a valid DOI") {
    val xml = TestFixtures.dblpArticle(extra = "<ee>https://doi.org/not-a-doi</ee>")
    val result = DblpNormalizer.normalize(parsed(xml), provenance)
    assertEquals(result.left.toOption.get.code, ReasonCodes.DblpNormalizeMalformedDoi)
  }

  test("preserves a source ORCID attribute and rejects a malformed one") {
    val valid = TestFixtures
      .dblpArticle(authors = Vector("Alice Smith"))
      .replace(
        "<author>Alice Smith</author>",
        "<author orcid=\"https://orcid.org/0000-0002-6814-660X\">Alice Smith</author>"
      )
    val normalized = DblpNormalizer.normalize(parsed(valid), provenance).toOption.get
    assertEquals(normalized.authorMentions.head.orcid, Some("0000-0002-6814-660X"))
    assertEquals(normalized.sourceAuthors.head.orcid, Some("0000-0002-6814-660X"))

    val invalid = TestFixtures
      .dblpArticle(authors = Vector("Alice Smith"))
      .replace(
        "<author>Alice Smith</author>",
        "<author orcid=\"0000-0002-6814-660x\">Alice Smith</author>"
      )
    val rejected = DblpNormalizer.normalize(parsed(invalid), provenance)
    assertEquals(rejected.left.toOption.get.code, ReasonCodes.DblpNormalizeMalformedOrcid)
  }

  test("normalises Unicode author names deterministically") {
    val xml = TestFixtures.dblpArticle(authors = Vector("José Álvarez"))
    val normalized = DblpNormalizer.normalize(parsed(xml), provenance).toOption.get
    assertEquals(normalized.authorMentions.head.displayName, "José Álvarez")
    assertEquals(normalized.authorMentions.head.normalizedName, "jose alvarez")
  }

  test("derives author mention ids from work, position and normalised name") {
    val xml = TestFixtures.dblpArticle(authors = Vector("Alice Smith", "Bob Jones"))
    val normalized = DblpNormalizer.normalize(parsed(xml), provenance).toOption.get
    val expectedSecond = HadoopStableIds.authorMentionId(
      normalized.work.workId,
      1,
      NameNormalizer.normalizeName("Bob Jones")
    )
    assertEquals(normalized.authorMentions(1).authorMentionId, expectedSecond)
    assertNotEquals(
      normalized.authorMentions(0).authorMentionId,
      normalized.authorMentions(1).authorMentionId
    )
  }

  test("normalises an editor-only proceedings into a work with no author mentions") {
    val xml =
      "<proceedings key=\"conf/t/9\"><editor>Ada Editor</editor>" +
        "<title>Proceedings of Tests</title><year>2021</year></proceedings>"
    val result = DblpNormalizer.normalize(parsed(xml), provenance)
    assert(result.isRight, result.toString)
    val normalized = result.toOption.get
    assertEquals(normalized.work.authors, Vector.empty)
    assertEquals(normalized.authorMentions, Vector.empty)
    assertEquals(normalized.sourceAuthors, Vector.empty)
    assertEquals(normalized.work.sourceRecordId, "conf/t/9")
    assertEquals(normalized.work.provenance.sourceRecordId, "conf/t/9")
    assert(StableId.isValid(normalized.work.workId))
  }

  test("normalises an editor-only book into a work with no author mentions") {
    val xml =
      "<book key=\"books/t/9\"><editor>Ada Editor</editor><title>A Test Book</title>" +
        "<year>2020</year></book>"
    val result = DblpNormalizer.normalize(parsed(xml), provenance)
    assert(result.isRight, result.toString)
    assertEquals(result.toOption.get.work.authors, Vector.empty)
    assertEquals(result.toOption.get.sourceAuthors, Vector.empty)
  }

  test("rejects an authored record type with no authors in the normalizer") {
    val editorOnly = parsed(
      "<proceedings key=\"conf/t/9\"><editor>Ada Editor</editor>" +
        "<title>Proceedings of Tests</title><year>2021</year></proceedings>"
    ).copy(recordType = "article")
    val result = DblpNormalizer.normalize(editorOnly, provenance)
    assertEquals(result.left.toOption.get.code, ReasonCodes.DblpNormalizeNoAuthors)
  }
}
