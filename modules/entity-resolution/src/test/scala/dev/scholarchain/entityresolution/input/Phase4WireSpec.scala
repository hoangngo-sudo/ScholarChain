package dev.scholarchain.entityresolution.input

import dev.scholarchain.core.domain.SourceType

/** Behavioural specification for [[Phase4Wire]] and [[Phase4Reader]].
  *
  * The fixtures are copied byte-for-byte from the accepted Phase 4 run (see
  * `src/test/resources/phase-4-wire/README.md`), so a green suite means the adapter reads the real
  * export contract. The refusal cases each remove one guarantee at a time.
  */
class Phase4WireSpec extends munit.FunSuite {

  private def resourceLines(name: String): Vector[String] = {
    val stream = getClass.getResourceAsStream(name)
    assert(stream != null, "missing test fixture " + name)
    val source = scala.io.Source.fromInputStream(stream, "UTF-8")
    try source.getLines().toVector
    finally source.close()
  }

  private def resourcePath(name: String): java.nio.file.Path = {
    val url = getClass.getResource(name)
    assert(url != null, "missing test resource " + name)
    java.nio.file.Paths.get(url.toURI)
  }

  private def errorOf[A](result: Either[WireError, A]): String =
    result.fold(error => error.message, _ => "")

  private def blockMemberLines: Vector[String] = resourceLines("/phase-4-wire/block-member.jsonl")

  test("decodes every committed block-member line") {
    val lines = blockMemberLines
    assertEquals(lines.length, 5)
    val members = lines.map(line =>
      Phase4Wire.decodeBlockMember(line) match {
        case Right(value) => value
        case Left(error) => fail("refused a real line: " + error.message)
      }
    )
    assertEquals(members.count(member => member.isAuthor), 3)
    assertEquals(members.count(member => member.isWork), 2)
    val first = members.head
    assertEquals(first.source, SourceType.Crossref)
    assertEquals(first.schemaVersion.version, Phase4Wire.WireSchemaVersion)
    assertEquals(first.provenance.snapshotId, "samples-2026-10-24")
    assertEquals(first.provenance.pipelineRunId, "phase04-local-005")
    assertEquals(first.provenance.sourceName, "CROSSREF")
    assert(first.coauthorContext.nonEmpty)
    assert(first.workId.startsWith("sch1:"))
    assert(first.memberId.startsWith("sch1:"))
  }

  test("a work member carries the title, the year and the author names") {
    val work = blockMemberLines
      .map(line => Phase4Wire.decodeBlockMember(line).toOption)
      .flatten
      .find(member => member.isWork)
      .getOrElse(fail("the fixture must contain a work member"))
    assert(work.title.nonEmpty)
    assert(work.year.isDefined)
    assert(work.coauthorContext.nonEmpty)
    assertEquals(work.position, None)
    assertEquals(work.workId, work.memberId)
  }

  test("decodes every committed match-candidate line, keeping Phase 4's own feature names") {
    val candidates = resourceLines("/phase-4-wire/match-candidate.jsonl").map { line =>
      Phase4Wire.decodeMatchCandidate(line) match {
        case Right(value) => value
        case Left(error) => fail("refused a real line: " + error.message)
      }
    }
    assertEquals(candidates.length, 3)
    assert(candidates.head.featureNames.contains("name-similarity"))
    assertEquals(candidates.head.policyVersion, "phase-4-match-1")
    assert(candidates.head.blockKey.nonEmpty)
  }

  test("decodes the committed identity-link and identifier-key lines") {
    val links = resourceLines("/phase-4-wire/identity-link.jsonl").map { line =>
      Phase4Wire.decodeIdentityLink(line) match {
        case Right(value) => value
        case Left(error) => fail("refused a real line: " + error.message)
      }
    }
    assertEquals(links.length, 2)
    assert(links.forall(link => link.entityKind.nonEmpty && link.normalizedKey.nonEmpty))
    val keys = resourceLines("/phase-4-wire/identifier-key.jsonl").map { line =>
      Phase4Wire.decodeIdentifierKey(line) match {
        case Right(value) => value
        case Left(error) => fail("refused a real line: " + error.message)
      }
    }
    assertEquals(keys.length, 2)
    assert(keys.exists(key => key.scheme == "doi"))
    assert(keys.exists(key => key.scheme == "openalex"))
  }

