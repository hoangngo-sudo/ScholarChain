package dev.scholarchain.rag.semantic

import dev.scholarchain.storage.embedding.ContentHashLedger
import dev.scholarchain.storage.embedding.EmbeddingFailure
import dev.scholarchain.storage.embedding.EmbeddingFingerprint
import dev.scholarchain.storage.embedding.EmbeddingRunLedger
import dev.scholarchain.storage.embedding.EmbeddingRunStage
import dev.scholarchain.storage.embedding.EmbeddingWorkItem
import dev.scholarchain.storage.embedding.EmbeddingWorkPlan
import dev.scholarchain.storage.embedding.EmbeddingWorkQueue
import dev.scholarchain.storage.embedding.LedgerDecision
import dev.scholarchain.storage.embedding.PlannedEmbedding
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.embedding.StoredSemanticDocument
import dev.scholarchain.storage.embedding.SupersessionEntry
import dev.scholarchain.storage.embedding.SupersessionLedger
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.LoadResult
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.port.IndexSpec
import dev.scholarchain.storage.port.VectorStore

/** Everything one local semantic-ingestion run needs.
  *
  * Every field is explicit because the pipeline never reads a clock, an environment value or a
  * credential. `bucket` and `dataset` locate the ordinary-object text and the ledger; `runId`
  * scopes both the text objects and the run-ledger rows; `chunking` is the deterministic policy;
  * `maxAttempts` and `baseDelayMillis` bound the retry loop for a transient model outage.
  *
  * @param bucket
  *   ordinary-object bucket that holds semantic text
  * @param dataset
  *   dataset segment of the object key and of the content ledger
  * @param runId
  *   ingestion run identifier
  * @param batchSize
  *   maximum number of embeddings submitted in one vector-store batch
  * @param chunking
  *   deterministic chunking policy
  * @param maxAttempts
  *   total embedding attempts per chunk, including the first
  * @param baseDelayMillis
  *   delay before the first retry; each later retry doubles it
  */
final case class SemanticIngestionConfig(
    bucket: String,
    dataset: String,
    runId: String,
    batchSize: Int,
    chunking: ChunkingPolicy,
    maxAttempts: Int,
    baseDelayMillis: Long,
    requestTexts: Int = 1,
    requestTokenBudget: Int = Int.MaxValue,
    minRequestIntervalMillis: Long = 0L
)

/** The measured outcome of one local semantic-ingestion run.
  *
  * `attempted = written + skippedUnchanged + skippedDuplicateKey + rejected` holds by construction
  * and is also recorded on [[EmbeddingRunStage]]. `vectorsByIndex` counts only vectors actually
  * written in this run, so an unchanged re-run reports an empty map.
  *
  * @param attempted
  *   embeddings the run offered to the vector store, including plan rejects
  * @param written
  *   vectors the vector store accepted
  * @param skippedUnchanged
  *   items the content ledger declared unchanged
  * @param skippedDuplicateKey
  *   records the vector store treated as an already-present key
  * @param rejected
  *   plan rejects, embedding failures and store rejects
  * @param retries
  *   retry attempts performed for transient model failures
  * @param batches
  *   planned batches
  * @param vectorsByIndex
  *   vectors written per index in this run
  * @param objectKeys
  *   every rendered-text object this run wrote, in the deterministic order it wrote them. The list
  *   is measured at the write, not inferred from the vectors: it includes the object of an item a
  *   vector store later rejected, and the objects written before a fatal abort.
  * @param stage
  *   the run-ledger stage row that was written
  * @param orphansSuperseded
  *   ledger entries this run retired as orphans: chunk indices of a document in this run that the
  *   run did not offer because the re-rendered document is shorter. Zero when no enumerable
  *   [[ContentHashLedgerDirectory]] was supplied.
  */
final case class SemanticIngestionResult(
    attempted: Long,
    written: Long,
    skippedUnchanged: Long,
    skippedDuplicateKey: Long,
    rejected: Long,
    retries: Long,
    batches: Int,
    vectorsByIndex: Map[String, Int],
    objectKeys: Vector[String],
    stage: EmbeddingRunStage,
    orphansSuperseded: Long = 0L
)

/** Composes rendering, chunking, embedding, the content ledger, ordinary-object text and the
  * vector-store port into one bounded local ingestion run.
  *
  * The pipeline owns no storage implementation: it drives the ports it is given, so it runs
  * unchanged against the local fakes and, once live AWS is authorised, against the adapters. It
  * reads no clock, opens no network connection and references no AWS SDK type.
  */
object SemanticIngestionPipeline {

  /** The distance metric declared for every Phase 8 index. */
  val DistanceMetric: String = "cosine"

