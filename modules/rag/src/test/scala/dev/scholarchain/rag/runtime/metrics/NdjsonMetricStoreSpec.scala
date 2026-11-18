package dev.scholarchain.rag.runtime.metrics

import dev.scholarchain.rag.runtime.source.NdjsonFixture

/** Tests for the NDJSON-backed metric store.
  *
  * The fixtures carry the real `MetricsSchemas.ResearcherMetric` columns, including the two
  * scope-suffixed columns per metric and the string-array evidence ids. Every assertion is about a
  * value the run recorded; nothing is derived.
  */
class NdjsonMetricStoreSpec extends munit.FunSuite {

  private val Relation = "researcher-metrics-all"

  private val catalogue = DatasetCatalogue(
    runId = "run-1",
    metricVersion = "metrics-1",
    policyVersion = "policy-1",
    windowStartYear = 2015,
    windowEndYear = 2024,
    resolvedResearcherCount = 3L,
    provisionalResearcherCount = 1L,
    researcherNodeCount = 4L,
    workCount = 10L,
    coauthorshipEdgeCount = 7L,
    communityCount = 2L,
    componentCount = 1L,
    caveat = "recorded by the run"
  )

  private def row(
      id: String,
      applicable: Boolean,
      publication: String,
      publicationIncluding: String,
      weighted: String,
      weightedIncluding: String
  ): String = {
    val resolvedFields =
      if (applicable)
        "\"publicationCountResolvedOnly\":" + publication + "," +
          "\"distinctCoauthorCountResolvedOnly\":3," +
          "\"totalCoauthorOccurrencesResolvedOnly\":9," +
          "\"averageCoauthorsPerWorkResolvedOnly\":2.5," +
          "\"weightedDegreeResolvedOnly\":" + weighted + ","
      else "\"publicationCountResolvedOnly\":null,\"weightedDegreeResolvedOnly\":null,"
    "{\"researcherId\":\"" + id + "\",\"identityStatus\":\"" +
      (if (applicable) "resolved" else "provisional") + "\",\"resolvedOnlyApplicable\":" +
      applicable.toString + "," + resolvedFields +
      "\"publicationCountIncludingProvisional\":" + publicationIncluding + "," +
      "\"distinctCoauthorCountIncludingProvisional\":4," +
      "\"totalCoauthorOccurrencesIncludingProvisional\":11," +
      "\"averageCoauthorsPerWorkIncludingProvisional\":2.75," +
      "\"maxCoauthorsOnOneWorkResolvedOnly\":3," +
      "\"maxCoauthorsWorkIdsResolvedOnly\":[\"w1\",\"w2\"]," +
      "\"maxCoauthorsWorkIdsTruncatedResolvedOnly\":false," +
      "\"weightedDegreeIncludingProvisional\":" + weightedIncluding + "," +
      "\"policyVersion\":\"metrics-1\",\"windowStartYear\":2015,\"windowEndYear\":2024}"
  }

  private def store(fixture: NdjsonFixture): NdjsonMetricStore =
    new NdjsonMetricStore(fixture.location, catalogue)

  private def query(id: String, name: MetricName): MetricQuery =
    MetricQuery(Vector(id), Vector(name), MetricQueryFilter(), MetricQuery.MaxLimit)

