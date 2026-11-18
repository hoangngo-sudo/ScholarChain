package dev.scholarchain.rag.semantic

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

import dev.scholarchain.rag.runtime.source.NdjsonFixture
import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.embedding.EmbeddingRunLedger
import dev.scholarchain.storage.embedding.InMemoryContentHashLedger
import dev.scholarchain.storage.embedding.InMemorySupersessionLedger
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.fake.InMemoryVectorStore
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.port.IndexSpec

/** Tests for the `researcher-profile-v1` ingestion runner.
  *
  * Every dependency is an in-process fake (`LocalBlobStore`, `InMemoryVectorStore`,
  * `InMemoryKeyValueStore`, in-memory ledgers) and the model is the deterministic test double, so
  * the suite proves the runner's success/failure contract without an AWS call.
  */
class ResearcherProfileIngestionRunnerSpec extends munit.FunSuite {

  private val bucket = "scholarchain-unit"
  private val dataset = "all"
  private val startedAt = "2026-11-18T10:00:00Z"
  private val endedAt = "2026-11-18T10:01:00Z"

  private final class Env(val root: Path) {
    val blobs: LocalBlobStore = new LocalBlobStore(root)
    val vectors: InMemoryVectorStore = new InMemoryVectorStore
    val ledger: InMemoryContentHashLedger = new InMemoryContentHashLedger
    val kv: InMemoryKeyValueStore = new InMemoryKeyValueStore
    val textStore: SemanticDocumentStore = new SemanticDocumentStore(blobs, bucket, dataset)
    val runLedger: EmbeddingRunLedger = new EmbeddingRunLedger(kv)
    val supersession: InMemorySupersessionLedger = new InMemorySupersessionLedger

    def config(runId: String = "d7-run-1"): SemanticIngestionConfig =
      SemanticIngestionConfig(
        bucket = bucket,
        dataset = dataset,
        runId = runId,
        batchSize = 2,
        chunking = ChunkingPolicy(),
        maxAttempts = 1,
        baseDelayMillis = 0L
      )

    def runner(
        model: EmbeddingModel = new LocalDeterministicEmbeddingModel
    ): ResearcherProfileIngestionRunner =
      new ResearcherProfileIngestionRunner(
        model = model,
        config = config(),
        textStore = textStore,
        ledger = ledger,
        vectors = vectors,
        runLedger = runLedger,
        supersession = supersession
      )
  }

  private def withEnv[A](f: Env => A): A = {
    val root = Files.createTempDirectory("scholarchain-rag-researcher-runner-")
    try f(new Env(root))
    finally deleteRecursively(root)
  }

  private def deleteRecursively(root: Path): Unit =
    if (Files.exists(root)) {
      val stream = Files.walk(root)
      try {
        stream.sorted(Comparator.reverseOrder()).forEach { path =>
          Files.deleteIfExists(path)
          ()
        }
      } finally stream.close()
    }

  private def stableId(name: String): String =
    "sch1:" + EmbeddingFingerprint.textHashOf(name)

  private def researcherDocument(name: String): SemanticDocument =
    ResearcherProfileRenderer.render(
      ResearcherProfileInput(
        researcherId = stableId(name),
        displayName = name,
        identityScope = "resolved-only",
        topics = Vector.empty,
        institutions = Vector.empty,
        coauthorNames = Vector.empty,
        publicationCount = Some(1L),
        distinctCoauthorCount = None,
        maxTeamSize = None,
        weightedDegree = None,
        componentId = None,
        yearStart = Some(2020),
        yearEnd = Some(2024),
        sourceDataset = "dblp",
        evidenceWorkIds = Vector.empty
      )
    )

  test("a zero-document run is a typed error, not a successful empty ingestion") {
    withEnv { env =>
      env.runner().run(Vector.empty, startedAt, endedAt) match {
        case Left(ResearcherIngestionError.EmptyInput(_)) => ()
        case other => fail("expected an empty input error, got " + other.toString)
      }
    }
  }

  test("a non-researcher document is refused by entity kind") {
    withEnv { env =>
      val community = CommunityProfileRenderer.render(
        CommunityProfileInput(
          communityId = stableId("community"),
          identityScope = "resolved-only",
          memberCount = 2,
          topMemberNames = Vector.empty,
          sharedTopics = Vector.empty,
          institutions = Vector.empty,
          yearStart = None,
          yearEnd = None,
          sourceDataset = "dblp"
        )
      )
      env.runner().run(Vector(community), startedAt, endedAt) match {
        case Left(ResearcherIngestionError.WrongEntityKind(found, expected)) =>
          assertEquals(found, "community")
          assertEquals(expected, "researcher")
        case other => fail("expected a wrong-kind error, got " + other.toString)
      }
    }
  }