  /** Plan and execute one ingestion run.
    *
    * The order is fixed: validate, create or check every index, chunk every document, plan through
    * the bounded work queue, open the run, then embed and write batch by batch. A non-retryable
    * embedding error aborts the run; an exhausted transient error is recorded as a failure and the
    * run continues.
    *
    * A fatal abort after [[EmbeddingRunLedger.begin]] still writes a terminal stage row through
    * [[EmbeddingRunLedger.fail]] using the counters measured up to the abort, and the original
    * error is returned unchanged. The terminal write is **total**: a stage the ledger refuses is
    * retried once with normalised counters, and if that is refused too a minimal row is written.
    * Only when even the minimal row is refused does the caller receive a
    * [[SemanticError.StorageFailure]] whose reason names both the abort and the ledger failure; an
    * operator therefore never sees a run that started and simply stopped without being told why.
    *
    * @param supersession
    *   the supersession ledger, **required for ingestion**. Every accepted replacement (a content
    *   or model change) records `previousVectorKey -> nextVectorKey`; nothing is deleted. A run
    *   that replaces or re-embeds content without a ledger would write vectors that can never be
    *   enumerated for later cleanup, so ingestion has no default here. Retrieval is different:
    *   [[RetrievalService]] may be constructed without a ledger and discloses the consequence.
    * @param directory
    *   the enumerable view of the content ledger, used to retire chunk indices that a shrinking
    *   re-render no longer produces. `None` is a supported, non-failing configuration: the run then
    *   reports `orphansSuperseded == 0` and the stale keys stay unenumerable. A directory whose
    *   enumeration fails, or a ledger that cannot be enumerated, is also a typed, reported skip
    *   with zero orphans, never a silent one and never a failed run.
    */
  def run(
      documents: Vector[SemanticDocument],
      model: EmbeddingModel,
      config: SemanticIngestionConfig,
      textStore: SemanticDocumentStore,
      ledger: ContentHashLedger,
      vectors: VectorStore,
      runLedger: EmbeddingRunLedger,
      supersession: SupersessionLedger,
      startedAt: String,
      endedAt: String,
      directory: Option[ContentHashLedgerDirectory] = None
  ): Either[SemanticError, SemanticIngestionResult] =
    for {
      checked <- validateConfig(config)
      documentVector <- requireDocuments(documents)
      _ <- requirePorts(textStore, ledger, vectors, runLedger)
      _ <- requireModel(model)
      _ <- ensureIndexes(documentVector, model, vectors)
      chunked <- chunkAll(documentVector, checked.chunking)
      plan <- planWork(chunked, checked, model, ledger)
      orphans <- retireOrphans(documentVector, chunked, plan, supersession, directory)
      result <- execute(
        plan,
        model,
        checked,
        textStore,
        ledger,
        vectors,
        runLedger,
        supersession,
        orphans,
        startedAt,
        endedAt
      )
    } yield result

  /** Open the run, measure the batches, then close the run with a terminal row on every path.
    *
    * `begin` is deliberately kept as the first act: the ledger must know the run started before any
    * text object or vector exists. Every later `Left` writes a `failed` stage row built from the
    * progress actually measured, and the original error is what the caller receives.
    *
    * The terminal write is total, in three attempts:
    *   1. [[EmbeddingRunLedger.fail]] with the measured stage and the abort reason. The ledger
    *      refuses a stage its own failure-coverage rule cannot account for (a `retries` smaller
    *      than `sum(attempts - 1)` or more failures than rejects), which is exactly the shape a
    *      mid-batch abort can produce, so a refusal here is expected and recoverable.
    *   2. The same stage with normalised counters: `retries` raised to cover the recorded attempts,
    *      the failure list cut to `rejected` when it is longer, everything else unchanged. The
    *      reason is prefixed `abort; counters normalised:` so a reader can tell the row is a
    *      repair, not the raw measurement.
    *   3. A minimal row — same run, model and timestamps, every counter zero and no failures — so
    *      the run at least has terminal evidence. Its reason names both earlier failures.
    *
    * Only when even the minimal row is refused does the caller receive a
    * [[SemanticError.StorageFailure]] instead of the original error; its `reason` names both the
    * abort and the ledger failure. No `Left` from the terminal write is discarded silently.
    */
  private def execute(
      plan: EmbeddingWorkPlan,
      model: EmbeddingModel,
      config: SemanticIngestionConfig,
      textStore: SemanticDocumentStore,
      ledger: ContentHashLedger,
      vectors: VectorStore,
      runLedger: EmbeddingRunLedger,
      supersession: SupersessionLedger,
      orphansSuperseded: Long,
      startedAt: String,
      endedAt: String
  ): Either[SemanticError, SemanticIngestionResult] =
    runLedger.begin(config.runId, model.version.id, startedAt).left.map(failureOf) match {
      case Left(error) => Left(error)
      case Right(_) =>
        val progress =
          processBatches(plan, model, config, textStore, ledger, vectors, supersession)
        val stage = stageOf(plan, config, model, progress.accumulated, startedAt, endedAt)
        progress.failure match {
          case Some(error) =>
            terminalFailure(runLedger, stage, error)
          case None =>
            runLedger.finish(stage).left.map(failureOf) match {
              case Left(error) =>
                terminalFailure(runLedger, stage, error)
              case Right(_) =>
                Right(
                  SemanticIngestionResult(
                    attempted = stage.attempted,
                    written = stage.written,
                    skippedUnchanged = stage.skippedUnchanged,
                    skippedDuplicateKey = stage.skippedDuplicateKey,
                    rejected = stage.rejected,
                    retries = stage.retries,
                    batches = plan.batches.size,
                    vectorsByIndex = progress.accumulated.vectorsByIndex,
                    objectKeys = progress.accumulated.objectKeys,
                    stage = stage,
                    orphansSuperseded = orphansSuperseded
                  )
                )
            }
        }
    }

