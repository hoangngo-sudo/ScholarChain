package dev.scholarchain.hadoop.dblp

import java.nio.charset.StandardCharsets

import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes

class DblpRecordParserSpec extends munit.FunSuite {

  private def code(result: Either[dev.scholarchain.hadoop.contract.RejectReason, Any]): String =
    result.left.toOption.map(_.code).getOrElse("NO-REJECT")

  test("parses a complete article record") {
    val result = DblpRecordParser.parse(TestFixtures.dblpArticle())
    assert(result.isRight, result.toString)
    val record = result.toOption.get
    assertEquals(record.recordType, "article")
    assertEquals(record.key, "journals/synthetic/2021/one")
    assertEquals(record.title, "A Title About Things")
    assertEquals(record.authors.map(_.displayName), Vector("Alice Smith", "Bob Jones"))
    assertEquals(record.year, 2021)
    assertEquals(record.journal, Some("Journal of Tests"))
    assertEquals(record.venue, Some("Journal of Tests"))
    assertEquals(record.eeLinks, Vector("https://doi.org/10.1016/S0021-9258(19)52451-6"))
    assertEquals(record.mdate, Some("2021-01-01"))
  }

  test("strips nested title markup and keeps its text") {
    val xml = TestFixtures.dblpArticle(title = "Multi <sub>2</sub> Level <i>Study</i>")
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.title, "Multi 2 Level Study")
  }

  test("handles CDATA inside a title") {
    val xml = TestFixtures.dblpArticle(title = "<![CDATA[A <b> title]]>")
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.title, "A <b> title")
  }

  test("resolves predefined and numeric XML entities") {
    val xml = TestFixtures.dblpArticle(title = "Tom &amp; Jerry &#233;")
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.title, "Tom & Jerry \u00e9")
  }

  test("ignores attribute order and whitespace across lines") {
    val xml =
      """<article
        |   mdate="2021-01-01"
        |   key="journals/synthetic/2021/two">
        |  <author>  Alice
        |     Smith </author>
        |  <title>
        |     Split
        |     Title
        |  </title>
        |  <year>2021</year>
        |</article>""".stripMargin
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.key, "journals/synthetic/2021/two")
    assertEquals(record.title, "Split Title")
    assertEquals(record.authors.map(_.displayName), Vector("Alice Smith"))
  }

  test("keeps every ee link in document order") {
    val xml = TestFixtures.dblpArticle(
      extra = "<ee>https://example.invalid/one</ee><ee>https://example.invalid/two</ee>"
    )
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.eeLinks.size, 3)
    assertEquals(record.eeLinks.head, "https://doi.org/10.1016/S0021-9258(19)52451-6")
    assertEquals(record.eeLinks.last, "https://example.invalid/two")
  }

  test("parses url elements separately from ee links and keeps both orders") {
    // `ee` and `url` are different DBLP elements. The parser must collect them into two fields,
    // each in document order, and must never merge one into the other: only `ee` may yield a DOI.
    val xml = TestFixtures.dblpArticle(
      extra = "<url>https://example.invalid/first</url><url>https://example.invalid/second</url>"
    )
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.eeLinks, Vector("https://doi.org/10.1016/S0021-9258(19)52451-6"))
    assertEquals(
      record.urls,
      Vector("https://example.invalid/first", "https://example.invalid/second")
    )
    assert(!record.eeLinks.exists(link => link.contains("example.invalid/first")), record.eeLinks)
  }

  test("keeps url and ee elements in their own document orders when interleaved") {
    val xml = TestFixtures.dblpArticle(
      extra = "<url>https://example.invalid/one</url><ee>https://example.invalid/two</ee>" +
        "<url>https://example.invalid/three</url>"
    )
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(
      record.eeLinks,
      Vector("https://doi.org/10.1016/S0021-9258(19)52451-6", "https://example.invalid/two")
    )
    assertEquals(
      record.urls,
      Vector("https://example.invalid/one", "https://example.invalid/three")
    )
  }

  test("reads the orcid attribute of an author element") {
    val xml = TestFixtures
      .dblpArticle(authors = Vector("Ignored"))
      .replace(
        "<author>Ignored</author>",
        "<author orcid=\"https://orcid.org/0000-0002-6814-660X\">Alice</author>"
      )
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.authors.head.orcid, Some("https://orcid.org/0000-0002-6814-660X"))
  }

  test("rejects a missing key") {
    val xml = TestFixtures.dblpArticle().replace(" key=\"journals/synthetic/2021/one\"", "")
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMissingKey)
  }

  test("rejects a missing title") {
    val xml = TestFixtures.dblpArticle().replace("<title>A Title About Things</title>", "")
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMissingTitle)
  }

  test("rejects an empty author list") {
    val xml =
      "<article key=\"k\"><title>T</title><year>2021</year></article>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpNoAuthors)
  }

  test("accepts a proceedings with editors and no authors") {
    val xml =
      "<proceedings key=\"conf/t/9\"><editor>Ada Editor</editor><editor>Bob Editor</editor>" +
        "<title>Proceedings of Tests</title><year>2021</year></proceedings>"
    val result = DblpRecordParser.parse(xml)
    assert(result.isRight, result.toString)
    val record = result.toOption.get
    assertEquals(record.recordType, "proceedings")
    assertEquals(record.authors, Vector.empty)
    assertEquals(record.editors, Vector("Ada Editor", "Bob Editor"))
  }

  test("accepts a book with editors and no authors") {
    val xml =
      "<book key=\"books/t/9\"><editor>Ada Editor</editor><title>A Test Book</title>" +
        "<year>2020</year></book>"
    val result = DblpRecordParser.parse(xml)
    assert(result.isRight, result.toString)
    val record = result.toOption.get
    assertEquals(record.recordType, "book")
    assertEquals(record.authors, Vector.empty)
    assertEquals(record.editors, Vector("Ada Editor"))
  }

  test("rejects a proceedings with neither authors nor editors") {
    val xml =
      "<proceedings key=\"conf/t/9\"><title>Proceedings of Tests</title><year>2021</year>" +
        "</proceedings>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpNoAuthors)
  }

  test("rejects an authored record type with no authors even when an editor is present") {
    val xml =
      "<inproceedings key=\"conf/t/9\"><editor>Ada Editor</editor><title>A Talk</title>" +
        "<year>2021</year></inproceedings>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpNoAuthors)
  }

  test("rejects a missing year") {
    val xml = "<article key=\"k\"><author>A</author><title>T</title></article>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMissingYear)
  }

  test("rejects a malformed year") {
    val xml = DblpRecordParserSpec.record(year = "20x1")
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMalformedYear)
    val outOfRange = DblpRecordParserSpec.record(year = "3021")
    assertEquals(code(DblpRecordParser.parse(outOfRange)), ReasonCodes.DblpMalformedYear)
  }

  test("rejects an unsupported record type") {
    val xml = "<person key=\"people/p/1\"><author>Alice</author></person>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpUnsupportedRecordType)
  }

  test("rejects truncated and mismatched XML") {
    val truncated = "<article key=\"k\"><author>A</author><title>T</title>"
    assertEquals(code(DblpRecordParser.parse(truncated)), ReasonCodes.DblpMalformedXml)
    val mismatched = "<article key=\"k\"><title>T</title></article2>"
    assertEquals(code(DblpRecordParser.parse(mismatched)), ReasonCodes.DblpMalformedXml)
  }

  test("rejects a duplicate attribute as malformed XML") {
    val xml =
      "<article key=\"a\" key=\"b\"><author>A</author><title>T</title><year>2021</year></article>"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMalformedXml)
  }

  test("classifies an undeclared entity reference as DBLP_UNDECLARED_ENTITY") {
    val xml =
      "<article key=\"u\"><title>a &foo; b</title><author>A</author><year>2020</year></article>"
    val result = DblpRecordParser.parse(xml)
    assertEquals(code(result), ReasonCodes.DblpUndeclaredEntity)
    assert(!result.left.toOption.get.detail.contains("&foo;"), "detail must not echo raw input")
  }

  test("keeps a structurally malformed document as DBLP_MALFORMED_XML") {
    val xml = "<article><title>x"
    assertEquals(code(DblpRecordParser.parse(xml)), ReasonCodes.DblpMalformedXml)
  }

  test("never expands a DOCTYPE internal subset") {
    val xml =
      """<?xml version="1.0"?>
        |<!DOCTYPE article [
        |  <!ENTITY lol "lol">
        |  <!ENTITY lol1 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
        |]>
        |<article key="k"><author>A</author><title>&lol1;</title><year>2021</year></article>""".stripMargin
    val result = DblpRecordParser.parse(xml)
    assert(result.isLeft, "an undeclared entity must never be expanded")
    // A DTD in scope means the parser cannot know whether the entity was declared in the subset it
    // refuses to process, so the record is malformed XML rather than a provably undeclared
    // reference. The detail is fixed text, never the expansion.
    assertEquals(code(result), ReasonCodes.DblpMalformedXml)
    assert(result.left.toOption.get.detail.length < 200, result.toString)
    assert(!result.left.toOption.get.detail.contains("lollollol"))
  }

  test("ignores an external DTD reference without fetching it") {
    val xml =
      """<?xml version="1.0"?>
        |<!DOCTYPE article SYSTEM "http://example.invalid/dblp.dtd">
        |<article key="k"><author>A</author><title>T</title><year>2021</year></article>""".stripMargin
    val result = DblpRecordParser.parse(xml)
    assert(result.isRight, result.toString)
    assertEquals(result.toOption.get.key, "k")
  }

  test("parses ISO-8859-1 bytes through parseBytes") {
    val xml =
      "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?><article key=\"k\"><author>A</author>" +
        "<title>Caf\u00e9</title><year>2021</year></article>"
    val result = DblpRecordParser.parseBytes(xml.getBytes(StandardCharsets.ISO_8859_1))
    assert(result.isRight, result.toString)
    assertEquals(result.toOption.get.title, "Caf\u00e9")
  }

  test("rejects blank input") {
    assertEquals(code(DblpRecordParser.parse("   ")), ReasonCodes.DblpMalformedXml)
  }

  test("supports every declared record type") {
    DblpRecordParser.SupportedTypes.foreach { recordType =>
      val xml = DblpRecordParserSpec.record(recordType = recordType)
      val result = DblpRecordParser.parse(xml)
      assert(result.isRight, recordType + ": " + result)
      assertEquals(result.toOption.get.recordType, recordType)
    }
  }

  test("applies the documented venue precedence") {
    val xml =
      "<inproceedings key=\"k\"><author>A</author><title>T</title><year>2021</year>" +
        "<booktitle>Proceedings of Tests</booktitle><publisher>Test Press</publisher></inproceedings>"
    val record = DblpRecordParser.parse(xml).toOption.get
    assertEquals(record.booktitle, Some("Proceedings of Tests"))
    assertEquals(record.publisher, Some("Test Press"))
    assertEquals(record.venue, Some("Proceedings of Tests"))
  }
}

object DblpRecordParserSpec {

  def record(
      key: String = "journals/synthetic/2021/one",
      year: String = "2021",
      recordType: String = "article"
  ): String =
    "<" + recordType + " key=\"" + key + "\"><author>Alice Smith</author><title>A Title</title>" +
      "<year>" + year + "</year></" + recordType + ">"
}
