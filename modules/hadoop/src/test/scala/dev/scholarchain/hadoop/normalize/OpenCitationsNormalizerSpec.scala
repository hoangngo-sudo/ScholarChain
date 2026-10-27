package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.ids.StableIdentifiers
import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.ids.HadoopStableIds

class OpenCitationsNormalizerSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance()

  private def code(json: String): String =
    OpenCitationsNormalizer
      .normalize(json, provenance)
      .left
      .toOption
      .map(_.code)
      .getOrElse(
        "NO-REJECT"
      )

  private def normalized(json: String): NormalizedWork =
    OpenCitationsNormalizer.normalize(json, provenance) match {
      case Right(works) if works.size == 1 => works.head
      case other => fail("expected exactly one work, got " + other.toString)
    }

  test("normalises the committed sample shape") {
    val result = OpenCitationsNormalizer.normalize(TestFixtures.OpenCitationsMeta, provenance)
    assert(result.isRight, result.toString)
    val works = result.toOption.get
    assertEquals(works.size, 1)
    val work = works.head
    assertEquals(work.work.source, SourceType.OpenCitations)
    assertEquals(work.work.doi, Some("10.1016/s0021-9258(19)52451-6"))
    assertEquals(work.work.year, Some(1951))
    assertEquals(work.work.title, "Protein Measurement With The Folin Phenol Reagent")
    assertEquals(
      work.work.normalizedTitle,
      "protein measurement with the folin phenol reagent"
    )
    assertEquals(work.work.provenance.sourceRecordId, "omid:br/062082992")
    assertEquals(
      work.work.workId,
      StableIdentifiers.workId("doi", "10.1016/s0021-9258(19)52451-6").toOption.get
    )
    assert(StableId.isValid(work.work.workId), work.work.workId)
    assert(work.work.venueId.isDefined, "expected a derived venue id")
    assertEquals(
      work.work.venueId,
      Some(
        HadoopStableIds.venueId(
          SourceType.OpenCitations,
          "journal of biological chemistry"
        )
      )
    )
  }

  test("projects the four author positions of the committed sample") {
    val work = normalized(TestFixtures.OpenCitationsMeta)
    assertEquals(work.authorMentions.map(_.position), Vector(0, 1, 2, 3))
    assertEquals(work.sourceAuthors.map(_.position), Vector(0, 1, 2, 3))
    assertEquals(work.authorMentions.head.displayName, "Lowry, OliverH.")
    assertEquals(work.authorMentions.head.normalizedName, "lowry oliverh")
    assertEquals(work.sourceAuthors.head.sourceRecordId, "omid:ra/0620184169")
    assertEquals(work.sourceAuthors.last.sourceRecordId, "omid:ra/0620184172")
    assertEquals(work.sourceAuthors.map(_.source).distinct, Vector(SourceType.OpenCitations))
    work.authorMentions.foreach { mention =>
      assertEquals(mention.workId, work.work.workId)
      assertEquals(
        mention.authorMentionId,
        HadoopStableIds.authorMentionId(
          work.work.workId,
          mention.position,
          mention.normalizedName
        )
      )
      assert(StableId.isValid(mention.authorMentionId), mention.authorMentionId)
    }
  }

  test("emits the exact projection of a minimal Meta record") {
    val json =
      """[{"id":"doi:10.1000/XYZ openalex:w42","title":"  A Study  ",""" +
        """"author":"Alice Smith; Bob Jones","pub_date":"2020-05"}]"""
    val work = normalized(json)
    assertEquals(work.work.doi, Some("10.1000/xyz"))
    assertEquals(work.work.title, "A Study")
    assertEquals(work.work.normalizedTitle, "a study")
    assertEquals(work.work.year, Some(2020))
    assertEquals(work.work.venueId, None)
    assertEquals(work.work.arxivId, None)
    assertEquals(
      work.work.workId,
      StableIdentifiers.workId("doi", "10.1000/xyz").toOption.get
    )
    assertEquals(work.work.provenance.sourceRecordId, "doi:10.1000/xyz")
    assertEquals(work.authorMentions.map(_.displayName), Vector("Alice Smith", "Bob Jones"))
    assertEquals(work.authorMentions.map(_.normalizedName), Vector("alice smith", "bob jones"))
    assertEquals(
      work.sourceAuthors.map(_.sourceRecordId),
      Vector("doi:10.1000/xyz#0", "doi:10.1000/xyz#1")
    )
  }

  test("accepts a single Meta object and falls back to the OMID work id") {
    val json = """{"id":"omid:br/123","title":"Solo","author":"Carol White","pub_date":"2001"}"""
    val work = normalized(json)
    assertEquals(work.work.sourceRecordId, "omid:br/123")
    assertEquals(
      work.work.workId,
      StableIdentifiers.workId("omid", "br/123").toOption.get
    )
    assertEquals(work.authorMentions.size, 1)
  }

  test("rejects a citation edge as unsupported") {
    val json =
      """{"oci":"oci:0620829920-0690104966","citing":"omid:br/062082992",""" +
        """"cited":"omid:br/0690104966","creation":"2020-01"}"""
    assertEquals(code(json), ReasonCodes.OpenCitationsUnsupportedCitationEdge)
  }

  test("rejects a malformed entry") {
    assertEquals(
      code("""[{"id":"doi:not-a-doi","title":"T","author":"A B"}]"""),
      ReasonCodes.OpenCitationsMalformedId
    )
    assertEquals(code("{not json"), ReasonCodes.OpenCitationsMalformedJson)
    assertEquals(code("[" + "\"a string record\"" + "]"), ReasonCodes.OpenCitationsMalformedJson)
  }

  test("rejects an empty or unsupported entry") {
    assertEquals(code("[]"), ReasonCodes.OpenCitationsEmptyDocument)
    assertEquals(code("  "), ReasonCodes.OpenCitationsMalformedJson)
    assertEquals(code("""[{}]"""), ReasonCodes.OpenCitationsMissingId)
    assertEquals(code("""[{"title":"T","author":"A B"}]"""), ReasonCodes.OpenCitationsMissingId)
    assertEquals(
      code("""[{"id":"doi:10.1000/xyz","author":"A B"}]"""),
      ReasonCodes.OpenCitationsMissingTitle
    )
    assertEquals(
      code("""[{"id":"doi:10.1000/xyz","title":"T"}]"""),
      ReasonCodes.OpenCitationsNoAuthors
    )
  }

  test("rejects a malformed pub_date") {
    val json = """[{"id":"doi:10.1000/xyz","title":"T","author":"A B","pub_date":"spring"}]"""
    assertEquals(code(json), ReasonCodes.OpenCitationsMalformedYear)
  }

  test("a failing record fails the whole document") {
    val json =
      """[{"id":"doi:10.1000/xyz","title":"Good","author":"A B","pub_date":"2020"},""" +
        """{"id":"doi:10.1000/abc","title":"Bad","author":"A B","pub_date":"nope"}]"""
    assertEquals(code(json), ReasonCodes.OpenCitationsMalformedYear)
  }
}
