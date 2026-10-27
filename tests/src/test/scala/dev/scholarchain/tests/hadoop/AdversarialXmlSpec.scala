package dev.scholarchain.tests.hadoop

import java.nio.charset.StandardCharsets

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.DblpRecordScanner
import dev.scholarchain.hadoop.dblp.DblpXmlDecoder

// Adversarial DBLP XML. Each case is a hostile byte stream or hostile markup
// that a compromised or corrupt dump could contain. The asserted contract is:
// the boundary scanner and the record parser return a typed value or a typed
// reject, and nothing escapes as an unhandled throw.
//
// Every fixture is an in-memory String or Array[Byte]: no file is read, no
// socket is opened and no clock is consulted.
class AdversarialXmlSpec extends munit.FunSuite {

  import AdversarialFixtures.article
  import AdversarialFixtures.caught
  import AdversarialFixtures.code
  import AdversarialFixtures.detail
  import AdversarialFixtures.minimalBody
  import AdversarialFixtures.rejectCodes
  import AdversarialFixtures.recordXml
  import AdversarialFixtures.tag

  test("a record that ends with the document is a DBLP_TRUNCATED_RECORD reject") {
    val complete = article("a1", minimalBody())
    val truncated = complete.stripSuffix("</article>")
    // The document itself stops inside the record: no close tag of any kind is
    // reached, which is the truncation branch of the scanner.
    val items = DblpRecordScanner.scan("<dblp>" + truncated).toVector
    assertEquals(items.size, 1)
    assertEquals(rejectCodes(items), Vector(ReasonCodes.DblpTruncatedRecord))
    // The parser agrees the fragment is not well-formed.
    assertEquals(code(DblpRecordParser.parse(truncated)), Some(ReasonCodes.DblpMalformedXml))
  }

  test("an unclosed inner tag is a DBLP_MISMATCHED_TAGS reject") {
    // <title> is opened and never closed, so </article> closes the wrong
    // element. The boundary layer reports the mismatch instead of emitting a
    // record whose inner markup is unbalanced. The string is written literally
    // so the missing </title> cannot be introduced by a helper.
    val fragment = "<article key=\"a1\"><title>foo</article>"
    val items = DblpRecordScanner.scan(fragment).toVector
    assertEquals(rejectCodes(items), Vector(ReasonCodes.DblpMismatchedTags))
    assertEquals(
      code(DblpRecordParser.parse(fragment)),
      Some(ReasonCodes.DblpMalformedXml)
    )
  }

  test("a mismatched close tag is a DBLP_MISMATCHED_TAGS reject") {
    val fragment = "<article key=\"a1\"><title>x</ti2tle></article>"
    val items = DblpRecordScanner.scan(fragment).toVector
    assertEquals(rejectCodes(items), Vector(ReasonCodes.DblpMismatchedTags))
    assertEquals(
      code(DblpRecordParser.parse(fragment)),
      Some(ReasonCodes.DblpMalformedXml)
    )
  }

  test("duplicate attributes are a DBLP_MALFORMED_XML reject") {
    val fragment =
      "<article key=\"a1\" key=\"a2\">" + minimalBody() + "</article>"
    // The scanner is markup-only, so it still finds the record boundary.
    assertEquals(recordXml(DblpRecordScanner.scan(fragment).toVector).size, 1)
    assertEquals(code(DblpRecordParser.parse(fragment)), Some(ReasonCodes.DblpMalformedXml))
  }

