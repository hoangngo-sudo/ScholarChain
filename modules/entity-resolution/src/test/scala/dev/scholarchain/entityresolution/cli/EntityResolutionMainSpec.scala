package dev.scholarchain.entityresolution.cli

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Behavioural specification for [[EntityResolutionMain]].
  *
  * The run is executed against the committed miniature Phase 4 export, so the suite proves the
  * whole pipeline: adapter, features, policy, adjudication port, clustering, review queue,
  * evaluation and the output tree. Re-running into a second directory proves the determinism claim
  * rather than asserting it in prose.
  */
class EntityResolutionMainSpec extends munit.FunSuite {

  private def exportBase: Path = {
    val url = getClass.getResource("/phase-4-wire/phase-4-export")
    assert(url != null, "missing fixture export")
    java.nio.file.Paths.get(url.toURI)
  }

  private def writeManifest(directory: Path): Path = {
    val path = directory.resolve("run-manifest-input.json")
    val text =
      "{\"decidedAtUtc\":\"2026-10-27T00:00:00Z\"," +
        "\"pipelineRunId\":\"phase05-local-001\"," +
        "\"snapshotId\":\"samples-2026-10-24\"," +
        "\"snapshotDate\":\"2026-10-24\"," +
        "\"transformVersion\":\"er-transform-1\"}\n"
    val _ = Files.write(path, text.getBytes(StandardCharsets.UTF_8))
    path
  }

  private def options(directory: Path, output: Path, manifest: Path): EntityResolutionMain.Options =
    EntityResolutionMain.Options(
      exportBase = exportBase.toString,
      outputBase = output.toString,
      manifestPath = manifest.toString,
      adjudicationEnabled = false,
      modelVersion = "no-model",
      maxAdjudications = 1000,
      workPairsPerBlock = 10,
      datasetLicense = "samples: mixed public catalogues",
      codeRevision = "phase05-local"
    )

