package dev.scholarchain.spark

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

import dev.scholarchain.spark.io.JsonLines
import dev.scholarchain.spark.io.Phase4Decoders
import dev.scholarchain.spark.io.Phase5Decoders
import dev.scholarchain.spark.support.SparkSuite
import dev.scholarchain.spark.support.SparkTestSession

/** Proves the Spark-local decoders read the wire the pipeline actually produced.
  *
  * The committed lines under `src/test/resources/phase-6-s1-wire` are byte-for-byte copies from the
  * accepted `phase04-widened-003` export and the accepted `phase05-widened-001` run (see that
  * directory's `README.md`). The refusal cases each remove one guarantee at a time, so a decoder
  * that quietly accepted a malformed or extended record would fail here.
  */
class Phase6WireFixtureSpec extends SparkSuite {

  private def resourcePath(name: String): String = {
    val url = getClass.getResource(name)
    assert(url != null, "missing test resource " + name)
    java.nio.file.Paths.get(url.toURI).toString
  }

  test("every committed author-mention, author-paper, work, venue and institution line decodes") {
    val local = session
    val mentions = JsonLines.readDecoded(
      local,
      "author-mention",
      resourcePath("/phase-6-s1-wire/author-mention.jsonl"),
      Phase4Decoders.authorMention
    )
    assertEquals(mentions.recordCount, 1L)
    assertEquals(mentions.rejectCount, 0L)
    val mention = mentions.takeRecords(1)(0)
    assertEquals(mention.displayName, "Nikhil Agrawal")
    assertEquals(mention.position, 1)
    assertEquals(mention.orcid, Some("0000-0002-5365-6332"))
    assertEquals(mention.dblpAuthorId, None)
    assertEquals(mention.provenance.sourceName, "DBLP")
    assertEquals(mention.provenance.snapshotId, "samples-2026-10-31-widened")
    assertEquals(mention.provenance.pipelineRunId, "phase04-widened-003")
    // The wire timestamp is kept verbatim: no clock, no conversion.
    assertEquals(mention.provenance.retrievedAtUtc, "2026-11-01T02:14:48Z")

    val papers = JsonLines.readDecoded(
      local,
      "author-paper",
      resourcePath("/phase-6-s1-wire/author-paper.jsonl"),
      Phase4Decoders.authorPaper
    )
    assertEquals(papers.recordCount, 1L)
    assertEquals(papers.rejectCount, 0L)
    val paper = papers.takeRecords(1)(0)
    assertEquals(paper.position, 0)
    assertEquals(paper.year, Some(2008))
    assertEquals(paper.source, "DBLP")

    val works = JsonLines.readDecoded(
      local,
      "work",
      resourcePath("/phase-6-s1-wire/work.jsonl"),
      Phase4Decoders.work
    )
    assertEquals(works.recordCount, 1L)
    assertEquals(works.rejectCount, 0L)
    val work = works.takeRecords(1)(0)
    assert(work.title.nonEmpty)
    assert(work.venueId.isDefined)

    val venues = JsonLines.readDecoded(
      local,
      "venue",
      resourcePath("/phase-6-s1-wire/venue.jsonl"),
      Phase4Decoders.venue
    )
    assertEquals(venues.recordCount, 1L)
    assertEquals(venues.takeRecords(1)(0).venueType, Some("incollection"))

    val institutions = JsonLines.readDecoded(
      local,
      "institution",
      resourcePath("/phase-6-s1-wire/institution.jsonl"),
      Phase4Decoders.institution
    )
    assertEquals(institutions.recordCount, 1L)
    assertEquals(institutions.takeRecords(1)(0).countryCode, Some("IN"))
  }

