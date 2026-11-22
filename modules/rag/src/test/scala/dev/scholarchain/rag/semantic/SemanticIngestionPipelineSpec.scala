package dev.scholarchain.rag.semantic

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.atomic.AtomicInteger

import dev.scholarchain.storage.embedding.BlobContentHashLedger
import dev.scholarchain.storage.embedding.BlobSupersessionLedger
import dev.scholarchain.storage.embedding.ContentHashLedger
import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.embedding.EmbeddingRunLedger
import dev.scholarchain.storage.embedding.EmbeddingWorkItem
import dev.scholarchain.storage.embedding.EmbeddingWorkQueue
import dev.scholarchain.storage.embedding.InMemoryContentHashLedger
import dev.scholarchain.storage.embedding.InMemorySupersessionLedger
import dev.scholarchain.storage.embedding.LedgerDecision
import dev.scholarchain.storage.embedding.SupersessionLedger
import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.fake.InMemoryVectorStore
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.fake.RecordingVectorRuntime
import dev.scholarchain.storage.model.LoadResult
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.KeyValueStore
import dev.scholarchain.storage.port.ObjectRef
import dev.scholarchain.storage.port.TableSchema
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.port.VectorStore
import dev.scholarchain.storage.port.WriteCondition
import dev.scholarchain.storage.port.WriteOutcome
import dev.scholarchain.storage.s3vectors.S3VectorsAdapter

class SemanticIngestionPipelineSpec extends munit.FunSuite {

  private val index = "researcher-profile-v1"
  private val dimension = 256
  private val v1 = "local-hashing-v1"
  private val v2 = "local-hashing-v2"
  private val startedAt = "2026-11-05T12:00:00Z"
  private val endedAt = "2026-11-05T12:01:00Z"

  private final class Env(val root: Path) {
    val bucket: String = "scholarchain-unit"
    val dataset: String = "openalex"
    val blobs: LocalBlobStore = new LocalBlobStore(root)
    val vectors: InMemoryVectorStore = new InMemoryVectorStore
    val ledger: InMemoryContentHashLedger = new InMemoryContentHashLedger
    val kv: InMemoryKeyValueStore = new InMemoryKeyValueStore
    val runLedger: EmbeddingRunLedger = new EmbeddingRunLedger(kv)
    val textStore: SemanticDocumentStore = new SemanticDocumentStore(blobs, bucket, dataset)
  }