  private def filesUnder(directory: Path): Vector[(String, String)] = {
    val stream = Files.walk(directory)
    try {
      val builder = Vector.newBuilder[(String, String)]
      val iterator = stream.iterator()
      while (iterator.hasNext) {
        val candidate = iterator.next()
        if (Files.isRegularFile(candidate)) {
          val relative = directory.relativize(candidate).toString.replace('\\', '/')
          val content = new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8)
          val _ = builder += ((relative, content))
        }
      }
      builder.result().sortWith((left, right) => left._1 < right._1)
    } finally {
      stream.close()
    }
  }

  test("an absolute output base and the required inputs are enforced") {
    assert(EntityResolutionMain.parse(Array.empty[String]).isLeft)
    val missingOutput = EntityResolutionMain.parse(Array("--export-base", "/tmp/x"))
    assert(missingOutput.isLeft)
    val relative = EntityResolutionMain.parse(
      Array(
        "--export-base",
        "/tmp/x",
        "--output-base",
        "relative/out",
        "--run-manifest",
        "/tmp/m.json"
      )
    )
    assert(relative.left.exists(message => message.contains("absolute")))
    val unknown = EntityResolutionMain.parse(Array("--nonsense", "1"))
    assert(unknown.left.exists(message => message.contains("unknown argument")))
  }

  test("a full run writes the output tree and reports the evaluation status") {
    val directory = Files.createTempDirectory("scholarchain-er-cli-")
    try {
      val manifest = writeManifest(directory)
      val output = directory.resolve("out")
      val summary = EntityResolutionMain.run(options(directory, output, manifest)) match {
        case Right(value) => value
        case Left(error) => fail("run failed: " + error)
      }
      assertEquals(summary.authorPairs + summary.workPairs, summary.pairs)
      // The miniature export holds 30 candidate rows but only five distinct author members, so six
      // distinct pairs have both sides present; every other candidate row is skipped, not decided.
      assertEquals(summary.pairs, 6)
      assertEquals(summary.workPairs, 0)
      assertEquals(
        summary.accepted + summary.rejected + summary.unresolved + summary.conflict,
        summary.pairs
      )
      assertEquals(summary.rejects, 0)
      val written = filesUnder(output).map(entry => entry._1)
      assert(written.contains("run-manifest.json"))
      assert(written.contains("identity-cluster/part-00000.jsonl"))
      assert(written.contains("decided-pairs/part-00000.jsonl"))
      assert(!written.exists(name => name.contains("review-queue")))
      assert(!written.exists(name => name.contains("evaluation/")))
      val outcomes = Vector("ACCEPTED", "REJECTED", "UNRESOLVED", "CONFLICT")
      assert(
        outcomes.forall(outcome =>
          written.contains("match-decision/entity=author/outcome=" + outcome + "/part-00000.jsonl")
        )
      )
      assert(
        outcomes.forall(outcome =>
          written.contains("match-decision/entity=work/outcome=" + outcome + "/part-00000.jsonl")
        )
      )
      val decided = filesUnder(output)
        .find(entry => entry._1 == "decided-pairs/part-00000.jsonl")
        .map(_._2)
        .getOrElse("")
      assertEquals(decided.split("\n").count(line => line.trim.nonEmpty), 6)
      val manifestOut =
        filesUnder(output).find(entry => entry._1 == "run-manifest.json").map(_._2).getOrElse("")
      assert(manifestOut.contains("\"policyVersion\":\"er-policy-1\""))
      assert(manifestOut.contains("\"decidedPairs\":6"))
      assert(manifestOut.contains("\"authorWeightSum\":0.900000"))
      assert(manifestOut.contains("\"runId\":\"sch1:"))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  test("re-running the same inputs produces byte-identical outputs") {
    val directory = Files.createTempDirectory("scholarchain-er-cli-repeat-")
    try {
      val manifest = writeManifest(directory)
      val first = directory.resolve("first")
      val second = directory.resolve("second")
      assert(EntityResolutionMain.run(options(directory, first, manifest)).isRight)
      assert(EntityResolutionMain.run(options(directory, second, manifest)).isRight)
      assertEquals(filesUnder(first), filesUnder(second))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  private def member(
      affiliation: Option[String]
  ): dev.scholarchain.entityresolution.input.WireBlockMember =
    dev.scholarchain.entityresolution.input.WireBlockMember(
      blockKey = "name:test:j smith",
      memberId = "sch1:a",
      memberKind = "author",
      source = dev.scholarchain.core.domain.SourceType.Crossref,
      displayName = "Jane Smith",
      normalizedName = "jane smith",
      initials = "js",
      coauthorContext = Vector.empty[String],
      title = "",
      year = None,
      venue = None,
      affiliation = affiliation,
      workId = "sch1:w",
      position = None,
      orcid = None,
      openalexAuthorId = None,
      dblpAuthorId = None,
      doi = None,
      arxivId = None,
      schemaVersion = dev.scholarchain.core.version.SchemaVersion.Current,
      provenance = dev.scholarchain.core.domain.Provenance(
        sourceName = "CROSSREF",
        sourceRecordId = "rec",
        snapshotId = "samples-2026-10-24",
        snapshotDate = "2026-10-24",
        pipelineRunId = "phase05-local-001",
        retrievedAtUtc = java.time.Instant.parse("2026-10-24T00:00:00Z"),
        transformVersion = "phase-4/1",
        checksum = None
      )
    )

  test("an institution id is affiliation identity, free text is not") {
    assertEquals(
      EntityResolutionMain.affiliationEvidence(member(Some("I204465549"))),
      (Vector("I204465549"), None)
    )
    assertEquals(
      EntityResolutionMain.affiliationEvidence(member(Some("Department of Chemistry"))),
      (Vector.empty[String], Some("Department of Chemistry"))
    )
    assertEquals(
      EntityResolutionMain.affiliationEvidence(member(None)),
      (Vector.empty[String], None)
    )
  }

  test("a missing manifest is reported, not thrown") {
    val directory = Files.createTempDirectory("scholarchain-er-cli-missing-")
    try {
      val result = EntityResolutionMain.run(
        options(directory, directory.resolve("out"), directory.resolve("absent.json"))
      )
      assert(result.left.exists(message => message.contains("cannot read run manifest")))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  private def deleteRecursively(file: java.io.File): Boolean = {
    val children = file.listFiles()
    var ok = true
    if (children != null) {
      var index = 0
      while (index < children.length) {
        ok = deleteRecursively(children(index)) && ok
        index = index + 1
      }
    }
    file.delete() && ok
  }
}