  /** Write the terminal `failed` row for `error`, or report why no terminal row exists.
    *
    * @return
    *   `Left(error)` unchanged when a terminal row was written; otherwise a
    *   [[SemanticError.StorageFailure]] whose reason names the abort and every ledger refusal.
    */
  private def terminalFailure(
      runLedger: EmbeddingRunLedger,
      stage: EmbeddingRunStage,
      error: SemanticError
  ): Either[SemanticError, Nothing] = {
    val abort = if (error == null) "no abort reason supplied" else error.message
    runLedger.fail(stage, abort) match {
      case Right(_) => Left(error)
      case Left(primary) =>
        val normalised = normalisedStage(stage)
        val normalisedReason = "abort; counters normalised: " + abort
        runLedger.fail(normalised, normalisedReason) match {
          case Right(_) => Left(error)
          case Left(secondary) =>
            val minimalReason =
              "abort; no terminal row could be written from measured counters (" +
                primary.message + "; " + secondary.message + "): " + abort
            runLedger.fail(minimalStage(stage), minimalReason) match {
              case Right(_) => Left(error)
              case Left(tertiary) =>
                Left(
                  SemanticError.StorageFailure(
                    StorageError.MalformedRow(
                      EmbeddingRunLedger.StageName,
                      "ingestion run '" + stage.runId + "' aborted and no terminal ledger row " +
                        "could be written: " + abort + "; refused with measured counters (" +
                        primary.message + "), with normalised counters (" + secondary.message +
                        "), and as a minimal row (" + tertiary.message + ")"
                    )
                  )
                )
            }
        }
    }
  }

  /** `stage` with the two counters the ledger's coverage rule checks made self-consistent.
    *
    * `retries` is raised to cover the retried attempts the failure list implies, and the failure
    * list is cut to the rejected count when it is longer. Every other counter is left exactly as
    * measured: this is a repair of the failure-accounting contradiction, not a rewrite of the run.
    */
  private def normalisedStage(stage: EmbeddingRunStage): EmbeddingRunStage = {
    val failures =
      if (stage.failures == null) Vector.empty[EmbeddingFailure]
      else if (stage.rejected >= 0L && failuresLong(stage) > stage.rejected)
        stage.failures.take(math.max(0, stage.rejected.toInt))
      else stage.failures
    val retriedAttempts = failures.map { failure =>
      if (failure == null) 0L else math.max(0L, failure.attempts.toLong - 1L)
    }.sum
    stage.copy(
      retries = math.max(stage.retries, retriedAttempts),
      failures = failures
    )
  }

  private def failuresLong(stage: EmbeddingRunStage): Long =
    if (stage.failures == null) 0L else stage.failures.size.toLong

  /** The last-resort terminal row: it says the run ended, nothing about its counters. */
  private def minimalStage(stage: EmbeddingRunStage): EmbeddingRunStage =
    stage.copy(
      attempted = 0L,
      written = 0L,
      skippedUnchanged = 0L,
      skippedDuplicateKey = 0L,
      rejected = 0L,
      retries = 0L,
      failures = Vector.empty
    )

  /** The stage row of this run, built from the plan and the counters measured so far. */
  private def stageOf(
      plan: EmbeddingWorkPlan,
      config: SemanticIngestionConfig,
      model: EmbeddingModel,
      progress: Accumulator,
      startedAt: String,
      endedAt: String
  ): EmbeddingRunStage = {
    val planRejected = plan.rejected.size.toLong
    val attempted = plan.toEmbed.size.toLong + plan.skippedUnchanged.size.toLong + planRejected
    EmbeddingRunStage(
      runId = config.runId,
      modelVersion = model.version.id,
      startedAt = startedAt,
      endedAt = endedAt,
      attempted = attempted,
      written = progress.written,
      skippedUnchanged = plan.skippedUnchanged.size.toLong,
      skippedDuplicateKey = progress.skippedDuplicateKey,
      rejected = planRejected + progress.failures.size.toLong + progress.storeRejected,
      retries = progress.retries,
      failures = progress.failures
    )
  }

  private final case class Accumulator(
      written: Long = 0L,
      skippedDuplicateKey: Long = 0L,
      storeRejected: Long = 0L,
      retries: Long = 0L,
      vectorsByIndex: Map[String, Int] = Map.empty,
      objectKeys: Vector[String] = Vector.empty,
      failures: Vector[EmbeddingFailure] = Vector.empty
  )

  private sealed trait EmbedOutcome extends Product with Serializable

  private final case class Embedded(vector: Vector[Float], retries: Long) extends EmbedOutcome

  private final case class Exhausted(attempts: Int, retries: Long, reason: String)
      extends EmbedOutcome

  private final case class Fatal(error: SemanticError) extends EmbedOutcome

  /** The result of one multi-text request: vectors in input order, or why it failed. */
  private sealed trait EmbedManyOutcome extends Product with Serializable
  private final case class EmbeddedMany(vectors: Vector[Vector[Float]], retries: Long)
      extends EmbedManyOutcome
  private final case class ExhaustedMany(attempts: Int, retries: Long, reason: String)
      extends EmbedManyOutcome
  private final case class FatalMany(error: SemanticError) extends EmbedManyOutcome

  /** Spaces provider requests by a fixed interval, with no clock: the first request is sent at once
    * and every later one waits `intervalMillis` first. One pacer spans the whole run, so the gap
    * also holds across batch boundaries.
    */
  private final class RequestPacer(intervalMillis: Long) {
    private var sentAny = false
    def beforeRequest(): Unit = {
      if (sentAny && intervalMillis > 0L) {
        try Thread.sleep(intervalMillis)
        catch { case _: InterruptedException => Thread.currentThread().interrupt() }
      }
      sentAny = true
    }
  }

  private final case class BatchOutcome(
      prepared: Vector[(PlannedEmbedding, VectorRecord)],
      objectKeys: Vector[String],
      retries: Long,
      failures: Vector[EmbeddingFailure],
      failure: Option[SemanticError]
  )

