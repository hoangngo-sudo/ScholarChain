package dev.scholarchain.hadoop.job

import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.MatchCandidate
import dev.scholarchain.hadoop.contract.MatchFeature
import dev.scholarchain.hadoop.counter.HadoopCounters

/** End-to-end suite for [[MatchCandidateJob]] through `LocalJobRunner`, plus the pure
  * [[MatchFeatures]] rules it uses.
  *
  * The input of every test is a hand-written `block-member` directory, which is exactly what
  * `BlockingJob` writes, so the job is exercised on its real upstream contract rather than on a
  * shortcut record. Each run uses its own temporary output base, because a job refuses to write
  * into an existing run directory.
  *
  * The main fixture is ONE bucket holding three authors. Their values are chosen so every feature
  * of the `(sch1:a, sch1:b)` pair has a value that can be asserted exactly:
  *
  *   - names `alice smith` and `alice smyth` share one token out of three, so the Jaccard is `1/3`
  *     and neither name is a token prefix of the other, so no bonus applies: `0.333333`;
  *   - initials `as` agree exactly: `1.0`;
  *   - years `2019` and `2021`: `2.0`;
  *   - venues `v1` and `v1`: `1.0`;
  *   - co-author sets share one name out of three: `0.333333`;
  *   - both carry the same ORCID: `1.0`.
  */
class MatchCandidateJobSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("match-candidate")
  private val determinismFirstRoot = JobTestSupport.tempDir("match-determinism-first")
  private val determinismSecondRoot = JobTestSupport.tempDir("match-determinism-second")
  private val duplicateRoot = JobTestSupport.tempDir("match-duplicate")
  private val blankIdRoot = JobTestSupport.tempDir("match-blank-id")
  private val workMemberRoot = JobTestSupport.tempDir("match-work-member")
  private val coauthorDoiRoot = JobTestSupport.tempDir("match-coauthor-doi")
  private val coauthorOrcidRoot = JobTestSupport.tempDir("match-coauthor-orcid")

  private def manifestFor(base: NioPath, reducers: Int = 1): RunManifest =
    JobTestSupport.manifest(base, reducers = Map(RunManifest.DefaultReducerKey -> reducers))

  private val manifest = manifestFor(root)

  override def afterAll(): Unit = {
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), root)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), determinismFirstRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), determinismSecondRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), duplicateRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), blankIdRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), workMemberRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), coauthorDoiRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), coauthorOrcidRoot)
  }

  private val Block = "name:OPENALEX:test bucket#0"
  private val AliceOrcid = "0000-0002-1825-0097"

  private def member(
      blockKey: String = Block,
      memberId: String,
      memberKind: String = BlockFeature.MemberKindAuthor,
      displayName: String = "",
      normalizedName: String = "",
      initials: String = "",
      coauthorContext: Vector[String] = Vector.empty,
      title: String = "",
      year: Option[Int] = None,
      venue: Option[String] = None,
      affiliation: Option[String] = None,
      workId: String = "sch1:match-work",
      position: Option[Int] = None,
      orcid: Option[String] = None,
      openalexAuthorId: Option[String] = None,
      dblpAuthorId: Option[String] = None,
      doi: Option[String] = None,
      arxivId: Option[String] = None,
      sourceRecordId: String = "R-1"
  ): BlockFeature =
    BlockFeature(
      blockKey = blockKey,
      memberId = memberId,
      memberKind = memberKind,
      source = SourceType.OpenAlex,
      displayName = displayName,
      normalizedName = normalizedName,
      initials = initials,
      coauthorContext = coauthorContext,
      title = title,
      year = year,
      venue = venue,
      affiliation = affiliation,
      workId = workId,
      position = position,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, sourceRecordId),
      orcid = orcid,
      openalexAuthorId = openalexAuthorId,
      dblpAuthorId = dblpAuthorId,
      doi = doi,
      arxivId = arxivId
    )

  private def alice: BlockFeature =
    member(
      memberId = "sch1:a",
      displayName = "Alice Smith",
      normalizedName = "alice smith",
      initials = "as",
      coauthorContext = Vector("bob jones", "carol white"),
      title = "shared title",
      year = Some(2019),
      venue = Some("v1"),
      position = Some(0),
      orcid = Some(AliceOrcid),
      sourceRecordId = "R-ALICE"
    )

  private def bob: BlockFeature =
    member(
      memberId = "sch1:b",
      displayName = "Alice Smyth",
      normalizedName = "alice smyth",
      initials = "as",
      coauthorContext = Vector("carol white", "dave black"),
      title = "shared title",
      year = Some(2021),
      venue = Some("v1"),
      position = Some(1),
      orcid = Some(AliceOrcid),
      sourceRecordId = "R-BOB"
    )

  private def carol: BlockFeature =
    member(
      memberId = "sch1:c",
      displayName = "Carol White",
      normalizedName = "carol white",
      initials = "cw",
      year = Some(2019),
      position = Some(2),
      sourceRecordId = "R-CAROL"
    )

  /** Write one `block-member` part file and run the job into `base`. */
  private def runJob(base: NioPath, records: Vector[BlockFeature], reducers: Int = 1): Job = {
    val inputDir = base.resolve("input").resolve(JobOutputs.BlockMemberOutput)
    JobTestSupport.writeFile(
      inputDir,
      "part-r-00000",
      records.map(record => JsonCodecs.encode(record)).mkString("", "\n", "\n")
    )
    val runManifest = manifestFor(base, reducers)
    val conf = JobTestSupport.localConf(runManifest)
    conf.set(MatchCandidateJob.InputPathsKey, inputDir.toString)
    val job = MatchCandidateJob.run(conf, runManifest)
    assert(job.waitForCompletion(true), "the match-candidate job must succeed")
    job
  }

  private def outputLines(base: NioPath): Vector[String] =
    JobTestSupport.readLines(
      JobPaths(manifestFor(base))
        .outputDir(MatchCandidateJob.JobName, JobOutputs.MatchCandidateOutput)
    )

  private def candidates(base: NioPath): Vector[MatchCandidate] =
    outputLines(base).map { line =>
      JsonCodecs.decodeEither[MatchCandidate](line) match {
        case Right(value) => value
        case Left(problem) => fail("line does not decode as MatchCandidate: " + problem)
      }
    }

  private def featureOf(candidate: MatchCandidate, name: String): Double =
    candidate.features.find(_.name == name) match {
      case Some(feature) => feature.value
      case None => fail("candidate is missing feature " + name + ": " + candidate.features)
    }

  private lazy val mainJob: Job = runJob(root, Vector(alice, bob, carol))
  private lazy val mainCandidates: Vector[MatchCandidate] = candidates(root)

  test("a three-author block yields one candidate per unordered pair") {
    val counters = mainJob.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 3L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedMatchCandidateRecords), 3L)
    assertEquals(
      JobTestSupport.counter(counters, HadoopCounters.EmittedPairRecords),
      0L,
      "a match candidate is not a coauthorship pair observation"
    )
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(mainJob.getNumReduceTasks, 1)

    assertEquals(mainCandidates.size, 3, "three authors form three unordered pairs")
    // The written order is the canonical `(candidateAId, candidateBId)` order.
    assertEquals(
      mainCandidates.map(candidate => (candidate.candidateAId, candidate.candidateBId)),
      Vector(("sch1:a", "sch1:b"), ("sch1:a", "sch1:c"), ("sch1:b", "sch1:c"))
    )
    mainCandidates.foreach { candidate =>
      assertEquals(candidate.blockKey, Block)
      assertEquals(candidate.policyVersion, MatchCandidateJob.PolicyVersion)
      assertEquals(candidate.schemaVersion, SchemaVersion.Current)
      assertEquals(
        candidate.features.map(_.name),
        MatchFeature.FixedOrder,
        "every candidate stores its features in the fixed order"
      )
      assertEquals(
        candidate.provenance.pipelineRunId,
        manifest.runId,
        "the candidate carries the manifest run id"
      )
    }
    // The provenance of a pair is the provenance of the member whose key sorts first.
    val first = mainCandidates.head
    assertEquals(first.provenance.sourceRecordId, "R-ALICE")
    val second = mainCandidates(1)
    assertEquals(second.provenance.sourceRecordId, "R-ALICE")
    val third = mainCandidates(2)
    assertEquals(third.provenance.sourceRecordId, "R-BOB")
  }

  test("every feature of a known pair has its exact value") {
    val pair = mainCandidates
      .find(candidate => candidate.candidateAId == "sch1:a" && candidate.candidateBId == "sch1:b")
      .getOrElse(fail("the (sch1:a, sch1:b) candidate must exist"))

    assertEquals(featureOf(pair, MatchFeature.NameSimilarity), 0.333333)
    assertEquals(featureOf(pair, MatchFeature.InitialAgreement), 1.0)
    assertEquals(featureOf(pair, MatchFeature.YearDelta), 2.0)
    assertEquals(featureOf(pair, MatchFeature.VenueMatch), 1.0)
    assertEquals(featureOf(pair, MatchFeature.CoauthorOverlap), 0.333333)
    assertEquals(featureOf(pair, MatchFeature.IdentifierAgreement), 1.0)

    // A pair with no shared evidence keeps every "absent" value at its documented sentinel.
    val withoutEvidence = mainCandidates
      .find(candidate => candidate.candidateAId == "sch1:a" && candidate.candidateBId == "sch1:c")
      .getOrElse(fail("the (sch1:a, sch1:c) candidate must exist"))
    assertEquals(featureOf(withoutEvidence, MatchFeature.YearDelta), 0.0)
    assertEquals(featureOf(withoutEvidence, MatchFeature.IdentifierAgreement), 0.0)
    assertEquals(featureOf(withoutEvidence, MatchFeature.CoauthorOverlap), 0.0)
  }

  test("the feature rules are pure functions with documented sentinels") {
    assertEquals(MatchFeatures.nameSimilarity("alice smith", "alice smith"), 1.0)
    // Two shared tokens of three, plus the token-prefix bonus: 0.666667 + 0.05 = 0.716667.
    assertEquals(MatchFeatures.nameSimilarity("alice smith", "alice smith jr"), 0.716667)
    assertEquals(MatchFeatures.nameSimilarity("", "alice smith"), 0.0)
    assertEquals(MatchFeatures.nameSimilarity("alice smith", "bob jones"), 0.0)

    assertEquals(MatchFeatures.initialAgreement("as", "as"), 1.0)
    assertEquals(MatchFeatures.initialAgreement("as", "ab"), 0.5)
    assertEquals(MatchFeatures.initialAgreement("as", "bc"), 0.0)
    assertEquals(MatchFeatures.initialAgreement("", "as"), 0.0)

    assertEquals(MatchFeatures.yearDelta(Some(2019), Some(2021)), 2.0)
    assertEquals(MatchFeatures.yearDelta(Some(2021), Some(2019)), 2.0)
    assertEquals(MatchFeatures.yearDelta(None, Some(2019)), -1.0)
    assertEquals(MatchFeatures.yearDelta(Some(2019), None), -1.0)

    assertEquals(MatchFeatures.venueMatch(Some("v1"), Some("v1")), 1.0)
    assertEquals(MatchFeatures.venueMatch(Some("v1"), Some("v2")), 0.0)
    assertEquals(MatchFeatures.venueMatch(None, Some("v1")), 0.0)
    assertEquals(MatchFeatures.venueMatch(Some("  "), Some("  ")), 0.0)

    assertEquals(MatchFeatures.coauthorOverlap(Vector.empty, Vector.empty), 0.0)
    assertEquals(MatchFeatures.coauthorOverlap(Vector("x"), Vector("x")), 1.0)
    assertEquals(
      MatchFeatures.coauthorOverlap(Vector("x", "y"), Vector("y", "z")),
      0.333333
    )

    assertEquals(MatchFeatures.round6(0.1234565), 0.123457)
  }

  test("a repeated member id is dropped and counted") {
    val job = runJob(duplicateRoot, Vector(alice, bob, carol, alice.copy(displayName = "A. Smith")))
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 4L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedMatchCandidateRecords), 3L)
    assertEquals(candidates(duplicateRoot).size, 3)
    assertEquals(
      candidates(duplicateRoot).map(candidate => (candidate.candidateAId, candidate.candidateBId)),
      Vector(("sch1:a", "sch1:b"), ("sch1:a", "sch1:c"), ("sch1:b", "sch1:c"))
    )
  }

  test("a blank member id is counted as a missing key and yields no candidate") {
    val blank = alice.copy(memberId = "")
    val job = runJob(blankIdRoot, Vector(alice, bob, carol, blank))
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 4L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedMatchCandidateRecords), 3L)
    assert(
      !candidates(blankIdRoot).exists(candidate =>
        candidate.candidateAId.isEmpty || candidate.candidateBId.isEmpty
      ),
      "a blank member id can never be named in a candidate"
    )
  }

  test("a work member fills its block but produces no candidate") {
    val work = member(
      blockKey = Block,
      memberId = "sch1:work",
      memberKind = BlockFeature.MemberKindWork,
      displayName = "Shared Title",
      normalizedName = "shared title",
      initials = "st",
      title = "shared title",
      year = Some(2019),
      position = None
    )
    val job = runJob(workMemberRoot, Vector(alice, bob, work))
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 3L)
    // Two authors still form one pair; the work member forms none with anybody.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedMatchCandidateRecords), 1L)
    val emitted = candidates(workMemberRoot)
    assertEquals(
      emitted.map(candidate => (candidate.candidateAId, candidate.candidateBId)),
      Vector(("sch1:a", "sch1:b"))
    )
    assert(
      !emitted.exists(candidate =>
        candidate.candidateAId == "sch1:work" || candidate.candidateBId == "sch1:work"
      ),
      "a work member must never appear in a candidate"
    )
  }

  test("match candidates land in one part file inside the job's own output directory") {
    val directory =
      JobPaths(manifest).outputDir(MatchCandidateJob.JobName, JobOutputs.MatchCandidateOutput)
    val files = partFiles(directory)
    assertEquals(files.size, 1, "one part file for match-candidate")
    assert(
      files.head.getFileName.toString.matches("part-[mr]-[0-9]{5}"),
      "expected part-r-00000, got " + files.head.getFileName
    )
    assertEquals(JobTestSupport.readLines(directory).size, 3)
  }

  test("coauthors of one work do not agree on identity through a shared DOI") {
    // BlockingJob copies a work's DOI onto every author member of that work, so a shared DOI says
    // only "these two wrote something together". Identity evidence must come from the author
    // identifiers instead.
    val sharedDoi = Some("10.1000/shared-work")
    val first = member(
      memberId = "sch1:coauthor-a",
      displayName = "Alice Smith",
      normalizedName = "alice smith",
      initials = "as",
      workId = "sch1:shared-work",
      position = Some(0),
      orcid = Some("0000-0002-1825-0097"),
      doi = sharedDoi,
      sourceRecordId = "R-COAUTHOR-A"
    )
    val second = member(
      memberId = "sch1:coauthor-b",
      displayName = "Alice Smyth",
      normalizedName = "alice smyth",
      initials = "as",
      workId = "sch1:shared-work",
      position = Some(1),
      orcid = Some("0000-0002-1694-233X"),
      doi = sharedDoi,
      sourceRecordId = "R-COAUTHOR-B"
    )
    runJob(coauthorDoiRoot, Vector(first, second))
    val candidate = candidates(coauthorDoiRoot) match {
      case Vector(only) => only
      case other => fail("expected exactly one candidate, got " + other)
    }
    assertEquals(featureOf(candidate, MatchFeature.IdentifierAgreement), 0.0)
    // A shared work DOI never becomes identity evidence, however many records carry it.
    assertEquals(MatchFeatures.identifierAgreement(first, second), 0.0)
  }

  test("a shared author ORCID is the identity evidence that scores 1.0") {
    val sharedDoi = Some("10.1000/shared-work")
    val first = member(
      memberId = "sch1:same-orcid-a",
      displayName = "Alice Smith",
      normalizedName = "alice smith",
      initials = "as",
      workId = "sch1:shared-work",
      position = Some(0),
      orcid = Some(AliceOrcid),
      doi = sharedDoi,
      sourceRecordId = "R-SAME-A"
    )
    val second = member(
      memberId = "sch1:same-orcid-b",
      displayName = "A. Smith",
      normalizedName = "a smith",
      initials = "as",
      workId = "sch1:shared-work",
      position = Some(1),
      orcid = Some(AliceOrcid),
      doi = sharedDoi,
      sourceRecordId = "R-SAME-B"
    )
    runJob(coauthorOrcidRoot, Vector(first, second))
    val candidate = candidates(coauthorOrcidRoot) match {
      case Vector(only) => only
      case other => fail("expected exactly one candidate, got " + other)
    }
    assertEquals(featureOf(candidate, MatchFeature.IdentifierAgreement), 1.0)
    assertEquals(MatchFeatures.identifierAgreement(first, second), 1.0)
    // Only author-identity fields are read; `doi`/`arxivId` remain on the member for other stages.
    assertEquals(MatchFeatures.identifiers(first).size, 3)
    assertEquals(first.doi, sharedDoi)
  }

  test("the same input in two output bases produces identical sorted candidate lines") {
    val first = runJob(determinismFirstRoot, Vector(alice, bob, carol))
    val second = runJob(determinismSecondRoot, Vector(alice, bob, carol))
    val firstLines = outputLines(determinismFirstRoot).sorted
    val secondLines = outputLines(determinismSecondRoot).sorted
    assertEquals(firstLines.size, 3)
    assertEquals(secondLines, firstLines)
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.EmittedMatchCandidateRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.EmittedMatchCandidateRecords)
    )
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.InputRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.InputRecords)
    )
  }

  test("a second run without overwrite is refused and leaves the first output in place") {
    val before = outputLines(root)
    assert(before.nonEmpty, "the first run must have written candidates")

    val failure = intercept[IllegalStateException] {
      val _ = MatchCandidateJob.run(JobTestSupport.localConf(manifest), manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )
    assertEquals(outputLines(root), before)
  }

  test("a manifest that configures no reducer for this job is refused") {
    val withoutReducers = manifestFor(root, reducers = 0)
    val failure = intercept[IllegalArgumentException] {
      val _ = MatchCandidateJob.reducersFor(withoutReducers)
    }
    assert(
      failure.getMessage.contains("at least one reducer"),
      "the message must explain why zero reducers is refused: " + failure.getMessage
    )
    assertEquals(MatchCandidateJob.reducersFor(manifest), 1)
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
