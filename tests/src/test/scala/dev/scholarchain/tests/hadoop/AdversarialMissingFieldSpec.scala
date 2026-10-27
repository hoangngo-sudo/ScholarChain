package dev.scholarchain.tests.hadoop

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.DblpRecordScanner

// Adversarial missing fields.
//
// The contract is a closed set of typed codes, each attached to exactly one
// missing field, plus the guarantee that one bad record does not poison the
// records around it: a document keeps yielding its valid records.
class AdversarialMissingFieldSpec extends munit.FunSuite {

  import AdversarialFixtures.article
  import AdversarialFixtures.code
  import AdversarialFixtures.document
  import AdversarialFixtures.tag

  test("a record with no author element is DBLP_NO_AUTHORS") {
    val fragment = article("k", tag("title", "T") + tag("year", "2020"))
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpNoAuthors))
  }

  test("a blank author element counts as no author") {
    val fragment =
      article("k", tag("title", "T") + tag("author", "   ") + tag("year", "2020"))
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpNoAuthors))
  }

  test("a record with no title element is DBLP_MISSING_TITLE") {
    val fragment = article("k", tag("author", "A") + tag("year", "2020"))
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpMissingTitle))
  }

  test("a record with no year element is DBLP_MISSING_YEAR") {
    val fragment = article("k", tag("title", "T") + tag("author", "A"))
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpMissingYear))
  }

  test("a record with no key attribute is DBLP_MISSING_KEY") {
    val fragment =
      "<article>" + tag("title", "T") + tag("author", "A") + tag("year", "2020") + "</article>"
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpMissingKey))
  }

  test("blank title and blank key attribute are rejected with their own codes") {
    val blankTitle =
      article("k", tag("title", "  \t ") + tag("author", "A") + tag("year", "2020"))
    assertEquals(code(DblpRecordParser.parse(blankTitle)), Some(ReasonCodes.DblpMissingTitle))
    val blankKey =
      "<article key=\"  \">" + tag("title", "T") + tag("author", "A") +
        tag("year", "2020") + "</article>"
    assertEquals(code(DblpRecordParser.parse(blankKey)), Some(ReasonCodes.DblpMissingKey))
  }

  test("years outside the four-digit 1000..2999 rule are DBLP_MALFORMED_YEAR") {
    val years = Vector("20x1", "999", "3000", "20201", "-2020")
    val codes = years.map { year =>
      code(DblpRecordParser.parse(article("k", AdversarialFixtures.minimalBody(year = year))))
    }
    assertEquals(
      codes,
      Vector.fill(years.size)(Some(ReasonCodes.DblpMalformedYear))
    )
  }

  test("an empty venue and a missing ee link are accepted, not rejected") {
    // Venue and ea links are optional in the Phase 4 contract: their absence is
    // a normal record, not a defect in the source.
    val fragment = article(
      "k6",
      tag("title", "EmptyVenue") + tag("author", "A") + tag("year", "2020") +
        tag("journal", "")
    )
    val parsed = DblpRecordParser.parse(fragment)
    assertEquals(code(parsed), None)
    assertEquals(parsed.toOption.flatMap(_.journal), None)
    assertEquals(parsed.toOption.flatMap(_.venue), None)
    assertEquals(parsed.toOption.map(_.eeLinks), Some(Vector.empty[String]))
  }

  test("one bad record does not hide the valid records beside it") {
    val mixed = document(
      article("k1", tag("title", "Good") + tag("author", "A") + tag("year", "2020")),
      article("k2", tag("title", "NoAuthor") + tag("year", "2020")),
      article("k3", tag("year", "2020") + tag("author", "A")),
      article("k4", tag("title", "NoYear") + tag("author", "A")),
      "<article>" + tag("title", "NoKey") + tag("author", "A") + tag("year", "2020") +
        "</article>",
      article(
        "k6",
        tag("title", "EmptyVenue") + tag("author", "A") + tag("year", "2020") +
          tag("journal", "")
      )
    )
    val records = AdversarialFixtures.recordXml(DblpRecordScanner.scan(mixed).toVector)
    assertEquals(records.size, 6)
    val results = records.map(DblpRecordParser.parse)
    assertEquals(
      results.map(_.toOption.map(_.key)),
      Vector(Some("k1"), None, None, None, None, Some("k6"))
    )
    assertEquals(
      results.map(code),
      Vector(
        None,
        Some(ReasonCodes.DblpNoAuthors),
        Some(ReasonCodes.DblpMissingTitle),
        Some(ReasonCodes.DblpMissingYear),
        Some(ReasonCodes.DblpMissingKey),
        None
      )
    )
  }
}
