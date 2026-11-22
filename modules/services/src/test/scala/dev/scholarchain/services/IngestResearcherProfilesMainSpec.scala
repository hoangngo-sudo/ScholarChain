package dev.scholarchain.services

import dev.scholarchain.services.cli.IngestResearcherProfilesMain

class IngestResearcherProfilesMainSpec extends munit.FunSuite {

  private def parsed(args: String*): IngestResearcherProfilesMain.Options =
    IngestResearcherProfilesMain.parse(args.toVector) match {
      case Right(options) => options
      case Left(problem) => fail("expected options, got: " + problem)
    }

  test("defaults are the Voyage free-tier-safe request shape") {
    val options = parsed("--ingestion-run-id", "emb-1")
    assertEquals(options.ingestionRunId, "emb-1")
    assertEquals(options.dryRun, false)
    assertEquals(options.requestTexts, 128)
    assertEquals(options.requestTokenBudget, 9000)
    assertEquals(options.minRequestIntervalMillis, 61000L)
    assertEquals(options.maxAttempts, 6)
    assertEquals(options.retryBaseDelayMillis, 30000L)
  }

  test("every request-shaping flag overrides its default") {
    val options = parsed(
      "--ingestion-run-id",
      "emb-2",
      "--dry-run",
      "--request-texts",
      "64",
      "--request-token-budget",
      "50000",
      "--min-request-interval-ms",
      "0",
      "--max-attempts",
      "3",
      "--retry-base-delay-ms",
      "500"
    )
    assertEquals(
      options,
      IngestResearcherProfilesMain.Options("emb-2", dryRun = true, 64, 50000, 0L, 3, 500L)
    )
  }

  test("missing or invalid values are usage errors, never defaults") {
    val bad = Vector(
      Vector.empty[String],
      Vector("--ingestion-run-id", "has space"),
      Vector("--ingestion-run-id", "emb", "--request-texts", "0"),
      Vector("--ingestion-run-id", "emb", "--min-request-interval-ms", "-1"),
      Vector("--ingestion-run-id", "emb", "--max-attempts"),
      Vector("--ingestion-run-id", "emb", "--unknown")
    )
    bad.foreach(args =>
      assert(
        IngestResearcherProfilesMain.parse(args).isLeft,
        args.mkString(" ") + " must be refused"
      )
    )
  }

  test("--provider selects the route; the default is Voyage and unknown names are refused") {
    import IngestResearcherProfilesMain.EmbeddingRoute
    assertEquals(parsed("--ingestion-run-id", "emb").route, EmbeddingRoute.Voyage)
    val routed = parsed("--ingestion-run-id", "emb", "--provider", "openrouter").route
    assertEquals(routed, EmbeddingRoute.OpenRouter)
    assertEquals(routed.wireModel("voyage-4-lite"), "voyageai/voyage-4-lite")
    assertEquals(routed.keyEnvironment, "SCHOLARCHAIN_OPENROUTER_API_KEY")
    assertEquals(EmbeddingRoute.Voyage.wireModel("voyage-4-lite"), "voyage-4-lite")
    assert(
      IngestResearcherProfilesMain
        .parse(Vector("--ingestion-run-id", "emb", "--provider", "bedrock"))
        .isLeft
    )
  }

  test("failure reasons are summarised by count, most frequent first, at most five lines") {
    val reasons = Vector.fill(7)("HTTP status 429") ++ Vector("HTTP status 503") ++
      Vector("a", "b", "c", "d", "e")
    val lines = IngestResearcherProfilesMain.failureSummary(reasons)
    assertEquals(lines.size, IngestResearcherProfilesMain.PrintedFailureReasons)
    assertEquals(lines.head, "INGEST failure count=7 reason=HTTP status 429")
    assertEquals(IngestResearcherProfilesMain.failureSummary(Vector.empty), Vector.empty)
  }
}
