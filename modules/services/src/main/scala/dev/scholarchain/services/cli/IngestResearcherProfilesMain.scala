package dev.scholarchain.services.cli

import java.time.Instant

import dev.scholarchain.core.config.{AppConfig, ConfigLoader}
import dev.scholarchain.rag.remote.{JavaHttpTransport, SecretRef}
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.semantic.{
  ChunkingPolicy,
  ResearcherProfileDocumentBuilder,
  ResearcherProfileIngestionRunner,
  SemanticIngestionConfig,
  VoyageEmbeddingModel
}
import dev.scholarchain.services.runtime.{
  AwsClientFactory,
  ProductionStoragePolicy,
  StorageConfigMapping
}
import dev.scholarchain.storage.dynamodb.DynamoDbAdapter
import dev.scholarchain.storage.embedding.{
  BlobContentHashLedger,
  BlobSupersessionLedger,
  EmbeddingRunLedger,
  SemanticDocumentStore
}
import dev.scholarchain.storage.s3.S3BlobStore
import dev.scholarchain.storage.s3vectors.{S3VectorsAdapter, S3VectorsSdkRuntime}

/** Batch entry point for researcher-profile vector ingestion (Phase 15).
  *
  * `ResearcherProfileIngestionRunner` deliberately has no CLI of its own (its scaladoc assigns the
  * entry point to the service side). This is that entry point. It composes the runner from the same
  * constructors and the same [[ProductionStoragePolicy]] as `AwsRuntime`, so ingestion writes
  * exactly where the live service reads: semantic text and ledgers under the RAG bucket's
  * `semantic-context/` prefix, vectors in the `s3Vectors.indexes.researchers` index, the run in the
  * `RunLedger` table.
  *
  * Input is the uploaded export relations at
  * `semantic-context/<dataset>/…/run=<runId>/v=<version>/`
  * (`ResearcherProfileDocumentBuilder.fromLocation`), configured by the same `SCHOLARCHAIN_*`
  * environment keys as the service.
  *
  * Usage: `IngestResearcherProfilesMain --ingestion-run-id ID [--dry-run] [--provider
  * voyage|openrouter]`
  *
  *   - `--dry-run`: read the relations and build the documents, print counts, and stop. It makes no
  *     embedding call and no write, so it needs no provider key.
  *   - otherwise: embed with Voyage (key from `SCHOLARCHAIN_VOYAGE_API_KEY`, resolved only when a
  *     request is sent) and write text, ledgers and vectors. Re-running is idempotent: unchanged
  *     documents are skipped by the content-hash ledger.
  *
  * Output: one `INGEST …` line, then `INGEST_EXIT=<n>`. Exit 0 on success, 1 on a build or pipeline
  * failure, 2 on a usage or configuration error.
  */
object IngestResearcherProfilesMain {

  /** Command-line options. The request-shaping defaults fit Voyage's reduced free-tier limits (a
    * few requests per minute and about 10K tokens per minute): up to 128 texts and about 9,000
    * tokens per request, one request every 61 s, and rate-limit retries waiting 30 s, 60 s, ... An
    * account with higher limits can lower `--min-request-interval-ms`.
    */
  final case class Options(
      ingestionRunId: String,
      dryRun: Boolean,
      requestTexts: Int = 128,
      requestTokenBudget: Int = 9000,
      minRequestIntervalMillis: Long = 61000L,
      maxAttempts: Int = 6,
      retryBaseDelayMillis: Long = 30000L,
      route: EmbeddingRoute = EmbeddingRoute.Voyage
  )

  /** Where embedding requests go. Both routes call the same Voyage model and record the same model
    * version, so their vectors are interchangeable; only the endpoint, the `model` name on the wire
    * and the key differ. OpenRouter was added in Phase 15 because the Voyage account stayed on its
    * reduced rate limits (3 requests and 10K tokens per minute) after a payment method was added.
    */
  final case class EmbeddingRoute(
      name: String,
      endpoint: String,
      keyEnvironment: String,
      wirePrefix: String
  ) {

    /** The `model` value this route sends for a configured model id. */
    def wireModel(modelId: String): String = wirePrefix + modelId
  }

  object EmbeddingRoute {
    val Voyage: EmbeddingRoute = EmbeddingRoute(
      "voyage",
      VoyageEmbeddingModel.DefaultEndpoint,
      SecretRef.VoyageApiKeyEnvironment,
      ""
    )
    val OpenRouter: EmbeddingRoute = EmbeddingRoute(
      "openrouter",
      "https://openrouter.ai/api/v1/embeddings",
      SecretRef.OpenRouterApiKeyEnvironment,
      "voyageai/"
    )
    val All: Vector[EmbeddingRoute] = Vector(Voyage, OpenRouter)
  }

  /** At most this many distinct failure reasons are printed. */
  val PrintedFailureReasons: Int = 5

