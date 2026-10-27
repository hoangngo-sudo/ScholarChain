package dev.scholarchain.hadoop.cluster

import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapred.JobConf
import org.apache.hadoop.mapred.MiniMRCluster
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.TaskCounter

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.AuthorPaperRecord
import dev.scholarchain.hadoop.contract.CoauthorPairObservation
import dev.scholarchain.hadoop.contract.HadoopPublicationTeam
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.job.DblpExtractJob
import dev.scholarchain.hadoop.job.GraphExportPrepJob
import dev.scholarchain.hadoop.job.JobTestSupport
import dev.scholarchain.hadoop.job.PublicationTeamJob

// End-to-end Phase 4 suite on one real mini YARN cluster.
//
// This suite is deliberately not a LocalJobRunner suite: its purpose is to prove that the
// production jobs run through Job.waitForCompletion with mapreduce.framework.name=yarn, a
// job_... id and real map/reduce task counters. The cluster is started once in beforeAll and
// shut down in afterAll; no test starts another one.
//
// The classpath available to YARN containers is the forked test JVM's own java.class.path,
// because MiniYARNCluster sets yarn.is.minicluster=true and MRApps uses java.class.path in that
// mode. That is what makes the project's classes and the test-scope Hadoop jars visible to the
// application master and the task containers.
//
// Fixtures are inline and tiny: one multi-record DBLP document (two complete articles, one
// unsupported person element and one truncated article), then the typed outputs of the first job
// feed the second, and the work/author-paper/team/pair-observation outputs of the first two feed
// the third. Every value is deterministic; no test reads a clock or a random source.
class MiniClusterIntegrationSpec extends munit.FunSuite {

  override def munitTimeout: Duration = 10.minutes

  private val root = JobTestSupport.tempDir("mini-cluster")
  private val extractionBase = root.resolve("extraction-primary")
  private val extractionDeterminismBase = root.resolve("extraction-determinism")
  private val teamBase = root.resolve("team")
  private val exportBase = root.resolve("export")

  private var cluster: MiniMRCluster = null
  private var clusterSettings: Vector[(String, String)] = Vector.empty
  private var inputFile: NioPath = null

  // Two complete articles (two and three authors), one unsupported <person>, one truncated
  // article. The scanner therefore yields four input items: two accepted and two rejected.
  private val dblpDocument: String =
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

  override def beforeAll(): Unit = {
    val bootstrap = new Configuration()
    bootstrap.set("fs.defaultFS", "file:///")
    bootstrap.set("hadoop.tmp.dir", root.resolve("hadoop-tmp").toString)
    bootstrap.set("mapreduce.cluster.local.dir", root.resolve("mapreduce-local").toString)

    val clusterJobConf = new JobConf(bootstrap)
    clusterJobConf.set("fs.defaultFS", "file:///")
    clusterJobConf.set("hadoop.tmp.dir", root.resolve("hadoop-tmp").toString)
    clusterJobConf.set("mapreduce.cluster.local.dir", root.resolve("mapreduce-local").toString)

    cluster =
      try {
        new MiniMRCluster(
          2,
          "file:///",
          1,
          null.asInstanceOf[Array[String]],
          null.asInstanceOf[Array[String]],
          clusterJobConf
        )
      } catch {
        case failure: Throwable =>
          throw new IllegalStateException(
            "MiniMRCluster startup failed: " + failure.toString,
            failure
          )
      }

    val merged = new Configuration()
    val clusterJob = cluster.createJobConf()
    clusterJob.iterator().asScala.foreach { entry =>
      merged.set(entry.getKey, entry.getValue)
    }
    merged.set("fs.defaultFS", "file:///")
    merged.set("hadoop.tmp.dir", root.resolve("hadoop-tmp").toString)
    merged.set("mapreduce.cluster.local.dir", root.resolve("mapreduce-local").toString)
    merged.setBoolean("yarn.is.minicluster", true)
    merged.setBoolean("mapreduce.job.complete.cancel.delegation.tokens", false)

    val framework = merged.get("mapreduce.framework.name")
    if (framework != "yarn") {
      throw new IllegalStateException(
        "MiniMRCluster did not configure mapreduce.framework.name=yarn; observed '" +
          framework + "'"
      )
    }

    clusterSettings = merged
      .iterator()
      .asScala
      .map(entry => entry.getKey -> entry.getValue)
      .toVector
      .sortBy(_._1)
    inputFile = JobTestSupport.writeFile(root.resolve("input"), "dblp.xml", dblpDocument)
  }

