package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.s3vectors.VectorIndexSchema

class DeterministicRenderersSpec extends munit.FunSuite {

  private val researcherId = "sch1:" + ("a" * 64)

  private val researcher = ResearcherProfileInput(
    researcherId = researcherId,
    displayName = "Ada Lovelace",
    identityScope = "resolved",
    topics = Vector("symbolic computation", "analytical engines"),
    institutions = Vector("Analytical Engine Institute"),
    coauthorNames = Vector("Mary Somerville", "Charles Babbage"),
    publicationCount = Some(12L),
    distinctCoauthorCount = Some(2L),
    maxTeamSize = Some(3),
    weightedDegree = Some(4.5),
    componentId = Some("component-2"),
    yearStart = Some(1842),
    yearEnd = Some(1843),
    sourceDataset = "openalex",
    evidenceWorkIds = Vector("W3", "W1", "W2")
  )

  private val community = CommunityProfileInput(
    communityId = "sch1:" + ("b" * 64),
    identityScope = "resolved",
    memberCount = 7,
    topMemberNames = Vector("Grace Hopper", "Ada Lovelace"),
    sharedTopics = Vector("compilers", "analytical engines"),
    institutions = Vector("Naval Academy", "Analytical Engine Institute"),
    yearStart = Some(1940),
    yearEnd = Some(1952),
    sourceDataset = "dblp"
  )

  private val paper = PaperSummaryInput(
    workId = "W1",
    title = "Notes on the Analytical Engine",
    abstractText =
      Some("A description of a general-purpose computing machine.\n\nWith notes on loops."),
    year = Some(1843),
    venue = Some("Scientific Memoirs"),
    authorNames = Vector("Ada Lovelace"),
    topics = Vector("analytical engines"),
    sourceDataset = "openalex"
  )

  private val path = CollaborationPathInput(
    pathId = "path-0001",
    researcherId = researcherId,
    hops = Vector(
      PathHop("Ada Lovelace", "Charles Babbage", 3, Vector(1843, 1842), Vector("W3", "W1")),
      PathHop("Charles Babbage", "Mary Somerville", 1, Vector(1845), Vector("W9"))
    ),
    yearStart = Some(1842),
    yearEnd = Some(1845),
    sourceDataset = "openalex"
  )

  private val summary = TopicInstitutionSummaryInput(
    topicId = "topic-01",
    institutionId = "inst-01",
    topicLabel = "Analytical engines",
    institutionLabel = "Analytical Engine Institute",
    researcherCount = 4,
    representativeResearcherNames = Vector("Mary Somerville", "Ada Lovelace"),
    yearStart = Some(1840),
    yearEnd = Some(1850),
    sourceDataset = "openalex"
  )

  private def renderAll(): Vector[SemanticDocument] =
    Vector(
      ResearcherProfileRenderer.render(researcher),
      CommunityProfileRenderer.render(community),
      PaperSummaryRenderer.render(paper),
      CollaborationPathRenderer.render(path),
      TopicInstitutionSummaryRenderer.render(summary)
    )

  test("every renderer is byte-identical on repeated calls and ends with one newline") {
    val first = renderAll()
    val second = renderAll()
    assertEquals(first.map(_.body), second.map(_.body))
    assertEquals(first.map(_.textHash), second.map(_.textHash))
    first.foreach { document =>
      assert(document.body.nonEmpty, document.documentType)
      assert(document.body.endsWith("\n"), document.documentType)
      assert(!document.body.endsWith("\n\n"), document.documentType)
      assert(!document.body.startsWith("\n"), document.documentType)
      assert(!document.body.contains("\r"), document.documentType)
      assert(!document.body.contains("\n\n\n"), document.documentType)
      assertEquals(document.chunks, Vector.empty[SemanticChunk], document.documentType)
      assertEquals(document.textHash.length, 64, document.documentType)
      assert(document.matchesDeclaredSchema, document.documentType)
    }
  }

  test("permuted input collections render identically because every list is sorted") {
    val permuted = researcher.copy(
      topics = researcher.topics.reverse,
      institutions = researcher.institutions.reverse,
      coauthorNames = researcher.coauthorNames.reverse,
      evidenceWorkIds = researcher.evidenceWorkIds.reverse
    )
    val body = ResearcherProfileRenderer.render(researcher).body
    assertEquals(ResearcherProfileRenderer.render(permuted).body, body)
    assert(body.contains("Coauthors: Charles Babbage, Mary Somerville"))
    assert(body.contains("Evidence works: W1, W2, W3"))
    assert(body.contains("Topics: analytical engines, symbolic computation"))
  }

