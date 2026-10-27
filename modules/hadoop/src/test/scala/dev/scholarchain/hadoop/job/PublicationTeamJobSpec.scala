package dev.scholarchain.hadoop.job

import java.nio.file.Path as NioPath

import org.apache.hadoop.fs.Path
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
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.NameNormalizer
import dev.scholarchain.hadoop.pair.PairGenerator

/** End-to-end suite for [[PublicationTeamJob]] through `LocalJobRunner`.
  *
  * The job is map plus reduce: the mapper emits `(workId, canonical work JSON)` and the reducer
  * owns one work-id group, so every run here asserts the shuffle counters (`MAP_OUTPUT_RECORDS`,
  * `REDUCE_INPUT_RECORDS`, `REDUCE_INPUT_GROUPS`) as well as the Phase 4 counters. A manifest that
  * resolves to zero reducers is refused.
  *
  * The main fixture is four works with 1, 2, 3 and 5 authors. The unordered-pair counts of those
  * sizes are 0, 1, 3 and 10, so the sum is 14 and every count is asserted separately as well as in
  * total. A fifth, separate run uses one 500-author work: 500 * 499 / 2 = 124,750 pairs, which
  * proves the fan-out is the exact quadratic count and that the job finishes on a team far above
  * the manifest cap of 100. One further run delivers the same work twice, which must collapse into
  * one team and one `DUPLICATE_RECORDS` increment, and one run uses a zero-author work, which must
  * produce no team and no reject.
  *
  * Every run uses its own temporary output base, because the job refuses to write into an existing
  * run directory. Input is written as `work` JSON lines, exactly the shape the normalisation jobs
  * produce, so the job is exercised on its real upstream contract.
  */
class PublicationTeamJobSpec extends munit.FunSuite {

  private val mainRoot = JobTestSupport.tempDir("publication-team")
  private val largeRoot = JobTestSupport.tempDir("publication-team-large")
  private val determinismFirstRoot = JobTestSupport.tempDir("publication-team-first")
  private val determinismSecondRoot = JobTestSupport.tempDir("publication-team-second")
  private val blankWorkIdRoot = JobTestSupport.tempDir("publication-team-blank-work-id")
  private val missingKeyRoot = JobTestSupport.tempDir("publication-team-missing-key")
  private val duplicateRoot = JobTestSupport.tempDir("publication-team-duplicate")
  private val duplicateWorkRoot = JobTestSupport.tempDir("publication-team-duplicate-work")
  private val zeroAuthorRoot = JobTestSupport.tempDir("publication-team-zero-author")
  private val pairCapRoot = JobTestSupport.tempDir("publication-team-pair-cap")
  private val atPairCapRoot = JobTestSupport.tempDir("publication-team-pair-cap-at")

  private def manifestFor(base: NioPath): RunManifest =
    JobTestSupport.manifest(base, reducers = Map(RunManifest.DefaultReducerKey -> 1))

  private val manifest: RunManifest = manifestFor(mainRoot)
  private val largeManifest: RunManifest = manifestFor(largeRoot)

