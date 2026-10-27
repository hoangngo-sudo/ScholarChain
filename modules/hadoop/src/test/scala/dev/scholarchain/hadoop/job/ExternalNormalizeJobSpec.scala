package dev.scholarchain.hadoop.job

import java.nio.file.Path as NioPath

import scala.collection.mutable.ArrayBuffer

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Topic
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.normalize.OpenAlexNormalizer

/** End-to-end suite for [[ExternalNormalizeJob]] through `LocalJobRunner`.
  *
  * Each test runs the real driver once into its own temporary run base, so the manifests, the
  * counters and the output tree are independent and no test reads the committed dataset tree.
  * `INPUT_RECORDS` counts input DOCUMENTS here: one OpenAlex line, one whole ORCID XML file and one
  * whole OpenCitations Meta JSON file are one document each, and a malformed document is still
  * counted once.
  *
  * Every named-output file is `<jobDir>/<public-output-name>/part-<taskid>`, because the relative
  * path handed to `writeAt` ends in `part` and `MultipleOutputs` appends the task suffix to it. The
  * reads below therefore select the named-output directories, which also keeps them independent of
  * the task attempt id.
  */
class ExternalNormalizeJobSpec extends munit.FunSuite {

  /** One temporary run base plus the configuration stamped with its manifest. */
  private final case class RunDir(
      root: NioPath,
      manifest: RunManifest,
      conf: Configuration,
      paths: JobPaths
  )

  private val runs = ArrayBuffer.empty[RunDir]

  override def afterAll(): Unit = runs.foreach(run => JobTestSupport.deleteTree(run.conf, run.root))

  /** One OpenAlex work with four authorships, a DOI and no author ORCID. */
  private val OpenAlexWork: String =
    """{"id":"https://openalex.org/W1775749144",
      |"doi":"https://doi.org/10.1016/s0021-9258(19)52451-6",
      |"title":"PROTEIN MEASUREMENT WITH THE FOLIN PHENOL REAGENT",
      |"publication_year":1951,
      |"type":"article",
      |"authorships":[
      |{"author_position":"first","author":{"id":"https://openalex.org/A5110258031","display_name":"Oliver H. Lowry","orcid":null},
      |"institutions":[{"id":"https://openalex.org/I204465549","display_name":"Washington University in St. Louis","ror":"https://ror.org/01yc7t268"}],
      |"raw_author_name":"OliverH. Lowry"},
      |{"author_position":"middle","author":{"id":"https://openalex.org/A5032482932","display_name":"NiraJ. Rosebrough","orcid":null},
      |"institutions":[{"id":"https://openalex.org/I204465549"}],"raw_author_name":"NiraJ. Rosebrough"},
      |{"author_position":"middle","author":{"id":"https://openalex.org/A5004071084","display_name":"A. Lewis Farr","orcid":null},
      |"institutions":[],"raw_author_name":"A. Lewis Farr"},
      |{"author_position":"last","author":{"id":"https://openalex.org/A5109894513","display_name":"RoseJ. Randall","orcid":null},
      |"institutions":[],"raw_author_name":"RoseJ. Randall"}],
      |"primary_location":{"source":{"display_name":"Journal of Biological Chemistry"}}}""".stripMargin
      .replace("\n", "")

