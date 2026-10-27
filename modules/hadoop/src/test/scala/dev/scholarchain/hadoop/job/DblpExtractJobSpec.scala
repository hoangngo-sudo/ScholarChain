package dev.scholarchain.hadoop.job

import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Venue
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.NameNormalizer

/** End-to-end suite for [[DblpExtractJob]] through `LocalJobRunner`.
  *
  * The input is one DBLP document holding two complete articles, one unsupported element and one
  * truncated record, so accepted and rejected records share one split. Every assertion reads the
  * output files or `Job.getCounters()`; nothing is inferred from a log line.
  */
class DblpExtractJobSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("dblp-extract-job")
  private val manifest = JobTestSupport.manifest(root)
  private val conf = JobTestSupport.localConf(manifest)
  private val paths = JobPaths(manifest)

  override def afterAll(): Unit = JobTestSupport.deleteTree(conf, root)

  /** Two complete articles (2 and 3 authors), one unsupported `<person>`, one truncated article. */
  private val document: String =
    """<?xml version="1.0" encoding="UTF-8"?>
      |<dblp>
      |<article key="journals/t/1" mdate="2021-01-01">
      |  <author>Alice Smith</author>
      |  <author>Bob Jones</author>
      |  <title>A Deterministic Article</title>
      |  <year>2021</year>
      |  <journal>Journal of Tests</journal>
      |  <ee>https://doi.org/10.1016/S0021-9258(19)52451-6</ee>
      |</article>
      |<article key="conf/t/2" mdate="2022-01-01">
      |  <author>Carol White</author>
      |  <author>Dan Brown</author>
      |  <author>Eve Green</author>
      |  <title>Another Deterministic Article</title>
      |  <year>2022</year>
      |  <booktitle>Proceedings of Tests</booktitle>
      |</article>
      |<person key="homepages/t/1"><name>Not A Publication</name></person>
      |<article key="journals/t/3"><title>Truncated Article</title>
      |""".stripMargin

  private def rejectLines(code: String): Vector[String] =
    JobTestSupport.readLines(paths.rejectDir(DblpExtractJob.JobName, code))

  private def decodeRejects(code: String): Vector[RejectRecord] =
    rejectLines(code).map { line =>
      JsonCodecs.decodeEither[RejectRecord](line) match {
        case Right(record) => record
        case Left(problem) => fail("reject line does not decode: " + problem + " in " + line)
      }
    }

  /** Read one named output directory, `<jobDir>/<outputName>/part-<taskid>`.
    *
    * The relative path handed to `writeAt` ends in `part`, so `MultipleOutputs` produces
    * `part-m-00000` inside the named-output directory; reading that directory keeps the assertion
    * independent of the task attempt id.
    */
  private def outputLines(outputName: String): Vector[String] =
    JobTestSupport.readLines(paths.outputDir(DblpExtractJob.JobName, outputName))

  private def outputRecords[A](outputName: String)(implicit
      reader: upickle.default.Reader[A]
  ): Vector[A] =
    outputLines(outputName).map { line =>
      JsonCodecs.decodeEither[A](line) match {
        case Right(value) => value
        case Left(problem) => fail("output line does not decode: " + problem + " in " + line)
      }
    }

  private def runJob(): Job = {
    val input = JobTestSupport.writeFile(root.resolve("input"), "dblp.xml", document)
    conf.set(DblpExtractJob.InputPathsKey, input.toString)
    val job = DblpExtractJob.run(conf, manifest)
    assert(job.waitForCompletion(true), "the DBLP extraction job must succeed")
    job
  }

  test("one real job extracts work, author-mention and typed reject outputs with exact counters") {
    val job = runJob()
    val counters = job.getCounters

    // Four input items: two accepted articles, one unsupported element, one truncated record.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 4L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.ConflictRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedPairRecords), 0L)

    val works = outputRecords[WorkRecord](JobOutputs.Work)
    val mentions = outputRecords[AuthorMention](JobOutputs.AuthorMention)

    // The work count is the accepted count, and the mention count is the sum of author positions.
    assertEquals(works.size, 2)
    assertEquals(
      works.size.toLong,
      JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords)
    )
    assertEquals(mentions.size, 5)
    assertEquals(mentions.map(_.position).sorted, Vector(0, 0, 1, 1, 2))
    assertEquals(works.map(_.source).distinct, Vector(SourceType.Dblp))
    assertEquals(works.map(_.sourceRecordId).sorted, Vector("conf/t/2", "journals/t/1"))
    assertEquals(
      works.map(work => work.sourceRecordId -> work.doi).toMap,
      Map(
        "journals/t/1" -> Some("10.1016/s0021-9258(19)52451-6"),
        "conf/t/2" -> None
      )
    )
  }

  test("writes one venue per accepted record that names one, with the stable venue id") {
    val works = outputRecords[WorkRecord](JobOutputs.Work)
    val venues = outputRecords[Venue](JobOutputs.Venue)

    // Both fixture articles name a venue (`journal` on one, `booktitle` on the other), so the
    // venue output has one record per accepted work. The count is derived from the output, not
    // from a counter: no counter is added for it.
    assertEquals(venues.size, works.size)
    assertEquals(
      venues.map(_.name).sorted,
      Vector("Journal of Tests", "Proceedings of Tests")
    )
    assertEquals(
      venues.map(_.normalizedName).sorted,
      Vector("journal of tests", "proceedings of tests")
    )
    assertEquals(venues.map(_.venueType).sorted, Vector(Some("article"), Some("article")))
    assertEquals(venues.map(_.issn), Vector(None, None))
    assertEquals(venues.map(_.publisher), Vector(None, None))

    val journalVenue = venues.find(_.name == "Journal of Tests").get
    assertEquals(
      journalVenue.venueId,
      HadoopStableIds.venueId(SourceType.Dblp, NameNormalizer.normalizeTitle("Journal of Tests"))
    )
    assert(StableId.isValid(journalVenue.venueId), journalVenue.venueId)

    // The id is stable: normalising the same source name twice yields the same id.
    assertEquals(
      HadoopStableIds.venueId(SourceType.Dblp, journalVenue.normalizedName),
      journalVenue.venueId
    )

    // The venue carries the provenance of the work that named it, including its DBLP key.
    val journalWork = works.find(_.sourceRecordId == "journals/t/1").get
    assertEquals(journalVenue.provenance.sourceRecordId, "journals/t/1")
    assertEquals(journalVenue.provenance.pipelineRunId, manifest.runId)
    assertEquals(journalVenue.provenance.snapshotId, manifest.snapshotId)
    assertEquals(journalVenue.provenance.transformVersion, manifest.transformVersion)
    assertEquals(journalWork.venueId, Some(journalVenue.venueId))
    assertEquals(journalVenue.schemaVersion, SchemaVersion.Current)
  }

  test("every accepted record decodes and carries provenance from the manifest") {
    val works = outputRecords[WorkRecord](JobOutputs.Work)
    assert(works.nonEmpty, "the work output must not be empty")
    works.foreach { work =>
      assertEquals(work.provenance.pipelineRunId, manifest.runId)
      assertEquals(work.provenance.snapshotId, manifest.snapshotId)
      assertEquals(work.provenance.transformVersion, manifest.transformVersion)
      assert(work.authors.nonEmpty, work.workId)
      work.authors.foreach { mention =>
        assertEquals(mention.provenance.pipelineRunId, manifest.runId)
        assertEquals(mention.workId, work.workId)
      }
    }
  }

  test("each rejected record lands in the versioned reject tree with its own reason code") {
    val unsupported = decodeRejects(ReasonCodes.DblpUnsupportedRecordType)
    val truncated = decodeRejects(ReasonCodes.DblpTruncatedRecord)
    assertEquals(unsupported.size, 1)
    assertEquals(truncated.size, 1)
    assertEquals(unsupported.head.reasonCode, ReasonCodes.DblpUnsupportedRecordType)
    assertEquals(truncated.head.reasonCode, ReasonCodes.DblpTruncatedRecord)
    assert(unsupported.head.sourceName == DblpExtractJob.SourceName)
    assertEquals(unsupported.head.provenance.pipelineRunId, manifest.runId)
    assertEquals(unsupported.head.snapshotId, manifest.snapshotId)
    assert(unsupported.head.rawSha256.nonEmpty)
  }

  test("a second run without overwrite is refused and leaves the first output in place") {
    val before = outputLines(JobOutputs.Work)
    assert(before.nonEmpty, "the first run must have written work records")

    val failure = intercept[IllegalStateException] {
      val _ = DblpExtractJob.run(conf, manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )

    val after = outputLines(JobOutputs.Work)
    assertEquals(after, before)
    assertEquals(outputRecords[WorkRecord](JobOutputs.Work).size, 2)
  }
}
