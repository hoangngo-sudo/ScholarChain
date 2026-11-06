package dev.scholarchain.rag.semantic

import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator

import scala.collection.mutable

import dev.scholarchain.storage.config.StorageConfig
import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.embedding.EmbeddingRunLedger
import dev.scholarchain.storage.embedding.InMemoryContentHashLedger
import dev.scholarchain.storage.embedding.InMemorySupersessionLedger
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.embedding.SupersessionLedger
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.fake.InMemoryKeyValueStore
import dev.scholarchain.storage.fake.InMemoryVectorStore
import dev.scholarchain.storage.fake.LocalBlobStore
import dev.scholarchain.storage.fake.RecordingVectorRuntime
import dev.scholarchain.storage.model.LoadResult
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorMatch
import dev.scholarchain.storage.port.VectorStore
import dev.scholarchain.storage.s3vectors.S3VectorsAdapter

class SemanticRetrievalContractSpec extends munit.FunSuite {

  private val bucket = "scholarchain-contract"
  private val dataset = "openalex"
  private val runId = "s2b-contract-001"
  private val startedAt = "2026-11-05T13:00:00Z"
  private val endedAt = "2026-11-05T13:05:00Z"

  /** A policy sized so the richer fixture documents split into about two chunks. */
  private val policy = ChunkingPolicy(maxChars = 360, minChars = 90, overlapChars = 60)

  private val model: EmbeddingModel = new LocalDeterministicEmbeddingModel

  private val FixtureDocumentCounts: Map[String, Int] = Map(
    "researcher-profile-v1" -> 12,
    "collaboration-community-v1" -> 3,
    "paper-abstract-v1" -> 6,
    "collaboration-path-v1" -> 4,
    "topic-institution-summary-v1" -> 2
  )

  /** The measured vector counts of the fixture under [[policy]]: one vector per chunk. */
  private val FixtureVectorCounts: Map[String, Int] = Map(
    "researcher-profile-v1" -> 24,
    "collaboration-community-v1" -> 6,
    "paper-abstract-v1" -> 9,
    "collaboration-path-v1" -> 8,
    "topic-institution-summary-v1" -> 4
  )

  private def stableId(name: String): String =
    "sch1:" + EmbeddingFingerprint.textHashOf(name)

  private def researcher(name: String, topics: Vector[String], yearStart: Int): SemanticDocument =
    ResearcherProfileRenderer.render(
      ResearcherProfileInput(
        researcherId = stableId(name),
        displayName = name,
        identityScope = "resolved",
        topics = topics,
        institutions = Vector("Example University"),
        coauthorNames = Vector("Collaborating Author"),
        publicationCount = Some(12L),
        distinctCoauthorCount = Some(4L),
        maxTeamSize = Some(3),
        weightedDegree = Some(2.5),
        componentId = Some("component-7"),
        yearStart = Some(yearStart),
        yearEnd = Some(2024),
        sourceDataset = "openalex",
        evidenceWorkIds = Vector(stableId("work-" + name))
      )
    )

  private def community(
      name: String,
      topics: Vector[String],
      institution: String,
      memberCount: Int,
      yearStart: Int
  ): SemanticDocument =
    CommunityProfileRenderer.render(
      CommunityProfileInput(
        communityId = stableId(name),
        identityScope = "resolved",
        memberCount = memberCount,
        topMemberNames = Vector("Ada Lovelace", "Grace Hopper"),
        sharedTopics = topics,
        institutions = Vector(institution),
        yearStart = Some(yearStart),
        yearEnd = Some(yearStart + 6),
        sourceDataset = "openalex"
      )
    )

  private def paper(title: String, topics: Vector[String], abstractText: String): SemanticDocument =
    PaperSummaryRenderer.render(
      PaperSummaryInput(
        workId = stableId(title),
        title = title,
        abstractText = Some(abstractText),
        year = Some(2021),
        venue = Some("Journal of Fixtures"),
        authorNames = Vector("Ada Lovelace"),
        topics = topics,
        sourceDataset = "crossref"
      )
    )