  override def afterAll(): Unit = {
    try {
      if (cluster != null) cluster.shutdown()
    } finally {
      cluster = null
      val cleanup = new Configuration()
      cleanup.set("fs.defaultFS", "file:///")
      JobTestSupport.deleteTree(cleanup, root)
    }
  }

  private def manifestFor(base: NioPath): RunManifest =
    JobTestSupport.manifest(base, reducers = Map(RunManifest.DefaultReducerKey -> 1))

  private def jobConfiguration(manifest: RunManifest): Configuration = {
    val conf = new Configuration()
    clusterSettings.foreach { case (key, value) => conf.set(key, value) }
    RunManifest.toConfigurationEntries(manifest).foreach { case (key, value) =>
      conf.set(key, value)
    }
    conf.set("fs.defaultFS", "file:///")
    conf.set("hadoop.tmp.dir", root.resolve("hadoop-tmp").toString)
    conf.set("mapreduce.cluster.local.dir", root.resolve("mapreduce-local").toString)
    conf.setBoolean("yarn.is.minicluster", true)
    conf.setBoolean("mapreduce.job.complete.cancel.delegation.tokens", false)
    conf
  }

  private def runExtraction(base: NioPath): Job = {
    val manifest = manifestFor(base)
    val conf = jobConfiguration(manifest)
    conf.set(DblpExtractJob.InputPathsKey, inputFile.toString)
    val job = DblpExtractJob.run(conf, manifest)
    assert(
      job.waitForCompletion(true),
      "DblpExtractJob must complete on the mini YARN cluster"
    )
    job
  }

  private def runTeam(): Job = {
    val _ = extractionJob
    val workInput = JobPaths(manifestFor(extractionBase))
      .outputDir(DblpExtractJob.JobName, JobOutputs.Work)
    val manifest = manifestFor(teamBase)
    val conf = jobConfiguration(manifest)
    conf.set(PublicationTeamJob.InputPathsKey, workInput.toString)
    val job = PublicationTeamJob.run(conf, manifest)
    assert(
      job.waitForCompletion(true),
      "PublicationTeamJob must complete on the mini YARN cluster"
    )
    job
  }

  private def runExport(): Job = {
    val _ = extractionJob
    val _ = teamJob
    val extractionPaths = JobPaths(manifestFor(extractionBase))
    val teamPaths = JobPaths(manifestFor(teamBase))
    val inputs = Vector(
      extractionPaths.outputDir(DblpExtractJob.JobName, JobOutputs.Work),
      teamPaths.outputDir(PublicationTeamJob.JobName, JobOutputs.AuthorPaperOutput),
      teamPaths.outputDir(PublicationTeamJob.JobName, JobOutputs.TeamOutput),
      teamPaths.outputDir(PublicationTeamJob.JobName, JobOutputs.PairObservationOutput)
    ).map(path => path.toString).mkString(",")
    val manifest = manifestFor(exportBase)
    val conf = jobConfiguration(manifest)
    conf.set(GraphExportPrepJob.InputPathsKey, inputs)
    val job = GraphExportPrepJob.run(conf, manifest)
    assert(
      job.waitForCompletion(true),
      "GraphExportPrepJob must complete on the mini YARN cluster"
    )
    job
  }

  private lazy val extractionJob: Job = runExtraction(extractionBase)