  private def withEnv[A](f: Env => A): A = {
    val root = Files.createTempDirectory("scholarchain-rag-ingestion-")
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

  private def fileCount(root: Path): Long = {
    val stream = Files.walk(root)
    try stream.filter(path => Files.isRegularFile(path)).count()
    finally stream.close()
  }

  private def stableId(name: String): String =
    "sch1:" + EmbeddingFingerprint.textHashOf(name)

  private def config(
      runId: String = "s2b-unit-001",
      chunking: ChunkingPolicy = ChunkingPolicy(),
      batchSize: Int = 2,
      maxAttempts: Int = 2,
      baseDelayMillis: Long = 0L
  ): SemanticIngestionConfig =
    SemanticIngestionConfig(
      bucket = "scholarchain-unit",
      dataset = "openalex",
      runId = runId,
      batchSize = batchSize,
      chunking = chunking,
      maxAttempts = maxAttempts,
      baseDelayMillis = baseDelayMillis
    )

  private def researcherDocument(
      name: String,
      body: Option[String] = None
  ): SemanticDocument = {
    val rendered = ResearcherProfileRenderer.render(
      ResearcherProfileInput(
        researcherId = stableId(name),
        displayName = name,
        identityScope = "resolved",
        topics = Vector("graph neural networks", "evidence provenance"),
        institutions = Vector("Example University"),
        coauthorNames = Vector("Ada Lovelace", "Grace Hopper"),
        publicationCount = Some(3L),
        distinctCoauthorCount = Some(2L),
        maxTeamSize = Some(2),
        weightedDegree = Some(1.5),
        componentId = Some("component-1"),
        yearStart = Some(2015),
        yearEnd = Some(2024),
        sourceDataset = "openalex",
        evidenceWorkIds = Vector(stableId("work-1"))
      )
    )
    body.fold(rendered)(text => rendered.copy(body = text))
  }

  private def chunksOf(
      document: SemanticDocument,
      policy: ChunkingPolicy
  ): Vector[SemanticChunk] =
    ChunkingPolicy
      .chunk(document.entityId, document.body, policy)
      .fold(error => fail("chunking failed: " + error.message), identity)

  private def chunkCount(documents: Vector[SemanticDocument], policy: ChunkingPolicy): Long =
    documents.map(document => chunksOf(document, policy).size.toLong).sum

  private def allHits(env: Env, name: String): Vector[VectorMatch] =
    env.vectors
      .query(name, Vector.fill(dimension)(0.0f), 1000, Vector.empty)
      .fold(error => fail("query failed: " + error.message), identity)

  private def ingest(
      env: Env,
      documents: Vector[SemanticDocument],
      model: EmbeddingModel,
      settings: SemanticIngestionConfig,
      supersession: SupersessionLedger = new InMemorySupersessionLedger
  ): SemanticIngestionResult =
    ingestWith(
      env,
      documents,
      model,
      settings,
      env.vectors,
      env.ledger,
      env.runLedger,
      supersession
    )

  private def ingestWith(
      env: Env,
      documents: Vector[SemanticDocument],
      model: EmbeddingModel,
      settings: SemanticIngestionConfig,
      vectors: VectorStore,
      ledger: ContentHashLedger,
      runLedger: EmbeddingRunLedger,
      supersession: SupersessionLedger
  ): SemanticIngestionResult =
    SemanticIngestionPipeline
      .run(
        documents = documents,
        model = model,
        config = settings,
        textStore = env.textStore,
        ledger = ledger,
        vectors = vectors,
        runLedger = runLedger,
        supersession = supersession,
        startedAt = startedAt,
        endedAt = endedAt
      )
      .fold(error => fail("ingestion failed: " + error.message), identity)

  private def workItemOf(
      document: SemanticDocument,
      chunk: SemanticChunk,
      runId: String,
      modelVersion: String
  ): EmbeddingWorkItem =
    EmbeddingWorkItem(
      entityKind = document.kind.wireName,
      entityId = document.entityId,
      primaryIdAttribute = document.kind.primaryIdAttribute,
      index = document.index,
      documentType = document.documentType,
      sourceDataset = document.sourceDataset,
      modelVersion = modelVersion,
      runId = runId,
      text = chunk.text,
      yearStart = document.yearStart,
      yearEnd = document.yearEnd,
      topicId = document.topicId,
      institutionId = document.institutionId,
      entityKey = Some(document.documentType + "#" + chunk.chunkId)
    )

  /** The same algorithm under a different declared identity. */
  private final class RenamedModel(id: String) extends EmbeddingModel {
    private val underlying = new LocalDeterministicEmbeddingModel
    val version: EmbeddingModelVersion = underlying.version.copy(id = id)
    def embed(text: String): Either[SemanticError, Vector[Float]] = underlying.embed(text)
  }

  /** Fails the first `failuresBeforeSuccess` calls with a transient error, then succeeds. */
  private final class FlakyModel(failuresBeforeSuccess: Int) extends EmbeddingModel {
    private val calls = new AtomicInteger(0)
    private val underlying = new LocalDeterministicEmbeddingModel
    val version: EmbeddingModelVersion = underlying.version
    def embed(text: String): Either[SemanticError, Vector[Float]] = {
      val call = calls.incrementAndGet()
      if (call <= failuresBeforeSuccess)
        Left(SemanticError.ModelUnavailable(version.id, "transient outage"))
      else underlying.embed(text)
    }
  }

  private final class UnavailableModel extends EmbeddingModel {
    val version: EmbeddingModelVersion = LocalDeterministicEmbeddingModel.Version
    def embed(text: String): Either[SemanticError, Vector[Float]] =
      Left(SemanticError.ModelUnavailable(version.id, "model is down"))
  }

  /** Succeeds `successes` times, then refuses non-retryably, so a run aborts mid-batch. */
  private final class FatalAfterModel(successes: Int) extends EmbeddingModel {
    private val calls = new AtomicInteger(0)
    private val underlying = new LocalDeterministicEmbeddingModel
    val version: EmbeddingModelVersion = underlying.version
    def embed(text: String): Either[SemanticError, Vector[Float]] = {
      val call = calls.incrementAndGet()
      if (call <= successes) underlying.embed(text)
      else Left(SemanticError.ModelInvocationDisabled(version.id))
    }
  }

  /** Accepts every index, then rejects every vector record. */
  private final class RejectingVectorStore extends VectorStore {
    private val delegate = new InMemoryVectorStore
    def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec] = delegate.createIndex(spec)
    def describeIndex(name: String): Either[StorageError, Option[IndexSpec]] =
      delegate.describeIndex(name)
    def query(
        index: String,
        embedding: Vector[Float],
        topK: Int,
        filter: Vector[(String, String)]
    ): Either[StorageError, Vector[VectorMatch]] = delegate.query(index, embedding, topK, filter)
    def upsert(index: String, records: Vector[VectorRecord]): Either[StorageError, LoadResult] =
      Right(
        LoadResult(
          target = "rejecting-test-store",
          table = index,
          attempted = records.size.toLong,
          written = 0L,
          skipped = 0L,
          rejected = records.map(record => RejectedRecord(record.key, "rejected by test store"))
        )
      )
  }

  /** A [[KeyValueStore]] that refuses every `put` of the `STAGE#embedding` row.
    *
    * The `META` row is written normally, so a run under this store really does reach
    * `META status=started`; only the terminal stage row is refused. `refused` counts the refusals
    * so a test can prove the pipeline attempted more than one write instead of discarding the first
    * `Left`.
    *
    * @param refusals
    *   how many stage-row puts to refuse before delegating; a negative number refuses them all
    */
  private final class StageWriteFailingStore(refusals: Int) extends KeyValueStore {
    private val delegate = new InMemoryKeyValueStore
    private var remaining = refusals
    val attempted: AtomicInteger = new AtomicInteger(0)
    def refused: Int = attempted.get()

    def describe(table: String): Either[StorageError, TableSchema] = delegate.describe(table)

    def put(
        table: String,
        item: Row,
        condition: WriteCondition
    ): Either[StorageError, WriteOutcome] = {
      val sortKey = item.text("sk").getOrElse("")
      if (!sortKey.startsWith(StageRowPrefix)) delegate.put(table, item, condition)
      else {
        attempted.incrementAndGet()
        val refuse = remaining < 0 || remaining > 0
        if (refuse) {
          if (remaining > 0) remaining -= 1
          Left(StorageError.BackendUnavailable("test-run-ledger", "stage row write refused"))
        } else delegate.put(table, item, condition)
      }
    }