  test("a billion-laughs internal subset is never expanded") {
    val bomb =
      "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
        "<!DOCTYPE article [" +
        "<!ENTITY lol0 \"lol\">" +
        "<!ENTITY lol1 \"&lol0;&lol0;&lol0;&lol0;&lol0;&lol0;&lol0;&lol0;&lol0;&lol0;\">" +
        "<!ENTITY lol2 \"&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;&lol1;\">" +
        "<!ENTITY lol3 \"&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;\">" +
        "<!ENTITY lol4 \"&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;\">" +
        "<!ENTITY lol5 \"&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;&lol4;\">" +
        "<!ENTITY lol6 \"&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;&lol5;\">" +
        "<!ENTITY lol7 \"&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;&lol6;\">" +
        "<!ENTITY lol8 \"&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;&lol7;\">" +
        "<!ENTITY lol9 \"&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;&lol8;\">" +
        "]>" +
        article("bomb", minimalBody(title = "&lol9;"))
    // The DOCTYPE is skipped as one markup declaration, so exactly one record
    // boundary is found and its text keeps the entity reference verbatim.
    val records = recordXml(DblpRecordScanner.scan(bomb).toVector)
    assertEquals(records.size, 1)
    assert(
      records.head.contains("&lol9;"),
      "the scanner must not resolve the entity: " + records.head
    )
    assert(records.head.length < 4096, "record text grew to " + records.head.length)
    // The parser refuses the document with a typed reject and a short detail:
    // an expansion would show up as a huge detail or as a successful parse.
    //
    // Observed outcome on this JDK: the undeclared entity is surfaced by StAX as
    // an XMLStreamException before the ENTITY_REFERENCE handler can fire, so the
    // code is DBLP_MALFORMED_XML. Either code is a safe reject; the assertion
    // pins the one this build actually produces.
    val parsed = DblpRecordParser.parse(bomb)
    assert(parsed.isLeft, "a DTD-bearing record must not parse: " + parsed)
    assertEquals(code(parsed), Some(ReasonCodes.DblpMalformedXml))
    assert(detail(parsed).exists(_.length < 200), detail(parsed).toString)
    assert(!detail(parsed).exists(_.contains("lollollol")), detail(parsed).toString)
  }

  test("an external DTD reference is never fetched") {
    val fragment =
      "<!DOCTYPE article SYSTEM \"https://example.invalid/evil.dtd\">" +
        article("ext", minimalBody())
    // The unresolvable host would hang or fail if the reader tried to fetch it.
    val safe = caught(DblpRecordParser.parse(fragment))
    assertEquals(safe.isRight, true, safe.toString)
    assertEquals(
      safe.toOption.flatMap(_.toOption).map(_.key),
      Some("ext")
    )
  }

  test("CDATA containing a record close tag stays inside the record") {
    val fragment = article(
      "cd",
      tag("title", "<![CDATA[a </article> b]]>") + tag("author", "A") + tag("year", "2020")
    )
    val records = recordXml(DblpRecordScanner.scan(fragment).toVector)
    assertEquals(records.size, 1)
    val parsed = DblpRecordParser.parse(fragment)
    assertEquals(code(parsed), None)
    assertEquals(parsed.toOption.map(_.title), Some("a </article> b"))
  }

  test("a very long attribute is parsed intact under the default bound") {
    val longValue = "x" * 20000
    val fragment =
      "<article key=\"long\" publtype=\"" + longValue + "\">" + minimalBody() + "</article>"
    val parsed = DblpRecordParser.parse(fragment)
    assertEquals(code(parsed), None)
    assertEquals(parsed.toOption.flatMap(_.publtype).map(value => value.length), Some(20000))
    assertEquals(parsed.toOption.map(_.key), Some("long"))
  }

  test("a very long attribute becomes DBLP_RECORD_OVERSIZE under a small bound") {
    val longValue = "x" * 20000
    val fragment =
      "<article key=\"long\" publtype=\"" + longValue + "\">" + minimalBody() + "</article>"
    val items = DblpRecordScanner.scan(fragment, 1024).toVector
    assertEquals(items.size, 1)
    assertEquals(rejectCodes(items), Vector(ReasonCodes.DblpRecordOversize))
  }

