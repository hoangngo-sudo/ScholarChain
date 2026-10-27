package dev.scholarchain.hadoop.io

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.JobID
import org.apache.hadoop.mapreduce.TaskAttemptID
import org.apache.hadoop.mapreduce.TaskID
import org.apache.hadoop.mapreduce.TaskType
import org.apache.hadoop.mapreduce.lib.input.FileSplit
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl

import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.job.JobTestSupport

class DblpRecordReaderSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("reader")
  private val conf = new Configuration()
  conf.set("fs.defaultFS", "file:///")
  conf.set("mapreduce.framework.name", "local")

  override def afterAll(): Unit = JobTestSupport.deleteTree(conf, root)

  private def attemptContext: TaskAttemptContextImpl =
    new TaskAttemptContextImpl(
      conf,
      new TaskAttemptID(new TaskID(new JobID("local", 0), TaskType.MAP, 0), 0)
    )

  private def itemsFor(name: String, content: String): Vector[DblpInputItem] = {
    val file = JobTestSupport.writeFile(root, name, content)
    val path = new Path(file.toString)
    val fileSystem = path.getFileSystem(conf)
    val length = fileSystem.getFileStatus(path).getLen
    val split = new FileSplit(path, 0L, length, Array.empty[String])
    val reader = new DblpRecordReader
    try {
      reader.initialize(split, attemptContext)
      val builder = Vector.newBuilder[DblpInputItem]
      while (reader.nextKeyValue()) {
        DblpInputItem.decode(reader.getCurrentValue.toString) match {
          case Right(item) => builder += item
          case Left(problem) => fail("the reader emitted an undecodable item: " + problem)
        }
      }
      builder.result()
    } finally {
      reader.close()
    }
  }

  private val threeRecords: String =
    """<?xml version="1.0" encoding="UTF-8"?>
      |<dblp>
      |<article key="k1"><author>A</author><title>T <sub>1</sub></title><year>2021</year></article>
      |<inproceedings key="k2"><author>B</author><title>U</title><year>2022</year></inproceedings>
      |<article key="k3"><author>C</author><title>V</title><year>2023</year></article>
      |</dblp>
      |""".stripMargin

  test("every record of a multi-record document is emitted exactly once, in order") {
    val items = itemsFor("three.xml", threeRecords)
    assertEquals(items.size, 3)
    assertEquals(items.map(_.ordinal), Vector(0L, 1L, 2L))
    assert(items.forall(_.isRecord))
    assert(items(0).payload.startsWith("<article key=\"k1\">"), items(0).payload)
    assert(items(1).payload.startsWith("<inproceedings key=\"k2\">"), items(1).payload)
    assert(items(2).payload.startsWith("<article key=\"k3\">"), items(2).payload)
    assertEquals(items.map(_.recordType), Vector("article", "inproceedings", "article"))
  }

  test("no record is split: every emitted payload is one complete, parseable element") {
    val items = itemsFor("complete.xml", threeRecords)
    items.foreach { item =>
      assert(DblpRecordParser.parse(item.payload).isRight, item.payload)
    }
    // Every payload closes with the same element name it opened with.
    assertEquals(items(0).payload.takeWhile(_ != ' '), "<article")
    assert(items(0).payload.endsWith("</article>"), items(0).payload)
    assert(items(1).payload.endsWith("</inproceedings>"), items(1).payload)
  }

  test("a truncated final record becomes one typed reject and no partial record") {
    val document =
      """<dblp><article key="k1"><title>a</title></article><article key="k2"><title>b</title>"""
    val items = itemsFor("truncated.xml", document)
    assertEquals(items.size, 2)
    assert(items(0).isRecord)
    assert(items(1).isReject)
    assertEquals(items(1).reasonCode, ReasonCodes.DblpTruncatedRecord)
    assertEquals(items(1).ordinal, 1L)
    assert(items(1).payload.contains("boundary-reject"), items(1).payload)
  }

  test("a mismatched close tag becomes one typed reject") {
    val document =
      """<dblp><article key="k1"><title>a</title></bad></article>
        |<article key="k2"><title>b</title></article></dblp>""".stripMargin
    val items = itemsFor("mismatched.xml", document)
    assertEquals(items.size, 2)
    assert(items(0).isReject)
    assertEquals(items(0).reasonCode, ReasonCodes.DblpMismatchedTags)
    assert(items(1).isRecord, "the scan must resynchronise after the mismatched tag")
    assert(items(1).payload.contains("key=\"k2\""), items(1).payload)
  }

  test("an unsupported element type is a typed reject rather than a silent drop") {
    val document = """<dblp><person key="p"><name>x</name></person></dblp>"""
    val items = itemsFor("person.xml", document)
    assertEquals(items.size, 1)
    assertEquals(items(0).reasonCode, ReasonCodes.DblpUnsupportedRecordType)
  }

  test("an unsupported declared encoding is one document-level reject") {
    val document = """<?xml version="1.0" encoding="UTF-16"?><dblp></dblp>"""
    val items = itemsFor("utf16.xml", document)
    assertEquals(items.size, 1)
    assertEquals(items(0).reasonCode, ReasonCodes.DblpDecodeUnknownEncoding)
    assertEquals(items(0).ordinal, 0L)
  }

  test("an empty file is a decode reject, not an empty result") {
    val items = itemsFor("empty.xml", "")
    assertEquals(items.size, 1)
    assertEquals(items(0).reasonCode, ReasonCodes.DblpDecodeEmptyInput)
  }

  test("the input format never splits a file, so a record can never straddle two mappers") {
    val file = JobTestSupport.writeFile(root, "split.xml", threeRecords)
    val format = new DblpXmlInputFormat
    // `FileInputFormat.getSplits` reads the input paths from the job, so register the file first;
    // otherwise it fails with "No input paths specified in job" before any splitting decision.
    val job = org.apache.hadoop.mapreduce.Job.getInstance(conf, "split-probe")
    org.apache.hadoop.mapreduce.lib.input.FileInputFormat.addInputPath(
      job,
      new Path(file.toString)
    )
    val splits = format.getSplits(job)
    assertEquals(splits.size, 1)
    assertEquals(splits.get(0).getLength, Files.size(file))
  }

  test("the item codec preserves tabs, newlines and non-ASCII text") {
    val payload = "<article key=\"k1\">\n\t<title>Ünïcode &amp; tabs</title>\n</article>"
    val item = DblpInputItem.record(7L, "article", payload)
    val decoded = DblpInputItem.decode(DblpInputItem.encode(item))
    assertEquals(decoded, Right(item))
    assertEquals(decoded.toOption.get.payload, payload)
  }

  test("the item codec refuses a malformed frame instead of guessing") {
    assert(DblpInputItem.decode("").isLeft)
    assert(DblpInputItem.decode("RECORD\t1\tarticle").isLeft)
    assert(DblpInputItem.decode("WHAT\t1\tarticle\ta\tb\tc").isLeft)
    assert(DblpInputItem.decode("RECORD\tone\tarticle\ta\tb\tc").isLeft)
  }

  test("a boundary reject keeps a deterministic marker instead of unbuffered source bytes") {
    val item =
      DblpInputItem.reject(3L, "article", dev.scholarchain.hadoop.contract.RejectReason.of("CODE"))
    assertEquals(item.payload, "<boundary-reject ordinal=3 type=article reason=CODE>")
    val encoded = new String(
      DblpInputItem.encode(item).getBytes(StandardCharsets.UTF_8),
      StandardCharsets.UTF_8
    )
    assertEquals(DblpInputItem.decode(encoded).toOption.get.payload, item.payload)
  }
}