  /** One pretty-printed OpenCitations Meta document, the shape the Meta API publishes: a JSON array
    * of records spread over many lines, with `id`, `title`, `author`, `pub_date` and `venue`. It is
    * one document, not JSON Lines, so a line-oriented reader would reject every line.
    */
  private val OpenCitationsMeta: String =
    """[
      |    {
      |        "id": "doi:10.1016/s0021-9258(19)52451-6 openalex:W1775749144 omid:br/062082992",
      |        "title": "Protein Measurement With The Folin Phenol Reagent",
      |        "author": "Lowry, OliverH. [omid:ra/0620184169]; Rosebrough, NiraJ. [omid:ra/0620184170]; Farr, A. Lewis [omid:ra/0620184171]; Randall, RoseJ. [omid:ra/0620184172]",
      |        "pub_date": "1951-11",
      |        "venue": "Journal Of Biological Chemistry [doi:10.1074/jbc issn:0021-9258 omid:br/06903738]"
      |    },
      |    {
      |        "id": "doi:10.1038/171737a0 omid:br/062082993",
      |        "title": "Molecular Structure Of Nucleic Acids",
      |        "author": "Watson, James [omid:ra/0620184173]; Crick, Francis [omid:ra/0620184174]",
      |        "pub_date": "1953-04",
      |        "venue": "Nature [doi:10.1038/nature issn:0028-0836 omid:br/06903739]"
      |    }
      |]""".stripMargin