  private lazy val teamJob: Job = runTeam()

  private lazy val exportJob: Job = runExport()

  private def assertYarnExecution(
      job: Job,
      expectedMapInputRecords: Long,
      expectedReduceInputGroups: Long,
      expectedReduceTasks: Int
  ): Unit = {
    assertEquals(job.getConfiguration.get("mapreduce.framework.name"), "yarn")
    assert(job.getJobID != null, "the job must carry a job id")
    assert(
      job.getJobID.toString.startsWith("job_"),
      "expected a job_... id, got " + job.getJobID
    )
    assertEquals(job.getNumReduceTasks, expectedReduceTasks, "reduce task count")
    assert(expectedMapInputRecords > 0L, "the fixture must produce map input")
    val counters = job.getCounters
    assertEquals(
      counters.findCounter(TaskCounter.MAP_INPUT_RECORDS).getValue,
      expectedMapInputRecords,
      "MAP_INPUT_RECORDS"
    )
    assertEquals(
      counters.findCounter(TaskCounter.REDUCE_INPUT_GROUPS).getValue,
      expectedReduceInputGroups,
      "REDUCE_INPUT_GROUPS"
    )
    if (expectedReduceTasks > 0) {
      assert(
        expectedReduceInputGroups > 0L,
        "a reducer job must have non-zero REDUCE_INPUT_GROUPS"
      )
    }
  }

  private def assertPhase4Counters(job: Job, expected: (String, Long)*): Unit = {
    val byName = expected.toMap
    val counters = job.getCounters
    HadoopCounters.all.foreach { name =>
      assertEquals(
        JobTestSupport.counter(counters, name),
        byName.getOrElse(name, 0L),
        "counter " + name
      )
    }
  }

  private def regularFiles(directory: Path): Vector[NioPath] = {
    val base = NioPath.of(directory.toString)
    if (!Files.exists(base)) Vector.empty
    else {
      val stream = Files.walk(base)
      try {
        stream
          .iterator()
          .asScala
          .filter(candidate => Files.isRegularFile(candidate))
          .filter { candidate =>
            val name = candidate.getFileName.toString
            !name.startsWith("_") && !name.startsWith(".")
          }
          .toVector
          .sortBy(_.toString)
      } finally {
        stream.close()
      }
    }
  }

  private def decodeRejects(manifest: RunManifest, code: String): Vector[RejectRecord] = {
    val directory = JobPaths(manifest).rejectDir(DblpExtractJob.JobName, code)
    JobTestSupport.readLines(directory).map { line =>
      JsonCodecs.decodeEither[RejectRecord](line) match {
        case Right(record) => record
        case Left(problem) => fail("reject line does not decode: " + problem + " in " + line)
      }
    }
  }

  private def assertRejectParts(manifest: RunManifest, code: String): Unit = {
    val directory = JobPaths(manifest).rejectDir(DblpExtractJob.JobName, code)
    val expectedShape =
      "/rejects/" + DblpExtractJob.JobName + "/schema-version=" +
        SchemaVersion.Current.toString + "/reason=" + code
    assert(
      directory.toString.endsWith(expectedShape),
      "reject directory must have the versioned shape " + expectedShape + ", got " + directory
    )
    val parts = regularFiles(directory)
    assert(parts.nonEmpty, "no reject part file under " + directory)
    parts.foreach { part =>
      assert(
        part.getFileName.toString.startsWith("part-"),
        "reject file must be a part file, got " + part
      )
    }
  }

