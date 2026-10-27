package dev.scholarchain.hadoop.dblp

import dev.scholarchain.hadoop.TestFixtures
import dev.scholarchain.hadoop.contract.ReasonCodes

class DblpRecordScannerSpec extends munit.FunSuite {

  private def records(items: Iterator[ScannedItem]): Vector[ScannedRecord] =
    items.collect { case ScannedItem.Record(record) => record }.toVector

  private def rejects(items: Iterator[ScannedItem]): Vector[ScannedReject] =
    items.collect { case ScannedItem.Reject(reject) => reject }.toVector

  test("finds every record in a multi-record document with stable ordinals") {
    val document =
      TestFixtures.DblpArticle.replace(
        "</dblp>",
        TestFixtures.dblpArticle(key = "journals/synthetic/2021/second") + "</dblp>"
      )
    val found = records(DblpRecordScanner.scan(document))
    assertEquals(found.size, 2)
    assertEquals(found.map(_.ordinal), Vector(0L, 1L))
    assert(found.head.rawXml.contains("schema-conformance"))
    assert(found.last.rawXml.contains("journals/synthetic/2021/second"))
  }

  test("ignores the wrapper, comments and processing instructions") {
    val document =
      "<?xml version=\"1.0\"?><!-- <article key=\"fake\"> --><dblp><article key=\"k\">" +
        "<author>A</author><title>T</title><year>2021</year></article></dblp>"
    val found = records(DblpRecordScanner.scan(document))
    assertEquals(found.size, 1)
    assertEquals(found.head.rawXml.contains("fake"), false)
    assertEquals(found.head.ordinal, 0L)
  }

  test("never splits a record on CDATA or comments containing the closing tag") {
    val document =
      "<article key=\"k\"><author>A</author>" +
        "<title><![CDATA[not the end </article>]]></title>" +
        "<!-- </article> --><year>2021</year></article>"
    val found = records(DblpRecordScanner.scan(document))
    assertEquals(found.size, 1)
    assert(found.head.rawXml.endsWith("</article>"))
  }

  test("balances a nested element that reuses a record name") {
    val document =
      "<article key=\"k\"><title>outer<article>inner</article></title>" +
        "<author>A</author><year>2021</year></article>"
    val found = records(DblpRecordScanner.scan(document))
    assertEquals(found.size, 1)
    assert(found.head.rawXml.contains("<article>inner</article>"))
  }

  test("reports mismatched tags and resynchronises") {
    val document =
      "<article key=\"k\"><author>A</author><title>T</title></inproceedings>" +
        TestFixtures.dblpArticle()
    val items = DblpRecordScanner.scan(document).toVector
    val found = items.collect { case ScannedItem.Record(record) => record }
    val failed = items.collect { case ScannedItem.Reject(reject) => reject }
    assertEquals(failed.size, 1)
    assertEquals(failed.head.reason.code, ReasonCodes.DblpMismatchedTags)
    assertEquals(found.size, 1)
  }

  test("reports a truncated record") {
    val document = "<article key=\"k\"><author>A</author><title>T"
    val failed = rejects(DblpRecordScanner.scan(document))
    assertEquals(failed.size, 1)
    assertEquals(failed.head.reason.code, ReasonCodes.DblpTruncatedRecord)
  }

  test("bounds an oversized record without splitting or buffering it") {
    val huge = "<article key=\"big\"><author>A</author><title>" + ("x" * 5000) +
      "</title><year>2021</year></article>"
    val document = huge + TestFixtures.dblpArticle()
    val items = DblpRecordScanner.scan(document, maxRecordChars = 500).toVector
    val failed = items.collect { case ScannedItem.Reject(reject) => reject }
    val found = items.collect { case ScannedItem.Record(record) => record }
    assertEquals(failed.size, 1)
    assertEquals(failed.head.reason.code, ReasonCodes.DblpRecordOversize)
    assertEquals(found.size, 1, "the scanner must continue after an oversized record")
    assert(found.head.rawXml.contains("journals/synthetic/2021/one"))
  }

  test("emits unsupported person and data elements as typed rejects") {
    val document =
      "<person key=\"people/p/1\"><author>Alice</author></person>" +
        "<data key=\"d/1\"><title>dataset</title></data>"
    val failed = rejects(DblpRecordScanner.scan(document))
    assertEquals(failed.size, 2)
    assert(failed.forall(_.reason.code == ReasonCodes.DblpUnsupportedRecordType))
  }

  test("emits duplicate keys twice; consolidation belongs to the job layer") {
    val document = TestFixtures.dblpArticle() + TestFixtures.dblpArticle()
    val found = records(DblpRecordScanner.scan(document))
    assertEquals(found.size, 2)
    val keys = found.flatMap(record => DblpRecordParser.parse(record.rawXml).toOption.map(_.key))
    assertEquals(keys.size, 2)
    assertEquals(keys.distinct.size, 1, "both keys are identical; B2 must count duplicates")
  }

  test("returns an empty iterator when there is no record") {
    assertEquals(DblpRecordScanner.scan("<dblp></dblp>").toVector, Vector.empty)
    assertEquals(DblpRecordScanner.scan(null).toVector, Vector.empty)
  }
}