  private def collaborationPath(
      pathName: String,
      fromName: String,
      toName: String,
      yearStart: Int
  ): SemanticDocument =
    CollaborationPathRenderer.render(
      CollaborationPathInput(
        pathId = stableId(pathName),
        researcherId = stableId(fromName),
        hops = Vector(
          PathHop(
            fromName = fromName,
            toName = toName,
            weight = 1,
            years = Vector(yearStart, yearStart + 1),
            supportingWorkIds = Vector(stableId("work-" + fromName))
          )
        ),
        yearStart = Some(yearStart),
        yearEnd = Some(yearStart + 1),
        sourceDataset = "openalex"
      )
    )

  private def topicSummary(
      topic: String,
      institution: String,
      representative: String,
      researcherCount: Int,
      yearStart: Int
  ): SemanticDocument =
    TopicInstitutionSummaryRenderer.render(
      TopicInstitutionSummaryInput(
        topicId = stableId(topic),
        institutionId = stableId(institution),
        topicLabel = topic,
        institutionLabel = institution,
        researcherCount = researcherCount,
        representativeResearcherNames = Vector(representative),
        yearStart = Some(yearStart),
        yearEnd = Some(yearStart + 5),
        sourceDataset = "openalex"
      )
    )

  private lazy val documents: Vector[SemanticDocument] =
    Vector(
      researcher("Ada Lovelace", Vector("analytical engines", "symbolic computation"), 2014),
      researcher("Grace Hopper", Vector("compiler design", "machine code"), 2012),
      researcher("Alan Turing", Vector("computability theory", "morphogenesis"), 2010),
      researcher("Katherine Johnson", Vector("orbital mechanics", "trajectory analysis"), 2011),
      researcher("Claude Shannon", Vector("information theory", "switching circuits"), 2009),
      researcher("Margaret Hamilton", Vector("flight software", "error recovery"), 2013),
      researcher("Tim Berners-Lee", Vector("hypertext systems", "web protocols"), 2015),
      researcher("Barbara Liskov", Vector("data abstraction", "program verification"), 2016),
      researcher("Leslie Lamport", Vector("distributed agreement", "logical clocks"), 2017),
      researcher("Donald Knuth", Vector("typesetting algorithms", "analysis of algorithms"), 2008),
      researcher("Radia Perlman", Vector("network routing", "spanning trees"), 2018),
      researcher("Vint Cerf", Vector("internet protocols", "packet switching"), 2019),
      community(
        "Distributed Systems Collective",
        Vector("consensus protocols", "replication"),
        "Northgate Polytechnic",
        7,
        2014
      ),
      community(
        "Computational Biology Circle",
        Vector("protein folding", "genomics"),
        "Riverside Institute",
        9,
        2016
      ),
      community(
        "Theory of Computation Guild",
        Vector("complexity classes", "automata"),
        "Hillcrest College",
        11,
        2018
      ),
      paper(
        "Graph Neural Networks for Citation Analysis",
        Vector("graph neural networks", "citation analysis"),
        "A study of message passing over citation graphs with attention and pooling."
      ),
      paper(
        "Causal Inference with Instrumental Variables",
        Vector("causal inference", "instrumental variables"),
        "Identification of causal effects when treatment assignment is not randomised."
      ),
      paper(
        "Efficient Sparse Matrix Multiplication",
        Vector("sparse linear algebra", "matrix multiplication"),
        "A blocked algorithm for sparse matrix products on shared memory machines."
      ),
      paper(
        "Robust Optimisation under Uncertainty",
        Vector("robust optimisation", "uncertainty sets"),
        "Tractable reformulations of robust programs with ellipsoidal uncertainty."
      ),
      paper(
        "Semantic Search over Scientific Corpora",
        Vector("semantic search", "scientific corpora"),
        "Dense retrieval over scientific text with citation-aware reranking."
      ),
      paper(
        "Privacy Preserving Record Linkage",
        Vector("record linkage", "privacy"),
        "Linking records across institutions without revealing identifying fields."
      ),
      collaborationPath("path-alpha", "Xavier Quill", "Yara Stone", 2016),
      collaborationPath("path-beta", "Nadia Flint", "Omar Reyes", 2017),
      collaborationPath("path-gamma", "Priya Nair", "Quinn Holt", 2018),
      collaborationPath("path-delta", "Ravi Mehta", "Selma Ortiz", 2019),
      topicSummary("Sparse Retrieval", "Northwind Institute", "Ada Lovelace", 5, 2019),
      topicSummary("Genomic Assembly", "Southgate Laboratory", "Grace Hopper", 6, 2020)
    )