    def get(table: String, key: Key): Either[StorageError, Option[Row]] =
      delegate.get(table, key)

    def query(
        table: String,
        partitionKey: StorageValue,
        sortKeyPrefix: Option[String]
    ): Either[StorageError, Vector[Row]] =
      delegate.query(table, partitionKey, sortKeyPrefix)

    private def StageRowPrefix: String = "STAGE#embedding"
  }

  test("an end-to-end ingest reconciles counters and binds text, hash, model and run") {
    withEnv { env =>
      val documents = Vector(
        researcherDocument("Ada Lovelace"),
        researcherDocument("Grace Hopper"),
        researcherDocument("Alan Turing")
      )
      val settings = config()
      val result = ingest(env, documents, new LocalDeterministicEmbeddingModel, settings)
      val expected = chunkCount(documents, settings.chunking)

      assertEquals(result.attempted, expected)
      assertEquals(result.written, expected)
      assertEquals(result.skippedUnchanged, 0L)
      assertEquals(result.skippedDuplicateKey, 0L)
      assertEquals(result.rejected, 0L)
      assertEquals(result.retries, 0L)
      assertEquals(result.batches, 2)
      assertEquals(result.vectorsByIndex, Map(index -> expected.toInt))
      assertEquals(result.objectKeys.size.toLong, expected)
      assert(result.stage.isReconciled, result.stage.toString)
      assertEquals(env.vectors.vectorCount(index).toLong, expected)

      val hits = allHits(env, index)
      assertEquals(hits.size.toLong, expected)
      hits.foreach { hit =>
        val metadata = hit.metadata.toMap
        assertEquals(metadata.get("modelVersion"), Some(v1))
        assertEquals(metadata.get("runId"), Some(settings.runId))
        val hash = metadata.getOrElse("textHash", fail("hit has no textHash"))
        assertEquals(hash.length, 64)
        val reference = metadata.getOrElse("textRef", fail("hit has no textRef"))
        assert(env.textStore.verify(reference, hash).isRight)
        val text = env.textStore.get(reference).toOption.get
        assertEquals(EmbeddingFingerprint.textHashOf(text), hash)
      }

      val stageRow = env.runLedger.readStage(settings.runId).toOption.flatten.get
      assertEquals(stageRow.long("attempted"), Some(expected))
      assertEquals(stageRow.long("written"), Some(expected))
      assertEquals(stageRow.long("skippedUnchanged"), Some(0L))
      assertEquals(stageRow.text("modelVersion"), Some(v1))
      assertEquals(stageRow.duplicateNames, Vector.empty)
    }
  }

  test("a second identical run writes no vector and no new object") {
    withEnv { env =>
      val documents = Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper"))
      val settings = config()
      val first = ingest(env, documents, new LocalDeterministicEmbeddingModel, settings)
      val objectsAfterFirst = fileCount(env.root)
      val second = ingest(env, documents, new LocalDeterministicEmbeddingModel, settings)
      val objectsAfterSecond = fileCount(env.root)

      assertEquals(second.attempted, first.attempted)
      assertEquals(second.written, 0L)
      assertEquals(second.skippedUnchanged, second.attempted)
      assertEquals(second.skippedDuplicateKey, 0L)
      assertEquals(second.rejected, 0L)
      assertEquals(second.vectorsByIndex, Map.empty[String, Int])
      assertEquals(objectsAfterSecond, objectsAfterFirst)
      assertEquals(env.vectors.vectorCount(index).toLong, first.written)
      assertEquals(second.objectKeys, Vector.empty)
      assert(second.stage.isReconciled, second.stage.toString)
    }
  }

  test("a model version change re-embeds under new keys through ReembedModelChanged") {
    withEnv { env =>
      val documents = Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper"))
      val settings = config()
      val first = ingest(env, documents, new LocalDeterministicEmbeddingModel, settings)

      val items = documents.flatMap(document =>
        chunksOf(document, settings.chunking).map(chunk =>
          workItemOf(document, chunk, settings.runId, v2)
        )
      )
      val plan = EmbeddingWorkQueue
        .plan(items, env.ledger, settings.batchSize)
        .fold(error => fail("planning failed: " + error.message), identity)
      assert(
        plan.toEmbed.exists(_.decision == LedgerDecision.ReembedModelChanged(v1)),
        plan.toEmbed.map(_.decision).toString
      )

      val second = ingest(env, documents, new RenamedModel(v2), settings)
      assertEquals(second.written, first.attempted)
      assertEquals(second.skippedUnchanged, 0L)
      assertEquals(env.vectors.vectorCount(index).toLong, first.attempted * 2L)

      val versions = allHits(env, index)
        .flatMap(hit => hit.metadata.toMap.get("modelVersion"))
        .distinct
        .sorted
      assertEquals(versions, Vector(v1, v2))
    }
  }

  // ------------------------------------------------------------- multi-text requests (Phase 15)

  /** Counts single and multi-text calls and the size of every multi-text request. */
  private final class BatchCountingModel extends EmbeddingModel {
    private val underlying = new LocalDeterministicEmbeddingModel
    val singleCalls = new AtomicInteger(0)
    val manyCalls = new AtomicInteger(0)
    val sizes = scala.collection.mutable.ArrayBuffer.empty[Int]
    val version: EmbeddingModelVersion = underlying.version
    def embed(text: String): Either[SemanticError, Vector[Float]] = {
      singleCalls.incrementAndGet()
      underlying.embed(text)
    }
    override def embedMany(texts: Vector[String]): Either[SemanticError, Vector[Vector[Float]]] = {
      manyCalls.incrementAndGet()
      sizes.synchronized(sizes += texts.size)
      val vectors = texts.map(underlying.embed)
      vectors
        .collectFirst { case Left(error) => error }
        .toLeft(vectors.collect { case Right(v) => v })
    }
  }

