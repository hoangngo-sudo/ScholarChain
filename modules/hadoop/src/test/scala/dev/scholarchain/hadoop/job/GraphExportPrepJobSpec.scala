package dev.scholarchain.hadoop.job

import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job
import upickle.default.Reader
import upickle.default.Writer

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Topic
import dev.scholarchain.core.domain.Venue
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.AuthorPaperRecord
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.CoauthorPairObservation
import dev.scholarchain.hadoop.contract.HadoopPublicationTeam
import dev.scholarchain.hadoop.contract.IdentifierKey
import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.MatchCandidate
import dev.scholarchain.hadoop.contract.MatchFeature
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters

/** End-to-end suite for [[GraphExportPrepJob]] through `LocalJobRunner`.
  *
  * The fixture is one flat input directory holding one line of every exportable type, one
  * duplicated work line, and one author-paper row with a blank id. The lines are written exactly as
  * the earlier Phase 4 jobs write them, so the job is exercised on its real upstream contract.
  *
  * Expected partitioning of the 14 input lines:
  *
  * {{{
  * work/DBLP                  1   (two identical lines collapse to one)
  * author-mention/DBLP        1   (source taken from provenance)
  * source-author/DBLP         1
  * researcher/ORCID           1   (source taken from provenance)
  * identifier-key/CROSSREF    1
  * identity-link/ORCID        1
  * block-member/OPENALEX      1
  * match-candidate/OPENALEX   1   (source taken from provenance)
  * team/DBLP                  1
  * author-paper/DBLP          2   (the blank-id row is not exported)
  * pair-observation/DBLP      1
  * }}}
  *
  * So `INPUT_RECORDS=14`, `ACCEPTED_RECORDS=12`, `DUPLICATE_RECORDS=1` and `MISSING_KEY_RECORDS=1`.
  * Every run uses its own temporary output base because the job refuses to write into an existing
  * run export root.
  */
class GraphExportPrepJobSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("graph-export")
  private val determinismFirstRoot = JobTestSupport.tempDir("graph-export-first")
  private val determinismSecondRoot = JobTestSupport.tempDir("graph-export-second")
  private val undecodableRoot = JobTestSupport.tempDir("graph-export-undecodable")
  private val bucketedRoot = JobTestSupport.tempDir("graph-export-buckets")
  private val duplicateMembershipRoot = JobTestSupport.tempDir("graph-export-duplicate-member")
  private val entityTypesRoot = JobTestSupport.tempDir("graph-export-entity-types")
  private val crossSourceRoot = JobTestSupport.tempDir("graph-export-cross-source")

  private def manifestFor(base: NioPath, reducers: Int = 1): RunManifest =
    JobTestSupport.manifest(base, reducers = Map(RunManifest.DefaultReducerKey -> reducers))

  private val manifest = manifestFor(root)

  override def afterAll(): Unit = {
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), root)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), determinismFirstRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), determinismSecondRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), undecodableRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), bucketedRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), duplicateMembershipRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), entityTypesRoot)
    JobTestSupport.deleteTree(JobTestSupport.localConf(manifest), crossSourceRoot)
  }

  private def prov(source: SourceType, recordId: String) =
    manifest.provenance(source.code, recordId)

  private def encode[A](value: A)(implicit writer: Writer[A]): String =
    JsonCodecs.encode(value)

  private val work = WorkRecord(
    workId = "sch1:work-1",
    source = SourceType.Dblp,
    sourceRecordId = "DBLP-W1",
    title = "Deterministic export preparation",
    normalizedTitle = "deterministic export preparation",
    year = Some(2020),
    venueId = None,
    doi = None,
    arxivId = None,
    authors = Vector.empty,
    abstractTextRef = None,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val mention = AuthorMention(
    authorMentionId = "sch1:mention-1",
    workId = "sch1:work-1",
    displayName = "Ada Lovelace",
    normalizedName = "ada lovelace",
    position = 0,
    orcid = None,
    dblpAuthorId = None,
    openalexAuthorId = None,
    affiliationInstitutionIds = Vector.empty,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val sourceAuthor = SourceAuthorRecord(
    workId = "sch1:work-1",
    position = 0,
    displayName = "Ada Lovelace",
    normalizedName = "ada lovelace",
    sourceRecordId = "DBLP-W1",
    orcid = Some("0000-0002-1825-0097"),
    openalexAuthorId = None,
    dblpAuthorId = Some("pid/1"),
    affiliationInstitutionIds = Vector.empty,
    source = SourceType.Dblp,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val researcher = CanonicalResearcher(
    researcherId = "sch1:researcher-1",
    canonicalName = "Ada Lovelace",
    normalizedName = "ada lovelace",
    orcid = Some("0000-0002-1825-0097"),
    openalexAuthorId = None,
    dblpAuthorId = None,
    identityVersion = "phase-4-orcid-identity-1",
    aliases = Vector.empty,
    affiliationInstitutionIds = Vector.empty,
    activeStartYear = Some(2019),
    activeEndYear = Some(2021),
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Orcid, "ORCID-1")
  )

  private val identifierKey = IdentifierKey(
    normalizedKey = "10.1000/xyz123",
    scheme = IdentifierScheme.Doi,
    source = SourceType.Crossref,
    sourceRecordId = "CR-1"
  )

  private val identityLink = IdentityLink(
    identifierKey = IdentifierKey(
      normalizedKey = "0000-0002-1825-0097",
      scheme = IdentifierScheme.Orcid,
      source = SourceType.Orcid,
      sourceRecordId = "ORCID-1"
    ),
    entityKind = "author",
    entityId = "sch1:researcher-1",
    source = SourceType.Orcid,
    sourceRecordId = "ORCID-1",
    conflict = false,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Orcid, "ORCID-1")
  )

  private val blockFeature = BlockFeature(
    blockKey = "name:OPENALEX:ada lovelace#0",
    memberId = "sch1:mention-1",
    memberKind = BlockFeature.MemberKindAuthor,
    source = SourceType.OpenAlex,
    displayName = "Ada Lovelace",
    normalizedName = "ada lovelace",
    initials = "al",
    coauthorContext = Vector("charles babbage"),
    title = "Notes",
    year = Some(2020),
    venue = None,
    affiliation = None,
    workId = "sch1:work-1",
    position = Some(0),
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.OpenAlex, "OA-1")
  )

  private val matchCandidate = MatchCandidate.canonical(
    candidateAId = "sch1:mention-1",
    candidateBId = "sch1:mention-2",
    blockKey = "name:OPENALEX:ada lovelace#0",
    features = Vector(MatchFeature(MatchFeature.NameSimilarity, 1.0)),
    policyVersion = "phase-4-match-1",
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.OpenAlex, "OA-1")
  )

  private val team = HadoopPublicationTeam(
    teamId = "sch1:team-1",
    workId = "sch1:work-1",
    orderedAuthorMentionIds = Vector("sch1:mention-1", "sch1:mention-2"),
    teamSize = 2,
    year = Some(2020),
    source = SourceType.Dblp,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val authorPaperFirst = AuthorPaperRecord(
    authorMentionId = "sch1:mention-1",
    workId = "sch1:work-1",
    position = 0,
    year = Some(2020),
    source = SourceType.Dblp,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val authorPaperSecond = AuthorPaperRecord(
    authorMentionId = "sch1:mention-2",
    workId = "sch1:work-1",
    position = 1,
    year = Some(2020),
    source = SourceType.Dblp,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val blankAuthorPaper = authorPaperFirst.copy(authorMentionId = "")

  private val venue = Venue(
    venueId = "sch1:venue-1",
    name = "Journal of Tests",
    normalizedName = "journal of tests",
    issn = None,
    venueType = Some("article"),
    publisher = None,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  private val institution = Institution(
    institutionId = "sch1:institution-1",
    name = "Example University",
    normalizedName = "example university",
    countryCode = Some("US"),
    rorId = Some("01yc7t268"),
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.OpenAlex, "OA-1")
  )

  private val topic = Topic(
    topicId = "sch1:topic-1",
    name = "Protein Measurement",
    normalizedName = "protein measurement",
    openalexTopicId = Some("T10102"),
    parentTopicId = Some("subfields/1303"),
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.OpenAlex, "OA-1")
  )

  private val pairObservation = CoauthorPairObservation(
    pairObservationId = "sch1:pair-1",
    mentionAId = "sch1:mention-1",
    mentionBId = "sch1:mention-2",
    workId = "sch1:work-1",
    year = Some(2020),
    positionA = 0,
    positionB = 1,
    source = SourceType.Dblp,
    schemaVersion = SchemaVersion.Current,
    provenance = prov(SourceType.Dblp, "DBLP-W1")
  )

  /** 14 lines: 12 distinct keys, one duplicate work line and one blank-id author-paper row. */
  private val mainLines: Vector[String] = Vector(
    encode(work),
    encode(work),
    encode(mention),
    encode(sourceAuthor),
    encode(researcher),
    encode(identifierKey),
    encode(identityLink),
    encode(blockFeature),
    encode(matchCandidate),
    encode(team),
    encode(authorPaperFirst),
    encode(authorPaperSecond),
    encode(pairObservation),
    encode(blankAuthorPaper)
  )

  private val ExpectedPartitions: Vector[(String, String, Int)] = Vector(
    (GraphExportPrepJob.EntityWork, SourceType.Dblp.code, 1),
    (GraphExportPrepJob.EntityAuthorMention, SourceType.Dblp.code, 1),
    (GraphExportPrepJob.EntitySourceAuthor, SourceType.Dblp.code, 1),
    (GraphExportPrepJob.EntityResearcher, SourceType.Orcid.code, 1),
    (GraphExportPrepJob.EntityIdentifierKey, SourceType.Crossref.code, 1),
    (GraphExportPrepJob.EntityIdentityLink, SourceType.Orcid.code, 1),
    (GraphExportPrepJob.EntityBlockMember, SourceType.OpenAlex.code, 1),
    (GraphExportPrepJob.EntityMatchCandidate, SourceType.OpenAlex.code, 1),
    (GraphExportPrepJob.EntityTeam, SourceType.Dblp.code, 1),
    (GraphExportPrepJob.EntityAuthorPaper, SourceType.Dblp.code, 2),
    (GraphExportPrepJob.EntityPairObservation, SourceType.Dblp.code, 1)
  )

  /** Write one input part file and run the job into `base`, asserting success. */
  private def runJob(base: NioPath, lines: Vector[String], maxAttempts: Int = 0): Job = {
    val inputDir = base.resolve("input")
    JobTestSupport.writeFile(inputDir, "part-m-00000", lines.mkString("", "\n", "\n"))
    val runManifest = manifestFor(base)
    val conf = JobTestSupport.localConf(runManifest)
    if (maxAttempts > 0) conf.setInt("mapreduce.map.maxattempts", maxAttempts)
    conf.set(GraphExportPrepJob.InputPathsKey, inputDir.toString)
    val job = GraphExportPrepJob.run(conf, runManifest)
    assert(job.waitForCompletion(true), "the graph export preparation job must succeed")
    job
  }

  private lazy val mainJob: Job = runJob(root, mainLines)

  private def pathsFor(base: NioPath): JobPaths = JobPaths(manifestFor(base))

  private def exportRoot(base: NioPath): Path = pathsFor(base).exportRoot

  private def partitionDir(base: NioPath, entityType: String, sourceCode: String): Path =
    pathsFor(base).exportDir(entityType, sourceCode)

  private def allExportLines(base: NioPath): Vector[String] =
    JobTestSupport.readLines(exportRoot(base))

  private def decodeAll[A](
      base: NioPath,
      entityType: String,
      sourceCode: String
  )(implicit reader: Reader[A]): Vector[A] =
    JobTestSupport.readLines(partitionDir(base, entityType, sourceCode)).map { line =>
      JsonCodecs.decodeEither[A](line) match {
        case Right(value) => value
        case Left(problem) =>
          fail(
            "line in " + entityType + "/" + sourceCode + " does not decode: " + problem +
              " in " + line
          )
      }
    }

  /** Directories directly under the export root's `source=` level. */
  private def partitionPaths(base: NioPath): Vector[NioPath] = {
    val exportPath = NioPath.of(exportRoot(base).toString)
    if (!Files.exists(exportPath)) Vector.empty
    else {
      val stream = Files.walk(exportPath)
      try {
        stream
          .iterator()
          .asScala
          .filter(candidate => Files.isDirectory(candidate))
          .filter(candidate => candidate.getFileName.toString.startsWith("source="))
          .toVector
          .sortBy(_.toString)
      } finally {
        stream.close()
      }
    }
  }

  /** Regular, non-bookkeeping files directly inside one partition directory. */
  private def partFiles(directory: NioPath): Vector[NioPath] = {
    if (!Files.exists(directory)) Vector.empty
    else {
      val stream = Files.list(directory)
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

  test("one real job writes the exact counters") {
    val counters = mainJob.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 14L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 12L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), 0L)
    assertEquals(mainJob.getNumReduceTasks, 1)
  }

  test("every entity type and source gets one partition with one part-r file") {
    val partitions = partitionPaths(root)
    assertEquals(
      partitions.size,
      ExpectedPartitions.size,
      "one export directory per entity type and source, got " + partitions
    )

    ExpectedPartitions.foreach { case (entityType, sourceCode, expectedCount) =>
      val directory = NioPath.of(partitionDir(root, entityType, sourceCode).toString)
      assert(
        Files.isDirectory(directory),
        "missing partition directory for " + entityType + "/" + sourceCode + ": " + directory
      )
      val parts = partFiles(directory)
      assertEquals(parts.size, 1, "expected one part file in " + directory + ", got " + parts)
      assert(
        parts.head.getFileName.toString.matches("part-r-[0-9]{5}"),
        "expected part-r-00000 in " + directory + ", got " + parts.head.getFileName
      )
      assertEquals(
        JobTestSupport.readLines(partitionDir(root, entityType, sourceCode)).size,
        expectedCount,
        "record count in " + entityType + "/" + sourceCode
      )
    }
  }

  test("every exported line decodes back to the record that produced it") {
    assertEquals(decodeAll[WorkRecord](root, "work", "DBLP"), Vector(work))
    assertEquals(decodeAll[AuthorMention](root, "author-mention", "DBLP"), Vector(mention))
    assertEquals(decodeAll[SourceAuthorRecord](root, "source-author", "DBLP"), Vector(sourceAuthor))
    assertEquals(decodeAll[CanonicalResearcher](root, "researcher", "ORCID"), Vector(researcher))
    assertEquals(
      decodeAll[IdentifierKey](root, "identifier-key", "CROSSREF"),
      Vector(identifierKey)
    )
    assertEquals(decodeAll[IdentityLink](root, "identity-link", "ORCID"), Vector(identityLink))
    assertEquals(decodeAll[BlockFeature](root, "block-member", "OPENALEX"), Vector(blockFeature))
    assertEquals(
      decodeAll[MatchCandidate](root, "match-candidate", "OPENALEX"),
      Vector(matchCandidate)
    )
    assertEquals(decodeAll[HadoopPublicationTeam](root, "team", "DBLP"), Vector(team))
    assertEquals(
      decodeAll[AuthorPaperRecord](root, "author-paper", "DBLP")
        .map(record => encode(record))
        .sorted,
      Vector(authorPaperFirst, authorPaperSecond).map(record => encode(record)).sorted
    )
    assertEquals(
      decodeAll[CoauthorPairObservation](root, "pair-observation", "DBLP"),
      Vector(pairObservation)
    )
  }

  test("the duplicated line collapses to exactly one exported record") {
    val workLines = JobTestSupport.readLines(partitionDir(root, "work", "DBLP"))
    assertEquals(workLines, Vector(encode(work)))
    assertEquals(
      JobTestSupport.counter(mainJob.getCounters, HadoopCounters.DuplicateRecords),
      1L
    )
  }

  test("one member in two buckets and one pair in two blocks are all exported") {
    // BlockingJob emits a BlockFeature once per bucket a member was assigned to, and MatchCandidate
    // once per block a pair was observed in. Keying the export by memberId alone (or by the id pair
    // alone) would collapse these into one record and destroy the membership evidence.
    val otherBlock = blockFeature.blockKey + "#second"
    val secondBlockMember = blockFeature.copy(blockKey = otherBlock)
    val secondBlockCandidate = matchCandidate.copy(blockKey = otherBlock)
    val lines = Vector(
      encode(blockFeature),
      encode(secondBlockMember),
      encode(matchCandidate),
      encode(secondBlockCandidate)
    )
    val job = runJob(bucketedRoot, lines)
    val counters = job.getCounters

    val blockLines = JobTestSupport.readLines(
      partitionDir(bucketedRoot, GraphExportPrepJob.EntityBlockMember, "OPENALEX")
    )
    val candidateLines = JobTestSupport.readLines(
      partitionDir(bucketedRoot, GraphExportPrepJob.EntityMatchCandidate, "OPENALEX")
    )

    assertEquals(blockLines.sorted, Vector(encode(blockFeature), encode(secondBlockMember)).sorted)
    assertEquals(
      candidateLines.sorted,
      Vector(encode(matchCandidate), encode(secondBlockCandidate)).sorted
    )
    assertEquals(blockLines.size, 2, "both memberships of one member must be exported")
    assertEquals(candidateLines.size, 2, "both block observations of one pair must be exported")
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 4L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 4L)
    assertEquals(
      JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords),
      0L,
      "two distinct memberships are not a duplicate record"
    )
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 0L)
  }

  test("an unchanged membership delivered twice is still one record and one duplicate") {
    val job = runJob(duplicateMembershipRoot, Vector(encode(blockFeature), encode(blockFeature)))
    assertEquals(
      JobTestSupport.counter(job.getCounters, HadoopCounters.AcceptedRecords),
      1L
    )
    assertEquals(JobTestSupport.counter(job.getCounters, HadoopCounters.DuplicateRecords), 1L)
  }

  test("the same work position observed by two sources exports both source-authors") {
    // The three external samples describe the same work position. Keying the export by the core
    // mention id alone would collapse them to one survivor and lose the other sources' identifiers,
    // so the identity carries the source code and the source record id.
    val openAlexAuthor = sourceAuthor.copy(
      source = SourceType.OpenAlex,
      sourceRecordId = "OA-A1",
      orcid = None,
      dblpAuthorId = None,
      openalexAuthorId = Some("A5023"),
      provenance = prov(SourceType.OpenAlex, "OA-A1")
    )
    val job = runJob(crossSourceRoot, Vector(encode(sourceAuthor), encode(openAlexAuthor)))
    val counters = job.getCounters

    val dblpRows = decodeAll[SourceAuthorRecord](
      crossSourceRoot,
      GraphExportPrepJob.EntitySourceAuthor,
      SourceType.Dblp.code
    )
    val openAlexRows = decodeAll[SourceAuthorRecord](
      crossSourceRoot,
      GraphExportPrepJob.EntitySourceAuthor,
      SourceType.OpenAlex.code
    )

    assertEquals(dblpRows, Vector(sourceAuthor))
    assertEquals(openAlexRows, Vector(openAlexAuthor))
    assertEquals(
      JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords),
      2L,
      "both source observations must survive"
    )
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 0L)
  }

  test("venue, institution and topic records export under their own entity types") {
    // Two identical venue rows prove the venue id is the export identity: a map-only extraction
    // job emits one venue row per work, and the export collapses them to one record per venue.
    val job = runJob(
      entityTypesRoot,
      Vector(encode(venue), encode(venue), encode(institution), encode(topic))
    )
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 4L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 3L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 0L)

    assertEquals(
      decodeAll[Venue](entityTypesRoot, GraphExportPrepJob.EntityVenue, SourceType.Dblp.code),
      Vector(venue)
    )
    assertEquals(
      decodeAll[Institution](
        entityTypesRoot,
        GraphExportPrepJob.EntityInstitution,
        SourceType.OpenAlex.code
      ),
      Vector(institution)
    )
    assertEquals(
      decodeAll[Topic](entityTypesRoot, GraphExportPrepJob.EntityTopic, SourceType.OpenAlex.code),
      Vector(topic)
    )

    // The closed vocabulary and the decode table stay in step, in the documented order.
    assertEquals(GraphExportPrepJob.EntityTypes.size, GraphExportPrepJob.DecoderOrder.size)
    assert(GraphExportPrepJob.EntityTypes.contains(GraphExportPrepJob.EntityVenue))
    assert(GraphExportPrepJob.EntityTypes.contains(GraphExportPrepJob.EntityInstitution))
    assert(GraphExportPrepJob.EntityTypes.contains(GraphExportPrepJob.EntityTopic))
  }

  test("a blank id is counted and never exported") {
    assertEquals(
      JobTestSupport.counter(mainJob.getCounters, HadoopCounters.MissingKeyRecords),
      1L
    )
    val authorPapers = decodeAll[AuthorPaperRecord](root, "author-paper", "DBLP")
    assertEquals(authorPapers.size, 2, "the blank-id row must not be exported")
    assert(
      !authorPapers.exists(record =>
        record.authorMentionId == null || record.authorMentionId.trim.isEmpty
      ),
      "no exported author-paper row may carry a blank mention id"
    )
    assert(
      !allExportLines(root).contains(encode(blankAuthorPaper)),
      "the blank-id record must appear in no export partition"
    )
  }

  test("two runs into separate output bases produce identical sorted export lines") {
    val first = runJob(determinismFirstRoot, mainLines)
    val second = runJob(determinismSecondRoot, mainLines)
    val firstLines = allExportLines(determinismFirstRoot).sorted
    val secondLines = allExportLines(determinismSecondRoot).sorted

    assertEquals(firstLines.size, 12)
    assertEquals(secondLines, firstLines)
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.AcceptedRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.AcceptedRecords)
    )
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.DuplicateRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.DuplicateRecords)
    )
    assertEquals(
      JobTestSupport.counter(first.getCounters, HadoopCounters.MissingKeyRecords),
      JobTestSupport.counter(second.getCounters, HadoopCounters.MissingKeyRecords)
    )
  }

  test("a second run without overwrite is refused and leaves the first export in place") {
    val before = allExportLines(root)
    assert(before.nonEmpty, "the first run must have written an export")

    val failure = intercept[IllegalStateException] {
      val _ = GraphExportPrepJob.run(JobTestSupport.localConf(manifest), manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )
    assertEquals(allExportLines(root), before)
  }

  test("an undecodable line fails the job instead of being silently dropped") {
    val inputDir = undecodableRoot.resolve("input")
    JobTestSupport.writeFile(
      inputDir,
      "part-m-00000",
      Vector(encode(work), "this line is not a Phase 4 record").mkString("", "\n", "\n")
    )
    val runManifest = manifestFor(undecodableRoot)
    val conf = JobTestSupport.localConf(runManifest)
    conf.setInt("mapreduce.map.maxattempts", 1)
    conf.set(GraphExportPrepJob.InputPathsKey, inputDir.toString)

    val failingJob = GraphExportPrepJob.run(conf, runManifest)
    assert(
      !failingJob.waitForCompletion(true),
      "an undecodable line must fail the job rather than be silently dropped"
    )
    // LocalJobRunner does not aggregate task counters into a FAILED job: `Counters: 0` is the
    // whole counter set after the failure, so `Job.getCounters()` cannot witness
    // SCHEMA_FAILURE_RECORDS here. The increment itself is on the mapper's failure path and the
    // successful fixture asserts the counter is 0 when no line fails. What IS observable is the
    // consequence this test exists for: the failed task commits no export partition.
    assertEquals(
      allExportLines(undecodableRoot),
      Vector.empty[String],
      "a failed task must not commit an export partition"
    )
  }

  test("a manifest that configures no reducer for this job is refused") {
    val withoutReducers = manifestFor(root, reducers = 0)
    val failure = intercept[IllegalArgumentException] {
      val _ = GraphExportPrepJob.reducersFor(withoutReducers)
    }
    assert(
      failure.getMessage.contains("at least one reducer"),
      "the message must explain why zero reducers is refused: " + failure.getMessage
    )
    assertEquals(GraphExportPrepJob.reducersFor(manifest), 1)
  }
}
