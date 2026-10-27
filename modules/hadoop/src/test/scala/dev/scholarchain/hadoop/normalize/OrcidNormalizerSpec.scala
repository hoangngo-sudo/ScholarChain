package dev.scholarchain.hadoop.normalize

import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes

class OrcidNormalizerSpec extends munit.FunSuite {

  private val provenance = TestFixtures.provenance()

  private def code(xml: String): String =
    OrcidNormalizer.normalize(xml, provenance).left.toOption.map(_.code).getOrElse("NO-REJECT")

  test("normalises a person record into a CanonicalResearcher") {
    val result = OrcidNormalizer.normalize(TestFixtures.OrcidPerson, provenance)
    assert(result.isRight, result.toString)
    val researcher = result.toOption.get
    assertEquals(researcher.canonicalName, "Andy Smith")
    assertEquals(researcher.normalizedName, "andy smith")
    assertEquals(researcher.orcid, Some("0000-0002-6814-660X"))
    assertEquals(researcher.aliases, Vector("Andrew Smith"))
    assertEquals(researcher.provenance.sourceRecordId, "0000-0002-6814-660X")
    assertEquals(researcher.openalexAuthorId, None)
    assertEquals(researcher.dblpAuthorId, None)
    assert(StableId.isValid(researcher.researcherId))
  }

  test("resolves names by namespace, not by tag name alone") {
    val foreign =
      """<person:person path="/0000-0002-6814-660X/person"
        |  xmlns:person="http://example.invalid/person"
        |  xmlns:personal-details="http://example.invalid/personal-details">
        |  <personal-details:given-names>Wrong</personal-details:given-names>
        |</person:person>""".stripMargin
    assertEquals(code(foreign), ReasonCodes.OrcidUnsupportedDocument)
  }

  test("rejects a record without an ORCID id") {
    val xml = TestFixtures.OrcidPerson.replace("path=\"/0000-0002-6814-660X/person\"", "")
    assertEquals(code(xml), ReasonCodes.OrcidMissingId)
  }

  test("rejects a lower-case ORCID check character") {
    val xml = TestFixtures.OrcidPerson.replace("0000-0002-6814-660X", "0000-0002-6814-660x")
    assertEquals(code(xml), ReasonCodes.OrcidMalformedId)
  }

  test("rejects a record without a name") {
    val xml = TestFixtures.OrcidPerson
      .replace("<personal-details:given-names>Andy</personal-details:given-names>", "")
      .replace("<personal-details:family-name>Smith</personal-details:family-name>", "")
    assertEquals(code(xml), ReasonCodes.OrcidMissingName)
  }

  test("rejects a non-person document") {
    val xml = "<record xmlns=\"http://www.orcid.org/ns/record\"><id/></record>"
    assertEquals(code(xml), ReasonCodes.OrcidUnsupportedDocument)
  }

  test("rejects malformed XML") {
    assertEquals(
      code("<person:person path=\"/0000-0002-6814-660X/person\"><unclosed>"),
      ReasonCodes.OrcidMalformedXml
    )
  }
}