  /** Every multi-text request is rate-limited (retryable), as Voyage's 429 is. */
  private final class RateLimitedBatchModel extends EmbeddingModel {
    val manyCalls = new AtomicInteger(0)
    val version: EmbeddingModelVersion = LocalDeterministicEmbeddingModel.Version
    def embed(text: String): Either[SemanticError, Vector[Float]] =
      fail("the batched path must not fall back to single-text calls")
    override def embedMany(texts: Vector[String]): Either[SemanticError, Vector[Vector[Float]]] = {
      manyCalls.incrementAndGet()
      Left(SemanticError.ModelUnavailable(version.id, "HTTP status 429"))
    }
  }

  test("requestTexts > 1 embeds through multi-text requests, never one text per request") {
    withEnv { env =>
      val documents = Vector("Ada", "Grace", "Alan", "Barbara", "Edsger").map(researcherDocument(_))
      val settings = config(batchSize = 100).copy(requestTexts = 2)
      val model = new BatchCountingModel
      val result = ingest(env, documents, model, settings)

      val chunks = chunkCount(documents, settings.chunking)
      assertEquals(model.singleCalls.get, 0)
      assertEquals(model.manyCalls.get.toLong, (chunks + 1L) / 2L)
      assert(model.sizes.forall(_ <= 2), model.sizes.toString)
      assertEquals(result.written, chunks)
      assertEquals(result.rejected, 0L)
      assertEquals(env.vectors.vectorCount(index).toLong, chunks)
    }
  }

  test("the default config keeps one text per request, exactly as before") {
    withEnv { env =>
      val documents = Vector("Ada", "Grace").map(researcherDocument(_))
      val model = new BatchCountingModel
      val result = ingest(env, documents, model, config())
      assertEquals(model.manyCalls.get, 0)
      assertEquals(model.singleCalls.get.toLong, chunkCount(documents, ChunkingPolicy()))
      assertEquals(result.rejected, 0L)
    }
  }

  test("a rate-limited multi-text request retries, then records every item and continues") {
    withEnv { env =>
      val documents = Vector("Ada", "Grace", "Alan").map(researcherDocument(_))
      val settings = config(batchSize = 100, maxAttempts = 3).copy(requestTexts = 128)
      val model = new RateLimitedBatchModel
      val result = ingest(env, documents, model, settings)

      val chunks = chunkCount(documents, settings.chunking)
      assertEquals(model.manyCalls.get, 3, "one group, three attempts")
      assertEquals(result.written, 0L)
      assertEquals(result.rejected, chunks)
      assertEquals(result.stage.failures.size.toLong, chunks)
      assert(result.stage.failures.forall(_.attempts == 3), result.stage.failures.toString)
      assertEquals(env.vectors.vectorCount(index), 0)
    }
  }

  test("request groups respect both the text count and the approximate token budget") {
    val texts = Vector("a" * 400, "b" * 400, "c" * 400, "d" * 4000, "e" * 40)
    // 400 chars is about 100 tokens; budget 250 fits two of them; an oversized text stands alone.
    val groups = SemanticIngestionPipeline.requestGroups[String](texts, 10, 250, identity)
    assertEquals(
      groups.map(_.map(_.head)),
      Vector(Vector('a', 'b'), Vector('c'), Vector('d'), Vector('e'))
    )
    val byCount = SemanticIngestionPipeline.requestGroups[String](texts, 2, Int.MaxValue, identity)
    assertEquals(byCount.map(_.size), Vector(2, 2, 1))
  }