  private def chunksOf(document: SemanticDocument): Vector[SemanticChunk] =
    ChunkingPolicy
      .chunk(document.entityId, document.body, policy)
      .fold(error => fail("chunking failed: " + error.message), identity)

  private lazy val expectedVectors: Map[String, Int] =
    documents.groupBy(_.index).map { case (index, group) =>
      index -> group.map(document => chunksOf(document).size).sum
    }

  private final case class World(
      root: Path,
      vectors: InMemoryVectorStore,
      textStore: SemanticDocumentStore,
      service: RetrievalService,
      result: SemanticIngestionResult,
      second: SemanticIngestionResult,
      objectsAfterFirst: Long,
      objectsAfterSecond: Long
  )

  private lazy val world: World = {
    val root = Files.createTempDirectory("scholarchain-rag-contract-")
    val blobs = new LocalBlobStore(root)
    val vectors = new InMemoryVectorStore
    val ledger = new InMemoryContentHashLedger
    val runLedger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    val supersession = new InMemorySupersessionLedger
    val textStore = new SemanticDocumentStore(blobs, bucket, dataset)
    val settings = SemanticIngestionConfig(
      bucket = bucket,
      dataset = dataset,
      runId = runId,
      batchSize = 5,
      chunking = policy,
      maxAttempts = 2,
      baseDelayMillis = 0L
    )
    def ingest(): SemanticIngestionResult =
      SemanticIngestionPipeline
        .run(
          documents = documents,
          model = model,
          config = settings,
          textStore = textStore,
          ledger = ledger,
          vectors = vectors,
          runLedger = runLedger,
          supersession = supersession,
          startedAt = startedAt,
          endedAt = endedAt
        )
        .fold(error => fail("contract ingestion failed: " + error.message), identity)
    val first = ingest()
    val objectsAfterFirst = fileCount(root)
    val second = ingest()
    World(
      root = root,
      vectors = vectors,
      textStore = textStore,
      service = new RetrievalService(vectors, textStore),
      result = first,
      second = second,
      objectsAfterFirst = objectsAfterFirst,
      objectsAfterSecond = fileCount(root)
    )
  }

  /** One isolated index/text/ledger world, used when a test needs its own contents. */
  private final case class IsolatedStore(
      root: Path,
      vectors: InMemoryVectorStore,
      textStore: SemanticDocumentStore,
      ledger: InMemoryContentHashLedger,
      runLedger: EmbeddingRunLedger
  )

  private val isolatedRoots: mutable.ArrayBuffer[Path] = mutable.ArrayBuffer.empty

  /** A policy that keeps a short fixture document in exactly one chunk. */
  private val singleChunkPolicy: ChunkingPolicy =
    ChunkingPolicy(maxChars = 10000, minChars = 1, overlapChars = 0)

  private def isolatedStore(): IsolatedStore = {
    val root = Files.createTempDirectory("scholarchain-rag-s2d-")
    isolatedRoots += root
    val blobs = new LocalBlobStore(root)
    IsolatedStore(
      root = root,
      vectors = new InMemoryVectorStore,
      textStore = new SemanticDocumentStore(blobs, bucket, dataset),
      ledger = new InMemoryContentHashLedger,
      runLedger = new EmbeddingRunLedger(new InMemoryKeyValueStore)
    )
  }

  private def ingestInto(
      store: IsolatedStore,
      documents: Vector[SemanticDocument],
      embeddingModel: EmbeddingModel,
      runName: String,
      supersession: SupersessionLedger = new InMemorySupersessionLedger
  ): SemanticIngestionResult =
    SemanticIngestionPipeline
      .run(
        documents = documents,
        model = embeddingModel,
        config = SemanticIngestionConfig(
          bucket = bucket,
          dataset = dataset,
          runId = runName,
          batchSize = 5,
          chunking = singleChunkPolicy,
          maxAttempts = 2,
          baseDelayMillis = 0L
        ),
        textStore = store.textStore,
        ledger = store.ledger,
        vectors = store.vectors,
        runLedger = store.runLedger,
        supersession = supersession,
        startedAt = startedAt,
        endedAt = endedAt
      )
      .fold(error => fail("ingestion failed: " + error.message), identity)