  /** Parse arguments; every problem is reported, never a stack trace. */
  def parse(args: Vector[String]): Either[String, Options] = {
    def positiveInt(flag: String, value: String): Either[String, Int] =
      value.toIntOption
        .filter(_ > 0)
        .toRight(flag + " must be a positive integer, found '" + value + "'")
    def nonNegativeLong(flag: String, value: String): Either[String, Long] =
      value.toLongOption
        .filter(_ >= 0L)
        .toRight(flag + " must be a non-negative integer, found '" + value + "'")
    def loop(rest: List[String], acc: Options, runId: Option[String]): Either[String, Options] =
      rest match {
        case Nil =>
          runId match {
            case Some(id) if id.matches("[A-Za-z0-9._-]+") => Right(acc.copy(ingestionRunId = id))
            case Some(id) =>
              Left("--ingestion-run-id must match [A-Za-z0-9._-]+, found '" + id + "'")
            case None => Left("--ingestion-run-id is required")
          }
        case "--ingestion-run-id" :: value :: tail => loop(tail, acc, Some(value))
        case "--dry-run" :: tail => loop(tail, acc.copy(dryRun = true), runId)
        case "--provider" :: value :: tail =>
          EmbeddingRoute.All.find(_.name == value) match {
            case Some(route) => loop(tail, acc.copy(route = route), runId)
            case None =>
              Left(
                "--provider must be one of " + EmbeddingRoute.All.map(_.name).mkString(", ") +
                  ", found '" + value + "'"
              )
          }
        case "--request-texts" :: value :: tail =>
          positiveInt("--request-texts", value).flatMap(v =>
            loop(tail, acc.copy(requestTexts = v), runId)
          )
        case "--request-token-budget" :: value :: tail =>
          positiveInt("--request-token-budget", value)
            .flatMap(v => loop(tail, acc.copy(requestTokenBudget = v), runId))
        case "--min-request-interval-ms" :: value :: tail =>
          nonNegativeLong("--min-request-interval-ms", value)
            .flatMap(v => loop(tail, acc.copy(minRequestIntervalMillis = v), runId))
        case "--max-attempts" :: value :: tail =>
          positiveInt("--max-attempts", value).flatMap(v =>
            loop(tail, acc.copy(maxAttempts = v), runId)
          )
        case "--retry-base-delay-ms" :: value :: tail =>
          nonNegativeLong("--retry-base-delay-ms", value)
            .flatMap(v => loop(tail, acc.copy(retryBaseDelayMillis = v), runId))
        case flag :: Nil if flag.startsWith("--") => Left(flag + " needs a value")
        case other :: _ => Left("unknown argument: " + other)
      }
    loop(args.toList, Options("", dryRun = false), None)
  }

  /** The settings ingestion needs from the loaded configuration, or every missing one. */
  final case class Settings(
      region: String,
      ragBucket: String,
      datasetId: String,
      datasetRunId: String,
      datasetVersion: String,
      embeddingModel: String
  )

  def settingsOf(config: AppConfig): Either[Vector[String], Settings] = {
    def nonBlank(value: String): Option[String] = Option(value).map(_.trim).filter(_.nonEmpty)
    val region = Option(config.application).flatMap(c => nonBlank(c.region))
    val rag = Option(config.storage).flatMap(c => nonBlank(c.ragBucket))
    val id = Option(config.dataset).flatMap(c => nonBlank(c.id))
    val run = Option(config.dataset).flatMap(c => nonBlank(c.runId))
    val version = Option(config.dataset).flatMap(c => nonBlank(c.version))
    val model = Option(config.models).flatMap(c => nonBlank(c.embeddingModel))
    val missing = Vector(
      "application.region" -> region,
      "storage.ragBucket" -> rag,
      "dataset.id" -> id,
      "dataset.runId" -> run,
      "dataset.version" -> version,
      "models.embeddingModel" -> model
    ).collect { case (name, None) => name }
    if (missing.nonEmpty) Left(missing)
    else Right(Settings(region.get, rag.get, id.get, run.get, version.get, model.get))
  }

  def main(args: Array[String]): Unit = {
    val code = run(args.toVector, sys.env)
    println("INGEST_EXIT=" + code.toString)
    sys.exit(code)
  }

  /** Everything except the process exit, so a test can drive it. */
  def run(args: Vector[String], env: Map[String, String]): Int =
    parse(args) match {
      case Left(problem) =>
        println("INGEST status=USAGE_ERROR detail=" + problem)
        2
      case Right(options) =>
        ConfigLoader.loadFromSystemEnvironment() match {
          case Left(errors) =>
            println("INGEST status=CONFIG_ERROR detail=" + errors.map(_.message).mkString("; "))
            2
          case Right(config) =>
            settingsOf(config) match {
              case Left(missing) =>
                println("INGEST status=CONFIG_ERROR missing=" + missing.mkString(","))
                2
              case Right(settings) =>
                if (
                  !options.dryRun && env
                    .get(options.route.keyEnvironment)
                    .forall(_.trim.isEmpty)
                ) {
                  println(
                    "INGEST status=CONFIG_ERROR detail=" + options.route.keyEnvironment +
                      " is not set; a real run with --provider " + options.route.name +
                      " needs it (use --dry-run to check inputs only)"
                  )
                  2
                } else execute(config, settings, options)
            }
        }
    }