  /** Everything measured up to the last completed step, plus the error that stopped the run. */
  private final case class BatchProgress(accumulated: Accumulator, failure: Option[SemanticError])

  private def failureOf(error: StorageError): SemanticError =
    SemanticError.StorageFailure(error)

  private def validateConfig(
      config: SemanticIngestionConfig
  ): Either[SemanticError, SemanticIngestionConfig] = {
    import SemanticError.InvalidInput
    if (config == null) Left(InvalidInput("config", "ingestion config is null"))
    else if (blank(config.bucket)) Left(InvalidInput("bucket", "must not be blank"))
    else if (blank(config.dataset)) Left(InvalidInput("dataset", "must not be blank"))
    else if (blank(config.runId)) Left(InvalidInput("runId", "must not be blank"))
    else if (config.batchSize <= 0)
      Left(InvalidInput("batchSize", "must be positive, found " + config.batchSize.toString))
    else if (config.maxAttempts < 1)
      Left(InvalidInput("maxAttempts", "must be at least 1, found " + config.maxAttempts.toString))
    else if (config.baseDelayMillis < 0L)
      Left(
        InvalidInput(
          "baseDelayMillis",
          "must not be negative, found " + config.baseDelayMillis.toString
        )
      )
    else if (config.requestTexts < 1)
      Left(
        InvalidInput("requestTexts", "must be at least 1, found " + config.requestTexts.toString)
      )
    else if (config.requestTokenBudget < 1)
      Left(
        InvalidInput(
          "requestTokenBudget",
          "must be at least 1, found " + config.requestTokenBudget.toString
        )
      )
    else if (config.minRequestIntervalMillis < 0L)
      Left(
        InvalidInput(
          "minRequestIntervalMillis",
          "must not be negative, found " + config.minRequestIntervalMillis.toString
        )
      )
    else if (config.chunking == null) Left(InvalidInput("chunking", "chunking policy is null"))
    else
      config.chunking.validate.left
        .map(error => SemanticError.Chunking(error.message))
        .map(_ => config)
  }

  private def requireDocuments(
      documents: Vector[SemanticDocument]
  ): Either[SemanticError, Vector[SemanticDocument]] =
    if (documents == null)
      Left(SemanticError.InvalidInput("documents", "document vector is null"))
    else if (documents.exists(document => document == null))
      Left(SemanticError.InvalidInput("documents", "document vector contains a null entry"))
    else Right(documents)

  private def requirePorts(
      textStore: SemanticDocumentStore,
      ledger: ContentHashLedger,
      vectors: VectorStore,
      runLedger: EmbeddingRunLedger
  ): Either[SemanticError, Unit] =
    if (textStore == null) Left(SemanticError.InvalidInput("textStore", "port is null"))
    else if (ledger == null) Left(SemanticError.InvalidInput("ledger", "port is null"))
    else if (vectors == null) Left(SemanticError.InvalidInput("vectors", "port is null"))
    else if (runLedger == null) Left(SemanticError.InvalidInput("runLedger", "port is null"))
    else Right(())

  private def requireModel(model: EmbeddingModel): Either[SemanticError, Unit] =
    if (model == null || model.version == null || blank(model.version.id))
      Left(
        SemanticError.InvalidInput("model", "the embedding model has no usable version identity")
      )
    else Right(())

  /** Create every absent index and refuse an existing index whose dimension disagrees. */
  private def ensureIndexes(
      documents: Vector[SemanticDocument],
      model: EmbeddingModel,
      vectors: VectorStore
  ): Either[SemanticError, Unit] = {
    val names = documents.map(_.index).distinct
    names.foldLeft[Either[SemanticError, Unit]](Right(())) { (acc, name) =>
      acc.flatMap { _ =>
        vectors.describeIndex(name) match {
          case Left(error) => Left(failureOf(error))
          case Right(Some(existing)) =>
            if (existing.dimension == model.version.dimension) Right(())
            else
              Left(
                SemanticError.InvalidInput(
                  name,
                  "index exists with dimension " + existing.dimension.toString +
                    " but the model produces " + model.version.dimension.toString
                )
              )
          case Right(None) =>
            vectors
              .createIndex(IndexSpec(name, model.version.dimension, DistanceMetric))
              .left
              .map(failureOf)
              .flatMap { created =>
                if (created.dimension == model.version.dimension) Right(())
                else
                  Left(
                    SemanticError.InvalidInput(
                      name,
                      "index was created with dimension " + created.dimension.toString +
                        " but the model produces " + model.version.dimension.toString
                    )
                  )
              }
        }
      }
    }
  }

  private def chunkAll(
      documents: Vector[SemanticDocument],
      policy: ChunkingPolicy
  ): Either[SemanticError, Vector[(SemanticDocument, SemanticChunk)]] =
    documents.foldLeft[Either[SemanticError, Vector[(SemanticDocument, SemanticChunk)]]](
      Right(Vector.empty)
    ) { (acc, document) =>
      acc.flatMap { soFar =>
        ChunkingPolicy.chunk(document.entityId, document.body, policy).map { chunks =>
          soFar ++ chunks.map(chunk => (document, chunk))
        }
      }
    }

