package dev.scholarchain.hadoop.job

import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.jdk.CollectionConverters.*
import scala.math.Ordering.Implicits.infixOrderingOps

import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.IdentifierKey
import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds

/** End-to-end suite for [[IdentifierJoinPrepJob]] through `LocalJobRunner`.
  *
  * The input is one JSON-lines FILE PER INPUT DIRECTORY, exactly the `part-m-00000` shape the
  * normalisation jobs write, so the comma-separated multi-directory input contract is exercised
  * rather than a single-file shortcut.
  *
  * The fixture holds, in seven lines:
  *
  *   - one work carrying a DOI and an arXiv id (two claims, two keys);
  *   - a second work carrying the same DOI under a different work id (one conflicting key);
  *   - one work whose DOI is not a DOI (one rejected identifier);
  *   - one source author carrying an ORCID;
  *   - one source author carrying no identifier at all (one missing key);
  *   - one resolved researcher carrying the same ORCID as the source author, whose provenance names
  *     ORCID as its source;
  *   - one identity link repeating the source author's ORCID claim verbatim, in the normalisation
  *     job's `author-mention` spelling (one duplicate claim, folded into the job's `author` kind).
  *
  * The source author and the researcher therefore disagree about which entity the ORCID names
  * (`author-mention` id versus `researcher` id), which the contract treats as a conflict: a
  * duplicate needs the whole `(entityKind, entityId, source, sourceRecordId)` tuple to repeat, and
  * the two records differ in `entityId`, `source` and `sourceRecordId`. The repeated claim is what
  * proves `DUPLICATE_RECORDS`.
  *
  * The job has a real reduce phase, so `MultipleOutputs` names its files `part-r-00000`; the
  * directory nesting (`<job>/<output>/part-*`) is the same as for the map-only jobs of this phase.
  */
class IdentifierJoinPrepJobSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("identifier-join-prep-job")
  private val extraRoot = JobTestSupport.tempDir("identifier-join-prep-zero-reducers")
  private val orderFirstRoot = JobTestSupport.tempDir("identifier-join-order-first")
  private val orderSecondRoot = JobTestSupport.tempDir("identifier-join-order-second")
  private val manifest = JobTestSupport.manifest(
    root,
    reducers = Map(RunManifest.DefaultReducerKey -> 1)
  )
  private val conf = JobTestSupport.localConf(manifest)
  private val paths = JobPaths(manifest)

  override def afterAll(): Unit = {
    JobTestSupport.deleteTree(conf, root)
    JobTestSupport.deleteTree(conf, extraRoot)
    JobTestSupport.deleteTree(conf, orderFirstRoot)
    JobTestSupport.deleteTree(conf, orderSecondRoot)
  }

  private val Orcid = "0000-0001-2345-6789"
  private val Doi = "10.1234/abc"
  private val Arxiv = "2101.00001"

  /** The project's own author-mention formula, so the fixture and the job agree on the entity id.
    */
  private val MentionId =
    HadoopStableIds.authorMentionId("sch1:work-a", 0, "alice smith")

  /** The mention id the missing-key author would have had if it carried any identifier. */
  private val MissingKeyMentionId =
    HadoopStableIds.authorMentionId("sch1:work-b", 0, "ben noid")

  private val ResearcherId = "sch1:researcher-orcid"

  private def work(
      workId: String,
      sourceRecordId: String,
      doi: Option[String],
      arxivId: Option[String]
  ): WorkRecord =
    WorkRecord(
      workId = workId,
      source = SourceType.OpenAlex,
      sourceRecordId = sourceRecordId,
      title = "A Deterministic Work " + workId,
      normalizedTitle = "a deterministic work",
      year = Some(2021),
      venueId = None,
      doi = doi,
      arxivId = arxivId,
      authors = Vector.empty,
      abstractTextRef = None,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, sourceRecordId)
    )

  private def sourceAuthor(
      workId: String,
      position: Int,
      displayName: String,
      normalizedName: String,
      sourceRecordId: String,
      orcid: Option[String],
      openalexAuthorId: Option[String],
      dblpAuthorId: Option[String]
  ): SourceAuthorRecord =
    SourceAuthorRecord(
      workId = workId,
      position = position,
      displayName = displayName,
      normalizedName = normalizedName,
      sourceRecordId = sourceRecordId,
      orcid = orcid,
      openalexAuthorId = openalexAuthorId,
      dblpAuthorId = dblpAuthorId,
      affiliationInstitutionIds = Vector.empty,
      source = SourceType.OpenAlex,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, sourceRecordId)
    )

  private def researcher(): CanonicalResearcher =
    CanonicalResearcher(
      researcherId = ResearcherId,
      canonicalName = "Alice Smith",
      normalizedName = "alice smith",
      orcid = Some("https://orcid.org/" + Orcid),
      openalexAuthorId = None,
      dblpAuthorId = None,
      identityVersion = HadoopStableIds.IdentityVersion,
      aliases = Vector.empty,
      affiliationInstitutionIds = Vector.empty,
      activeStartYear = None,
      activeEndYear = None,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.Orcid.code, Orcid)
    )

  /** The claim the normalisation job already published for the source author's ORCID. */
  private def duplicateSourceAuthorLink(): IdentityLink =
    IdentityLink(
      identifierKey = IdentifierKey(Orcid, IdentifierScheme.Orcid, SourceType.OpenAlex, "W1"),
      entityKind = "author-mention",
      entityId = MentionId,
      source = SourceType.OpenAlex,
      sourceRecordId = "W1",
      conflict = false,
      schemaVersion = SchemaVersion.Current,
      provenance = manifest.provenance(SourceType.OpenAlex.code, "W1")
    )

  private def runJob(): Job = {
    val workDir = root.resolve("input").resolve(JobOutputs.Work)
    val authorDir = root.resolve("input").resolve(JobOutputs.SourceAuthor)
    val researcherDir = root.resolve("input").resolve(JobOutputs.Researcher)
    val linkDir = root.resolve("input").resolve(JobOutputs.IdentityLink)

    JobTestSupport.writeFile(
      workDir,
      "part-m-00000",
      Vector(
        JsonCodecs.encode(
          work("sch1:work-a", "W1", Some("https://doi.org/10.1234/ABC"), Some("arXiv:2101.00001v2"))
        ),
        JsonCodecs.encode(work("sch1:work-b", "W2", Some("10.1234/abc"), None)),
        JsonCodecs.encode(work("sch1:work-c", "W3", Some("10.1234"), None))
      ).mkString("", "\n", "\n")
    )
    JobTestSupport.writeFile(
      authorDir,
      "part-m-00000",
      Vector(
        JsonCodecs.encode(
          sourceAuthor(
            "sch1:work-a",
            0,
            "Alice Smith",
            "alice smith",
            "W1",
            Some("https://orcid.org/" + Orcid),
            None,
            None
          )
        ),
        JsonCodecs.encode(
          sourceAuthor("sch1:work-b", 0, "Ben NoId", "ben noid", "W2", None, None, None)
        )
      ).mkString("", "\n", "\n")
    )
    JobTestSupport.writeFile(
      researcherDir,
      "part-m-00000",
      JsonCodecs.encode(researcher()) + "\n"
    )
    JobTestSupport.writeFile(
      linkDir,
      "part-m-00000",
      JsonCodecs.encode(duplicateSourceAuthorLink()) + "\n"
    )

    conf.set(
      IdentifierJoinPrepJob.InputPathsKey,
      Vector(workDir, authorDir, researcherDir, linkDir).mkString(",")
    )
    val job = IdentifierJoinPrepJob.run(conf, manifest)
    assert(job.waitForCompletion(true), "the identifier join preparation job must succeed")
    job
  }

  private lazy val job: Job = runJob()

  private def decode[A](line: String)(implicit reader: upickle.default.Reader[A]): A =
    JsonCodecs.decodeEither[A](line) match {
      case Right(value) => value
      case Left(problem) => fail("line does not decode: " + problem + " in " + line)
    }

  private def outputLines(outputName: String): Vector[String] =
    JobTestSupport.readLines(paths.outputDir(IdentifierJoinPrepJob.JobName, outputName))

  private def outputRecords[A](outputName: String)(implicit
      reader: upickle.default.Reader[A]
  ): Vector[A] =
    outputLines(outputName).map(line => decode[A](line))

  private def links(outputName: String): Vector[IdentityLink] =
    outputRecords[IdentityLink](outputName)

  private def identifierKeys(outputName: String): Vector[IdentifierKey] =
    outputRecords[IdentifierKey](outputName)

  private def rejectLines(code: String): Vector[String] =
    JobTestSupport.readLines(
      paths.rejectDir(IdentifierJoinPrepJob.JobName, code)
    )

  private def keyOf(link: IdentityLink): String =
    link.identifierKey.scheme + ":" + link.identifierKey.normalizedKey

  private def keyOf(key: IdentifierKey): String =
    key.scheme + ":" + key.normalizedKey

  test(
    "one real job emits identifier-key, identity-link and conflict outputs with exact counters"
  ) {
    val counters = job.getCounters

    // Seven input lines: three works, two source authors, one researcher and one identity link. The
    // duplicate claim comes from the identity link repeating the source author's ORCID claim.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 7L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 5L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.ConflictRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 0L)

    val keyRecords = identifierKeys(JobOutputs.IdentifierKeyOutput)
    val identityLinks = links(JobOutputs.IdentityLink)
    val conflicts = links(JobOutputs.Conflict)

    // Exactly one BARE IdentifierKey per key: the directory must not hold an IdentityLink, because
    // then the export decoder for `identifier-key` could never fire.
    assertEquals(keyRecords.size, 3)
    assertEquals(
      keyRecords.map(keyOf).distinct.size,
      keyRecords.size,
      "one bare IdentifierKey per normalised key"
    )
    assertEquals(identityLinks.size, 5)
    assertEquals(conflicts.size, 4)
    assertEquals(
      identityLinks.size.toLong,
      JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords)
    )

    assertEquals(
      keyRecords.map(keyOf).sorted,
      Vector("arxiv:" + Arxiv, "doi:" + Doi, "orcid:" + Orcid).sorted
    )
    assertEquals(
      keyRecords.map(_.scheme).distinct.sorted,
      Vector(IdentifierScheme.Arxiv, IdentifierScheme.Doi, IdentifierScheme.Orcid).sorted
    )

    val byKey = identityLinks.groupBy(keyOf)
    assertEquals(byKey("doi:" + Doi).size, 2)
    assertEquals(byKey("arxiv:" + Arxiv).size, 1)
    assertEquals(byKey("orcid:" + Orcid).size, 2)

    // The DOI key names two different works; so does the ORCID key, whose claims name a mention and
    // a researcher. The conflict flag belongs to the claims; a key record still appears exactly
    // once for a conflicting key and carries no conflict, entity or provenance field at all.
    assertEquals(byKey("doi:" + Doi).map(_.conflict), Vector(true, true))
    assertEquals(byKey("orcid:" + Orcid).map(_.conflict), Vector(true, true))
    assertEquals(byKey("arxiv:" + Arxiv).map(_.conflict), Vector(false))

    assertEquals(conflicts.map(_.conflict).distinct, Vector(true))

    // The conflict output carries every claim of both conflicting keys, in the documented order.
    assertEquals(
      conflicts.map(keyOf).sorted,
      Vector("doi:" + Doi, "doi:" + Doi, "orcid:" + Orcid, "orcid:" + Orcid).sorted
    )

    // Every claim of one key is represented once; the repeated claim was collapsed into one record.
    assertEquals(
      byKey("orcid:" + Orcid).map(link => link.entityKind + "|" + link.entityId).sorted,
      Vector("author|" + MentionId, "author|" + ResearcherId).sorted
    )

    // The claim that names an entity is in identity-link; the key output holds only the key.
    assertEquals(keyRecords.size, identityLinks.map(link => keyOf(link)).distinct.size)
  }

  test("the identifier-key output is one bare, provenance-free IdentifierKey per key") {
    val lines = outputLines(JobOutputs.IdentifierKeyOutput)
    assertEquals(lines.size, 3, "one IdentifierKey per normalised key, never one per claim")
    lines.foreach { line =>
      val key = decode[IdentifierKey](line)
      assertEquals(
        JsonCodecs.encode(key),
        line,
        "the identifier-key line must re-encode to itself, i.e. hold no extra field"
      )
      assertEquals(
        ujson.read(line).obj.keys.toVector,
        Vector("normalizedKey", "scheme", "source", "sourceRecordId"),
        "the key record is exactly the four IdentifierKey fields"
      )
      assert(!line.contains("provenance"), "a bare key has no provenance: " + line)
      assert(!line.contains("entityKind"), "a bare key names no entity: " + line)
      assert(!line.contains("entityId"), "a bare key names no entity: " + line)
      assert(!line.contains("conflict"), "a bare key has no conflict flag: " + line)
    }
  }

  test("every emitted identity link decodes and carries the manifest run id") {
    val all = links(JobOutputs.IdentityLink) ++ links(JobOutputs.Conflict)
    assert(all.nonEmpty, "the join must emit claims")
    all.foreach { link =>
      assertEquals(link.provenance.pipelineRunId, manifest.runId)
      assertEquals(link.provenance.snapshotId, manifest.snapshotId)
      assertEquals(link.provenance.transformVersion, manifest.transformVersion)
      assert(link.identifierKey.normalizedKey.nonEmpty)
      assert(link.entityId.nonEmpty)
      assertEquals(link.identifierKey.source, link.source)
      assertEquals(link.identifierKey.sourceRecordId, link.sourceRecordId)
      assertEquals(link.schemaVersion, SchemaVersion.Current)
    }
  }

  test("the canonical identifier-key record is the lowest source claim of its key") {
    identifierKeys(JobOutputs.IdentifierKeyOutput).foreach { canonical =>
      val group = links(JobOutputs.IdentityLink).filter(link => keyOf(link) == keyOf(canonical))
      val lowest = group
        .sortBy(link => (link.source.code, link.sourceRecordId, link.entityId, link.entityKind))
        .head
      assertEquals(canonical, lowest.identifierKey)
      assertEquals(canonical.scheme, lowest.identifierKey.scheme)
      assertEquals(canonical.normalizedKey, lowest.identifierKey.normalizedKey)
      assertEquals(canonical.source, lowest.source)
      assertEquals(canonical.sourceRecordId, lowest.sourceRecordId)
    }
  }

  test("an invalid identifier is rejected into the versioned reason directory") {
    val rejects = rejectLines(ReasonCodes.IdentifierInvalidDoi)
    assertEquals(rejects.size, 1)
    val record = decode[RejectRecord](rejects.head)
    assertEquals(record.reasonCode, ReasonCodes.IdentifierInvalidDoi)
    assertEquals(record.sourceName, SourceType.OpenAlex.code)
    assertEquals(record.provenance.pipelineRunId, manifest.runId)
    assertEquals(record.snapshotId, manifest.snapshotId)
    assert(record.rawSha256.nonEmpty)
    assertEquals(rejectLines(ReasonCodes.IdentifierEmpty), Vector.empty[String])
  }

  test("a record with no identifier is counted as a missing key and emits no claim") {
    val all = links(JobOutputs.IdentityLink) ++ links(JobOutputs.Conflict)
    assert(
      !all.exists(link => link.entityId == MissingKeyMentionId),
      "an identifier-less record must not produce a claim"
    )
    assertEquals(
      JobTestSupport.counter(job.getCounters, HadoopCounters.MissingKeyRecords),
      1L
    )
  }

  test("every named output is one part file inside its own directory") {
    Vector(JobOutputs.IdentifierKeyOutput, JobOutputs.IdentityLink, JobOutputs.Conflict).foreach {
      outputName =>
        val directory = paths.outputDir(IdentifierJoinPrepJob.JobName, outputName)
        val files = partFiles(directory)
        assertEquals(files.size, 1, "one part file for " + outputName)
        val name = files.head.getFileName.toString
        assert(
          name.matches("part-[mr]-[0-9]{5}"),
          "expected a part file inside " + outputName + ", got " + name
        )
    }
    val rejectFiles =
      partFiles(paths.rejectDir(IdentifierJoinPrepJob.JobName, ReasonCodes.IdentifierInvalidDoi))
    assertEquals(rejectFiles.size, 1)
    assert(rejectFiles.head.getFileName.toString.matches("part-[mr]-[0-9]{5}"))
  }

  test("a second run without overwrite is refused and leaves the first output in place") {
    val before = outputLines(JobOutputs.IdentityLink)
    assert(before.nonEmpty, "the first run must have written identity links")

    val failure = intercept[IllegalStateException] {
      val _ = IdentifierJoinPrepJob.run(conf, manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )

    assertEquals(outputLines(JobOutputs.IdentityLink), before)
    assertEquals(links(JobOutputs.IdentityLink).size, 5)
  }

  test("a manifest that configures no reducer for this job is refused") {
    val withoutReducers = JobTestSupport.manifest(
      extraRoot,
      reducers = Map(RunManifest.DefaultReducerKey -> 0)
    )
    val failure = intercept[IllegalArgumentException] {
      val _ = IdentifierJoinPrepJob.reducersFor(withoutReducers)
    }
    assert(
      failure.getMessage.contains("at least one reducer"),
      "the message must explain why zero reducers is refused: " + failure.getMessage
    )
    assertEquals(IdentifierJoinPrepJob.reducersFor(manifest), 1)
  }

  test("claims that differ only in provenance have a deterministic survivor") {
    // Same claim tuple, different provenance: the same source record replayed in another snapshot.
    // Sorting on the claim tuple alone leaves these two rows equal, so shuffle arrival order would
    // decide which one survives and the canonical `identifier-key` record would not be reproducible.
    def claim(snapshotId: String, recordedAt: String): IdentityLink =
      IdentityLink(
        identifierKey = IdentifierKey(Doi, IdentifierScheme.Doi, SourceType.OpenAlex, "W1"),
        entityKind = "work",
        entityId = "sch1:work-a",
        source = SourceType.OpenAlex,
        sourceRecordId = "W1",
        conflict = false,
        schemaVersion = SchemaVersion.Current,
        provenance = Provenance(
          sourceName = SourceType.OpenAlex.code,
          sourceRecordId = "W1",
          snapshotId = snapshotId,
          snapshotDate = "2026-10-24",
          pipelineRunId = "run-" + snapshotId,
          retrievedAtUtc = java.time.Instant.parse(recordedAt),
          transformVersion = "phase-4-b2f/test-1",
          checksum = None
        )
      )

    val earlier = claim("snapshot-1", "2026-10-24T00:00:00Z")
    val later = claim("snapshot-2", "2026-10-24T01:00:00Z")
    assert(
      IdentifierJoinPrepJob.claimOrder(earlier) < IdentifierJoinPrepJob.claimOrder(later),
      "the provenance tuple must break a tie on the claim tuple"
    )

    def run(base: NioPath, lines: Vector[String]): Vector[String] = {
      val runManifest = JobTestSupport.manifest(
        base,
        reducers = Map(RunManifest.DefaultReducerKey -> 1)
      )
      val runConf = JobTestSupport.localConf(runManifest)
      val linkDir = base.resolve("input").resolve(JobOutputs.IdentityLink)
      JobTestSupport.writeFile(linkDir, "part-m-00000", lines.mkString("", "\n", "\n"))
      runConf.set(IdentifierJoinPrepJob.InputPathsKey, linkDir.toString)
      val runJob = IdentifierJoinPrepJob.run(runConf, runManifest)
      assert(runJob.waitForCompletion(true), "the identifier join must succeed")
      val runPaths = JobPaths(runManifest)
      val keyLines = JobTestSupport.readLines(
        runPaths.outputDir(IdentifierJoinPrepJob.JobName, JobOutputs.IdentifierKeyOutput)
      )
      val claimLines = JobTestSupport.readLines(
        runPaths.outputDir(IdentifierJoinPrepJob.JobName, JobOutputs.IdentityLink)
      )
      assertEquals(keyLines.size, 1, "one canonical key per key")
      assertEquals(
        decode[IdentifierKey](keyLines.head),
        decode[IdentityLink](claimLines.head).identifierKey,
        "the key output must be the surviving claim's bare identifier key"
      )
      claimLines
    }

    val forward = run(orderFirstRoot, Vector(JsonCodecs.encode(earlier), JsonCodecs.encode(later)))
    val reversedRun =
      run(orderSecondRoot, Vector(JsonCodecs.encode(later), JsonCodecs.encode(earlier)))

    assertEquals(forward.size, 1, "one canonical claim per key")
    assertEquals(reversedRun, forward, "the survivor must not depend on arrival order")
    assertEquals(decode[IdentityLink](forward.head).provenance.snapshotId, "snapshot-1")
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
