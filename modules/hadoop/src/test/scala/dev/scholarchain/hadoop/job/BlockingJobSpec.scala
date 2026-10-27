package dev.scholarchain.hadoop.job

import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds

/** End-to-end suite for [[BlockingJob]] through `LocalJobRunner`.
  *
  * The input is one JSON-lines FILE PER INPUT DIRECTORY, exactly the `part-m-00000` shape the
  * normalisation jobs write, so the comma-separated multi-directory input contract is exercised
  * rather than a single-file shortcut.
  *
  * The main fixture holds, in 604 lines:
  *
  *   - 600 `source-author` records of one common name (`J. Smith`, normalised `j smith`), each on
  *     its own work, so they share the `name` and `initials` blocks;
  *   - one `source-author` record with a distinct name (`Zoe Unique`);
  *   - one `source-author` record whose normalised name is blank (one empty-name reject);
  *   - one `source-author` record for the FIRST author of the work record below, so the same author
  *     is observed twice and the dedupe rule is exercised;
  *   - one `work` record with a title, a year, a venue, a DOI and THREE authors.
  *
  * A `SourceAuthorRecord` carries no title, year or venue, so a member built from it has exactly
  * two blocking keys: `name` and `initials`. The work member has six: `name`, `name-year`,
  * `initials`, `coauthor`, `title` and `venue`. The three work-derived author members carry seven
  * (the first author also has an affiliation), six and six keys. Raw memberships are therefore
  * `600 * 2 + 2 + 2 + 6 + 7 + 6 + 6 = 1229`, but the two rows of the extra `source-author` line for
  * the first work author are merged into the work-derived member (`DUPLICATE_RECORDS = 2`), so
  * `ACCEPTED_RECORDS` — emitted records — is `1229 - 2 = 1227`. The two 600-member base blocks are
  * the two oversize blocks of the run.
  *
  * A line that decodes as neither accepted type must fail the task, so it cannot live in this
  * fixture: it is written into its own input and output base and asserted separately.
  */
class BlockingJobSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("blocking-job")
  private val firstDeterminismRoot = JobTestSupport.tempDir("blocking-determinism-first")
  private val secondDeterminismRoot = JobTestSupport.tempDir("blocking-determinism-second")
  private val undecodableRoot = JobTestSupport.tempDir("blocking-undecodable")
  private val skippedLineRoot = JobTestSupport.tempDir("blocking-undecodable-input")

  private val MaxBlockSize = 10
  private val FloodSize = 600

  private val manifest = JobTestSupport.manifest(
    root,
    maxBlockSize = MaxBlockSize,
    reducers = Map(RunManifest.DefaultReducerKey -> 1)
  )
  private val conf = JobTestSupport.localConf(manifest)
  private val paths = JobPaths(manifest)

  override def afterAll(): Unit = {
    JobTestSupport.deleteTree(conf, root)
    JobTestSupport.deleteTree(conf, firstDeterminismRoot)
    JobTestSupport.deleteTree(conf, secondDeterminismRoot)
    JobTestSupport.deleteTree(conf, undecodableRoot)
    JobTestSupport.deleteTree(conf, skippedLineRoot)
  }

  private val CommonName = "J. Smith"
  private val CommonNormalized = "j smith"
  private val DistinctName = "Zoe Unique"
  private val DistinctNormalized = "zoe unique"
  private val WorkId = "sch1:blocking-work"
  private val WorkTitle = "A Blocking Work"
  private val FirstAuthorName = "Alice Author"
  private val FirstAuthorNormalized = "alice author"
  private val FirstAuthorOrcid = "0000-0002-1825-0097"
  private val WorkDoi = "10.1000/blocking"

  private def floodWorkId(index: Int): String = "sch1:flood-" + padded(index)

  private def padded(index: Int): String = {
    val digits = index.toString
    "0" * (4 - digits.length) + digits
  }

  private def sourceAuthor(
      workId: String,
      position: Int,
      displayName: String,
      normalizedName: String,
      sourceRecordId: String
  ): SourceAuthorRecord =
    SourceAuthorRecord(
      workId = workId,
      position = position,
      displayName = displayName,
      normalizedName = normalizedName,
      sourceRecordId = sourceRecordId,
      orcid = None,
      openalexAuthorId = None,
      dblpAuthorId = None,
      affiliationInstitutionIds = Vector.empty,
      source = SourceType.OpenAlex,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, sourceRecordId)
    )

  /** One author mention of the work, in the shape the normalisers emit. */
  private def mention(
      position: Int,
      displayName: String,
      normalizedName: String,
      affiliationInstitutionIds: Vector[String] = Vector.empty,
      orcid: Option[String] = None
  ): AuthorMention =
    AuthorMention(
      authorMentionId = HadoopStableIds.authorMentionId(WorkId, position, normalizedName),
      workId = WorkId,
      displayName = displayName,
      normalizedName = normalizedName,
      position = position,
      orcid = orcid,
      dblpAuthorId = None,
      openalexAuthorId = None,
      affiliationInstitutionIds = affiliationInstitutionIds,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, "W-BLOCKING")
    )

  private def workRecord(): WorkRecord =
    WorkRecord(
      workId = WorkId,
      source = SourceType.OpenAlex,
      sourceRecordId = "W-BLOCKING",
      title = WorkTitle,
      normalizedTitle = "a blocking work",
      year = Some(2019),
      venueId = Some("V1"),
      doi = Some(WorkDoi),
      arxivId = None,
      authors = Vector(
        mention(
          0,
          FirstAuthorName,
          FirstAuthorNormalized,
          Vector("I1", "I2"),
          Some(FirstAuthorOrcid)
        ),
        mention(1, "Bob Builder", "bob builder"),
        mention(2, "Carol Coder", "carol coder")
      ),
      abstractTextRef = None,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, "W-BLOCKING")
    )

  /** Every input line of the main fixture, in a fixed order. */
  private def mainInputLines: Vector[String] = {
    val flood = (0 until FloodSize).toVector.map { index =>
      JsonCodecs.encode(
        sourceAuthor(
          floodWorkId(index),
          0,
          CommonName,
          CommonNormalized,
          "W-FLOOD-" + padded(index)
        )
      )
    }
    val distinct =
      JsonCodecs.encode(
        sourceAuthor("sch1:distinct-work", 0, DistinctName, DistinctNormalized, "W-DISTINCT")
      )
    val blank =
      JsonCodecs.encode(sourceAuthor("sch1:blank-work", 0, "   ", "", "W-BLANK"))
    // The same author the work record already observes at position 0: one memberId, two records.
    val duplicate =
      JsonCodecs.encode(
        sourceAuthor(WorkId, 0, FirstAuthorName, FirstAuthorNormalized, "W-AUTHOR-0")
      )
    flood :+ distinct :+ blank :+ duplicate
  }

  private val workLines: Vector[String] = Vector(JsonCodecs.encode(workRecord()))

  /** Write the main fixture into one output base and run the job once. */
  private def runFixture(base: NioPath): Job = {
    val authorDir = base.resolve("input").resolve(JobOutputs.SourceAuthor)
    val workDir = base.resolve("input").resolve(JobOutputs.Work)
    JobTestSupport.writeFile(authorDir, "part-m-00000", mainInputLines.mkString("", "\n", "\n"))
    JobTestSupport.writeFile(workDir, "part-m-00000", workLines.mkString("", "\n", "\n"))

    val fixtureManifest = JobTestSupport.manifest(
      base,
      maxBlockSize = MaxBlockSize,
      reducers = Map(RunManifest.DefaultReducerKey -> 1)
    )
    val fixtureConf = JobTestSupport.localConf(fixtureManifest)
    fixtureConf.set(BlockingJob.InputPathsKey, Vector(authorDir, workDir).mkString(","))
    val job = BlockingJob.run(fixtureConf, fixtureManifest)
    assert(job.waitForCompletion(true), "the blocking job must succeed")
    job
  }

  private lazy val job: Job = runFixture(root)

  private def decode[A](line: String)(implicit reader: upickle.default.Reader[A]): A =
    JsonCodecs.decodeEither[A](line) match {
      case Right(value) => value
      case Left(problem) => fail("line does not decode: " + problem + " in " + line)
    }

  private def blockMemberLines(base: NioPath, fixtureManifest: RunManifest): Vector[String] =
    JobTestSupport.readLines(
      JobPaths(fixtureManifest).outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput)
    )

  private def blockMembers: Vector[BlockFeature] = {
    val directory = paths.outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput)
    blockMemberLines(root, manifest).map(line => decode[BlockFeature](line))
  }

  private def rejectLines(code: String): Vector[String] =
    JobTestSupport.readLines(paths.rejectDir(BlockingJob.JobName, code))

  test("one real job writes block members with exact counters") {
    val counters = job.getCounters

    // 604 input lines: 600 common-name authors, one distinct-name author, one blank-name author,
    // one duplicate source-author observation and one work record.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 604L)
    // Raw memberships: 600 authors x 2 keys, the distinct author x 2, the duplicate observation
    // x 2, the work x 6, and the three work authors x 7, 6 and 6. The two rows of the duplicate
    // observation are merged into the enriched member, so the emitted count is 1229 - 2 = 1227.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 1227L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 1L)
    // The two 600-member base blocks (name and initials) exceed the cap of ten.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.OversizeBlockRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 0L)
    // The first work author is observed by the work record and by its own source-author line, so
    // one duplicate member is dropped in the name block and one in the initials block.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.ConflictRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedPairRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.OversizeAuthorTeamRecords), 0L)

    val emitted = blockMembers
    assertEquals(
      emitted.size.toLong,
      JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords)
    )
    assertEquals(emitted.size, 1227)
    assertEquals(job.getNumReduceTasks, 1)
  }

  test("the largest emitted bucket never exceeds the manifest cap") {
    val grouped = blockMembers.groupBy(_.blockKey)
    assert(grouped.nonEmpty, "the job must emit block buckets")
    assert(
      grouped.values.map(_.size).max <= MaxBlockSize,
      "no emitted bucket may exceed maxBlockSize: " + grouped
        .map { case (key, members) =>
          key + "=" + members.size
        }
        .toVector
        .sortBy(identity)
        .mkString(", ")
    )

    // The 600-member common-name block cannot fit in one bucket with a cap of ten.
    val nameBuckets = grouped.filter { case (key, _) => key.startsWith("name:") }
    assert(nameBuckets.size >= 2, "the common-name block must be split into several buckets")
    assertEquals(
      nameBuckets.keys.filter(_.contains("#")).size,
      nameBuckets.size,
      "every bucket of a split block keeps its bucket index suffix"
    )
  }

  test("a common-name flood is reported as an oversize block") {
    val oversize = JobTestSupport.counter(job.getCounters, HadoopCounters.OversizeBlockRecords)
    assert(oversize > 0L, "600 members for one name must exceed the cap of ten")
    assertEquals(oversize, 2L)
    // The members are still written under their bucket keys; nothing is dropped.
    val commonIds = blockMembers
      .filter(member => member.normalizedName == CommonNormalized)
      .map(_.memberId)
    assert(commonIds.nonEmpty, "an oversize block must still be emitted, under bucket keys")
  }

  test("a blank normalised name is rejected with the empty-name code") {
    val rejects = rejectLines(ReasonCodes.BlockingEmptyName)
    assertEquals(rejects.size, 1)
    val record = decode[RejectRecord](rejects.head)
    assertEquals(record.reasonCode, ReasonCodes.BlockingEmptyName)
    assertEquals(record.sourceName, SourceType.OpenAlex.code)
    assertEquals(record.provenance.pipelineRunId, manifest.runId)
    assertEquals(record.snapshotId, manifest.snapshotId)
    assertEquals(rejectLines(ReasonCodes.BlockingInvalidCap), Vector.empty[String])

    val blankMentionId = HadoopStableIds.authorMentionId("sch1:blank-work", 0, "")
    assert(
      !blockMembers.exists(member => member.memberId == blankMentionId),
      "a record with no blocking key must not become a member"
    )
  }

  test("every emitted member decodes, is versioned and carries the manifest provenance") {
    val emitted = blockMembers
    assert(emitted.nonEmpty, "the job must emit members")
    emitted.foreach { member =>
      assert(member.blockKey.nonEmpty)
      assert(member.memberId.nonEmpty)
      assert(BlockFeature.isMemberKind(member.memberKind), member.memberKind)
      assertEquals(member.schemaVersion, SchemaVersion.Current)
      assertEquals(member.provenance.pipelineRunId, manifest.runId)
      assertEquals(member.provenance.snapshotId, manifest.snapshotId)
      assertEquals(member.provenance.transformVersion, manifest.transformVersion)
      assert(member.normalizedName.nonEmpty, "a member is only emitted with a normalised name")
      assert(member.initials.nonEmpty, "a member is only emitted with initials")
    }

    val author = emitted.find(_.memberKind == BlockFeature.MemberKindAuthor).get
    assertEquals(author.source, SourceType.OpenAlex)
    assertEquals(author.position, Some(0))
    assert(author.memberId.startsWith("sch1:"))

    val work = emitted.filter(_.memberKind == BlockFeature.MemberKindWork)
    assertEquals(work.size, 6)
    work.foreach { member =>
      assertEquals(member.workId, WorkId)
      assertEquals(member.memberId, WorkId)
      assertEquals(member.position, None)
      assertEquals(member.title, WorkTitle)
      assertEquals(member.year, Some(2019))
      assertEquals(member.venue, Some("V1"))
      assertEquals(member.affiliation, None)
      assertEquals(
        member.coauthorContext,
        Vector("alice author", "bob builder", "carol coder")
      )
      assertEquals(member.doi, Some(WorkDoi))
      assertEquals(member.arxivId, None)
      assertEquals(member.orcid, None)
    }
    assertEquals(
      work.map(_.blockKey).sorted,
      Vector(
        "coauthor:OPENALEX:a blocking work:a-b#0",
        "initials:OPENALEX:abw#0",
        "name-year:OPENALEX:a blocking work:2019#0",
        "name:OPENALEX:a blocking work#0",
        "title:OPENALEX:a blocking work#0",
        "venue:OPENALEX:v1:2019#0"
      ).sorted
    )
  }

  test("an author observed by a work record carries co-authors, year and title") {
    val emitted = blockMembers
    val aliceId =
      HadoopStableIds.authorMentionId(WorkId, 0, FirstAuthorNormalized)
    // One member per block bucket, so group by block key and compare the same author in each.
    val aliceInNameBlock = emitted
      .filter(member => member.blockKey == "name:OPENALEX:alice author#0")
      .filter(_.memberId == aliceId)
    assertEquals(aliceInNameBlock.size, 1)
    val alice = aliceInNameBlock.head
    assertEquals(alice.memberKind, BlockFeature.MemberKindAuthor)
    assertEquals(alice.source, SourceType.OpenAlex)
    assertEquals(alice.position, Some(0))
    assertEquals(alice.workId, WorkId)
    assertEquals(alice.displayName, FirstAuthorName)
    assertEquals(alice.normalizedName, FirstAuthorNormalized)
    assertEquals(alice.initials, "aa")
    assert(alice.coauthorContext.nonEmpty, "a work-derived author must carry co-authors")
    assertEquals(alice.coauthorContext, Vector("bob builder", "carol coder"))
    assert(alice.year.isDefined, "a work-derived author must carry the work year")
    assertEquals(alice.year, Some(2019))
    assert(alice.title.nonEmpty, "a work-derived author must carry the work title")
    assertEquals(alice.title, "a blocking work")
    // The venue field holds the work's venue ID: no venue name is reachable from this record.
    assertEquals(alice.venue, Some("V1"))
    assertEquals(alice.affiliation, Some("I1 I2"))
    assertEquals(alice.orcid, Some(FirstAuthorOrcid))
    assertEquals(alice.openalexAuthorId, None)
    assertEquals(alice.dblpAuthorId, None)
    assertEquals(alice.doi, Some(WorkDoi))
    assertEquals(alice.arxivId, None)
    assertEquals(alice.provenance.sourceRecordId, "W-BLOCKING")

    // Every work author is emitted, at its own position, with the other authors as context.
    val workAuthors = emitted
      .filter(member => member.memberKind == BlockFeature.MemberKindAuthor)
      .filter(member => member.workId == WorkId)
      .filter(member => member.blockKey.startsWith("name:OPENALEX:"))
    assertEquals(
      workAuthors.map(_.normalizedName).sorted,
      Vector("alice author", "bob builder", "carol coder")
    )
    assertEquals(workAuthors.map(_.position).sorted, Vector(Some(0), Some(1), Some(2)))
    // A mention without identifiers or affiliation keeps absent values absent.
    val carol = workAuthors.filter(_.normalizedName == "carol coder").head
    assertEquals(carol.affiliation, None)
    assertEquals(carol.orcid, None)
  }

  test("a source-author observation of a work author is collapsed into the enriched member") {
    val emitted = blockMembers
    val aliceId =
      HadoopStableIds.authorMentionId(WorkId, 0, FirstAuthorNormalized)
    // The same author appears once per block, never twice in one block.
    val perBlock = emitted.filter(_.memberId == aliceId).groupBy(_.blockKey)
    assert(perBlock.nonEmpty, "the duplicated author must still be emitted")
    perBlock.foreach { case (blockKey, members) =>
      assertEquals(members.size, 1, "memberId " + aliceId + " repeated in block " + blockKey)
    }
    // The survivor in every block is the work-derived observation, not the bare source-author line.
    perBlock.values.flatten.foreach { member =>
      assertEquals(member.coauthorContext, Vector("bob builder", "carol coder"))
      assertEquals(member.year, Some(2019))
      assertEquals(member.title, "a blocking work")
      assertEquals(member.provenance.sourceRecordId, "W-BLOCKING")
    }
    // The surviving member is the work-derived one, so it occupies every key the work supplies; the
    // two keys a bare source-author record can produce (`name` and `initials`) are the two blocks
    // in which a duplicate was dropped.
    assertEquals(
      perBlock.keySet,
      Set(
        "name:OPENALEX:alice author#0",
        "name-year:OPENALEX:alice author:2019#0",
        "initials:OPENALEX:aa#0",
        "coauthor:OPENALEX:alice author:b-c#0",
        "title:OPENALEX:a blocking work#0",
        "venue:OPENALEX:v1:2019#0",
        "affiliation:OPENALEX:i1 i2#0"
      )
    )
    assertEquals(
      JobTestSupport.counter(job.getCounters, HadoopCounters.DuplicateRecords),
      2L
    )
  }

  test("block members land in one part file inside the job's own output directory") {
    val directory = paths.outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput)
    val files = partFiles(directory)
    assertEquals(files.size, 1, "one part file for block-member")
    assert(
      files.head.getFileName.toString.matches("part-[mr]-[0-9]{5}"),
      "expected part-r-00000, got " + files.head.getFileName
    )
    val rejectFiles =
      partFiles(paths.rejectDir(BlockingJob.JobName, ReasonCodes.BlockingEmptyName))
    assertEquals(rejectFiles.size, 1)
    assert(rejectFiles.head.getFileName.toString.matches("part-[mr]-[0-9]{5}"))
  }

  test("a second run without overwrite is refused and leaves the first output in place") {
    val before = blockMemberLines(root, manifest)
    assert(before.nonEmpty, "the first run must have written block members")

    val failure = intercept[IllegalStateException] {
      val _ = BlockingJob.run(conf, manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )

    assertEquals(blockMemberLines(root, manifest), before)
  }

  test("the same input and manifest produce identical block-member lines in two output bases") {
    val firstManifest = JobTestSupport.manifest(
      firstDeterminismRoot,
      maxBlockSize = MaxBlockSize,
      reducers = Map(RunManifest.DefaultReducerKey -> 1)
    )
    val secondManifest = JobTestSupport.manifest(
      secondDeterminismRoot,
      maxBlockSize = MaxBlockSize,
      reducers = Map(RunManifest.DefaultReducerKey -> 1)
    )

    val first = runFixture(firstDeterminismRoot)
    val second = runFixture(secondDeterminismRoot)

    val firstLines = blockMemberLines(firstDeterminismRoot, firstManifest).sorted
    val secondLines = blockMemberLines(secondDeterminismRoot, secondManifest).sorted

    assertEquals(firstLines.size, 1227)
    assertEquals(secondLines, firstLines)

    // The manifests differ only in outputBase, so the two runs also agree on every counter.
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.AcceptedRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.AcceptedRecords)
    )
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.OversizeBlockRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.OversizeBlockRecords)
    )
  }

  test("a line that decodes as neither accepted type fails the task instead of being dropped") {
    val workDir = skippedLineRoot.resolve("input").resolve(JobOutputs.Work)
    JobTestSupport.writeFile(
      workDir,
      "part-m-00000",
      (workLines :+ """{"not":"a record"}""").mkString("", "\n", "\n")
    )

    val failingManifest = JobTestSupport.manifest(
      undecodableRoot,
      maxBlockSize = MaxBlockSize,
      reducers = Map(RunManifest.DefaultReducerKey -> 1)
    )
    val failingConf = JobTestSupport.localConf(failingManifest)
    failingConf.setInt("mapreduce.map.maxattempts", 1)
    failingConf.set(BlockingJob.InputPathsKey, workDir.toString)

    val failingJob = BlockingJob.run(failingConf, failingManifest)
    assert(
      !failingJob.waitForCompletion(true),
      "an undecodable line must fail the job rather than be silently dropped"
    )
    // A failed task commits nothing, so no block-member record can have been written from the two
    // lines of the failing input.
    assertEquals(
      blockMemberLines(undecodableRoot, failingManifest),
      Vector.empty[String],
      "a failed task must not commit any block member"
    )
  }

  test("a manifest that configures no reducer for this job is refused") {
    val withoutReducers = JobTestSupport.manifest(
      root,
      maxBlockSize = MaxBlockSize,
      reducers = Map(RunManifest.DefaultReducerKey -> 0)
    )
    val failure = intercept[IllegalArgumentException] {
      val _ = BlockingJob.reducersFor(withoutReducers)
    }
    assert(
      failure.getMessage.contains("at least one reducer"),
      "the message must explain why zero reducers is refused: " + failure.getMessage
    )
    assertEquals(BlockingJob.reducersFor(manifest), 1)
  }

  private def partFiles(directory: Path): Vector[NioPath] = {
    val directoryPath = NioPath.of(directory.toString)
    if (!Files.exists(directoryPath)) Vector.empty
    else {
      val stream = Files.list(directoryPath)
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
}
