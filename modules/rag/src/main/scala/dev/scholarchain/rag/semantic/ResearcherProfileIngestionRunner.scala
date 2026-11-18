package dev.scholarchain.rag.semantic

import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.storage.embedding.ContentHashLedger
import dev.scholarchain.storage.embedding.EmbeddingRunLedger
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.embedding.SupersessionLedger
import dev.scholarchain.storage.port.VectorStore

/** Typed failures of one `researcher-profile-v1` ingestion run.
  *
  * The cases exist so that a zero-document run, a build defect and a pipeline refusal are three
  * different answers. None of them can be read as success, and none is a silently empty result.
  */
sealed trait ResearcherIngestionError extends Product with Serializable {

  /** A human-readable description. Never used for programmatic decisions. */
  def message: String
}

object ResearcherIngestionError {

  /** Nothing was offered to the pipeline, so no ingest could honestly be reported. */
  final case class EmptyInput(detail: String) extends ResearcherIngestionError {
    def message: String = "no documents to ingest: " + detail
  }

  /** A document belongs to another entity kind; this runner owns only the Researcher kind. */
  final case class WrongEntityKind(found: String, expected: String)
      extends ResearcherIngestionError {
    def message: String =
      "document kind '" + found + "' is not the '" + expected + "' kind this runner ingests"
  }

  /** The export could not be turned into documents. */
  final case class BuildFailed(error: ResearcherBuildError) extends ResearcherIngestionError {
    def message: String = "document build failed: " + error.message
  }

  /** The pipeline refused the run; the original typed error is preserved. */
  final case class PipelineRefused(error: SemanticError) extends ResearcherIngestionError {
    def message: String = "ingestion pipeline refused the run: " + error.message
  }

  /** The pipeline accepted the run but measured no work item, which cannot be called success. */
  final case class NoWorkItems(detail: String) extends ResearcherIngestionError {
    def message: String = "the run produced no work item: " + detail
  }
}

/** Executes [[SemanticIngestionPipeline.run]] for the one approved index, `researcher-profile-v1`.
  *
  * ## This is a batch entry point, not a request path
  *
  * Ingestion embeds and writes every rendered profile, so it is a batch operation with its own
  * operator gate. This class deliberately exposes **no HTTP route and no CLI**: transport belongs
  * to `service-engineer` and the container entry point to `deploy-engineer`. The trigger that
  * invokes it is an orchestration concern, not a RAG concern; until that owner supplies one, the
  * component is callable from a Java/Scala caller with explicit dependencies.
  *
  * ## Constructor dependencies are the ledgers the pipeline requires
  *
  * `SemanticIngestionPipeline.run` takes a content-hash ledger, a run ledger and a supersession
  * ledger, plus the text store and the vector-store port. Every one of those has an existing
  * implementation in the storage module (`BlobContentHashLedger`, `EmbeddingRunLedger`,
  * `BlobSupersessionLedger`, `SemanticDocumentStore`, `S3VectorsAdapter`), so nothing is stubbed
  * here: the caller wires the concrete artefacts. `directory` is the optional enumerable view used
  * to retire orphans; `ContentHashLedgerDirectory.fromBlobs` builds it from the same blob store.
  *
  * ## Honest failure
  *
  * The pipeline accepts an empty document vector and reports a zero-counter success, so the runner
  * guards first: an empty input is [[ResearcherIngestionError.EmptyInput]], and a run whose
  * measured `attempted` is zero is [[ResearcherIngestionError.NoWorkItems]]. A pipeline `Left`
  * becomes [[ResearcherIngestionError.PipelineRefused]] with the original typed error, never a
  * successful empty result.
  *
  * ## No clock
  *
  * `startedAt` and `endedAt` are supplied by the caller, as in the pipeline, so a run is
  * reproducible and the runner reads no clock of its own.
  *
  * @param model
  *   embedding model; it determines the index dimension
  * @param config
  *   bucket, dataset, run id, batch size, chunking policy and retry bounds
  * @param textStore
  *   ordinary-object store for the rendered text
  * @param ledger
  *   content-hash ledger that makes an unchanged re-run a skip
  * @param vectors
  *   vector-store port
  * @param runLedger
  *   run ledger that records `META` and `STAGE#embedding` rows
  * @param supersession
  *   supersession ledger; required so a replaced vector is always enumerable
  * @param directory
  *   optional enumerable content-hash ledger for orphan retirement
  */
final class ResearcherProfileIngestionRunner(
    model: EmbeddingModel,
    config: SemanticIngestionConfig,
    textStore: SemanticDocumentStore,
    ledger: ContentHashLedger,
    vectors: VectorStore,
    runLedger: EmbeddingRunLedger,
    supersession: SupersessionLedger,
    directory: Option[ContentHashLedgerDirectory] = None
) {

  private val expectedKind: SemanticEntityKind = SemanticEntityKind.Researcher

  /** Build the documents from `location`, then ingest them. */
  def ingest(
      location: ReadPortLocation,
      startedAt: String,
      endedAt: String
  ): Either[ResearcherIngestionError, SemanticIngestionResult] =
    ResearcherProfileDocumentBuilder
      .fromLocation(location)
      .left
      .map(ResearcherIngestionError.BuildFailed.apply)
      .flatMap(documents => run(documents, startedAt, endedAt))

  /** Ingest documents that were already built and rendered. */
  def run(
      documents: Vector[SemanticDocument],
      startedAt: String,
      endedAt: String
  ): Either[ResearcherIngestionError, SemanticIngestionResult] =
    validate(documents).flatMap { accepted =>
      SemanticIngestionPipeline
        .run(
          documents = accepted,
          model = model,
          config = config,
          textStore = textStore,
          ledger = ledger,
          vectors = vectors,
          runLedger = runLedger,
          supersession = supersession,
          startedAt = startedAt,
          endedAt = endedAt,
          directory = directory
        )
        .left
        .map(ResearcherIngestionError.PipelineRefused.apply)
        .flatMap(result =>
          if (result.attempted > 0L) Right(result)
          else
            Left(
              ResearcherIngestionError.NoWorkItems(
                "the pipeline accepted " + accepted.size.toString +
                  " document(s) but offered no work item"
              )
            )
        )
    }

  private def validate(
      documents: Vector[SemanticDocument]
  ): Either[ResearcherIngestionError, Vector[SemanticDocument]] =
    if (documents == null)
      Left(ResearcherIngestionError.EmptyInput("document vector is null"))
    else if (documents.isEmpty)
      Left(
        ResearcherIngestionError.EmptyInput(
          "the builder produced no document; an empty run is not a successful ingestion"
        )
      )
    else
      documents.collectFirst {
        case document if document == null => "null"
        case document if document.kind != expectedKind => document.kind.wireName
      } match {
        case Some(found) =>
          Left(ResearcherIngestionError.WrongEntityKind(found, expectedKind.wireName))
        case None => Right(documents)
      }
}