  test("multi-text request settings are validated") {
    withEnv { env =>
      val bad = config().copy(requestTexts = 0)
      val outcome = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Ada")),
        model = new BatchCountingModel,
        config = bad,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = env.runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )
      assert(outcome.isLeft, "requestTexts = 0 must be refused")
    }
  }

  test("a transient model failure retries and then writes the item") {
    withEnv { env =>
      val settings = config(maxAttempts = 3, baseDelayMillis = 0L)
      val result =
        ingest(env, Vector(researcherDocument("Flaky")), new FlakyModel(2), settings)

      assertEquals(result.retries, 2L)
      assertEquals(result.written, 1L)
      assertEquals(result.rejected, 0L)
      assertEquals(result.stage.retries, 2L)
      assertEquals(result.stage.failures, Vector.empty)
      assertEquals(env.vectors.vectorCount(index), 1)
    }
  }

  test(
    "a model that never recovers rejects the item, records the attempt count and writes nothing"
  ) {
    withEnv { env =>
      val settings = config(maxAttempts = 3, baseDelayMillis = 0L)
      val document = researcherDocument("Down")
      val result = ingest(env, Vector(document), new UnavailableModel, settings)

      assertEquals(result.written, 0L)
      assertEquals(result.rejected, 1L)
      assertEquals(result.retries, 2L)
      assert(result.stage.isReconciled, result.stage.toString)
      assertEquals(result.stage.failures.size, 1)
      assertEquals(result.stage.failures.head.attempts, 3)
      assertEquals(result.objectKeys, Vector.empty)
      assertEquals(env.vectors.vectorCount(index), 0)
      assertEquals(fileCount(env.root), 0L)

      val entityKey =
        document.documentType + "#" + chunksOf(document, settings.chunking).head.chunkId
      assertEquals(env.ledger.find(entityKey).toOption.flatten, None)
    }
  }

  test("the disabled Bedrock descriptor aborts the run, writes nothing and leaves a failed row") {
    withEnv { env =>
      val settings = config(maxAttempts = 3, baseDelayMillis = 0L)
      val result = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Bedrock")),
        model = BedrockEmbeddingModel.disabled,
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = env.runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      assert(
        result.left.exists(_.isInstanceOf[SemanticError.ModelInvocationDisabled]),
        result.toString
      )
      assertEquals(env.vectors.vectorCount(index), 0)
      assertEquals(fileCount(env.root), 0L)

      // A fatal abort must leave terminal evidence: `META status=started` alone is a run that
      // started and never ended.
      val stageRow = env.runLedger
        .readStage(settings.runId)
        .fold(error => fail("reading the stage row failed: " + error.message), identity)
        .getOrElse(fail("a fatal abort must leave a terminal stage row"))
      assertEquals(stageRow.text("status"), Some("failed"))
      val reason = stageRow.text("failureReason").getOrElse("")
      assert(reason.trim.nonEmpty, "the failed row must carry a failure reason")
      assertEquals(stageRow.long("written"), Some(0L))
      assert(
        env.runLedger.readMeta(settings.runId).toOption.flatten.nonEmpty,
        "the META row must still be present"
      )
    }
  }

  test("a fatal abort after a written text object keeps the object and reports the partial row") {
    withEnv { env =>
      val settings = config(batchSize = 1, maxAttempts = 1, baseDelayMillis = 0L)
      val result = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper")),
        model = new FatalAfterModel(1),
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = env.runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      assert(
        result.left.exists(_.isInstanceOf[SemanticError.ModelInvocationDisabled]),
        result.toString
      )
      // One chunk was embedded and written before the second call aborted the run.
      assertEquals(fileCount(env.root), 1L)
      assertEquals(env.vectors.vectorCount(index), 1)

      val stageRow = env.runLedger
        .readStage(settings.runId)
        .fold(error => fail("reading the stage row failed: " + error.message), identity)
        .getOrElse(fail("a fatal abort must leave a terminal stage row"))
      assertEquals(stageRow.text("status"), Some("failed"))
      assertEquals(stageRow.long("written"), Some(1L))
      assert(stageRow.text("failureReason").exists(_.trim.nonEmpty))
    }
  }

  test("objectKeys lists every text object written, including items the store rejected") {
    withEnv { env =>
      val documents =
        Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper"))
      val settings = config()
      val chunks = chunkCount(documents, settings.chunking).toInt
      val result = ingestWith(
        env,
        documents,
        new LocalDeterministicEmbeddingModel,
        settings,
        new RejectingVectorStore,
        env.ledger,
        env.runLedger,
        new InMemorySupersessionLedger
      )

      assertEquals(result.written, 0L)
      assertEquals(result.rejected, chunks.toLong)
      assertEquals(result.objectKeys.size, chunks)
      assertEquals(result.objectKeys.distinct.size, chunks)
      assertEquals(fileCount(env.root), chunks.toLong)
      // A rejected vector must not be recorded as embedded.
      val entityKey =
        documents.head.documentType + "#" +
          chunksOf(documents.head, settings.chunking).head.chunkId
      assertEquals(env.ledger.find(entityKey).toOption.flatten, None)
    }
  }

  test("a content change records a supersession and keeps both vectors") {
    withEnv { env =>
      val supersession = new InMemorySupersessionLedger
      val settings = config()
      val original = researcherDocument(
        "Ada Lovelace",
        Some("Ada Lovelace studies analytical engines.\n")
      )
      val changed = researcherDocument(
        "Ada Lovelace",
        Some("Ada Lovelace studies mechanical weaving.\n")
      )
      val first = ingest(
        env,
        Vector(original),
        new LocalDeterministicEmbeddingModel,
        settings,
        supersession
      )
      val second = ingest(
        env,
        Vector(changed),
        new LocalDeterministicEmbeddingModel,
        settings,
        supersession
      )

      assertEquals(first.written, 1L)
      assertEquals(second.written, 1L)
      // Nothing is deleted: both the replaced and the replacement vector still exist.
      assertEquals(env.vectors.vectorCount(index), 2)

      val entityKey =
        original.documentType + "#" + chunksOf(original, settings.chunking).head.chunkId
      val history = supersession
        .history(entityKey)
        .fold(
          error => fail("reading the supersession history failed: " + error.message),
          identity
        )
      assertEquals(history.size, 1)
      val entry = history.head
      assertEquals(entry.entityKey, entityKey)
      assertEquals(entry.previousModelVersion, v1)
      assertEquals(entry.nextModelVersion, v1)
      assert(entry.previousVectorKey != entry.nextVectorKey)
      val superseded = supersession.supersededKeys.fold(
        error => fail("reading superseded keys failed: " + error.message),
        identity
      )
      assertEquals(superseded, Set(entry.previousVectorKey))
    }
  }

  test("the blob ledgers hold exactly one deterministic object each") {
    withEnv { env =>
      val content = new BlobContentHashLedger(env.blobs, env.bucket, env.dataset)
      val supersession = new BlobSupersessionLedger(env.blobs, env.bucket, env.dataset)
      val original = researcherDocument(
        "Ada Lovelace",
        Some("Ada Lovelace studies analytical engines.\n")
      )
      val changed = researcherDocument(
        "Ada Lovelace",
        Some("Ada Lovelace studies mechanical weaving.\n")
      )
      ingestWith(
        env,
        Vector(original),
        new LocalDeterministicEmbeddingModel,
        config(runId = "s2d-ledger-001"),
        env.vectors,
        content,
        env.runLedger,
        supersession
      )
      ingestWith(
        env,
        Vector(changed),
        new LocalDeterministicEmbeddingModel,
        config(runId = "s2d-ledger-002"),
        env.vectors,
        content,
        env.runLedger,
        supersession
      )

      // Two text objects (one per run) plus one content-hash ledger and one supersession ledger.
      assertEquals(fileCount(env.root), 4L)
      val contentKey = BlobContentHashLedger.objectKeyFor(env.dataset).toOption.get
      val supersessionKey = BlobSupersessionLedger.objectKeyFor(env.dataset).toOption.get
      assertEquals(
        env.blobs.exists(ObjectRef(env.bucket, contentKey)).toOption,
        Some(true)
      )
      assertEquals(
        env.blobs.exists(ObjectRef(env.bucket, supersessionKey)).toOption,
        Some(true)
      )
      assertEquals(supersession.supersededKeys.toOption.map(_.size), Some(1))
    }
  }

  test("a long document produces several chunks and several vectors") {
    withEnv { env =>
      val body = (1 to 40)
        .map(number =>
          "Sentence " + number.toString + " discusses evidence provenance and graph structure."
        )
        .mkString(" ")
      val document = researcherDocument("Long", Some(body))
      val policy = ChunkingPolicy(maxChars = 400, minChars = 100, overlapChars = 60)
      val settings = config(chunking = policy)
      val chunks = chunksOf(document, policy)
      assert(chunks.size > 1, "the fixture must produce more than one chunk")

      val result = ingest(env, Vector(document), new LocalDeterministicEmbeddingModel, settings)
      assertEquals(result.written, chunks.size.toLong)
      assertEquals(result.vectorsByIndex, Map(index -> chunks.size))
      assertEquals(env.vectors.vectorCount(index), chunks.size)
    }
  }

  test("records planned through the real Phase 7 planner are accepted by the index schema") {
    withEnv { env =>
      val runtime = new RecordingVectorRuntime()
      val adapter = new S3VectorsAdapter(runtime, StorageConfig.localPlaceholder)
      val documents = Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper"))
      val settings = config(runId = "s2c-unit-001")

      val result = SemanticIngestionPipeline.run(
        documents = documents,
        model = new LocalDeterministicEmbeddingModel,
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = adapter,
        runLedger = env.runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      val outcome = result.fold(error => fail("ingestion failed: " + error.message), identity)
      val acceptedByAdapter = runtime.batchSizes.map(_.toLong).sum
      assertEquals(outcome.rejected, 0L)
      assert(outcome.written > 0L, outcome.toString)
      assertEquals(outcome.written, acceptedByAdapter)
      assertEquals(outcome.stage.written, acceptedByAdapter)
    }
  }

  test("an existing index with a different dimension is refused and nothing is created") {
    withEnv { env =>
      val mismatched = env.vectors.createIndex(IndexSpec(index, 128, "cosine"))
      assert(mismatched.isRight, mismatched.toString)
      val settings = config()
      val result = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Mismatch")),
        model = new LocalDeterministicEmbeddingModel,
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = env.runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      assert(
        result.left.exists {
          case SemanticError.InvalidInput(field, _) => field == index
          case _ => false
        },
        result.toString
      )
      assertEquals(env.vectors.vectorCount(index), 0)
      assertEquals(fileCount(env.root), 0L)
    }
  }

  test(
    "a stage write the ledger refuses is retried normalised and then as a minimal row, and the " +
      "caller sees both the abort and the ledger failure"
  ) {
    withEnv { env =>
      // Every stage-row put is refused: measured, normalised and minimal all fail.
      val failing = new StageWriteFailingStore(-1)
      val settings = config(maxAttempts = 3, baseDelayMillis = 0L)
      val result = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Ledger Down")),
        model = BedrockEmbeddingModel.disabled,
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = new EmbeddingRunLedger(failing),
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      // All three terminal writes were attempted, in order, and none was silently discarded.
      assertEquals(failing.refused, 3)

      val error = result.fold(
        identity,
        outcome => fail("a total terminal failure must surface, got " + outcome.stage)
      )
      // The abort is not masked, and the ledger failure is named too.
      error match {
        case SemanticError.StorageFailure(underlying) =>
          val message = underlying.message
          assert(
            message.contains("aborted"),
            "the error must name the abort: " + message
          )
          assert(
            message.contains("no terminal ledger row could be written"),
            "the error must name the ledger failure: " + message
          )
          assert(
            message.contains("stage row write refused"),
            "the underlying refusal must be preserved: " + message
          )
        case other => fail("expected a StorageFailure naming both causes, got " + other)
      }
      assertEquals(env.vectors.vectorCount(index), 0)
    }
  }

  test("one refused stage write is retried once and the original abort error is returned") {
    withEnv { env =>
      // The first terminal write is refused; the normalisation retry succeeds.
      val failing = new StageWriteFailingStore(1)
      val settings = config(batchSize = 1, maxAttempts = 1, baseDelayMillis = 0L)
      val runLedger = new EmbeddingRunLedger(failing)
      val result = SemanticIngestionPipeline.run(
        documents = Vector(researcherDocument("Ada Lovelace"), researcherDocument("Grace Hopper")),
        model = new FatalAfterModel(1),
        config = settings,
        textStore = env.textStore,
        ledger = env.ledger,
        vectors = env.vectors,
        runLedger = runLedger,
        supersession = new InMemorySupersessionLedger,
        startedAt = startedAt,
        endedAt = endedAt
      )

      assertEquals(failing.refused, 2)
      val error = result.fold(
        identity,
        outcome => fail("the run must still abort, got " + outcome.stage)
      )
      // The original error is returned unchanged, not wrapped in a storage failure.
      assert(
        error.isInstanceOf[SemanticError.ModelInvocationDisabled],
        error.toString
      )

      val stageRow = runLedger
        .readStage(settings.runId)
        .fold(readError => fail("reading the stage row failed: " + readError.message), identity)
        .getOrElse(fail("the normalisation retry must have written a terminal row"))
      assertEquals(stageRow.text("status"), Some("failed"))
      assert(
        stageRow.text("failureReason").exists(_.startsWith("abort; counters normalised:")),
        stageRow.text("failureReason").toString
      )
    }
  }

  // ---- S2f / round-02 finding NF5: orphaned chunks of a shrinking document --------------------

  private def shrinkingPolicy: ChunkingPolicy =
    ChunkingPolicy(maxChars = 110, minChars = 1, overlapChars = 0)

  private def threeSentences: String =
    "Evidence provenance is discussed in the first sentence of the document.\n\n" +
      "Graph structure is discussed in the second sentence of the document.\n\n" +
      "Citation networks are discussed in the third sentence of the document."

  private def twoSentences: String =
    "Evidence provenance is discussed in the first sentence of the document.\n\n" +
      "Graph structure is discussed in the second sentence of the document."

  private def dirEnv(env: Env): BlobLedgerDirEnv = {
    val content = new BlobContentHashLedger(env.blobs, env.bucket, env.dataset)
    val supersession = new BlobSupersessionLedger(env.blobs, env.bucket, env.dataset)
    val directory = ContentHashLedgerDirectory
      .fromBlobs(env.blobs, env.bucket, env.dataset)
      .fold(error => fail("building the ledger directory failed: " + error.message), identity)
    BlobLedgerDirEnv(content, supersession, directory)
  }

  private final case class BlobLedgerDirEnv(
      content: BlobContentHashLedger,
      supersession: BlobSupersessionLedger,
      directory: ContentHashLedgerDirectory
  )

  private def ingestDir(
      env: Env,
      documents: Vector[SemanticDocument],
      settings: SemanticIngestionConfig,
      ledgers: BlobLedgerDirEnv,
      directory: Option[ContentHashLedgerDirectory]
  ): SemanticIngestionResult =
    SemanticIngestionPipeline
      .run(
        documents = documents,
        model = new LocalDeterministicEmbeddingModel,
        config = settings,
        textStore = env.textStore,
        ledger = ledgers.content,
        vectors = env.vectors,
        runLedger = env.runLedger,
        supersession = ledgers.supersession,
        startedAt = startedAt,
        endedAt = endedAt,
        directory = directory
      )
      .fold(error => fail("ingestion failed: " + error.message), identity)

  private def vectorKeyOf(key: String, ledgers: BlobLedgerDirEnv, env: Env): String =
    ledgers.content
      .find(key)
      .fold(error => fail("reading the blob ledger failed: " + error.message), identity)
      .getOrElse(fail("the blob ledger must hold '" + key + "'"))
      .vectorKey

  test("a shrinking re-render retires the vanished chunk through the ledger directory") {
    withEnv { env =>
      val ledgers = dirEnv(env)
      val document = researcherDocument("Ada Lovelace", Some(threeSentences + "\n"))
      val policy = shrinkingPolicy
      val firstChunks = chunksOf(document, policy)
      assertEquals(firstChunks.size, 3, "the fixture must render exactly three chunks")

      val first = ingestDir(
        env,
        Vector(document),
        config(runId = "s2f-shrink-001", chunking = policy),
        ledgers,
        Some(ledgers.directory)
      )
      assertEquals(first.written, 3L)
      assertEquals(first.orphansSuperseded, 0L)

      val vanished = document.documentType + "#" + firstChunks(2).chunkId
      val vanishedVectorKey = vectorKeyOf(vanished, ledgers, env)

      val shrunk = document.copy(body = twoSentences + "\n")
      val secondChunks = chunksOf(shrunk, policy)
      assertEquals(secondChunks.size, 2, "the shrunk fixture must render exactly two chunks")
      assert(
        !secondChunks.exists(_.chunkId == firstChunks(2).chunkId),
        "the third chunk index must no longer be offered"
      )

      val second = ingestDir(
        env,
        Vector(shrunk),
        config(runId = "s2f-shrink-002", chunking = policy),
        ledgers,
        Some(ledgers.directory)
      )
      assertEquals(second.orphansSuperseded, 1L)

      val superseded = ledgers.supersession.supersededKeys.fold(
        error => fail("reading superseded keys failed: " + error.message),
        identity
      )
      assert(superseded.contains(vanishedVectorKey), superseded.toString)

      // The retired entry uses the same key on both sides; it is a retirement, not a move.
      val history = ledgers.supersession
        .history(vanished)
        .fold(error => fail("reading the history failed: " + error.message), identity)
      assertEquals(history.size, 1)
      assertEquals(history.head.previousVectorKey, vanishedVectorKey)
      assertEquals(history.head.nextVectorKey, vanishedVectorKey)
      assertEquals(history.head.previousModelVersion, history.head.nextModelVersion)

      // The stale vector is physically retained (nothing is deleted) but is no longer returned.
      assertEquals(env.vectors.vectorCount(index), 3)
      val service = new RetrievalService(
        env.vectors,
        env.textStore,
        Some(ledgers.supersession)
      )
      val context = service
        .retrieve(
          new LocalDeterministicEmbeddingModel,
          RetrievalRequest(
            queryText = "evidence provenance graph structure",
            index = index,
            topK = 50,
            filter = Vector.empty
          )
        )
        .fold(error => fail("retrieval failed: " + error.message), identity)
      assert(context.droppedSuperseded >= 1, context.toString)
      assert(
        !context.items.exists(_.vectorKey == vanishedVectorKey),
        "a retired chunk must not be returned"
      )
    }
  }

  test("a shrinking re-render without a directory reports zero orphans and keeps the stale hit") {
    withEnv { env =>
      val ledgers = dirEnv(env)
      val document = researcherDocument("Ada Lovelace", Some(threeSentences + "\n"))
      val policy = shrinkingPolicy
      val firstChunks = chunksOf(document, policy)
      assertEquals(firstChunks.size, 3)

      ingestDir(
        env,
        Vector(document),
        config(runId = "s2f-nodir-001", chunking = policy),
        ledgers,
        Some(ledgers.directory)
      )
      val vanished = document.documentType + "#" + firstChunks(2).chunkId
      val vanishedVectorKey = vectorKeyOf(vanished, ledgers, env)

      val shrunk = document.copy(body = twoSentences + "\n")
      val second = ingestDir(
        env,
        Vector(shrunk),
        config(runId = "s2f-nodir-002", chunking = policy),
        ledgers,
        None
      )
      assertEquals(second.orphansSuperseded, 0L)

      val superseded = ledgers.supersession.supersededKeys.fold(
        error => fail("reading superseded keys failed: " + error.message),
        identity
      )
      assert(!superseded.contains(vanishedVectorKey), superseded.toString)

      // The documented fallback: with no supersession recorded, the stale hit still resolves.
      val service = new RetrievalService(
        env.vectors,
        env.textStore,
        Some(ledgers.supersession)
      )
      val context = service
        .retrieve(
          new LocalDeterministicEmbeddingModel,
          RetrievalRequest(
            queryText = "citation networks",
            index = index,
            topK = 50,
            filter = Vector.empty
          )
        )
        .fold(error => fail("retrieval failed: " + error.message), identity)
      assert(
        context.items.exists(_.vectorKey == vanishedVectorKey),
        "without a directory the stale chunk cannot be enumerated and is still returned"
      )
    }
  }

  test("a growing re-render adds chunks and retires none") {
    withEnv { env =>
      val ledgers = dirEnv(env)
      val document = researcherDocument("Ada Lovelace", Some(twoSentences + "\n"))
      val policy = shrinkingPolicy
      assertEquals(chunksOf(document, policy).size, 2)

      ingestDir(
        env,
        Vector(document),
        config(runId = "s2f-grow-001", chunking = policy),
        ledgers,
        Some(ledgers.directory)
      )

      val grown = document.copy(body = threeSentences + "\n")
      assertEquals(chunksOf(grown, policy).size, 3)
      val second = ingestDir(
        env,
        Vector(grown),
        config(runId = "s2f-grow-002", chunking = policy),
        ledgers,
        Some(ledgers.directory)
      )

      assertEquals(second.orphansSuperseded, 0L)
      val superseded = ledgers.supersession.supersededKeys.fold(
        error => fail("reading superseded keys failed: " + error.message),
        identity
      )
      assertEquals(superseded, Set.empty[String])
    }
  }

  test("a ledger that cannot be enumerated is refused by the adapter and reported, not silent") {
    withEnv { env =>
      val inMemory = new InMemoryContentHashLedger
      val refused = ContentHashLedgerDirectory(inMemory, env.blobs, env.bucket, env.dataset)
      assertEquals(
        refused.left.map(_.message),
        Left("invalid input 'ledger': " + ContentHashLedgerDirectory.NotEnumerableReason)
      )

      // The pipeline treats a non-enumerable ledger as a typed skip: the run succeeds with zero
      // orphans and nothing in the supersession ledger.
      val supersession = new InMemorySupersessionLedger
      val document = researcherDocument("Ada Lovelace", Some(threeSentences + "\n"))
      val policy = shrinkingPolicy
      ingest(env, Vector(document), new LocalDeterministicEmbeddingModel, config(chunking = policy))
      val direct = SemanticIngestionPipeline
        .run(
          documents = Vector(document.copy(body = twoSentences + "\n")),
          model = new LocalDeterministicEmbeddingModel,
          config = config(runId = "s2f-refused-001", chunking = policy),
          textStore = env.textStore,
          ledger = inMemory,
          vectors = env.vectors,
          runLedger = new EmbeddingRunLedger(new InMemoryKeyValueStore),
          supersession = supersession,
          startedAt = startedAt,
          endedAt = endedAt,
          directory = refused.toOption
        )
        .fold(error => fail("ingestion failed: " + error.message), identity)
      assertEquals(direct.orphansSuperseded, 0L)
      assertEquals(supersession.supersededKeys.toOption, Some(Set.empty[String]))
    }
  }
}