  test("a valid batch is ingested and the measured result is a success") {
    withEnv { env =>
      val document = researcherDocument("Ada Lovelace")
      val result = env
        .runner()
        .run(Vector(document), startedAt, endedAt)
        .fold(error => fail("run failed: " + error.message), identity)
      assert(result.attempted > 0L, result.toString)
      assert(result.written > 0L, result.toString)
      assertEquals(result.vectorsByIndex.get("researcher-profile-v1"), Some(result.written.toInt))
      assert(result.objectKeys.nonEmpty, "the rendered text must be written")
      assert(result.stage.isReconciled, result.stage.toString)
    }
  }

  test("the ingest entry point builds from the export and then runs the pipeline") {
    withEnv { env =>
      val fixture = NdjsonFixture.create()
      val id = "sch1:" + ("a" * 64)
      fixture.write(
        ResearcherProfileDocumentBuilder.ProfilesRelation,
        Vector(
          "{\"researcherId\":\"" + id +
            "\",\"identityScope\":\"resolved-only\",\"identityStatus\":\"resolved\"," +
            "\"workCount\":2,\"firstYear\":2015,\"lastYear\":2024}"
        )
      )
      fixture.write(
        ResearcherProfileDocumentBuilder.NodesRelation,
        Vector(
          "{\"identityId\":\"" + id +
            "\",\"identityStatus\":\"resolved\",\"displayName\":\"Ada Lovelace\"}"
        )
      )
      fixture.write(
        ResearcherProfileDocumentBuilder.AuthoredEdgesRelation,
        Vector(
          "{\"authorId\":\"" + id +
            "\",\"authorKind\":\"researcher\",\"workId\":\"W1\",\"source\":\"openalex\"}"
        )
      )
      fixture.write(
        ResearcherProfileDocumentBuilder.CoauthorEdgesRelation,
        Vector("{\"researcherA\":\"" + id + "\",\"researcherB\":\"sch1:other\"}")
      )
      fixture.write(
        ResearcherProfileDocumentBuilder.MetricsRelation,
        Vector("{\"researcherId\":\"" + id + "\",\"distinctCoauthorCountResolvedOnly\":0}")
      )

      val result = env
        .runner()
        .ingest(fixture.location, startedAt, endedAt)
        .fold(error => fail("ingest failed: " + error.message), identity)
      assertEquals(result.vectorsByIndex.keySet, Set("researcher-profile-v1"))
      assert(result.written > 0L, result.toString)
    }
  }

  test("an empty export is a build failure, never a zero-document success") {
    withEnv { env =>
      val fixture = NdjsonFixture.create()
      fixture.write(ResearcherProfileDocumentBuilder.ProfilesRelation, Vector.empty)
      fixture.write(ResearcherProfileDocumentBuilder.NodesRelation, Vector.empty)
      fixture.write(ResearcherProfileDocumentBuilder.AuthoredEdgesRelation, Vector.empty)
      fixture.write(ResearcherProfileDocumentBuilder.CoauthorEdgesRelation, Vector.empty)
      fixture.write(ResearcherProfileDocumentBuilder.MetricsRelation, Vector.empty)

      env.runner().ingest(fixture.location, startedAt, endedAt) match {
        case Left(ResearcherIngestionError.BuildFailed(ResearcherBuildError.EmptyInput(_))) => ()
        case other => fail("expected a build failure, got " + other.toString)
      }
    }
  }

  test("a pipeline refusal is surfaced with its typed error, not swallowed") {
    withEnv { env =>
      val result = env
        .runner(model = BedrockEmbeddingModel.disabled)
        .run(Vector(researcherDocument("Ada Lovelace")), startedAt, endedAt)
      result match {
        case Left(
              ResearcherIngestionError.PipelineRefused(SemanticError.ModelInvocationDisabled(id))
            ) =>
          assert(id.contains("titan"), id)
        case other => fail("expected a pipeline refusal, got " + other.toString)
      }
    }
  }

  test("an index whose dimension disagrees with the model is refused by name") {
    withEnv { env =>
      val index = SemanticEntityKind.Researcher.index
      val created = env.vectors.createIndex(IndexSpec(index, 512, "cosine"))
      assert(created.isRight, created.toString)
      env.runner().run(Vector(researcherDocument("Ada Lovelace")), startedAt, endedAt) match {
        case Left(
              ResearcherIngestionError.PipelineRefused(SemanticError.InvalidInput(field, reason))
            ) =>
          assertEquals(field, index)
          assert(reason.contains("dimension"), reason)
        case other => fail("expected a dimension refusal, got " + other.toString)
      }
    }
  }
}