  test("stored metrics are quoted under the exact header and unknown metrics are omitted") {
    val body = ResearcherProfileRenderer.render(researcher).body
    assert(body.contains(DeterministicText.StoredMetricsHeader))
    assert(body.contains("Publications: 12"))
    assert(body.contains("Distinct coauthors: 2"))
    assert(body.contains("Max team size: 3"))
    assert(body.contains("Weighted degree: 4.5"))
    assert(body.contains("Component: component-2"))

    val unknown = ResearcherProfileRenderer
      .render(
        researcher.copy(
          publicationCount = None,
          distinctCoauthorCount = None,
          maxTeamSize = None,
          weightedDegree = None,
          componentId = None
        )
      )
      .body
    assert(!unknown.contains(DeterministicText.StoredMetricsHeader))
    assert(!unknown.contains("Publications"))
    assert(!unknown.contains("Weighted degree"))
    assert(!unknown.contains("Component: "))
    assert(!unknown.contains("null"))
  }

  test("a missing or blank abstract renders the fixed line and nothing invented") {
    val missing = PaperSummaryRenderer.render(paper.copy(abstractText = None)).body
    assert(missing.contains(DeterministicText.MissingAbstract))

    val blank = PaperSummaryRenderer.render(paper.copy(abstractText = Some("   \n\n "))).body
    assert(blank.contains(DeterministicText.MissingAbstract))

    val present = PaperSummaryRenderer.render(paper).body
    assert(present.contains("Abstract: A description of a general-purpose computing machine."))
    assert(!present.contains(DeterministicText.MissingAbstract))
    assert(present.contains("Venue: Scientific Memoirs"))
    assert(present.contains("Year: 1843"))
  }

  test("path hops keep path order and sort years and work ids inside a hop") {
    val body = CollaborationPathRenderer.render(path).body
    assert(
      body.contains(
        "hop 1: Ada Lovelace -> Charles Babbage (weight=3, years=1842, 1843, works=W1, W3)"
      )
    )
    assert(
      body.contains("hop 2: Charles Babbage -> Mary Somerville (weight=1, years=1845, works=W9)")
    )
    assert(body.indexOf("hop 1") < body.indexOf("hop 2"))

    val reordered = path.copy(
      hops = Vector(
        path.hops.head.copy(years = Vector(1843, 1842), supportingWorkIds = Vector("W3", "W1")),
        path.hops(1)
      )
    )
    assertEquals(CollaborationPathRenderer.render(reordered).body, body)
  }

  test("representative papers are newest first, then title, then work id") {
    val papers = Vector(
      PaperSummaryInput("W2", "Zeta", None, Some(2019), None, Vector("Ada"), Vector.empty, "d"),
      PaperSummaryInput("W1", "Alpha", None, Some(2021), None, Vector("Ada"), Vector.empty, "d"),
      PaperSummaryInput("W3", "Beta", None, Some(2020), None, Vector("Grace"), Vector.empty, "d"),
      PaperSummaryInput("W4", "Alpha", None, None, None, Vector("Grace"), Vector.empty, "d"),
      PaperSummaryInput("W5", "Gamma", None, Some(2020), None, Vector("Ada"), Vector.empty, "d")
    )
    assertEquals(RepresentativePaperSummaries.select(papers, 1).map(_.workId), Vector("W1", "W3"))
    assertEquals(
      RepresentativePaperSummaries.select(papers, 2).map(_.workId),
      Vector("W1", "W3", "W5", "W4")
    )
    assertEquals(RepresentativePaperSummaries.select(papers, 0), Vector.empty[PaperSummaryInput])
  }

  test("document types and indexes match the storage index schema") {
    renderAll().foreach { document =>
      val definition = VectorIndexSchema
        .byName(document.index)
        .getOrElse(fail("no declared index '" + document.index + "'"))
      assertEquals(document.documentType, definition.documentType, document.index)
      assertEquals(document.kind.index, document.index)
      assertEquals(document.documentType, SemanticEntityKind.documentTypeOf(document.kind))
    }
    assertEquals(SemanticEntityKind.All.size, VectorIndexSchema.All.size)
    assertEquals(SemanticEntityKind.All.map(_.index).toSet, VectorIndexSchema.All.map(_.name).toSet)
  }
}