  override def afterAll(): Unit = {
    Vector(
      mainRoot,
      largeRoot,
      determinismFirstRoot,
      determinismSecondRoot,
      blankWorkIdRoot,
      missingKeyRoot,
      duplicateRoot,
      duplicateWorkRoot,
      zeroAuthorRoot,
      pairCapRoot,
      atPairCapRoot
    ).foreach(root => JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), root))
  }

  // --- fixtures ------------------------------------------------------------

  /** One author mention with the stable id the normalisation job would have written. */
  private def mention(workId: String, position: Int, name: String): AuthorMention = {
    val normalized = NameNormalizer.normalizeName(name)
    AuthorMention(
      authorMentionId = HadoopStableIds.authorMentionId(workId, position, normalized),
      workId = workId,
      displayName = name,
      normalizedName = normalized,
      position = position,
      orcid = None,
      dblpAuthorId = None,
      openalexAuthorId = None,
      affiliationInstitutionIds = Vector.empty,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, workId)
    )
  }

  /** One work with `authorCount` authors at positions `0 until authorCount`. */
  private def work(
      workId: String,
      authorCount: Int,
      year: Int,
      namePrefix: String = "author"
  ): WorkRecord =
    WorkRecord(
      workId = workId,
      source = SourceType.OpenAlex,
      sourceRecordId = workId,
      title = "Work " + workId,
      normalizedTitle = "work " + workId,
      year = Some(year),
      venueId = None,
      doi = None,
      arxivId = None,
      authors = (0 until authorCount)
        .map(index => mention(workId, index, namePrefix + " " + index))
        .toVector,
      abstractTextRef = None,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, workId)
    )

  private val oneAuthor: WorkRecord = work("work-1", 1, 2019)
  private val twoAuthors: WorkRecord = work("work-2", 2, 2020)
  private val threeAuthors: WorkRecord = work("work-3", 3, 2021)
  private val fiveAuthors: WorkRecord = work("work-5", 5, 2022)
  private val smallWorks: Vector[WorkRecord] =
    Vector(oneAuthor, twoAuthors, threeAuthors, fiveAuthors)

  // --- run and read helpers ------------------------------------------------

  /** Write one `work` part file and run the job into `base`. */
  private def runJob(
      base: NioPath,
      works: Vector[WorkRecord],
      runManifest: RunManifest
  ): Job = {
    val inputDir = base.resolve("input").resolve(JobOutputs.Work)
    JobTestSupport.writeFile(
      inputDir,
      "part-m-00000",
      works.map(record => JsonCodecs.encode(record)).mkString("", "\n", "\n")
    )
    val conf = JobTestSupport.localConf(runManifest)
    conf.set(PublicationTeamJob.InputPathsKey, inputDir.toString)
    val job = PublicationTeamJob.run(conf, runManifest)
    assert(job.waitForCompletion(true), "the publication-team job must succeed")
    job
  }

  private def jobPaths(base: NioPath): JobPaths = JobPaths(manifestFor(base))

  private def outputDir(base: NioPath, outputName: String): Path =
    jobPaths(base).outputDir(PublicationTeamJob.JobName, outputName)

  private def lines(base: NioPath, outputName: String): Vector[String] =
    JobTestSupport.readLines(outputDir(base, outputName))

  private def teams(base: NioPath): Vector[HadoopPublicationTeam] =
    JobTestSupport.readRecords[HadoopPublicationTeam](outputDir(base, JobOutputs.TeamOutput))

  private def authorPapers(base: NioPath): Vector[AuthorPaperRecord] =
    JobTestSupport.readRecords[AuthorPaperRecord](outputDir(base, JobOutputs.AuthorPaperOutput))

  private def pairs(base: NioPath): Vector[CoauthorPairObservation] =
    JobTestSupport.readRecords[CoauthorPairObservation](
      outputDir(base, JobOutputs.PairObservationOutput)
    )

  private def counter(job: Job, name: String): Long =
    JobTestSupport.counter(job.getCounters, name)

  private def taskCounter(job: Job, name: TaskCounter): Long =
    job.getCounters.findCounter(name).getValue

  private lazy val mainJob: Job = runJob(mainRoot, smallWorks, manifest)

  // --- the main run --------------------------------------------------------

  test("a map-plus-reduce run shuffles by work id and emits the exact pair counts") {
    assertEquals(
      mainJob.getNumReduceTasks,
      1,
      "the job must declare a positive reduce task count explicitly"
    )
    assertEquals(PublicationTeamJob.reducersFor(manifest), 1)
    assertEquals(
      taskCounter(mainJob, TaskCounter.MAP_OUTPUT_RECORDS),
      4L,
      "one map output per work"
    )
    assertEquals(
      taskCounter(mainJob, TaskCounter.REDUCE_INPUT_RECORDS),
      4L,
      "every work crosses the shuffle"
    )
    assertEquals(
      taskCounter(mainJob, TaskCounter.REDUCE_INPUT_GROUPS),
      4L,
      "one group per distinct work id"
    )
    assertEquals(counter(mainJob, HadoopCounters.InputRecords), 4L)
    assertEquals(counter(mainJob, HadoopCounters.AcceptedRecords), 4L)
    assertEquals(counter(mainJob, HadoopCounters.RejectedRecords), 0L)
    assertEquals(counter(mainJob, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(counter(mainJob, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(counter(mainJob, HadoopCounters.OversizeAuthorTeamRecords), 0L)
    assertEquals(counter(mainJob, HadoopCounters.SchemaFailureRecords), 0L)
    assertEquals(counter(mainJob, HadoopCounters.EmittedPairRecords), 14L)

    assertEquals(teams(mainRoot).size, 4, "one team per work")
    assertEquals(authorPapers(mainRoot).size, 11, "1 + 2 + 3 + 5 author-paper rows")

    val emitted = pairs(mainRoot)
    assertEquals(emitted.size, 14, "0 + 1 + 3 + 10 pairs")
    assertEquals(emitted.size.toLong, counter(mainJob, HadoopCounters.EmittedPairRecords))
    val perWork = emitted.groupBy(_.workId).view.mapValues(_.size).toMap
    assertEquals(perWork.getOrElse(oneAuthor.workId, 0), 0)
    assertEquals(perWork.getOrElse(twoAuthors.workId, 0), 1)
    assertEquals(perWork.getOrElse(threeAuthors.workId, 0), 3)
    assertEquals(perWork.getOrElse(fiveAuthors.workId, 0), 10)
    assertEquals(PairGenerator.pairCount(1), 0L)
    assertEquals(PairGenerator.pairCount(2), 1L)
    assertEquals(PairGenerator.pairCount(3), 3L)
    assertEquals(PairGenerator.pairCount(5), 10L)
  }

  test("every team carries the ordered mention ids, the size and the work provenance") {
    val emitted = teams(mainRoot)
    smallWorks.foreach { fixture =>
      val team = emitted
        .find(candidate => candidate.workId == fixture.workId)
        .getOrElse(fail("no team for " + fixture.workId))
      val expectedIds = fixture.authors.sortBy(_.position).map(_.authorMentionId)
      assertEquals(team.orderedAuthorMentionIds, expectedIds)
      assertEquals(team.teamSize, fixture.authors.size)
      assertEquals(team.teamId, HadoopStableIds.publicationTeamId(fixture.workId, expectedIds))
      assertEquals(team.year, fixture.year)
      assertEquals(team.source, fixture.source)
      assertEquals(team.schemaVersion, SchemaVersion.Current)
      assertEquals(team.provenance.pipelineRunId, manifest.runId)
      assertEquals(team.provenance.snapshotId, manifest.snapshotId)
      assertEquals(team.provenance.transformVersion, manifest.transformVersion)
    }
  }

  test("one author-paper row is written per author position") {
    val emitted = authorPapers(mainRoot)
    smallWorks.foreach { fixture =>
      val rows = emitted.filter(row => row.workId == fixture.workId)
      assertEquals(rows.size, fixture.authors.size)
      assertEquals(
        rows.map(row => (row.position, row.authorMentionId)).sortBy(entry => entry._1),
        fixture.authors.map(author => (author.position, author.authorMentionId)).sortBy(_._1)
      )
      rows.foreach { row =>
        assertEquals(row.year, fixture.year)
        assertEquals(row.source, fixture.source)
        assertEquals(row.schemaVersion, SchemaVersion.Current)
        assertEquals(row.provenance.pipelineRunId, manifest.runId)
      }
    }
  }

  test("pair observations are canonically ordered with the matching positions and year") {
    val emitted = pairs(mainRoot)
    emitted.foreach { pair =>
      val fixture = smallWorks
        .find(candidate => candidate.workId == pair.workId)
        .getOrElse(fail("no work fixture for " + pair.workId))
      val mentionA = fixture.authors
        .find(author => author.position == pair.positionA)
        .getOrElse(fail("no mention at position " + pair.positionA))
      val mentionB = fixture.authors
        .find(author => author.position == pair.positionB)
        .getOrElse(fail("no mention at position " + pair.positionB))
      assertEquals(mentionA.authorMentionId, pair.mentionAId)
      assertEquals(mentionB.authorMentionId, pair.mentionBId)
      assert(
        pair.mentionAId.compareTo(pair.mentionBId) < 0,
        "the mention ids of a pair are distinct and in ascending order"
      )
      assertEquals(
        pair.pairObservationId,
        HadoopStableIds.coauthorPairObservationId(pair.mentionAId, pair.mentionBId, pair.workId)
      )
      assertEquals(pair.year, fixture.year)
      assertEquals(pair.source, fixture.source)
      assertEquals(pair.schemaVersion, SchemaVersion.Current)
      assertEquals(pair.provenance.pipelineRunId, manifest.runId)
    }

    val fiveAuthorPairs = emitted.filter(pair => pair.workId == fiveAuthors.workId)
    val expected =
      PairGenerator.pairs(fiveAuthors.authors.sortBy(_.position).map(_.authorMentionId))
    assertEquals(
      fiveAuthorPairs.map(pair => (pair.mentionAId, pair.mentionBId)),
      expected,
      "the five-author pairs are written in the canonical sorted order"
    )
  }

  // --- scale ---------------------------------------------------------------

  test("a five-hundred-author work yields 124750 pairs and one oversize team") {
    val job = runJob(largeRoot, Vector(work("work-500", 500, 2023, "big")), largeManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(counter(job, HadoopCounters.AcceptedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 0L)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 124750L)
    assertEquals(
      counter(job, HadoopCounters.OversizeAuthorTeamRecords),
      1L,
      "a 500-author team exceeds the manifest cap of 100"
    )

    val emittedTeams = teams(largeRoot)
    assertEquals(emittedTeams.size, 1)
    assertEquals(emittedTeams.head.teamSize, 500)
    assertEquals(emittedTeams.head.orderedAuthorMentionIds.size, 500)
    assertEquals(emittedTeams.head.orderedAuthorMentionIds.distinct.size, 500)

    assertEquals(authorPapers(largeRoot).size, 500)

    val emittedPairs = pairs(largeRoot)
    assertEquals(emittedPairs.size, 124750)
    assertEquals(emittedPairs.size.toLong, PairGenerator.pairCount(500))
    assertEquals(
      emittedPairs.map(pair => (pair.mentionAId, pair.mentionBId)),
      emittedPairs.map(pair => (pair.mentionAId, pair.mentionBId)).sorted,
      "the written pairs are in canonical sorted order"
    )
    assertEquals(
      emittedPairs.map(_.pairObservationId).distinct.size,
      124750,
      "distinct author pairs have distinct observation ids"
    )
    emittedPairs.foreach(pair => assertEquals(pair.year, Some(2023)))
  }

  // --- determinism and guards ---------------------------------------------

  test("the same input in two output bases produces identical sorted lines per output") {
    val first = runJob(determinismFirstRoot, smallWorks, manifestFor(determinismFirstRoot))
    val second = runJob(determinismSecondRoot, smallWorks, manifestFor(determinismSecondRoot))
    Vector(
      JobOutputs.TeamOutput,
      JobOutputs.AuthorPaperOutput,
      JobOutputs.PairObservationOutput
    ).foreach { outputName =>
      val firstLines = lines(determinismFirstRoot, outputName).sorted
      val secondLines = lines(determinismSecondRoot, outputName).sorted
      assert(firstLines.nonEmpty, "output " + outputName + " must not be empty")
      assertEquals(secondLines, firstLines, "output " + outputName + " must be byte-identical")
    }
    assertEquals(
      counter(first, HadoopCounters.EmittedPairRecords),
      counter(second, HadoopCounters.EmittedPairRecords)
    )
    assertEquals(
      counter(first, HadoopCounters.AcceptedRecords),
      counter(second, HadoopCounters.AcceptedRecords)
    )
  }

  test("a second run without overwrite is refused and leaves the first output in place") {
    assert(mainJob.getNumReduceTasks >= 1, "the job must keep its reduce phase")
    val before = lines(mainRoot, JobOutputs.PairObservationOutput)
    assert(before.nonEmpty, "the first run must have written pair observations")

    val failure = intercept[IllegalStateException] {
      val _ = PublicationTeamJob.run(JobTestSupport.localConf(manifest), manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )
    assertEquals(lines(mainRoot, JobOutputs.PairObservationOutput), before)
  }

  test("a work with a blank work id lands in the versioned reject tree") {
    val runManifest = manifestFor(blankWorkIdRoot)
    val job = runJob(blankWorkIdRoot, Vector(work("", 2, 2020, "blank")), runManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.AcceptedRecords), 0L)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 0L)
    assertEquals(counter(job, HadoopCounters.MissingKeyRecords), 0L)

    val rejectLines = JobTestSupport.readLines(
      JobPaths(runManifest).rejectDir(
        PublicationTeamJob.JobName,
        ReasonCodes.TeamMissingWorkId
      )
    )
    assertEquals(rejectLines.size, 1)
    val record = JsonCodecs.decodeEither[RejectRecord](rejectLines.head) match {
      case Right(value) => value
      case Left(problem) => fail("reject line does not decode: " + problem)
    }
    assertEquals(record.reasonCode, ReasonCodes.TeamMissingWorkId)
    assertEquals(record.snapshotId, runManifest.snapshotId)
    assertEquals(record.transformVersion, runManifest.transformVersion)

    assertEquals(lines(blankWorkIdRoot, JobOutputs.TeamOutput).size, 0)
    assertEquals(lines(blankWorkIdRoot, JobOutputs.AuthorPaperOutput).size, 0)
    assertEquals(lines(blankWorkIdRoot, JobOutputs.PairObservationOutput).size, 0)
  }

  test("a work above the pair-expansion cap keeps its evidence and writes one typed reject") {
    // Three authors expand into 3 pairs, which is above a cap of 2. The team and its author-paper
    // rows are linear in the team size and are still written; only the quadratic expansion is
    // refused, once, with a typed reject.
    val runManifest = JobTestSupport.manifest(
      pairCapRoot,
      reducers = Map(RunManifest.DefaultReducerKey -> 1),
      maxPairsPerWork = 2
    )
    val job = runJob(pairCapRoot, Vector(threeAuthors), runManifest)

    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(counter(job, HadoopCounters.AcceptedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 0L)
    assertEquals(counter(job, HadoopCounters.OversizeAuthorTeamRecords), 1L)
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(counter(job, HadoopCounters.SchemaFailureRecords), 0L)
    assertEquals(counter(job, HadoopCounters.DuplicateRecords), 0L)

    assertEquals(teams(pairCapRoot).size, 1, "the team is still emitted")
    assertEquals(authorPapers(pairCapRoot).size, 3, "every author-paper row is still emitted")
    assertEquals(pairs(pairCapRoot).size, 0, "no pair may be expanded past the cap")

    val rejects = JobTestSupport.readRecords[RejectRecord](
      JobPaths(runManifest).rejectDir(
        PublicationTeamJob.JobName,
        ReasonCodes.TeamPairExpansionExceeded
      )
    )
    assertEquals(rejects.size, 1, "exactly one reject per affected work")
    assertEquals(rejects.head.reasonCode, ReasonCodes.TeamPairExpansionExceeded)
    assertEquals(rejects.head.snapshotId, runManifest.snapshotId)
    assert(rejects.head.provenance.sourceRecordId.isEmpty)
    assertEquals(teams(pairCapRoot).head.teamSize, 3)
  }

  test("a team exactly at the pair cap is still expanded") {
    val runManifest = JobTestSupport.manifest(
      atPairCapRoot,
      reducers = Map(RunManifest.DefaultReducerKey -> 1),
      maxPairsPerWork = 3
    )
    val job = runJob(atPairCapRoot, Vector(threeAuthors), runManifest)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 3L)
    assertEquals(counter(job, HadoopCounters.OversizeAuthorTeamRecords), 0L)
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 0L)
    assertEquals(pairs(atPairCapRoot).size, 3)
  }

  test("a blank mention id is counted as a missing key and never named") {
    val runManifest = manifestFor(missingKeyRoot)
    val fixture = work("work-gap", 2, 2021, "gap")
    val broken = fixture.copy(
      authors = fixture.authors.updated(1, fixture.authors(1).copy(authorMentionId = ""))
    )
    val job = runJob(missingKeyRoot, Vector(broken), runManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(counter(job, HadoopCounters.AcceptedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.MissingKeyRecords), 1L)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 0L)
    assertEquals(counter(job, HadoopCounters.DuplicateRecords), 0L)

    val keptIds = Vector(fixture.authors.head.authorMentionId)
    val emittedTeams = teams(missingKeyRoot)
    assertEquals(emittedTeams.size, 1)
    assertEquals(emittedTeams.head.orderedAuthorMentionIds, keptIds)
    assertEquals(emittedTeams.head.teamSize, 1)
    assertEquals(authorPapers(missingKeyRoot).size, 1)
    assertEquals(pairs(missingKeyRoot).size, 0)
  }

  test("a repeated mention id keeps its pair and is counted as a duplicate") {
    val runManifest = manifestFor(duplicateRoot)
    val fixture = work("work-dup", 2, 2022, "dup")
    val repeated = fixture.copy(
      authors = fixture.authors.updated(
        1,
        fixture
          .authors(1)
          .copy(
            authorMentionId = fixture.authors.head.authorMentionId
          )
      )
    )
    val job = runJob(duplicateRoot, Vector(repeated), runManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(counter(job, HadoopCounters.DuplicateRecords), 1L)
    assertEquals(counter(job, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 1L)

    val emittedTeams = teams(duplicateRoot)
    assertEquals(emittedTeams.size, 1)
    assertEquals(emittedTeams.head.teamSize, 2)
    assertEquals(
      emittedTeams.head.orderedAuthorMentionIds,
      Vector(fixture.authors.head.authorMentionId, fixture.authors.head.authorMentionId)
    )
    val emittedPairs = pairs(duplicateRoot)
    assertEquals(emittedPairs.size, 1)
    assertEquals(emittedPairs.head.mentionAId, fixture.authors.head.authorMentionId)
    assertEquals(emittedPairs.head.mentionBId, fixture.authors.head.authorMentionId)
    assertEquals(
      emittedPairs.head.positionA,
      0,
      "the position of a repeated id is its first printed position"
    )
    assertEquals(emittedPairs.head.positionB, 0)
  }

  test("the same work delivered twice collapses into one team and one duplicate observation") {
    val runManifest = manifestFor(duplicateWorkRoot)
    val job = runJob(duplicateWorkRoot, Vector(twoAuthors, twoAuthors), runManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 2L)
    assertEquals(counter(job, HadoopCounters.AcceptedRecords), 1L)
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 0L)
    assertEquals(
      counter(job, HadoopCounters.DuplicateRecords),
      1L,
      "the second value of one work-id group is a duplicate observation"
    )
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 1L)
    assertEquals(taskCounter(job, TaskCounter.MAP_OUTPUT_RECORDS), 2L)
    assertEquals(taskCounter(job, TaskCounter.REDUCE_INPUT_RECORDS), 2L)
    assertEquals(taskCounter(job, TaskCounter.REDUCE_INPUT_GROUPS), 1L)

    assertEquals(teams(duplicateWorkRoot).size, 1, "one team per distinct work id")
    assertEquals(authorPapers(duplicateWorkRoot).size, 2, "one author-paper row per author")
    assertEquals(pairs(duplicateWorkRoot).size, 1, "the pair is emitted once")
    assertEquals(
      lines(duplicateWorkRoot, JobOutputs.TeamOutput).distinct.size,
      1,
      "the two deliveries must not produce two team records"
    )
  }

  test("a work with no author mention yields no team, no rows, no pairs and no reject") {
    val runManifest = manifestFor(zeroAuthorRoot)
    val editorOnly = work("work-editor-only", 0, 2023)
    val job = runJob(zeroAuthorRoot, Vector(editorOnly), runManifest)
    assertEquals(counter(job, HadoopCounters.InputRecords), 1L)
    assertEquals(
      counter(job, HadoopCounters.AcceptedRecords),
      0L,
      "a zero-author work has no team to accept"
    )
    assertEquals(counter(job, HadoopCounters.RejectedRecords), 0L, "it is not a reject")
    assertEquals(counter(job, HadoopCounters.EmittedPairRecords), 0L)
    assertEquals(counter(job, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(
      taskCounter(job, TaskCounter.REDUCE_INPUT_GROUPS),
      1L,
      "the work still crosses the shuffle as its own group"
    )

    assertEquals(lines(zeroAuthorRoot, JobOutputs.TeamOutput).size, 0)
    assertEquals(lines(zeroAuthorRoot, JobOutputs.AuthorPaperOutput).size, 0)
    assertEquals(lines(zeroAuthorRoot, JobOutputs.PairObservationOutput).size, 0)
    assertEquals(
      JobTestSupport.readLines(JobPaths(runManifest).rejectRoot(PublicationTeamJob.JobName)).size,
      0,
      "a zero-author work must not write a reject"
    )
  }

  test("a manifest that resolves to zero reducers is refused") {
    val withoutReducers =
      JobTestSupport.manifest(
        duplicateWorkRoot,
        reducers = Map(RunManifest.DefaultReducerKey -> 0)
      )
    val failure = intercept[IllegalArgumentException] {
      val _ = PublicationTeamJob.reducersFor(withoutReducers)
    }
    assert(
      failure.getMessage.contains(RunManifest.ReducersKey),
      "the message must name the reducer key: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains(PublicationTeamJob.JobName),
      "the message must name the job: " + failure.getMessage
    )
  }
}