  /** One namespace-correct ORCID person document, read as a single whole-file record. */
  private val OrcidPerson: String =
    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
      |<person:person path="/0000-0002-6814-660X/person"
      |  xmlns:person="http://www.orcid.org/ns/person"
      |  xmlns:personal-details="http://www.orcid.org/ns/personal-details"
      |  xmlns:other-name="http://www.orcid.org/ns/other-name"
      |  xmlns:common="http://www.orcid.org/ns/common">
      |    <person:name visibility="public" path="0000-0002-6814-660X">
      |        <personal-details:given-names>Andy</personal-details:given-names>
      |        <personal-details:family-name>Smith</personal-details:family-name>
      |    </person:name>
      |    <other-name:other-names path="/0000-0002-6814-660X/other-names">
      |        <other-name:other-name put-code="1" visibility="public" path="/0000-0002-6814-660X/other-names/1">
      |            <other-name:content>Andrew Smith</other-name:content>
      |        </other-name:other-name>
      |    </other-name:other-names>
      |</person:person>
      |""".stripMargin

  private def newRun(prefix: String, overwrite: Boolean = false): RunDir = {
    val root = JobTestSupport.tempDir(prefix)
    val manifest = JobTestSupport.manifest(root, overwrite = overwrite)
    val run = RunDir(root, manifest, JobTestSupport.localConf(manifest), JobPaths(manifest))
    runs += run
    run
  }

  /** Run the driver once over one inline input document. */
  private def runJob(
      run: RunDir,
      source: SourceType,
      inputName: String,
      document: String
  ): Job = {
    val input = JobTestSupport.writeFile(run.root.resolve("input"), inputName, document)
    run.conf.set(ExternalNormalizeJob.SourceKey, source.code)
    run.conf.set(ExternalNormalizeJob.InputPathsKey, input.toString)
    val job = ExternalNormalizeJob.run(run.conf, run.manifest)
    assert(job.waitForCompletion(true), "the " + source.code + " normalisation job must succeed")
    job
  }

  private def decode[A](line: String)(implicit reader: upickle.default.Reader[A]): A =
    JsonCodecs.decodeEither[A](line) match {
      case Right(value) => value
      case Left(problem) => fail("output line does not decode: " + problem + " in " + line)
    }

  /** Read one named output directory, `<jobDir>/<outputName>/part-<taskid>`. */
  private def outputRecords[A](run: RunDir, outputName: String)(implicit
      reader: upickle.default.Reader[A]
  ): Vector[A] =
    JobTestSupport
      .readLines(run.paths.outputDir(ExternalNormalizeJob.JobName, outputName))
      .map(line => decode[A](line))

  /** Assert every Phase 4 counter, including the ones that must stay zero. */
  private def assertCounters(
      job: Job,
      input: Long,
      accepted: Long,
      rejected: Long,
      schemaFailure: Long,
      missingKey: Long
  ): Unit = {
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), input)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), accepted)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), rejected)
    assertEquals(
      JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords),
      schemaFailure
    )
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.MissingKeyRecords), missingKey)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.DuplicateRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.ConflictRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.OversizeBlockRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.OversizeAuthorTeamRecords), 0L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedPairRecords), 0L)
  }

  test("OpenAlex writes work, author mentions, source authors and identifier links") {
    val run = newRun("external-normalize-openalex")
    val job = runJob(run, SourceType.OpenAlex, "openalex-work.jsonl", OpenAlexWork)

    // One input line is one document.
    assertCounters(
      job,
      input = 1L,
      accepted = 1L,
      rejected = 0L,
      schemaFailure = 0L,
      missingKey = 0L
    )

    val works = outputRecords[WorkRecord](run, JobOutputs.Work)
    val mentions = outputRecords[AuthorMention](run, JobOutputs.AuthorMention)
    val sourceAuthors = outputRecords[SourceAuthorRecord](run, JobOutputs.SourceAuthor)
    val links = outputRecords[IdentityLink](run, JobOutputs.IdentityLink)
    val institutions = outputRecords[Institution](run, JobOutputs.Institution)

    assertEquals(works.size, 1)
    // One institution record for the single affiliation that carried both an id and a display
    // name; the id-only entry on the second authorship yields no record, and the repeated id
    // collapses to one.
    assertEquals(institutions.size, 1)
    assertEquals(institutions.head.name, "Washington University in St. Louis")
    assertEquals(institutions.head.rorId, Some("01yc7t268"))
    assertEquals(outputRecords[Topic](run, JobOutputs.Topic), Vector.empty)
    assertEquals(mentions.size, 4)
    assertEquals(sourceAuthors.size, 4)
    // One DOI claim for the work plus one OpenAlex author-id claim per author position.
    assertEquals(links.size, 5)
    assertEquals(outputRecords[CanonicalResearcher](run, JobOutputs.Researcher), Vector.empty)

    val work = works.head
    assertEquals(work.source, SourceType.OpenAlex)
    assertEquals(work.sourceRecordId, "W1775749144")
    assertEquals(work.doi, Some("10.1016/s0021-9258(19)52451-6"))
    assertEquals(work.provenance.pipelineRunId, run.manifest.runId)

    mentions.foreach { mention =>
      assertEquals(mention.workId, work.workId)
      assertEquals(mention.provenance.pipelineRunId, run.manifest.runId)
      assertEquals(mention.provenance.snapshotId, run.manifest.snapshotId)
    }
    sourceAuthors.foreach(author =>
      assertEquals(author.provenance.pipelineRunId, run.manifest.runId)
    )
    links.foreach(link => assertEquals(link.provenance.pipelineRunId, run.manifest.runId))

    val doiLink = links.find(_.identifierKey.scheme == IdentifierScheme.Doi)
    assert(doiLink.isDefined, "the DOI carried by the fixture must produce an identity link")
    assertEquals(
      doiLink.map(_.identifierKey.normalizedKey),
      Some("10.1016/s0021-9258(19)52451-6")
    )
    assertEquals(doiLink.map(_.entityKind), Some("work"))
    assertEquals(links.count(_.identifierKey.scheme == IdentifierScheme.OpenAlex), 4)
  }

  test("OpenAlex writes one institution and one topic record per distinct id") {
    val run = newRun("external-normalize-entities")
    val json =
      """{"id":"https://openalex.org/W7","title":"Entities","type":"article",
        |"topics":[
        |{"id":"https://openalex.org/T1","display_name":"Topic One",
        | "subfield":{"id":"https://openalex.org/subfields/1303"}},
        |{"id":"https://openalex.org/T1","display_name":"Topic One",
        | "subfield":{"id":"https://openalex.org/subfields/1303"}},
        |{"id":"https://openalex.org/T2","display_name":"Topic Two",
        | "subfield":{"id":"https://openalex.org/subfields/1607"}}],
        |"authorships":[
        |{"author":{"id":"https://openalex.org/A1","display_name":"Alice Smith"},
        | "institutions":[
        |  {"id":"https://openalex.org/I1","display_name":"First University","country_code":"GB"},
        |  {"id":"https://openalex.org/I2","display_name":"Second University"}]},
        |{"author":{"id":"https://openalex.org/A2","display_name":"Bob Jones"},
        | "institutions":[{"id":"https://openalex.org/I1","display_name":"First University"}]}]}""".stripMargin
        .replace("\n", "")

    val job = runJob(run, SourceType.OpenAlex, "entities.jsonl", json)
    assertCounters(
      job,
      input = 1L,
      accepted = 1L,
      rejected = 0L,
      schemaFailure = 0L,
      missingKey = 0L
    )

    val institutions = outputRecords[Institution](run, JobOutputs.Institution)
    assertEquals(
      institutions.map(_.institutionId),
      Vector(
        StableId.of("institution", Vector("openalex", "I1")),
        StableId.of("institution", Vector("openalex", "I2"))
      )
    )
    assertEquals(institutions.map(_.name), Vector("First University", "Second University"))
    assertEquals(institutions.map(_.countryCode), Vector(Some("GB"), None))
    assertEquals(institutions.map(_.rorId), Vector(None, None))

    val topics = outputRecords[Topic](run, JobOutputs.Topic)
    assertEquals(
      topics.map(_.topicId),
      Vector(
        StableId.of("topic", Vector("openalex", "T1")),
        StableId.of("topic", Vector("openalex", "T2"))
      )
    )
    assertEquals(topics.map(_.openalexTopicId), Vector(Some("T1"), Some("T2")))
    assertEquals(
      topics.map(_.parentTopicId),
      Vector(Some("subfields/1303"), Some("subfields/1607"))
    )

    // The mention carries the source institution ids its authorship named; each has a matching
    // Institution record whose `institutionId` is derived from that same source id.
    val mentions = outputRecords[AuthorMention](run, JobOutputs.AuthorMention)
    assertEquals(mentions.head.affiliationInstitutionIds, Vector("I1", "I2"))
    assertEquals(mentions(1).affiliationInstitutionIds, Vector("I1"))
    assertEquals(
      institutions.map(_.institutionId),
      mentions.head.affiliationInstitutionIds.map(id =>
        StableId.of("institution", Vector("openalex", id))
      )
    )
  }

  test("an author identifier with no mention is rejected, never given an invented entity id") {
    val run = newRun("external-normalize-missing-mention")
    val provenance = run.manifest.provenance(SourceType.OpenAlex.code, "")
    val normalized = OpenAlexNormalizer.normalize(OpenAlexWork, provenance) match {
      case Right(value) => value
      case Left(reason) => fail("the fixture must normalize: " + reason)
    }
    // Remove the last author mention while keeping its source-author observation: that is exactly
    // the inconsistent state in which the old code fabricated `workId + "#position=" + position`.
    val incomplete = normalized.copy(authorMentions = normalized.authorMentions.dropRight(1))
    val lastPosition = incomplete.sourceAuthors.size - 1
    assert(
      incomplete.sourceAuthors.last.openalexAuthorId.isDefined,
      "the dropped position must carry an author identifier, otherwise there is nothing to link"
    )

    val result = ExternalNormalizeJob.workIdentityLinks(incomplete)

    assertEquals(result.missingMentionPositions, Vector(lastPosition))
    assert(
      !result.links.exists(link => link.entityId != null && link.entityId.contains("#position=")),
      "no entity id may be synthesized from a work id and a position: " +
        result.links.map(_.entityId)
    )
    assert(
      !result.links.exists(_.entityId == normalized.work.workId + "#position=" + lastPosition),
      "the fabricated id must never appear"
    )
    // One DOI link for the work plus one author link for each position that does have a mention.
    assertEquals(result.links.size, 1 + incomplete.authorMentions.size)
    assertEquals(
      result.links.count(link => link.entityId == incomplete.authorMentions.last.authorMentionId),
      1
    )

    // The reject code is part of the closed vocabulary and counts as a missing key, so one reject
    // increments BOTH REJECTED_RECORDS and MISSING_KEY_RECORDS.
    assert(ReasonCodes.All.contains(ReasonCodes.IdentityLinkMissingMention))
    assert(RejectPolicy.isMissingKey(ReasonCodes.IdentityLinkMissingMention))
    assert(!RejectPolicy.isSchemaFailure(ReasonCodes.IdentityLinkMissingMention))
  }

  test("OpenCitations reads one whole-file Meta JSON array and accepts every record") {
    val run = newRun("external-normalize-opencitations")
    val job = runJob(run, SourceType.OpenCitations, "opencitations-meta.json", OpenCitationsMeta)

    // One whole pretty-printed JSON document is one input document, however many lines it spans.
    assertCounters(
      job,
      input = 1L,
      accepted = 2L,
      rejected = 0L,
      schemaFailure = 0L,
      missingKey = 0L
    )

    val works = outputRecords[WorkRecord](run, JobOutputs.Work)
    val mentions = outputRecords[AuthorMention](run, JobOutputs.AuthorMention)
    val sourceAuthors = outputRecords[SourceAuthorRecord](run, JobOutputs.SourceAuthor)
    val links = outputRecords[IdentityLink](run, JobOutputs.IdentityLink)

    assertEquals(works.size, 2)
    assertEquals(mentions.size, 6)
    assertEquals(sourceAuthors.size, 6)
    // One DOI claim per work; Meta records carry no author identifiers.
    assertEquals(links.size, 2)
    assertEquals(links.map(_.identifierKey.scheme).distinct, Vector(IdentifierScheme.Doi))
    assertEquals(outputRecords[CanonicalResearcher](run, JobOutputs.Researcher), Vector.empty)

    works.foreach { work =>
      assertEquals(work.source, SourceType.OpenCitations)
      assertEquals(work.provenance.pipelineRunId, run.manifest.runId)
      assertEquals(work.provenance.snapshotId, run.manifest.snapshotId)
    }
    assertEquals(
      works.map(_.title).toSet,
      Set(
        "Protein Measurement With The Folin Phenol Reagent",
        "Molecular Structure Of Nucleic Acids"
      )
    )
    assertEquals(works.map(_.year).toSet, Set(Some(1951), Some(1953)))
    assertEquals(
      works.map(_.doi).toSet,
      Set(
        Some("10.1016/s0021-9258(19)52451-6"),
        Some("10.1038/171737a0")
      )
    )
    mentions.foreach(mention =>
      assert(works.exists(_.workId == mention.workId), "every mention must belong to a work")
    )

    // No rejects at all: the whole-file reader must not split the document into failing lines.
    assertEquals(
      JobTestSupport.readLines(run.paths.rejectRoot(ExternalNormalizeJob.JobName)),
      Vector.empty
    )
  }

  test("ORCID writes one researcher with its ORCID link and no work outputs") {
    val run = newRun("external-normalize-orcid")
    val job = runJob(run, SourceType.Orcid, "orcid-person.xml", OrcidPerson)

    // One whole XML file is one document.
    assertCounters(
      job,
      input = 1L,
      accepted = 1L,
      rejected = 0L,
      schemaFailure = 0L,
      missingKey = 0L
    )

    val researchers = outputRecords[CanonicalResearcher](run, JobOutputs.Researcher)
    assertEquals(researchers.size, 1)
    assertEquals(outputRecords[WorkRecord](run, JobOutputs.Work), Vector.empty)
    assertEquals(outputRecords[AuthorMention](run, JobOutputs.AuthorMention), Vector.empty)
    assertEquals(outputRecords[SourceAuthorRecord](run, JobOutputs.SourceAuthor), Vector.empty)

    val researcher = researchers.head
    assertEquals(researcher.canonicalName, "Andy Smith")
    assertEquals(researcher.normalizedName, "andy smith")
    assertEquals(researcher.orcid, Some("0000-0002-6814-660X"))
    assertEquals(researcher.aliases, Vector("Andrew Smith"))
    assertEquals(researcher.openalexAuthorId, None)
    assertEquals(researcher.dblpAuthorId, None)
    assert(researcher.researcherId.nonEmpty, "the researcher must carry a stable id")
    assertEquals(researcher.provenance.pipelineRunId, run.manifest.runId)
    assertEquals(researcher.provenance.sourceName, SourceType.Orcid.code)
    assertEquals(researcher.provenance.sourceRecordId, "0000-0002-6814-660X")

    val links = outputRecords[IdentityLink](run, JobOutputs.IdentityLink)
    assertEquals(links.size, 1)
    assertEquals(links.head.identifierKey.scheme, IdentifierScheme.Orcid)
    assertEquals(links.head.identifierKey.normalizedKey, "0000-0002-6814-660X")
    assertEquals(links.head.entityKind, "researcher")
    assertEquals(links.head.provenance.pipelineRunId, run.manifest.runId)
  }

  test("a malformed document is preserved in the versioned reject tree and counted once") {
    val run = newRun("external-normalize-reject")
    val job = runJob(run, SourceType.OpenAlex, "broken.jsonl", "{not json")

    // One line is still one input document, and it is a schema failure with no missing key.
    assertCounters(
      job,
      input = 1L,
      accepted = 0L,
      rejected = 1L,
      schemaFailure = 1L,
      missingKey = 0L
    )
    assertEquals(outputRecords[WorkRecord](run, JobOutputs.Work), Vector.empty)

    val reasonDir = run.paths
      .rejectDir(ExternalNormalizeJob.JobName, ReasonCodes.OpenAlexMalformedJson)
    val lines = JobTestSupport.readLines(reasonDir)
    // Exactly one record below `schema-version=1.0.0`, which means exactly one reject file.
    assertEquals(lines.size, 1)
    val reasonFile = JobTestSupport.readLines(new Path(reasonDir, "part-m-00000"))
    assertEquals(reasonFile, lines)

    val reject = decode[RejectRecord](lines.head)
    assertEquals(reject.reasonCode, ReasonCodes.OpenAlexMalformedJson)
    assertEquals(reject.sourceName, SourceType.OpenAlex.code)
    assertEquals(reject.recordOrdinal, 0L)
    assertEquals(reject.provenance.pipelineRunId, run.manifest.runId)
    assertEquals(reject.snapshotId, run.manifest.snapshotId)
    assert(reject.rawSha256.nonEmpty, "the reject must preserve the hash of the full input")
  }

  test("a second run into the same job directory without overwrite is refused") {
    val run = newRun("external-normalize-overwrite")
    val input = JobTestSupport.writeFile(
      run.root.resolve("input"),
      "openalex-work.jsonl",
      OpenAlexWork
    )
    run.conf.set(ExternalNormalizeJob.SourceKey, SourceType.OpenAlex.code)
    run.conf.set(ExternalNormalizeJob.InputPathsKey, input.toString)
    val first = ExternalNormalizeJob.run(run.conf, run.manifest)
    assert(first.waitForCompletion(true), "the first run must succeed")
    val before = JobTestSupport.readLines(
      run.paths.outputDir(ExternalNormalizeJob.JobName, JobOutputs.Work)
    )
    assert(before.nonEmpty, "the first run must have written work records")

    val failure = intercept[IllegalStateException] {
      val _ = ExternalNormalizeJob.run(run.conf, run.manifest)
    }
    assert(
      failure.getMessage.contains("overwrite is false"),
      "the message must name the idempotency guard: " + failure.getMessage
    )
    assert(
      failure.getMessage.contains("--overwrite"),
      "the message must name the escape hatch: " + failure.getMessage
    )

    val after = JobTestSupport.readLines(
      run.paths.outputDir(ExternalNormalizeJob.JobName, JobOutputs.Work)
    )
    assertEquals(after, before)
  }
}