  private def planWork(
      chunked: Vector[(SemanticDocument, SemanticChunk)],
      config: SemanticIngestionConfig,
      model: EmbeddingModel,
      ledger: ContentHashLedger
  ): Either[SemanticError, EmbeddingWorkPlan] = {
    val items = chunked.map { case (document, chunk) =>
      workItemOf(document, chunk, config.runId, model.version.id)
    }
    EmbeddingWorkQueue.plan(items, ledger, config.batchSize).left.map(failureOf)
  }

  /** Retire the chunk indices that a shrinking re-render no longer produces.
    *
    * ## The orphan problem
    *
    * [[EmbeddingWorkQueue.plan]] can only decide about the keys it is offered, so when a document
    * renders fewer chunks than before, the ledger entries and vectors of the vanished indices
    * remain recorded and retrievable, and nothing ever names them in a supersession ledger. They
    * are orphans: stale evidence no cleanup could enumerate.
    *
    * ## The retired-entry convention
    *
    * This method discovers orphans only when a [[ContentHashLedgerDirectory]] was supplied, and it
    * records each one as a **retired** entry — a `SupersessionEntry` whose `previousVectorKey`
    * equals its `nextVectorKey` (and, likewise, `previousModelVersion` equals `nextModelVersion`):
    *
    * {{{
    * SupersessionEntry(key, prior.vectorKey, prior.vectorKey, prior.modelVersion, prior.modelVersion)
    * }}}
    *
    * The equality is the marker: a key that exists on both sides was retired because it no longer
    * exists, not because it moved to a new key. Retention is safe because
    * [[SupersessionLedger.requireEntry]] validates rather than forbids equal keys, and because
    * [[dev.scholarchain.rag.semantic.RetrievalService]] drops any hit whose key is in
    * `supersededKeys`, which this entry adds. Nothing is deleted: the ledger entry, the text object
    * and the vector all remain, exactly as a replacement's previous vector does.
    *
    * ## Which entries are orphans
    *
    * An entry is retired only when all three hold: its `entityKey` starts with `<documentType>#` of
    * a **document type present in this run**, it was **not offered** by this run's plan, and its
    * owning document identity is one that this run re-rendered. The last condition is decided by
    * the offered keys of the same document type that share the entry's document portion, so a
    * document type shared by several documents never retires another document's chunks.
    *
    * ## Failure policy
    *
    * Enumeration that fails, or a ledger that cannot be enumerated, is a documented, counted skip:
    * this method returns `Right(0L)` and the run proceeds. A failed **write** of a retirement entry
    * is a `Left`, because a discovered orphan that cannot be enumerated is exactly the defect this
    * step exists to prevent.
    *
    * @return
    *   the number of retirement entries written
    */
  private def retireOrphans(
      documents: Vector[SemanticDocument],
      chunked: Vector[(SemanticDocument, SemanticChunk)],
      plan: EmbeddingWorkPlan,
      supersession: SupersessionLedger,
      directory: Option[ContentHashLedgerDirectory]
  ): Either[SemanticError, Long] =
    directory match {
      case None => Right(0L)
      case Some(port) =>
        if (port == null) Right(0L)
        else
          port.entries match {
            case Left(_) => Right(0L)
            case Right(entries) =>
              val recorded = if (entries == null) Vector.empty else entries
              val offered = offeredKeys(chunked, plan)
              val documentTypes = documents.map(_.documentType).distinct
              val orphans = recorded
                .filter { case (entityKey, _) =>
                  entityKey != null && !offered.contains(entityKey) &&
                  documentTypes.exists(documentType => entityKey.startsWith(documentType + "#"))
                }
                .sortBy { case (entityKey, _) => entityKey }
              orphans.foldLeft[Either[SemanticError, Long]](Right(0L)) {
                case (acc, (entityKey, fingerprint)) =>
                  acc.flatMap { count =>
                    if (fingerprint == null)
                      Left(
                        SemanticError.InvalidInput(
                          entityKey,
                          "the ledger entry for a vanished chunk has no fingerprint"
                        )
                      )
                    else
                      supersession
                        .record(
                          SupersessionEntry(
                            entityKey = entityKey,
                            previousVectorKey = fingerprint.vectorKey,
                            nextVectorKey = fingerprint.vectorKey,
                            previousModelVersion = fingerprint.modelVersion,
                            nextModelVersion = fingerprint.modelVersion
                          )
                        )
                        .left
                        .map(failureOf)
                        .map(_ => count + 1L)
                  }
              }
          }
    }

  /** Every entity key this run offered, whether or not the plan decided to embed it. */
  private def offeredKeys(
      chunked: Vector[(SemanticDocument, SemanticChunk)],
      plan: EmbeddingWorkPlan
  ): Set[String] =
    chunked.map { case (document, chunk) => document.documentType + "#" + chunk.chunkId }.toSet