  test("a stored metric is read verbatim with its provenance") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    val result = store(fixture).metrics(query("r1", MetricName.PublicationCount))
    val answered = result.getOrElse(fail("expected a result"))
    val stored = answered.find("r1", MetricName.PublicationCount).getOrElse(fail("no value"))
    assertEquals(stored.value, MetricValue.Count(24L))
    assertEquals(stored.metricVersion, "metrics-1")
    assertEquals(stored.runId, "run-1")
    assertEquals(stored.identityScope, "resolved-only")
    assert(answered.isComplete)
  }

  test("the scope selects the matching column, never the other one") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    val resolved = store(fixture)
      .metrics(query("r1", MetricName.PublicationCount))
      .getOrElse(fail("expected a result"))
    val including = store(fixture)
      .metrics(
        MetricQuery(
          Vector("r1"),
          Vector(MetricName.PublicationCount),
          MetricQueryFilter(identityScope = "including-provisional"),
          MetricQuery.MaxLimit
        )
      )
      .getOrElse(fail("expected a result"))
    assertEquals(
      resolved.find("r1", MetricName.PublicationCount).map(_.value),
      Some(MetricValue.Count(24L))
    )
    assertEquals(
      including.find("r1", MetricName.PublicationCount).map(_.value),
      Some(MetricValue.Count(25L))
    )
  }

  test("a null resolved-only column is an absent value, never zero") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("p1", applicable = false, "0", "8", "0", "9")))
    val answered = store(fixture)
      .metrics(query("p1", MetricName.PublicationCount))
      .getOrElse(fail("expected a result"))
    assertEquals(answered.metrics, Vector.empty)
    assertEquals(
      answered.absentNames,
      Vector((("p1": String), (MetricName.PublicationCount: MetricName)))
    )
  }

  test("rank orders the whole population, then cuts to the limit") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(
        row("r1", applicable = true, "24", "24", "15", "15"),
        row("r2", applicable = true, "30", "30", "9", "9"),
        row("r3", applicable = true, "5", "5", "40", "40")
      )
    )
    val ranked = store(fixture)
      .rank(MetricName.PublicationCount, MetricQueryFilter(), 2)
      .getOrElse(fail("expected a ranking"))
    assertEquals(ranked.metrics.map(_.researcherId), Vector("r2", "r1"))
    // Three researchers were ranked even though only two rows were returned.
    assertEquals(ranked.rankedTotal, 3L)
  }

  test("rank breaks a tie by researcher id so the order is deterministic") {
    val fixture = NdjsonFixture.create()
    fixture.write(
      Relation,
      Vector(
        row("r2", applicable = true, "10", "10", "1", "1"),
        row("r1", applicable = true, "10", "10", "1", "1")
      )
    )
    val ranked = store(fixture)
      .rank(MetricName.PublicationCount, MetricQueryFilter(), 2)
      .getOrElse(fail("expected a ranking"))
    assertEquals(ranked.metrics.map(_.researcherId), Vector("r1", "r2"))
  }

  test("a missing relation is a typed failure naming the relation") {
    val fixture = NdjsonFixture.create()
    store(fixture).metrics(query("r1", MetricName.PublicationCount)) match {
      case Left(MetricError.StorageFailure(reason)) =>
        assert(reason.contains(Relation), reason)
        assert(reason.contains("no ndjson sibling"), reason)
      case other => fail("expected a storage failure, got " + other.toString)
    }
  }

  test("a malformed line is a typed failure, never an empty result") {
    val fixture = NdjsonFixture.create()
    fixture.writeRaw(Relation, "{\"researcherId\":\"r1\"}\nnot-json\n")
    store(fixture).metrics(query("r1", MetricName.PublicationCount)) match {
      case Left(MetricError.StorageFailure(reason)) =>
        assert(reason.contains("malformed json"), reason)
      case other => fail("expected a storage failure, got " + other.toString)
    }
  }

  test("an array-typed evidence column does not disturb the scalar metrics") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    val metricStore = store(fixture)
    assertEquals(metricStore.loadResult, Right(1))
    val answered = metricStore
      .metrics(query("r1", MetricName.WeightedDegree))
      .getOrElse(fail("expected a result"))
    assertEquals(
      answered.find("r1", MetricName.WeightedDegree).map(_.value),
      Some(MetricValue.Count(15L))
    )
  }

  test("max-team-size is refused: the relation counts coauthors, not team members") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    store(fixture).metrics(query("r1", MetricName.MaxTeamSize)) match {
      case Left(MetricError.UnsupportedMetric(name)) => assertEquals(name, "max-team-size")
      case other => fail("expected an unsupported metric, got " + other.toString)
    }
  }

  test("a topic filter is refused rather than ignored") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    store(fixture).metrics(
      MetricQuery(
        Vector("r1"),
        Vector(MetricName.PublicationCount),
        MetricQueryFilter(topic = Some("compilers")),
        MetricQuery.MaxLimit
      )
    ) match {
      case Left(MetricError.StorageFailure(reason)) =>
        assert(reason.contains("topic"), reason)
      case other => fail("expected a storage failure, got " + other.toString)
    }
  }

  test("the catalogue is the recorded one supplied to the store, not derived from rows") {
    val fixture = NdjsonFixture.create()
    fixture.write(Relation, Vector(row("r1", applicable = true, "24", "25", "15", "17")))
    val metricStore = store(fixture)
    assertEquals(metricStore.catalogue, catalogue)
    assertEquals(metricStore.catalogue.workCount, 10L)
  }
}