  test("the committed Phase 5 cluster and decided pair decode with their recorded outcomes") {
    val local = session
    val clusters = JsonLines.readDecoded(
      local,
      "identity-cluster",
      resourcePath("/phase-6-s1-wire/identity-cluster.jsonl"),
      Phase5Decoders.identityCluster
    )
    assertEquals(clusters.recordCount, 1L)
    assertEquals(clusters.rejectCount, 0L)
    val cluster = clusters.takeRecords(1)(0)
    assertEquals(cluster.conflicted, false)
    assertEquals(cluster.memberIds.size, 3)
    assert(cluster.identityId.isDefined)
    assert(cluster.claimsIdentity)
    assertEquals(cluster.policyVersion, "er-policy-1")

    val decided = JsonLines.readDecoded(
      local,
      "decided-pairs",
      resourcePath("/phase-6-s1-wire/decided-pair.jsonl"),
      Phase5Decoders.decidedPair
    )
    assertEquals(decided.recordCount, 1L)
    assertEquals(decided.rejectCount, 0L)
    val pair = decided.takeRecords(1)(0)
    assertEquals(pair.entityKind, "author")
    assertEquals(pair.band, "accepted")
    assertEquals(pair.decision, "ACCEPTED")
    assertEquals(pair.path, Some("exact-id"))
    assert(pair.featureNames.contains("name-similarity"))
    assert(pair.reasonCodes.contains("EXACT_IDENTIFIER_AGREEMENT"))
  }

  test("a malformed line is refused with its file and 1-based line number, and is not a record") {
    val local = session
    val valid = Phase6Fixture.authorMentionLines.head
    val malformed = valid.replace("\"displayName\":\"Alice Example\",", "")
    val lines = Vector(valid, malformed, Phase6Fixture.authorMentionLines(1))
    val file = writeTemp("malformed", lines)
    val decoded = JsonLines.readDecoded(
      local,
      "author-mention",
      file,
      Phase4Decoders.authorMention
    )
    assertEquals(decoded.recordCount, 2L)
    assertEquals(decoded.rejectCount, 1L)
    val reject = decoded.takeRejects(1)(0)
    assertEquals(reject.entity, "author-mention")
    assertEquals(reject.lineNumber, 2L)
    assert(reject.sourceFile.endsWith("malformed.jsonl"), reject.sourceFile)
    assert(reject.detail.contains("displayName"), reject.detail)
  }

  test("the decoders are closed: an undeclared field and a foreign wire version are refused") {
    val local = session
    val valid = Phase6Fixture.authorMentionLines.head
    // A field inside the nested provenance object must be refused by that object's closure.
    val extendedNested = valid.replace("}", ",\"unexpectedField\":1}")
    // A field the record itself does not declare must be refused by the record's own closure; a
    // nested-only probe would still pass if the top-level schema were left open.
    val extendedTopLevel = "{\"unexpectedTopLevelField\":1," + valid.drop(1)
    val foreignWire = valid.replace("\"schemaVersion\":\"1.0.0\"", "\"schemaVersion\":\"2.0.0\"")
    val file = writeTemp("closed-schema", Vector(extendedNested, extendedTopLevel, foreignWire))
    val decoded = JsonLines.readDecoded(
      local,
      "author-mention",
      file,
      Phase4Decoders.authorMention
    )
    assertEquals(decoded.recordCount, 0L)
    assertEquals(decoded.rejectCount, 3L)
    val details = decoded.rejects.take(3).map(reject => reject.detail + " " + reject.message)
    assert(
      details.exists(text => text.contains("unknown field 'unexpectedField'")),
      details.mkString
    )
    assert(
      details.exists(text => text.contains("unknown field 'unexpectedTopLevelField'")),
      details.mkString
    )
    assert(details.exists(text => text.contains("unsupported wire schema 2.0.0")), details.mkString)
  }

  private def writeTemp(name: String, lines: Vector[String]): String = {
    val directory = new File(SparkTestSession.targetRoot, "s1-wire")
    val created = directory.mkdirs()
    if (!created && !directory.isDirectory) {
      sys.error("cannot create " + directory.getAbsolutePath)
    }
    val file = new File(directory, name + ".jsonl")
    val body = lines.mkString("", "\n", "\n")
    val written = Files.write(file.toPath, body.getBytes(StandardCharsets.UTF_8))
    if (!written.toFile.isFile) {
      sys.error("cannot write " + file.getAbsolutePath)
    }
    file.getAbsolutePath
  }
}