  test("refuses an unknown field instead of ignoring it") {
    val line = blockMemberLines.head.replaceFirst("\\{", "{\"extra\":1,")
    assert(errorOf(Phase4Wire.decodeBlockMember(line)).contains("extra"))
  }

  test("refuses a record written by a different wire schema") {
    val line =
      blockMemberLines.head.replace("\"schemaVersion\":\"1.0.0\"", "\"schemaVersion\":\"2.0.0\"")
    val error = Phase4Wire.decodeBlockMember(line) match {
      case Left(failure) => failure.message
      case Right(_) => ""
    }
    assert(error.contains("unsupported wire schema"))
  }

  test("refuses an unknown member kind and an unknown source") {
    val badKind =
      blockMemberLines.head.replace("\"memberKind\":\"author\"", "\"memberKind\":\"venue\"")
    assert(errorOf(Phase4Wire.decodeBlockMember(badKind)).contains("member kind"))
    val badSource = blockMemberLines.head.replace("\"source\":\"CROSSREF\"", "\"source\":\"KLARO\"")
    assert(Phase4Wire.decodeBlockMember(badSource).isLeft)
  }

  test("refuses malformed JSON, a missing field and a wrong type") {
    assert(Phase4Wire.decodeBlockMember("{").isLeft)
    val noMemberId = blockMemberLines.head.replaceFirst("\"memberId\":\"[^\"]*\",", "")
    assert(errorOf(Phase4Wire.decodeBlockMember(noMemberId)).contains("memberId"))
    val badKindType =
      blockMemberLines.head.replace("\"memberKind\":\"author\"", "\"memberKind\":123")
    assert(errorOf(Phase4Wire.decodeBlockMember(badKindType)).contains("expected a string"))
  }

  test("refuses a non-instant retrieval time") {
    val line = blockMemberLines.head.replace(
      "\"retrievedAtUtc\":\"2026-10-24T00:00:00Z\"",
      "\"retrievedAtUtc\":\"2026-10-24\""
    )
    assert(
      errorOf(Phase4Wire.decodeBlockMember(line)).contains("ISO-8601 instant")
    )
  }

  test("reads the miniature export tree and derives deterministic pairs") {
    val result = Phase4Reader.read(resourcePath("/phase-4-wire/phase-4-export"))
    val loaded = result match {
      case Right(value) => value
      case Left(error) => fail("reader refused the fixture tree: " + error.message)
    }
    assertEquals(loaded.blockMembers.length, 30)
    assertEquals(loaded.matchCandidates.length, 30)
    assertEquals(loaded.identityLinks.length, 11)
    assertEquals(loaded.identifierKeys.length, 6)
    assertEquals(loaded.rejects.length, 0)
    assertEquals(loaded.ignoredEntities, Vector.empty[String])
    assertEquals(loaded.authorIndex.size, 5)
    assertEquals(loaded.workIndex.size, 1)
    val pairs = loaded.authorPairs
    assert(pairs.nonEmpty)
    assertEquals(
      pairs.map(pair => (pair.candidateAId, pair.candidateBId)).distinct.length,
      pairs.length
    )
    assert(pairs.forall(pair => pair.blockKeys == pair.blockKeys.distinct.sorted))
    val sorted = pairs.sortWith { (left, right) =>
      val byFirst = left.candidateAId.compareTo(right.candidateAId)
      if (byFirst != 0) byFirst < 0 else left.candidateBId.compareTo(right.candidateBId) < 0
    }
    assertEquals(pairs, sorted)
    assert(loaded.filesRead.nonEmpty)
    assert(loaded.filesRead.head.startsWith("entity=block-member/"))
  }