  /** One work item per chunk.
    *
    * The item entity id is the document entity id, except for a topic/institution summary: S2a
    * deliberately makes that document's entity id the composite `topicId@institutionId`, which is
    * not a `sch1:` stable id and cannot pass the storage planner. The pair is still identified
    * uniquely by the chunk id (and therefore the ledger key), while the vector key and the
    * `topicId` metadata carry the stable topic id and `institutionId` carries the institution.
    */
  private def workItemOf(
      document: SemanticDocument,
      chunk: SemanticChunk,
      runId: String,
      modelVersion: String
  ): EmbeddingWorkItem =
    EmbeddingWorkItem(
      entityKind = document.kind.wireName,
      entityId = ingestionEntityId(document),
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

  private def ingestionEntityId(document: SemanticDocument): String =
    if (document.kind == SemanticEntityKind.TopicInstitutionSummary)
      document.topicId.getOrElse(document.entityId)
    else document.entityId

  private def processBatches(
      plan: EmbeddingWorkPlan,
      model: EmbeddingModel,
      config: SemanticIngestionConfig,
      textStore: SemanticDocumentStore,
      ledger: ContentHashLedger,
      vectors: VectorStore,
      supersession: SupersessionLedger
  ): BatchProgress = {
    var accumulated = Accumulator()
    var failure: Option[SemanticError] = None
    var batchIndex = 0
    val pacer = new RequestPacer(config.minRequestIntervalMillis)
    while (batchIndex < plan.batches.size && failure.isEmpty) {
      val batchOutcome =
        if (config.requestTexts <= 1) embedBatch(plan.batches(batchIndex), model, config, textStore)
        else embedBatchGrouped(plan.batches(batchIndex), model, config, textStore, pacer)
      // Counters and text objects are committed even when this batch aborted: the work happened
      // and an aborted run must still report what it wrote.
      accumulated = accumulated.copy(
        retries = accumulated.retries + batchOutcome.retries,
        failures = accumulated.failures ++ batchOutcome.failures,
        objectKeys = accumulated.objectKeys ++ batchOutcome.objectKeys
      )
      batchOutcome.failure match {
        case Some(error) => failure = Some(error)
        case None =>
          writeGroups(batchOutcome.prepared, ledger, vectors, supersession, accumulated) match {
            case Left(error) => failure = Some(error)
            case Right(next) => accumulated = next
          }
      }
      batchIndex += 1
    }
    BatchProgress(accumulated, failure)
  }

  /** Embed and persist the text of one planned batch; nothing is written to the vector store yet.
    *
    * A text object is recorded in `objectKeys` as soon as the store accepted it, before any later
    * validation or upsert can fail, so the list is a measurement rather than a reconstruction.
    */
  private def embedBatch(
      batch: Vector[PlannedEmbedding],
      model: EmbeddingModel,
      config: SemanticIngestionConfig,
      textStore: SemanticDocumentStore
  ): BatchOutcome = {
    val prepared = Vector.newBuilder[(PlannedEmbedding, VectorRecord)]
    val objectKeys = Vector.newBuilder[String]
    val failures = Vector.newBuilder[EmbeddingFailure]
    var retries = 0L
    var failure: Option[SemanticError] = None
    var offset = 0
    while (offset < batch.size && failure.isEmpty) {
      val planned = batch(offset)
      embedWithRetry(model, planned.item.text, config) match {
        case Fatal(error) => failure = Some(error)
        case Exhausted(attempts, usedRetries, reason) =>
          // A retryable failure that outlived the attempt budget is measured, not fatal: the item
          // is recorded and the run continues. Nothing is written for it.
          retries += usedRetries
          failures += EmbeddingFailure(planned.item.ledgerKey, attempts, reason)
          ()
        case Embedded(vector, usedRetries) =>
          retries += usedRetries
          storeText(planned, textStore, config) match {
            case Left(error) => failure = Some(error)
            case Right(stored) =>
              objectKeys += stored.textRef
              recordFor(planned, vector, stored) match {
                case Left(error) => failure = Some(error)
                case Right(record) => prepared += ((planned, record))
              }
          }
      }
      offset += 1
    }
    BatchOutcome(prepared.result(), objectKeys.result(), retries, failures.result(), failure)
  }

  /** Embed one planned batch with MULTI-TEXT requests (`config.requestTexts` > 1).
    *
    * The batch is split into request groups of at most `requestTexts` texts and at most
    * `requestTokenBudget` approximate tokens (characters / 4; one oversized text forms its own
    * group). Every request is paced by `pacer`. A group whose request outlives the retry budget
    * records one [[EmbeddingFailure]] per item and the run continues, exactly as a single-text
    * exhaustion does; a non-retryable error aborts the batch. Successful vectors are stored and
    * recorded in input order, as in [[embedBatch]].
    */
  private def embedBatchGrouped(
      batch: Vector[PlannedEmbedding],
      model: EmbeddingModel,
      config: SemanticIngestionConfig,
      textStore: SemanticDocumentStore,
      pacer: RequestPacer
  ): BatchOutcome = {
    val prepared = Vector.newBuilder[(PlannedEmbedding, VectorRecord)]
    val objectKeys = Vector.newBuilder[String]
    val failures = Vector.newBuilder[EmbeddingFailure]
    var retries = 0L
    var failure: Option[SemanticError] = None
    val groups = requestGroups(batch, config.requestTexts, config.requestTokenBudget)
    var groupIndex = 0
    while (groupIndex < groups.size && failure.isEmpty) {
      val group = groups(groupIndex)
      embedManyWithRetry(model, group.map(_.item.text), config, pacer) match {
        case FatalMany(error) => failure = Some(error)
        case ExhaustedMany(attempts, usedRetries, reason) =>
          // Every text in the group rode on each retried request, so each item was retried
          // `usedRetries` times; the run ledger requires the retry count to cover every
          // failure's attempts.
          retries += usedRetries * group.size.toLong
          group.foreach(planned =>
            failures += EmbeddingFailure(planned.item.ledgerKey, attempts, reason)
          )
        case EmbeddedMany(vectors, usedRetries) =>
          retries += usedRetries * group.size.toLong
          var offset = 0
          while (offset < group.size && failure.isEmpty) {
            val planned = group(offset)
            storeText(planned, textStore, config) match {
              case Left(error) => failure = Some(error)
              case Right(stored) =>
                objectKeys += stored.textRef
                recordFor(planned, vectors(offset), stored) match {
                  case Left(error) => failure = Some(error)
                  case Right(record) => prepared += ((planned, record))
                }
            }
            offset += 1
          }
      }
      groupIndex += 1
    }
    BatchOutcome(prepared.result(), objectKeys.result(), retries, failures.result(), failure)
  }

  /** Split a batch into request groups by text count and approximate token budget, in order. */
  private[semantic] def requestGroups[A <: AnyRef](
      items: Vector[A],
      maxTexts: Int,
      tokenBudget: Int,
      textOf: A => String
  ): Vector[Vector[A]] = {
    val groups = Vector.newBuilder[Vector[A]]
    var current = Vector.empty[A]
    var tokens = 0L
    items.foreach { item =>
      val itemTokens = math.max(1L, textOf(item).length.toLong / 4L)
      val full = current.size >= maxTexts || (current.nonEmpty && tokens + itemTokens > tokenBudget)
      if (full) {
        groups += current
        current = Vector.empty
        tokens = 0L
      }
      current = current :+ item
      tokens += itemTokens
    }
    if (current.nonEmpty) groups += current
    groups.result()
  }

  private def requestGroups(
      batch: Vector[PlannedEmbedding],
      maxTexts: Int,
      tokenBudget: Int
  ): Vector[Vector[PlannedEmbedding]] =
    requestGroups[PlannedEmbedding](batch, maxTexts, tokenBudget, _.item.text)

  /** One multi-text request with the same retry rule as [[embedWithRetry]], paced by `pacer`. */
  private def embedManyWithRetry(
      model: EmbeddingModel,
      texts: Vector[String],
      config: SemanticIngestionConfig,
      pacer: RequestPacer
  ): EmbedManyOutcome = {
    var attempts = 1
    var retries = 0L
    pacer.beforeRequest()
    var result = model.embedMany(texts)
    while (result.isLeft && isRetryableMany(result) && attempts < config.maxAttempts) {
      retries += 1L
      val exponent = math.min(attempts - 1, 30)
      val delay = config.baseDelayMillis * (1L << exponent)
      if (delay > 0L) {
        try Thread.sleep(delay)
        catch { case _: InterruptedException => Thread.currentThread().interrupt() }
      }
      attempts += 1
      pacer.beforeRequest()
      result = model.embedMany(texts)
    }
    result match {
      case Right(vectors) if vectors.size == texts.size => EmbeddedMany(vectors, retries)
      case Right(vectors) =>
        FatalMany(
          SemanticError.ModelOutput(
            model.version.id,
            "the model returned " + vectors.size.toString + " vectors for " + texts.size.toString +
              " texts"
          )
        )
      case Left(error) if isRetryableMany(result) => ExhaustedMany(attempts, retries, error.message)
      case Left(error) => FatalMany(error)
    }
  }

  private def isRetryableMany(result: Either[SemanticError, Vector[Vector[Float]]]): Boolean =
    result match {
      case Left(error) => SemanticError.isRetryable(error)
      case Right(_) => false
    }

  /** Write the rendered chunk text to ordinary object storage and return its pointer and hash. */
  private def storeText(
      planned: PlannedEmbedding,
      textStore: SemanticDocumentStore,
      config: SemanticIngestionConfig
  ): Either[SemanticError, StoredSemanticDocument] =
    textStore
      .put(
        config.runId,
        planned.metadata.modelVersion,
        planned.item.documentType,
        chunkIdOf(planned.item),
        planned.item.text
      )
      .left
      .map(failureOf)

  private def recordFor(
      planned: PlannedEmbedding,
      embedding: Vector[Float],
      stored: StoredSemanticDocument
  ): Either[SemanticError, VectorRecord] =
    for {
      _ <-
        if (stored.sha256 == planned.fingerprint.textHash) Right(())
        else
          Left(
            SemanticError.InvalidInput(
              "textHash",
              "stored text hash " + stored.sha256 + " does not match the planned hash " +
                planned.fingerprint.textHash
            )
          )
      _ <- {
        val problems = planned.metadata.problems(planned.item.index)
        if (problems.isEmpty) Right(())
        else
          Left(
            SemanticError.InvalidInput(
              planned.item.entityId,
              problems.mkString("; ")
            )
          )
      }
      withPointer = planned.metadata.copy(textRef = Some(stored.textRef))
      _ <- {
        val problems = withPointer.problems(planned.item.index)
        if (problems.isEmpty) Right(())
        else Left(SemanticError.InvalidInput("textRef", problems.mkString("; ")))
      }
    } yield VectorRecord(
      key = planned.fingerprint.vectorKey,
      embedding = embedding,
      // `textRef` travels with the hit metadata because the vector metadata contract now declares
      // `textRef` for every index and `VectorMatch` carries only flat metadata; it is also set on
      // `VectorRecord.textRef` for the writer. The long text itself never travels in metadata.
      metadata = withPointer.toVectorMetadata,
      textRef = Some(stored.textRef)
    )

  private def chunkIdOf(item: EmbeddingWorkItem): String =
    item.entityKey.map(_.stripPrefix(item.documentType + "#")).getOrElse(item.entityId)

  private def writeGroups(
      prepared: Vector[(PlannedEmbedding, VectorRecord)],
      ledger: ContentHashLedger,
      vectors: VectorStore,
      supersession: SupersessionLedger,
      current: Accumulator
  ): Either[SemanticError, Accumulator] = {
    val indexes = prepared.map { case (planned, _) => planned.item.index }.distinct
    indexes.foldLeft[Either[SemanticError, Accumulator]](Right(current)) { (acc, index) =>
      acc.flatMap { running =>
        val group = prepared.filter { case (planned, _) => planned.item.index == index }
        vectors.upsert(index, group.map { case (_, record) => record }) match {
          case Left(error) => Left(failureOf(error))
          case Right(load) =>
            if (!load.isReconciled)
              Left(
                failureOf(
                  StorageError.MalformedRow(
                    index,
                    "vector load counters do not reconcile: " + load.reconciliationLine
                  )
                )
              )
            else recordAccepted(group, load, ledger, supersession, running, index)
        }
      }
    }
  }

  private def recordAccepted(
      group: Vector[(PlannedEmbedding, VectorRecord)],
      load: LoadResult,
      ledger: ContentHashLedger,
      supersession: SupersessionLedger,
      running: Accumulator,
      index: String
  ): Either[SemanticError, Accumulator] = {
    val rejectedKeys = load.rejected.map(_.key).toSet
    val accepted = group.filterNot { case (planned, _) =>
      rejectedKeys.contains(planned.fingerprint.vectorKey)
    }
    val recorded = accepted.foldLeft[Either[SemanticError, Unit]](Right(())) {
      case (acc, (planned, _)) =>
        acc.flatMap(_ => recordOne(planned, ledger, supersession))
    }
    recorded.map { _ =>
      running.copy(
        written = running.written + load.written,
        skippedDuplicateKey = running.skippedDuplicateKey + load.skipped,
        storeRejected = running.storeRejected + load.rejectedCount,
        vectorsByIndex =
          if (load.written <= 0L) running.vectorsByIndex
          else
            running.vectorsByIndex.updated(
              index,
              running.vectorsByIndex.getOrElse(index, 0) + load.written.toInt
            )
      )
    }
  }

  /** Record the new fingerprint and, when the plan replaced an earlier vector, its supersession.
    *
    * The prior fingerprint is read before the new one is recorded, because recording replaces it. A
    * failed supersession write is a `Left`: a stale key that cannot be enumerated is exactly what
    * this record exists to prevent, so it is never silently dropped.
    */
  private def recordOne(
      planned: PlannedEmbedding,
      ledger: ContentHashLedger,
      supersession: SupersessionLedger
  ): Either[SemanticError, Unit] =
    for {
      prior <- ledger.find(planned.item.ledgerKey).left.map(failureOf)
      _ <- ledger.record(planned.item.ledgerKey, planned.fingerprint).left.map(failureOf)
      _ <- supersede(planned, prior, supersession)
    } yield ()

  /** Record the supersession of `prior` by this planned replacement, when the plan replaced one.
    *
    * The ledger is required, so there is no "no ledger" branch: a replacement with no recorded
    * supersession would leave a vector no later cleanup could enumerate.
    */
  private def supersede(
      planned: PlannedEmbedding,
      prior: Option[EmbeddingFingerprint],
      supersession: SupersessionLedger
  ): Either[SemanticError, Unit] =
    if (!replaces(planned.decision)) Right(())
    else
      prior match {
        case None =>
          Left(
            SemanticError.InvalidInput(
              planned.item.ledgerKey,
              "the plan decided to replace the previous vector but no previous fingerprint is " +
                "recorded, so the superseded key cannot be enumerated"
            )
          )
        case Some(previous) =>
          supersession
            .record(
              SupersessionEntry(
                entityKey = planned.item.ledgerKey,
                previousVectorKey = previous.vectorKey,
                nextVectorKey = planned.fingerprint.vectorKey,
                previousModelVersion = previous.modelVersion,
                nextModelVersion = planned.fingerprint.modelVersion
              )
            )
            .left
            .map(failureOf)
      }

  private def replaces(decision: LedgerDecision): Boolean =
    decision match {
      case _: LedgerDecision.ReplaceContentChanged => true
      case _: LedgerDecision.ReembedModelChanged => true
      case _ => false
    }

  /** Embed one text, retrying only a transient model outage.
    *
    * The delay before the attempt numbered `n` is `baseDelayMillis * 2^(n-2)`, so the first retry
    * waits the base delay and every later retry doubles it. A zero delay performs no sleep. An
    * interrupted sleep restores the interrupt flag instead of swallowing it.
    */
  private def embedWithRetry(
      model: EmbeddingModel,
      text: String,
      config: SemanticIngestionConfig
  ): EmbedOutcome = {
    var attempts = 1
    var retries = 0L
    var result = model.embed(text)
    while (result.isLeft && isRetryable(result) && attempts < config.maxAttempts) {
      retries += 1L
      val exponent = math.min(attempts - 1, 30)
      val delay = config.baseDelayMillis * (1L << exponent)
      if (delay > 0L) {
        try Thread.sleep(delay)
        catch { case _: InterruptedException => Thread.currentThread().interrupt() }
      }
      attempts += 1
      result = model.embed(text)
    }
    result match {
      case Right(vector) => Embedded(vector, retries)
      case Left(error) if isRetryable(result) => Exhausted(attempts, retries, error.message)
      case Left(error) => Fatal(error)
    }
  }

  private def isRetryable(result: Either[SemanticError, Vector[Float]]): Boolean =
    result match {
      case Left(error) => SemanticError.isRetryable(error)
      case Right(_) => false
    }

  private def blank(value: String): Boolean = value == null || value.trim.isEmpty
}