  private def attempt(
      store: IsolatedStore,
      embeddingModel: EmbeddingModel,
      request: RetrievalRequest,
      supersession: Option[SupersessionLedger] = None
  ): Either[SemanticError, SemanticContext] =
    new RetrievalService(store.vectors, store.textStore, supersession)
      .retrieve(embeddingModel, request)

  private def retrieved(
      store: IsolatedStore,
      embeddingModel: EmbeddingModel,
      request: RetrievalRequest,
      supersession: Option[SupersessionLedger] = None
  ): SemanticContext =
    attempt(store, embeddingModel, request, supersession)
      .fold(error => fail("retrieval failed: " + error.message), identity)

  /** The same algorithm under a different declared identity. */
  private final class RenamedModel(id: String) extends EmbeddingModel {
    private val underlying = new LocalDeterministicEmbeddingModel
    val version: EmbeddingModelVersion = underlying.version.copy(id = id)
    def embed(text: String): Either[SemanticError, Vector[Float]] = underlying.embed(text)
  }

  /** Returns fixed hits and remembers the filter it was given; it ignores the filter on purpose. */
  private final class ScriptedVectorStore(hits: Vector[VectorMatch]) extends VectorStore {
    private val name = "researcher-profile-v1"
    var lastFilter: Vector[(String, String)] = Vector.empty
    def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec] = Right(spec)
    def describeIndex(name: String): Either[StorageError, Option[IndexSpec]] =
      Right(Some(IndexSpec(this.name, 256, "cosine")))
    def upsert(index: String, records: Vector[VectorRecord]): Either[StorageError, LoadResult] =
      Right(
        LoadResult(
          target = "scripted",
          table = index,
          attempted = records.size.toLong,
          written = records.size.toLong,
          skipped = 0L,
          rejected = Vector.empty
        )
      )
    def query(
        index: String,
        embedding: Vector[Float],
        topK: Int,
        filter: Vector[(String, String)]
    ): Either[StorageError, Vector[VectorMatch]] = {
      lastFilter = filter
      Right(hits.take(topK))
    }
  }

  /** Delegates every call but silently drops the query filter, like a store that ignores it. */
  private final class FilterIgnoringStore(delegate: VectorStore) extends VectorStore {
    def createIndex(spec: IndexSpec): Either[StorageError, IndexSpec] = delegate.createIndex(spec)
    def describeIndex(name: String): Either[StorageError, Option[IndexSpec]] =
      delegate.describeIndex(name)
    def upsert(index: String, records: Vector[VectorRecord]): Either[StorageError, LoadResult] =
      delegate.upsert(index, records)
    def query(
        index: String,
        embedding: Vector[Float],
        topK: Int,
        filter: Vector[(String, String)]
    ): Either[StorageError, Vector[VectorMatch]] =
      delegate.query(index, embedding, topK, Vector.empty)
  }

  override def afterAll(): Unit = {
    (isolatedRoots.toVector :+ world.root).foreach(deleteRecursively)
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

  private def allHits(index: String): Vector[VectorMatch] =
    world.vectors
      .query(index, Vector.fill(model.version.dimension)(0.0f), 1000, Vector.empty)
      .fold(error => fail("query failed: " + error.message), identity)

  private def context(query: String, index: String, topK: Int): SemanticContext =
    world.service
      .retrieve(model, RetrievalRequest(query, index, topK, Vector.empty))
      .fold(error => fail("retrieval failed: " + error.message), identity)

  test("retrieval smoke returns the fixed expected neighbour for a lexically distinct query") {
    val cases = Vector(
      ("analytical engines", "researcher-profile-v1", stableId("Ada Lovelace")),
      ("morphogenesis", "researcher-profile-v1", stableId("Alan Turing")),
      ("spanning trees", "researcher-profile-v1", stableId("Radia Perlman")),
      ("typesetting algorithms", "researcher-profile-v1", stableId("Donald Knuth")),
      (
        "protein folding",
        "collaboration-community-v1",
        stableId("Computational Biology Circle")
      ),
      (
        "instrumental variables",
        "paper-abstract-v1",
        stableId("Causal Inference with Instrumental Variables")
      ),
      ("Xavier Quill", "collaboration-path-v1", stableId("path-alpha")),
      ("Genomic Assembly", "topic-institution-summary-v1", stableId("Genomic Assembly"))
    )

    cases.foreach { case (query, index, expected) =>
      val retrieved = context(query, index, 1)
      assertEquals(retrieved.droppedWithoutTextRef, 0, query)
      assertEquals(retrieved.items.headOption.map(_.entityId), Some(expected), query)
    }
  }

  test("every hit resolves through its S3 pointer to text with the recorded hash") {
    SemanticEntityKind.All.foreach { kind =>
      val retrieved = context(kind.wireName, kind.index, 1000)
      assertEquals(retrieved.droppedWithoutTextRef, 0, kind.wireName)
      assertEquals(retrieved.items.size, expectedVectors(kind.index), kind.wireName)
      retrieved.items.foreach { item =>
        val text = world.service
          .fetchText(item)
          .fold(error => fail("fetch failed: " + error.message), identity)
        assertEquals(EmbeddingFingerprint.textHashOf(text), item.textHash)
        assertEquals(item.modelVersion, model.version.id)
        assertEquals(item.entityKind, kind.wireName)
        assertEquals(item.documentType, SemanticEntityKind.documentTypeOf(kind))
      }
    }
  }

  test("vector keys and chunk text hashes are injective across the corpus") {
    val pairs = SemanticEntityKind.All.flatMap { kind =>
      allHits(kind.index).flatMap { hit =>
        val metadata = hit.metadata.toMap
        for {
          reference <- metadata.get("textRef")
          hash <- metadata.get("textHash")
        } yield (hit.key, hash, reference)
      }
    }

    assertEquals(pairs.size, expectedVectors.values.sum)
    assertEquals(pairs.map(_._1).distinct.size, pairs.size)
    assertEquals(pairs.map(_._2).distinct.size, pairs.size)

    val actual = pairs.map { case (key, declared, reference) =>
      val text = world.textStore
        .get(reference)
        .fold(error => fail("text read failed: " + error.message), identity)
      (key, EmbeddingFingerprint.textHashOf(text), declared)
    }
    actual.foreach { case (_, computed, declared) => assertEquals(computed, declared) }
    assertEquals(actual.map(_._2).distinct.size, actual.size)
  }

  test("every vector records the model version that produced it") {
    SemanticEntityKind.All.foreach { kind =>
      val hits = allHits(kind.index)
      assert(hits.nonEmpty, kind.wireName)
      hits.foreach { hit =>
        assertEquals(hit.metadata.toMap.get("modelVersion"), Some(model.version.id))
      }
    }
  }

  test("the rendered context carries the exactness banner and no metric field") {
    val rendered = context("analytical engines", "researcher-profile-v1", 3).render
    assert(rendered.contains(SemanticContext.ExactnessBanner))
    Vector("publications=", "coauthors=", "component=", "weightedDegree=").foreach { name =>
      assert(!rendered.contains(name), "the render contains metric-like text '" + name + "'")
    }
  }

  test("the corpus is accepted by the real Phase 7 planner with the text pointer in metadata") {
    val runtime = new RecordingVectorRuntime()
    val adapter = new S3VectorsAdapter(runtime, StorageConfig.localPlaceholder)
    val settings = SemanticIngestionConfig(
      bucket = bucket,
      dataset = dataset,
      runId = "s2c-contract-001",
      batchSize = 5,
      chunking = policy,
      maxAttempts = 2,
      baseDelayMillis = 0L
    )

    val result = SemanticIngestionPipeline.run(
      documents = documents,
      model = model,
      config = settings,
      textStore = world.textStore,
      ledger = new InMemoryContentHashLedger,
      vectors = adapter,
      runLedger = new EmbeddingRunLedger(new InMemoryKeyValueStore),
      supersession = new InMemorySupersessionLedger,
      startedAt = startedAt,
      endedAt = endedAt
    )

    val outcome =
      result.fold(error => fail("planner gate ingestion failed: " + error.message), identity)
    val corpusVectors = expectedVectors.values.map(_.toLong).sum
    assertEquals(outcome.rejected, 0L)
    assertEquals(outcome.written, corpusVectors)
    assertEquals(outcome.stage.written, corpusVectors)
  }

  test("per-index counts match the fixture and the second run skips every chunk") {
    val documentCounts = documents.groupBy(_.index).map { case (index, group) =>
      index -> group.size
    }
    assertEquals(documentCounts, FixtureDocumentCounts)
    assertEquals(expectedVectors, FixtureVectorCounts)
    assertEquals(world.result.vectorsByIndex, FixtureVectorCounts)

    val totalChunks = FixtureVectorCounts.values.map(_.toLong).sum
    assertEquals(totalChunks, 51L)
    assertEquals(world.result.attempted, totalChunks)
    assertEquals(world.result.written, totalChunks)
    assertEquals(world.result.skippedUnchanged, 0L)
    // One ordinary-S3 text object per chunk, measured by the pipeline from the writes it performed.
    assertEquals(world.result.objectKeys.size, totalChunks.toInt)
    assertEquals(world.result.objectKeys.distinct.size, totalChunks.toInt)
    assertEquals(world.objectsAfterFirst, totalChunks)
    assertEquals(world.second.attempted, totalChunks)
    assertEquals(world.second.written, 0L)
    assertEquals(world.second.skippedUnchanged, world.second.attempted)
    assertEquals(world.second.vectorsByIndex, Map.empty[String, Int])
    assertEquals(world.objectsAfterSecond, world.objectsAfterFirst)
    assert(world.second.stage.isReconciled, world.second.stage.toString)
  }

  test("a mixed v1/v2 index queried with v2 returns only v2 items and counts the rest") {
    val store = isolatedStore()
    val documents = Vector(researcher("Ada Lovelace", Vector("analytical engines"), 2014))
    val first = ingestInto(store, documents, model, "s2d-mixed-001")
    val v2Model = new RenamedModel("local-hashing-v2")
    val second = ingestInto(store, documents, v2Model, "s2d-mixed-002")

    assertEquals(first.written, 1L)
    assertEquals(second.written, 1L)
    assertEquals(store.vectors.vectorCount("researcher-profile-v1"), 2)

    val honestStore = new RetrievalService(store.vectors, store.textStore)
    val honest = honestStore
      .retrieve(
        v2Model,
        RetrievalRequest("analytical engines", "researcher-profile-v1", 100, Vector.empty)
      )
      .fold(error => fail("retrieval failed: " + error.message), identity)
    assertEquals(honest.items.size, 1)
    assertEquals(honest.droppedOtherModelVersion, 0)

    // A store may ignore the filter, so the same mixed index is queried through one that does.
    val ignoringStore =
      new RetrievalService(new FilterIgnoringStore(store.vectors), store.textStore)
    val v2Context = ignoringStore
      .retrieve(
        v2Model,
        RetrievalRequest("analytical engines", "researcher-profile-v1", 100, Vector.empty)
      )
      .fold(error => fail("retrieval failed: " + error.message), identity)
    assertEquals(v2Context.modelVersion, "local-hashing-v2")
    assertEquals(v2Context.items.size, 1)
    assert(v2Context.items.forall(_.modelVersion == "local-hashing-v2"), v2Context.render)
    assertEquals(v2Context.droppedOtherModelVersion, 1)

    // A caller filter that already names the same version is kept, not duplicated.
    val matching = ignoringStore
      .retrieve(
        model,
        RetrievalRequest(
          "analytical engines",
          "researcher-profile-v1",
          100,
          Vector("modelVersion" -> model.version.id)
        )
      )
      .fold(error => fail("retrieval failed: " + error.message), identity)
    assertEquals(matching.items.size, 1)
    assertEquals(matching.items.head.modelVersion, model.version.id)
    assertEquals(matching.droppedOtherModelVersion, 1)

    // A caller filter naming a different version contradicts the model and is refused.
    val conflicting = attempt(
      store,
      v2Model,
      RetrievalRequest(
        "analytical engines",
        "researcher-profile-v1",
        10,
        Vector("modelVersion" -> model.version.id)
      )
    )
    assert(
      conflicting.left.exists {
        case SemanticError.InvalidInput(field, _) => field == "modelVersion"
        case _ => false
      },
      conflicting.toString
    )
  }

  test("retrieval with a supersession ledger drops the replaced vector, without it returns both") {
    val store = isolatedStore()
    val supersession = new InMemorySupersessionLedger
    val original = researcher("Ada Lovelace", Vector("analytical engines"), 2014)
      .copy(body = "Ada Lovelace studies analytical engines.\n")
    val changed = original.copy(body = "Ada Lovelace studies mechanical weaving.\n")
    ingestInto(store, Vector(original), model, "s2d-super-001", supersession)
    ingestInto(store, Vector(changed), model, "s2d-super-002", supersession)

    assertEquals(store.vectors.vectorCount("researcher-profile-v1"), 2)
    val entityKey = original.documentType + "#" + original.entityId + "-c1"
    val history = supersession
      .history(entityKey)
      .fold(
        error => fail("reading the supersession history failed: " + error.message),
        identity
      )
    assertEquals(history.size, 1)
    val superseded = supersession.supersededKeys.fold(
      error => fail("reading superseded keys failed: " + error.message),
      identity
    )
    assertEquals(superseded, Set(history.head.previousVectorKey))

    val changedChunk = ChunkingPolicy
      .chunk(changed.entityId, changed.body, singleChunkPolicy)
      .fold(error => fail("chunking failed: " + error.message), identity)
      .head

    val scoped = retrieved(
      store,
      model,
      RetrievalRequest("analytical engines", "researcher-profile-v1", 100, Vector.empty),
      Some(supersession)
    )
    assertEquals(scoped.items.size, 1)
    assertEquals(scoped.items.head.textHash, changedChunk.textHash)
    assertEquals(scoped.droppedSuperseded, 1)

    // The disclosed fallback: without a ledger both the replaced and the replacement vector return.
    val fallback = retrieved(
      store,
      model,
      RetrievalRequest("analytical engines", "researcher-profile-v1", 100, Vector.empty)
    )
    assertEquals(fallback.items.size, 2)
    assertEquals(fallback.droppedSuperseded, 0)
  }

  test(
    "retrieval without a supersession ledger reports zero dropped and a stale item is detectable " +
      "by its textHash"
  ) {
    val store = isolatedStore()
    // Ingestion is required to carry a ledger; this one is handed only to the writes so the
    // retrieval below genuinely has none, exactly like a caller that omits the constructor value.
    val writeLedger = new InMemorySupersessionLedger
    val original = researcher("Ada Lovelace", Vector("analytical engines"), 2014)
      .copy(body = "Ada Lovelace studies analytical engines.\n")
    val changed = original.copy(body = "Ada Lovelace studies mechanical weaving.\n")
    ingestInto(store, Vector(original), model, "s2e-super-001", writeLedger)
    ingestInto(store, Vector(changed), model, "s2e-super-002", writeLedger)
    assertEquals(store.vectors.vectorCount("researcher-profile-v1"), 2)

    val service = new RetrievalService(store.vectors, store.textStore)
    val context = service
      .retrieve(
        model,
        RetrievalRequest("analytical engines", "researcher-profile-v1", 100, Vector.empty)
      )
      .fold(error => fail("retrieval failed: " + error.message), identity)

    // Both the replaced and the replacement vector are returned: with no ledger nothing can be
    // dropped, and the zero is a deliberate value rather than evidence of freshness.
    assertEquals(context.items.size, 2)
    assertEquals(context.droppedSuperseded, 0)

    // The caller can still detect staleness itself: each item carries the hash of the text it was
    // built from, and the replacement's hash differs from the original's.
    context.items.foreach { item =>
      val text = service
        .fetchText(item)
        .fold(error => fail("fetching the cited text failed: " + error.message), identity)
      assertEquals(EmbeddingFingerprint.textHashOf(text), item.textHash)
    }
    val hashes = context.items.map(_.textHash).distinct
    assertEquals(hashes.size, 2)
    // The current text is the chunk of the changed body, not the body itself: chunking normalises
    // whitespace, so the hash the vector carries is the chunk's hash.
    val currentHash = ChunkingPolicy
      .chunk(changed.entityId, changed.body, singleChunkPolicy)
      .fold(error => fail("chunking failed: " + error.message), identity)
      .head
      .textHash
    assert(hashes.contains(currentHash), hashes.toString)
    // The item that is no longer current is identifiable, not silently presented as current.
    assertEquals(hashes.filterNot(_ == currentHash).size, 1)
  }

  test("two institutions of one topic are both ingested with distinct institution identity") {
    val store = isolatedStore()
    val topic = "Sparse Retrieval"
    val north = topicSummary(topic, "Northwind Institute", "Ada Lovelace", 5, 2019)
    val south = topicSummary(topic, "Southgate Laboratory", "Grace Hopper", 6, 2020)
    val result = ingestInto(store, Vector(north, south), model, "s2d-inst-001")

    assertEquals(result.written, 2L)
    assertEquals(result.rejected, 0L)
    assertEquals(store.vectors.vectorCount("topic-institution-summary-v1"), 2)

    val context = retrieved(
      store,
      model,
      RetrievalRequest(topic, "topic-institution-summary-v1", 100, Vector.empty)
    )
    assertEquals(context.items.size, 2)
    assertEquals(context.items.map(_.vectorKey).distinct.size, 2)
    assertEquals(context.items.map(_.textHash).distinct.size, 2)
    assertEquals(
      context.items.flatMap(_.institutionId).distinct.sorted,
      Vector(stableId("Northwind Institute"), stableId("Southgate Laboratory")).sorted
    )
    assertEquals(context.items.flatMap(_.topicId).distinct, Vector(stableId(topic)))
  }

  test("unusable hits are dropped and each reason is counted once") {
    val store = isolatedStore()
    val entityId = stableId("Negative Case")
    val otherId = stableId("Other Case")
    val chunkText = "Negative case text.\n"
    val hash = EmbeddingFingerprint.textHashOf(chunkText)
    val key =
      EmbeddingFingerprint.vectorKey("researcher", entityId, model.version.id, hash).toOption.get
    val otherKey =
      EmbeddingFingerprint.vectorKey("researcher", otherId, model.version.id, hash).toOption.get
    val base = Vector(
      "researcherId" -> entityId,
      "source" -> "openalex",
      "documentType" -> "researcher-profile",
      "modelVersion" -> model.version.id,
      "textHash" -> hash,
      "runId" -> "s2d-negatives",
      "textRef" -> "semantic-context/openalex/run=r/v=local-hashing-v1/researcher-profile-a.txt"
    )
    def without(name: String): Vector[(String, String)] = base.filterNot(_._1 == name)
    def withPairs(pairs: Vector[(String, String)]): Vector[(String, String)] =
      base.filterNot(pair => pairs.exists(_._1 == pair._1)) ++ pairs

    val hits = Vector(
      VectorMatch(key, 0.1, base),
      // missing pointer
      VectorMatch(key, 0.2, without("textRef")),
      // blank pointer
      VectorMatch(key, 0.3, withPairs(Vector("textRef" -> "   "))),
      // unknown document type
      VectorMatch(key, 0.4, withPairs(Vector("documentType" -> "mystery-document"))),
      // vector key names one entity, metadata names another
      VectorMatch(key, 0.5, withPairs(Vector("researcherId" -> otherId))),
      // a different model version, with an otherwise valid hit
      VectorMatch(otherKey, 0.6, withPairs(Vector("modelVersion" -> "local-hashing-v0"))),
      // a missing model version
      VectorMatch(key, 0.7, without("modelVersion"))
    )
    val scripted = new ScriptedVectorStore(hits)
    val context = new RetrievalService(scripted, store.textStore)
      .retrieve(
        model,
        RetrievalRequest("negative case", "researcher-profile-v1", 100, Vector.empty)
      )
      .fold(error => fail("retrieval failed: " + error.message), identity)

    assertEquals(context.items.size, 1)
    assertEquals(context.items.head.vectorKey, key)
    assertEquals(context.droppedWithoutTextRef, 4)
    assertEquals(context.droppedOtherModelVersion, 2)
    assertEquals(context.droppedSuperseded, 0)
    // The store ignores filters, so retrieval must re-check the version itself.
    assert(
      scripted.lastFilter.contains(RetrievalService.ModelVersionKey -> model.version.id),
      scripted.lastFilter.toString
    )
  }
}