  test("a real pair seen through several blocks is counted once") {
    val candidates = resourceLines("/phase-4-wire/match-candidate.jsonl")
      .map(line => Phase4Wire.decodeMatchCandidate(line).toOption)
      .flatten
    val loaded = Phase4Export(
      Vector.empty[WireBlockMember],
      candidates,
      Vector.empty[WireIdentifierKey],
      Vector.empty[WireIdentityLink],
      Vector.empty[WireError],
      Vector.empty[String],
      Vector.empty[String]
    )
    val pairs = loaded.authorPairs
    assertEquals(candidates.length, 3)
    assertEquals(pairs.length, 2)
    assert(pairs.exists(pair => pair.blockKeys.length == 2))
  }

  test("work pairs are capped per block, de-duplicated and sorted") {
    val first = blockMemberLines
      .map(line => Phase4Wire.decodeBlockMember(line).toOption)
      .flatten
      .find(member => member.isWork)
      .getOrElse(fail("the fixture must contain a work member"))
    val second = first.copy(memberId = "sch1:ffff", workId = "sch1:ffff", blockKey = first.blockKey)
    val third = first.copy(memberId = "sch1:0000", workId = "sch1:0000", blockKey = first.blockKey)
    val loaded = Phase4Export(
      Vector(second, third, first),
      Vector.empty[WireMatchCandidate],
      Vector.empty[WireIdentifierKey],
      Vector.empty[WireIdentityLink],
      Vector.empty[WireError],
      Vector.empty[String],
      Vector.empty[String]
    )
    val capped = loaded.workPairs(1)
    assertEquals(capped.length, 1)
    assertEquals(capped.head.candidateAId, "sch1:0000")
    assertEquals(capped.head.candidateBId, first.memberId)
    val all = loaded.workPairs(10)
    assertEquals(all.length, 3)
    assertEquals(
      all.map(pair => pair.candidateAId),
      Vector("sch1:0000", "sch1:0000", first.memberId)
    )
    assertEquals(loaded.workPairs(0), Vector.empty[CandidatePair])
  }

  test("linked identifiers are de-duplicated and sorted") {
    val link =
      Phase4Wire.decodeIdentityLink(resourceLines("/phase-4-wire/identity-link.jsonl").head) match {
        case Right(value) => value
        case Left(error) => fail(error.message)
      }
    val loaded = Phase4Export(
      Vector.empty[WireBlockMember],
      Vector.empty[WireMatchCandidate],
      Vector.empty[WireIdentifierKey],
      Vector(link, link),
      Vector.empty[WireError],
      Vector.empty[String],
      Vector.empty[String]
    )
    val claims = loaded.linkedIdentifiers.getOrElse(link.entityId, Vector.empty[String])
    assertEquals(claims.length, 1)
    assert(claims.head.startsWith(link.scheme + ":"))
  }

  test("the reader reports a missing directory instead of raising") {
    val result = Phase4Reader.read(resourcePath("/phase-4-wire").resolve("does-not-exist"))
    assert(result.isLeft)
    assert(Phase4Reader.read(null: String).isLeft)
    assert(Phase4Reader.read("   ").isLeft)
  }

  test("an unreadable record in the tree becomes a reject, not a crash") {
    val directory = java.nio.file.Files.createTempDirectory("scholarchain-er-wire-")
    try {
      val partition =
        directory.resolve("export").resolve("entity=block-member").resolve("source=DBLP")
      java.nio.file.Files.createDirectories(partition)
      val part = partition.resolve("part-r-00000")
      val good = blockMemberLines.head
      val bad = "{\"blockKey\":\"x\"}"
      java.nio.file.Files.write(
        part,
        (good + "\n" + bad + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)
      )
      val loaded = Phase4Reader.read(directory) match {
        case Right(value) => value
        case Left(error) => fail("reader refused the tree: " + error.message)
      }
      assertEquals(loaded.blockMembers.length, 1)
      assertEquals(loaded.rejects.length, 1)
      assert(loaded.rejects.head.path.startsWith("source=DBLP/part-r-00000:2"))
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