  test("CRLF line endings are normalised to single spaces") {
    val fragment =
      "<article key=\"cr\">\r\n  <title>Hello\r\n  World</title>\r\n" +
        "  <author>A</author>\r\n  <year>2020</year>\r\n</article>"
    val parsed = DblpRecordParser.parse(fragment)
    assertEquals(code(parsed), None)
    assertEquals(parsed.toOption.map(_.title), Some("Hello World"))
    assertEquals(parsed.toOption.map(_.key), Some("cr"))
  }

  test("a UTF-8 byte-order mark is stripped before parsing") {
    val text = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + article("bom", minimalBody())
    val plain = text.getBytes(StandardCharsets.UTF_8)
    val withBom = Array(0xef.toByte, 0xbb.toByte, 0xbf.toByte) ++ plain
    val decoded = DblpXmlDecoder.decode(withBom)
    assertEquals(decoded, Right(text))
    val records = recordXml(DblpRecordScanner.scan(decoded.toOption.getOrElse("")).toVector)
    assertEquals(records.size, 1)
    assertEquals(DblpRecordParser.parse(records.head).toOption.map(_.key), Some("bom"))
  }

  test("ISO-8859-1 bytes with non-ASCII characters decode and parse") {
    val text =
      "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>" +
        article(
          "latin",
          tag("title", "Caf\u00e9 N\u00e4ive") + tag("author", "Andr\u00e9") +
            tag("year", "1999")
        )
    val bytes = text.getBytes(StandardCharsets.ISO_8859_1)
    val decoded = DblpXmlDecoder.decode(bytes)
    assertEquals(code(decoded), None)
    val records = recordXml(DblpRecordScanner.scan(decoded.toOption.getOrElse("")).toVector)
    assertEquals(records.size, 1)
    val parsed = DblpRecordParser.parse(records.head)
    assertEquals(parsed.toOption.map(_.title), Some("Caf\u00e9 N\u00e4ive"))
    assertEquals(
      parsed.toOption.flatMap(_.authors.headOption).map(_.displayName),
      Some("Andr\u00e9")
    )
  }

  test("random binary garbage is a typed decode reject and never a throw") {
    val garbage = Array.tabulate[Byte](512)(index => (index * 37 + 11).toByte)
    assertEquals(
      code(DblpXmlDecoder.decode(garbage)),
      Some(ReasonCodes.DblpDecodeInvalidBytes)
    )
    // Feeding the same bytes as text straight into the scanner/parser must not
    // throw either: the boundary layer does not validate encodings.
    val asText = new String(garbage, StandardCharsets.ISO_8859_1)
    assertEquals(caught(DblpRecordScanner.scan(asText).toVector).isRight, true)
    assertEquals(caught(DblpRecordParser.parse(asText)).isRight, true)
  }

  test("every malformed document in the battery returns without an unhandled exception") {
    val battery = Vector(
      "",
      "   ",
      "<",
      "<>",
      "<article",
      "<article key=\"x\">",
      "</article>",
      "<article key=\"x\"><title>&#0;</title></article>",
      "<article key=\"x\"><title>\u0000</title></article>",
      "<article key=\"x\"><author>A</author></article>",
      "<article key=\"x\"><title><b>t</title></article>",
      "<article key=\"x\" key=\"y\">" + minimalBody() + "</article>",
      "\ufeff" + article("bom-char", minimalBody()),
      "<article key=\"deep\">" + ("<b>" * 200) + minimalBody() + ("</b>" * 200) + "</article>",
      "<!DOCTYPE article [<!ENTITY x \"y\">]>" + article("dt", minimalBody())
    )
    val outcomes = battery.flatMap { input =>
      Vector(caught(DblpRecordScanner.scan(input).toVector), caught(DblpRecordParser.parse(input)))
    }
    assertEquals(outcomes.size, battery.size * 2)
    val thrown = outcomes.collect { case Left(message) => message }
    assertEquals(thrown, Vector.empty[String])
  }
}