  test("DblpExtractJob runs on yarn with exact counters, outputs and typed rejects") {
    val job = extractionJob
    val manifest = manifestFor(extractionBase)
    val paths = JobPaths(manifest)

    assertYarnExecution(job, 4L, 0L, 0)
    assertPhase4Counters(
      job,
      HadoopCounters.InputRecords -> 4L,
      HadoopCounters.AcceptedRecords -> 2L,
      HadoopCounters.RejectedRecords -> 2L,
      HadoopCounters.SchemaFailureRecords -> 2L
    )

    val works = JobTestSupport.readRecords[WorkRecord](
      paths.outputDir(DblpExtractJob.JobName, JobOutputs.Work)
    )
    val mentions = JobTestSupport.readRecords[AuthorMention](
      paths.outputDir(DblpExtractJob.JobName, JobOutputs.AuthorMention)
    )
    val sourceAuthors = JobTestSupport.readRecords[SourceAuthorRecord](
      paths.outputDir(DblpExtractJob.JobName, JobOutputs.SourceAuthor)
    )
    assertEquals(works.size, 2, "two accepted DBLP articles")
    assertEquals(mentions.size, 5, "five author positions")
    assertEquals(sourceAuthors.size, 5, "five source-author observations")
    works.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    mentions.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    sourceAuthors.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))

    val unsupported = decodeRejects(manifest, ReasonCodes.DblpUnsupportedRecordType)
    val truncated = decodeRejects(manifest, ReasonCodes.DblpTruncatedRecord)
    assertEquals(unsupported.size, 1)
    assertEquals(truncated.size, 1)
    (unsupported ++ truncated).foreach { record =>
      assertEquals(record.provenance.pipelineRunId, manifest.runId)
      assertEquals(record.snapshotId, manifest.snapshotId)
      assertEquals(record.schemaVersion, SchemaVersion.Current)
      assert(record.rawSha256.nonEmpty, "every reject must carry a raw SHA-256")
    }
    assertRejectParts(manifest, ReasonCodes.DblpUnsupportedRecordType)
    assertRejectParts(manifest, ReasonCodes.DblpTruncatedRecord)
  }

  test("PublicationTeamJob runs on yarn with a real shuffle and exact counters") {
    val job = teamJob
    val manifest = manifestFor(teamBase)
    val paths = JobPaths(manifest)

    assert(job.getNumReduceTasks >= 1, "the team job must run at least one reducer")
    // Two accepted works, so two distinct work ids cross the shuffle as two groups.
    assertYarnExecution(job, 2L, 2L, 1)
    assertEquals(
      job.getCounters.findCounter(TaskCounter.MAP_OUTPUT_RECORDS).getValue,
      2L,
      "one map output per work proves the shuffle"
    )
    assertEquals(
      job.getCounters.findCounter(TaskCounter.REDUCE_INPUT_RECORDS).getValue,
      2L,
      "every work reaches the reducer"
    )
    assertPhase4Counters(
      job,
      HadoopCounters.InputRecords -> 2L,
      HadoopCounters.AcceptedRecords -> 2L,
      HadoopCounters.EmittedPairRecords -> 4L
    )

    val teams = JobTestSupport.readRecords[HadoopPublicationTeam](
      paths.outputDir(PublicationTeamJob.JobName, JobOutputs.TeamOutput)
    )
    val authorPapers = JobTestSupport.readRecords[AuthorPaperRecord](
      paths.outputDir(PublicationTeamJob.JobName, JobOutputs.AuthorPaperOutput)
    )
    val pairs = JobTestSupport.readRecords[CoauthorPairObservation](
      paths.outputDir(PublicationTeamJob.JobName, JobOutputs.PairObservationOutput)
    )
    assertEquals(teams.size, 2, "one team per accepted work")
    assertEquals(authorPapers.size, 5, "one author-paper row per author position")
    assertEquals(pairs.size, 4, "n*(n-1)/2 pairs for the two- and three-author works")
    teams.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    authorPapers.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    pairs.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    assertEquals(
      regularFiles(paths.rejectRoot(PublicationTeamJob.JobName)).size,
      0,
      "the team job writes no rejects for this fixture"
    )
  }

  test("GraphExportPrepJob runs on yarn with a real shuffle and exact partitions") {
    val job = exportJob
    val manifest = manifestFor(exportBase)
    val paths = JobPaths(manifest)

    assertYarnExecution(job, 13L, 13L, 1)
    assertPhase4Counters(
      job,
      HadoopCounters.InputRecords -> 13L,
      HadoopCounters.AcceptedRecords -> 13L
    )

    val counters = job.getCounters
    assertEquals(counters.findCounter(TaskCounter.REDUCE_INPUT_RECORDS).getValue, 13L)
    // The reducer writes through MultipleOutputs, so the built-in REDUCE_OUTPUT_RECORDS
    // counter is zero even though 13 records were exported; the partition file counts below
    // prove the actual output. MAP_OUTPUT_RECORDS and REDUCE_INPUT_RECORDS prove the shuffle.
    assertEquals(counters.findCounter(TaskCounter.MAP_OUTPUT_RECORDS).getValue, 13L)

    val works = JobTestSupport.readRecords[WorkRecord](
      paths.exportDir(GraphExportPrepJob.EntityWork, SourceType.Dblp.code)
    )
    val authorPapers = JobTestSupport.readRecords[AuthorPaperRecord](
      paths.exportDir(GraphExportPrepJob.EntityAuthorPaper, SourceType.Dblp.code)
    )
    val teams = JobTestSupport.readRecords[HadoopPublicationTeam](
      paths.exportDir(GraphExportPrepJob.EntityTeam, SourceType.Dblp.code)
    )
    val pairs = JobTestSupport.readRecords[CoauthorPairObservation](
      paths.exportDir(GraphExportPrepJob.EntityPairObservation, SourceType.Dblp.code)
    )
    assertEquals(works.size, 2, "exported work partition")
    assertEquals(authorPapers.size, 5, "exported author-paper partition")
    assertEquals(teams.size, 2, "exported team partition")
    assertEquals(pairs.size, 4, "exported pair-observation partition")
    works.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    authorPapers.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    teams.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    pairs.foreach(record => assertEquals(record.provenance.pipelineRunId, manifest.runId))
    assertEquals(
      regularFiles(paths.rejectRoot(GraphExportPrepJob.JobName)).size,
      0,
      "the export job writes no reject tree"
    )
  }

  test("DblpExtractJob is byte-deterministic across two output bases") {
    val first = extractionJob
    val second = runExtraction(extractionDeterminismBase)
    assertYarnExecution(second, 4L, 0L, 0)

    val firstManifest = manifestFor(extractionBase)
    val secondManifest = manifestFor(extractionDeterminismBase)
    assertEquals(firstManifest.runId, secondManifest.runId)
    assertEquals(firstManifest.snapshotId, secondManifest.snapshotId)
    assertEquals(firstManifest.transformVersion, secondManifest.transformVersion)
    assert(
      firstManifest.outputBase != secondManifest.outputBase,
      "the two runs must use different output bases"
    )

    Vector(JobOutputs.Work, JobOutputs.AuthorMention).foreach { outputName =>
      val firstLines = JobTestSupport
        .readLines(JobPaths(firstManifest).outputDir(DblpExtractJob.JobName, outputName))
        .sorted
      val secondLines = JobTestSupport
        .readLines(JobPaths(secondManifest).outputDir(DblpExtractJob.JobName, outputName))
        .sorted
      assert(firstLines.nonEmpty, "output " + outputName + " must not be empty")
      assertEquals(secondLines, firstLines, "output " + outputName + " must match byte for byte")
    }

    assertPhase4Counters(
      second,
      HadoopCounters.InputRecords -> 4L,
      HadoopCounters.AcceptedRecords -> 2L,
      HadoopCounters.RejectedRecords -> 2L,
      HadoopCounters.SchemaFailureRecords -> 2L
    )
    assertEquals(
      JobTestSupport.counter(second.getCounters, HadoopCounters.AcceptedRecords),
      JobTestSupport.counter(first.getCounters, HadoopCounters.AcceptedRecords)
    )
  }
}