  private def execute(config: AppConfig, settings: Settings, options: Options): Int =
    StorageConfigMapping.map(config, Some(ProductionStoragePolicy.value)) match {
      case Left(unsourced) =>
        println("INGEST status=CONFIG_ERROR unsourced=" + unsourced.map(_.field).mkString(","))
        2
      case Right(mapping) =>
        val clients = AwsClientFactory.live
        val blobs = new S3BlobStore(clients.s3(settings.region))
        val location = ReadPortLocation(
          blobStore = blobs,
          bucket = settings.ragBucket,
          prefixRoot = SemanticDocumentStore.Prefix,
          dataset = settings.datasetId,
          runId = settings.datasetRunId,
          version = settings.datasetVersion
        )
        if (options.dryRun) dryRun(location)
        else {
          val runner = new ResearcherProfileIngestionRunner(
            model = new VoyageEmbeddingModel(
              new JavaHttpTransport(),
              SecretRef.fromEnvironment(options.route.keyEnvironment),
              modelId = settings.embeddingModel,
              endpoint = options.route.endpoint,
              wireModelId = Some(options.route.wireModel(settings.embeddingModel))
            ),
            config = SemanticIngestionConfig(
              bucket = settings.ragBucket,
              dataset = settings.datasetId,
              runId = options.ingestionRunId,
              batchSize = mapping.config.batchSize,
              chunking = ChunkingPolicy(),
              maxAttempts = options.maxAttempts,
              baseDelayMillis = options.retryBaseDelayMillis,
              requestTexts = options.requestTexts,
              requestTokenBudget = options.requestTokenBudget,
              minRequestIntervalMillis = options.minRequestIntervalMillis
            ),
            textStore = new SemanticDocumentStore(blobs, settings.ragBucket, settings.datasetId),
            ledger = new BlobContentHashLedger(blobs, settings.ragBucket, settings.datasetId),
            vectors = new S3VectorsAdapter(
              new S3VectorsSdkRuntime(clients.s3Vectors(settings.region), mapping.config),
              mapping.config
            ),
            runLedger =
              new EmbeddingRunLedger(new DynamoDbAdapter(clients.dynamo(settings.region))),
            supersession = new BlobSupersessionLedger(blobs, settings.ragBucket, settings.datasetId)
          )
          println(
            "INGEST plan provider=" + options.route.name + " wireModel=" +
              options.route.wireModel(settings.embeddingModel) + " requestTexts=" +
              options.requestTexts.toString + " requestTokenBudget=" +
              options.requestTokenBudget.toString + " minRequestIntervalMs=" +
              options.minRequestIntervalMillis.toString + " maxAttempts=" + options.maxAttempts.toString +
              " retryBaseDelayMs=" + options.retryBaseDelayMillis.toString
          )
          val startedAt = Instant.now().toString
          runner.ingest(location, startedAt, Instant.now().toString) match {
            case Left(error) =>
              println("INGEST status=FAILED detail=" + error.message)
              1
            case Right(result) =>
              println(
                "INGEST status=OK run=" + options.ingestionRunId + " attempted=" +
                  result.attempted.toString + " written=" + result.written.toString +
                  " skippedUnchanged=" + result.skippedUnchanged.toString + " rejected=" +
                  result.rejected.toString + " retries=" + result.retries.toString + " batches=" +
                  result.batches.toString + " vectorsByIndex=" +
                  result.vectorsByIndex.toVector.sorted
                    .map { case (k, v) => k + ":" + v.toString }
                    .mkString(",") + " failures=" + result.stage.failures.size.toString +
                  " startedAt=" + startedAt + " endedAt=" + Instant.now().toString
              )
              failureSummary(result.stage.failures.map(_.reason)).foreach(println)
              0
          }
        }
    }

  /** One `INGEST failure` line per distinct reason (most frequent first, at most
    * [[PrintedFailureReasons]]), so a refused run shows its cause, for example `HTTP status 429`.
    */
  def failureSummary(reasons: Vector[String]): Vector[String] =
    reasons
      .groupBy(identity)
      .toVector
      .map { case (reason, all) => (reason, all.size) }
      .sortBy { case (reason, count) => (-count, reason) }
      .take(PrintedFailureReasons)
      .map { case (reason, count) =>
        "INGEST failure count=" + count.toString + " reason=" + reason
      }

  private def dryRun(location: ReadPortLocation): Int =
    ResearcherProfileDocumentBuilder.fromLocation(location) match {
      case Left(error) =>
        println("INGEST status=FAILED mode=dry-run detail=" + error.message)
        1
      case Right(documents) =>
        val chars = documents.map(_.body.length.toLong).sum
        println(
          "INGEST status=OK mode=dry-run documents=" + documents.size.toString + " textChars=" +
            chars.toString + " approxTokens=" + (chars / 4L).toString +
            " note=no embedding call and no write was made"
        )
        0
    }
}
