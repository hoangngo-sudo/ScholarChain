package dev.scholarchain.services.runtime

import scala.util.control.NonFatal

import dev.scholarchain.core.config.AppConfig
import dev.scholarchain.rag.remote.{HttpTransport, SecretRef}
import dev.scholarchain.rag.runtime.{CollaborationWorkflow, WorkflowDependencies}
import dev.scholarchain.rag.runtime.answer.{AnswerModel, DeepSeekAnswerModel}
import dev.scholarchain.rag.runtime.graph.{BoundedGraphPort, NeptuneBoundedGraph}
import dev.scholarchain.rag.runtime.source.ReadPortLocation
import dev.scholarchain.rag.semantic.{EmbeddingModel, RetrievalService, VoyageEmbeddingModel}
import dev.scholarchain.storage.config.{StorageConfig => StorageAdapterConfig}
import dev.scholarchain.storage.dynamodb.DynamoDbAdapter
import dev.scholarchain.storage.embedding.SemanticDocumentStore
import dev.scholarchain.storage.neptune.NeptuneSdkRuntime
import dev.scholarchain.storage.port.VectorStore
import dev.scholarchain.storage.s3.S3BlobStore
import dev.scholarchain.storage.s3vectors.{S3VectorsAdapter, S3VectorsSdkRuntime}

/** The AWS production composition root.
  *
  * It builds, from a loaded [[dev.scholarchain.core.config.AppConfig]] and an explicit
  * [[StoragePolicy]]:
  *
  *   - a [[dev.scholarchain.storage.neptune.NeptuneSdkRuntime]] over an SDK client built by
  *     [[dev.scholarchain.storage.neptune.NeptuneSdkRuntime.buildClient]];
  *   - a [[dev.scholarchain.storage.s3vectors.S3VectorsSdkRuntime]] over an SDK client built by
  *     [[dev.scholarchain.storage.s3vectors.S3VectorsSdkRuntime.buildClient]], and the
  *     [[dev.scholarchain.storage.port.VectorStore]] adapter over it;
  *   - the retrieval binding [[RetrievalBinding]]: an `S3Client` for the configured region over an
  *     [[dev.scholarchain.storage.s3.S3BlobStore]], a
  *     [[dev.scholarchain.storage.embedding.SemanticDocumentStore]] over `storage.ragBucket` and
  *     `dataset.id`, the vector store above, and the
  *     [[dev.scholarchain.rag.semantic.RetrievalService]] over both;
  *   - the graph binding [[GraphBinding]]: a
  *     [[dev.scholarchain.rag.runtime.graph.NeptuneBoundedGraph]] over the Neptune runtime above,
  *     which enforces template depth and result bounds in the emitted openCypher and reports a late
  *     timeout as a measured outcome;
  *   - a [[dev.scholarchain.rag.semantic.VoyageEmbeddingModel]] and a
  *     [[dev.scholarchain.rag.runtime.answer.DeepSeekAnswerModel]], both over the supplied
  *     [[dev.scholarchain.rag.remote.HttpTransport]] (the process passes
  *     [[dev.scholarchain.rag.remote.JavaHttpTransport]]) and both with a model identifier read
  *     from `AppConfig.models`; neither identifier has a default.
  *
  * ## Construction performs no I/O
  *
  * Composition builds clients and objects only. It issues no request and resolves no secret:
  * credentials are held as [[dev.scholarchain.rag.remote.SecretRef]] values and read when a request
  * is about to be sent, and the SDK credential chain resolves on the first call. That property is
  * tested with recording stubs.
  *
  * ## Fail fast on missing production bindings
  *
  * The workflow needs six ports and this root composes all six: `retrieval` (recorded in
  * [[RetrievalBinding]]), `graph` (recorded in [[GraphBinding]]), `directory` (recorded in
  * [[DirectoryBinding]]), `metrics` (recorded in [[MetricsBinding]]), `communities` (recorded in
  * [[CommunitiesBinding]]) and `audit` (recorded in [[AuditBinding]]). The three NDJSON-backed
  * ports read one [[dev.scholarchain.rag.runtime.source.ReadPortLocation]] built from
  * `storage.ragBucket`, `dataset.id`, `dataset.runId` and `dataset.version` under the
  * `semantic-context` prefix root; `audit` writes the storage contract's `AuditRecord` table over
  * the DynamoDB adapter the root builds. It depends on `storage.ragBucket`, `dataset.id`,
  * `dataset.runId`, `dataset.version` and `s3Vectors.indexes.researchers`, and reports an unusable
  * one as a typed error naming the key, never a value.
  *
  * Each of those six has a small binding record beside this file, and each record is exposed as a
  * typed accessor on the runtime, so a reviewer can check *what* a bound port reads without
  * reflecting on the adapter. A port whose accessor names another bucket, dataset, run, table or
  * index is a defect visible at the composition boundary.
  *
  * A caller that supplies **any** port is refused rather than shadowed: a hand-built service would
  * hide which dataset, bucket, relation, table and vector store the deployment actually reads.
  * [[AwsPorts.none]] is consequently the only accepted input.
  *
  * ## What construction does and does not do
  *
  * Composition performs no **write**, sends no HTTP request and resolves no secret. It does read:
  * the four NDJSON-backed ports read their configured relations once, in their own constructors
  * (`NdjsonResearcherDirectory`, `NdjsonMetricStore`, `NdjsonCommunityStore`), so startup issues a
  * bounded set of ordinary-S3 list/get calls for the configured run. That is a deliberate,
  * disclosed change from the earlier "no I/O" property and is forced by the upstream store
  * contract; making it lazy requires a change in `modules/rag` owned by `rag-engineer`.
  *
  * ## Redaction
  *
  * No ARN, account id, credential or configured value appears in a log line or an error. The loader
  * role ARN is a constructor input and is never rendered; `toString` is redacted, and so are every
  * binding record's: [[RetrievalBinding]], [[GraphBinding]], [[DirectoryBinding]],
  * [[MetricsBinding]], [[CommunitiesBinding]] and [[AuditBinding]].
  */
final class AwsRuntime private[runtime] (
    val mapping: StorageConfigMapping,
    val storageConfig: StorageAdapterConfig,
    val neptune: NeptuneSdkRuntime,
    val vectorIndex: S3VectorsSdkRuntime,
    val vectorStore: VectorStore,
    val retrievalBinding: RetrievalBinding,
    val graphBinding: GraphBinding,
    val readLocation: ReadPortLocation,
    val directoryBinding: DirectoryBinding,
    val metricsBinding: MetricsBinding,
    val communitiesBinding: CommunitiesBinding,
    val auditBinding: AuditBinding,
    val embeddingModel: EmbeddingModel,
    val answerModel: AnswerModel,
    val workflowFactory: () => CollaborationWorkflow,
    val graph: BoundedGraphPort,
    val ports: AwsPorts
) {

  /** A redacted rendering: buckets, endpoints, model ids and the loader role ARN are all omitted.
    */
  override def toString: String = "AwsRuntime(details=redacted)"
}

object AwsRuntime {

  /** The environment variable that supplies the Neptune loader role ARN. */
  val LoaderRoleEnvironmentVariable: String = "SCHOLARCHAIN_NEPTUNE_LOADER_ROLE_ARN"

  /** The logical setting name a loader-role failure names. Never the value. */
  val LoaderRoleSetting: String = "neptune.loaderRoleArn"

  /** The query salt the production workflow records. Not a credential. */
  val QuerySalt: String = "phase-12-aws"

  /** Compose the AWS root, or report every reason it cannot start.
    *
    * All independent checks run before any client is built, and every failure is collected, so one
    * restart reveals the whole list rather than only the first problem.
    *
    * @param appConfig
    *   the validated core configuration
    * @param loaderRoleArn
    *   the IAM role the Neptune bulk loader assumes; required and never rendered
    * @param policy
    *   the adapter storage decisions `AppConfig` does not carry
    * @param ports
    *   the explicitly supplied workflow ports; [[AwsPorts.none]] in production today. The root
    *   composes all six and refuses any supplied port, so this parameter exists only to make a
    *   caller state "nothing supplied" explicitly.
    * @param clients
    *   the AWS client factory; [[AwsClientFactory.live]] in production
    * @param transport
    *   the HTTP transport the model clients use; `JavaHttpTransport` in production
    */
  def compose(
      appConfig: AppConfig,
      loaderRoleArn: String,
      policy: Option[StoragePolicy],
      ports: AwsPorts,
      clients: AwsClientFactory,
      transport: HttpTransport
  ): Either[AwsCompositionError, AwsRuntime] = {
    if (appConfig == null)
      return Left(
        AwsCompositionError.InvalidInput(
          "AppConfig",
          "no configuration was loaded",
          "service-engineer"
        )
      )
    if (clients == null)
      return Left(
        AwsCompositionError.InvalidInput(
          "AwsClientFactory",
          "no client factory was supplied",
          "service-engineer"
        )
      )
    if (transport == null)
      return Left(
        AwsCompositionError.InvalidInput(
          "HttpTransport",
          "no transport was supplied",
          "service-engineer"
        )
      )

    val problems = Vector.newBuilder[AwsCompositionError]
    val effectivePorts = if (ports == null) AwsPorts.none else ports

    val role = nonBlank(loaderRoleArn)
    if (role.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        LoaderRoleSetting,
        "no loader role ARN was supplied and a Neptune bulk load cannot run without one",
        "infra-engineer (role); domain-engineer (configuration key)"
      )

    val embeddingModelId = nonBlank(appConfig.models.embeddingModel)
    if (embeddingModelId.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "models.embeddingModel",
        "no embedding model identifier was supplied; the client carries no default",
        "domain-engineer (configuration key)"
      )

    val synthesisModelId = nonBlank(appConfig.models.synthesisModel)
    if (synthesisModelId.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "models.synthesisModel",
        "no synthesis model identifier was supplied; the client carries no default",
        "domain-engineer (configuration key)"
      )

    val retrievalSettings = retrievalSettingsOf(appConfig)
    retrievalSettings match {
      case Left(errors) => errors.foreach(error => problems += error)
      case Right(_) => ()
    }

    if (effectivePorts.retrieval.isDefined)
      problems += AwsCompositionError.InvalidInput(
        "ports.retrieval",
        "the aws root composes this binding from configuration; a supplied service would shadow " +
          "the dataset, bucket and vector store this deployment is configured for",
        "service-engineer (composition root)"
      )

    if (effectivePorts.graph.isDefined)
      problems += AwsCompositionError.InvalidInput(
        "ports.graph",
        "the aws root composes this binding from the Neptune runtime it builds; a supplied port " +
          "would shadow the graph this deployment is configured to read",
        "service-engineer (composition root)"
      )

    refusedPort("directory", effectivePorts.directory.isDefined).foreach(problems += _)
    refusedPort("metrics", effectivePorts.metrics.isDefined).foreach(problems += _)
    refusedPort("communities", effectivePorts.communities.isDefined).foreach(problems += _)
    refusedPort("audit", effectivePorts.audit.isDefined).foreach(problems += _)

    val mapping = StorageConfigMapping.map(appConfig, policy)
    mapping.left.foreach(unsourced => problems += AwsCompositionError.UnresolvedSettings(unsourced))
    mapping.foreach(result =>
      result.config.validated.left.foreach(error =>
        problems += AwsCompositionError.InvalidStorageConfiguration(Vector(error.message))
      )
    )

    val found = problems.result()
    if (found.nonEmpty) Left(AwsCompositionError.combine(found))
    else
      mapping match {
        case Left(unsourced) => Left(AwsCompositionError.UnresolvedSettings(unsourced))
        case Right(result) =>
          role match {
            case None =>
              // Unreachable while the check above runs first; the branch exists so no code path
              // can fall through with an empty ARN.
              Left(
                AwsCompositionError.InvalidInput(
                  LoaderRoleSetting,
                  "no loader role ARN was supplied and a Neptune bulk load cannot run without one",
                  "infra-engineer (role); domain-engineer (configuration key)"
                )
              )
            case Some(arn) =>
              retrievalSettings match {
                case Left(errors) =>
                  // Unreachable while the checks above run first: each setting that fails here was
                  // already added to `problems`. The branch re-reports the same typed errors rather
                  // than letting a blank value reach a constructor.
                  Left(AwsCompositionError.combine(errors))
                case Right(settings) =>
                  build(appConfig, arn, result, settings, effectivePorts, clients, transport)
              }
          }
      }
  }

  /** Build every client, runtime, store and model, then assemble the workflow dependencies.
    *
    * `retrievalSettings` was validated by [[retrievalSettingsOf]] before any client was built, so
    * every value used here is non-blank and none is a guess.
    */
  private def build(
      appConfig: AppConfig,
      loaderRoleArn: String,
      mapping: StorageConfigMapping,
      retrievalSettings: RetrievalSettings,
      ports: AwsPorts,
      clients: AwsClientFactory,
      transport: HttpTransport
  ): Either[AwsCompositionError, AwsRuntime] = {
    val region = appConfig.application.region
    val catalogue = DatasetCatalogueWiring.notRecorded(appConfig)
    val constructed = for {
      neptuneClient <- construct("the Neptune client")(
        clients.neptune(region, appConfig.neptune.endpoint, appConfig.neptune.port)
      )
      vectorsClient <- construct("the S3 Vectors client")(clients.s3Vectors(region))
      s3Client <- construct("the S3 client")(clients.s3(region))
      dynamoClient <- construct("the DynamoDB client")(clients.dynamo(region))
      neptune <- construct("the Neptune runtime")(
        new NeptuneSdkRuntime(neptuneClient, mapping.config, loaderRoleArn)
      )
      vectorIndex <- construct("the S3 Vectors runtime")(
        new S3VectorsSdkRuntime(vectorsClient, mapping.config)
      )
      vectorStore <- construct("the S3 Vectors adapter")(
        new S3VectorsAdapter(vectorIndex, mapping.config)
      )
      blobStore <- construct("the S3 blob store")(new S3BlobStore(s3Client))
      documents <- construct("the semantic document store")(
        new SemanticDocumentStore(
          blobStore,
          retrievalSettings.ragBucket,
          retrievalSettings.datasetId
        )
      )
      readLocation <- construct("the read port location")(
        ReadPortLocation(
          blobStore = blobStore,
          bucket = retrievalSettings.ragBucket,
          prefixRoot = SemanticDocumentStore.Prefix,
          dataset = retrievalSettings.datasetId,
          runId = retrievalSettings.runId,
          version = retrievalSettings.version
        )
      )
      directory <- construct("the researcher directory")(DirectoryBinding.over(readLocation))
      metricStore <- construct("the metric store")(
        MetricsBinding.over(readLocation, catalogue)
      )
      communityStore <- construct("the community store")(
        CommunitiesBinding.over(readLocation, catalogue)
      )
      keyValueStore <- construct("the DynamoDB key-value adapter")(
        new DynamoDbAdapter(dynamoClient)
      )
      auditStore <- construct("the audit store")(AuditBinding.over(keyValueStore))
      retrieval <- construct("the retrieval service")(new RetrievalService(vectorStore, documents))
      graph <- construct("the bounded graph port")(new NeptuneBoundedGraph(neptune))
      embeddingModel <- construct("the Voyage embedding model")(
        new VoyageEmbeddingModel(
          transport,
          SecretRef.fromEnvironment(SecretRef.VoyageApiKeyEnvironment),
          modelId = appConfig.models.embeddingModel
        )
      )
      answerModel <- construct("the DeepSeek answer model")(
        new DeepSeekAnswerModel(
          transport,
          SecretRef.fromEnvironment(SecretRef.DeepSeekApiKeyEnvironment),
          modelId = appConfig.models.synthesisModel
        )
      )
    } yield Constructed(
      neptune = neptune,
      vectorIndex = vectorIndex,
      vectorStore = vectorStore,
      documents = documents,
      retrieval = retrieval,
      graph = graph,
      embeddingModel = embeddingModel,
      answerModel = answerModel,
      readLocation = readLocation,
      directory = directory,
      metrics = metricStore,
      communities = communityStore,
      audit = auditStore
    )

    constructed.flatMap { built =>
      val binding = RetrievalBinding(
        service = built.retrieval,
        documents = built.documents,
        datasetId = retrievalSettings.datasetId,
        ragBucket = retrievalSettings.ragBucket,
        defaultIndex = retrievalSettings.indexName
      )
      val graphBinding = GraphBinding(built.graph, built.neptune)
      // Populate every port this root composes. A caller-supplied value was refused before any
      // client was built, so no assignment shadows a choice silently.
      val effectivePorts = ports
        .withRetrieval(binding.service)
        .withGraph(graphBinding.port)
        .withDirectory(built.directory.directory)
        .withMetrics(built.metrics.metrics)
        .withCommunities(built.communities.communities)
        .withAudit(built.audit.audit)

      (
        effectivePorts.directory,
        effectivePorts.metrics,
        effectivePorts.communities,
        effectivePorts.audit
      ) match {
        case (Some(directory), Some(metrics), Some(communities), Some(audit)) =>
          val dependencies = WorkflowDependencies(
            directory = directory,
            metrics = metrics,
            graph = graphBinding.port,
            communities = communities,
            retrieval = binding.service,
            embeddingModel = built.embeddingModel,
            answerModel = built.answerModel,
            audit = audit,
            querySalt = QuerySalt
          )
          Right(
            new AwsRuntime(
              mapping = mapping,
              storageConfig = mapping.config,
              neptune = built.neptune,
              vectorIndex = built.vectorIndex,
              vectorStore = built.vectorStore,
              retrievalBinding = binding,
              graphBinding = graphBinding,
              readLocation = built.readLocation,
              directoryBinding = built.directory,
              metricsBinding = built.metrics,
              communitiesBinding = built.communities,
              auditBinding = built.audit,
              embeddingModel = built.embeddingModel,
              answerModel = built.answerModel,
              workflowFactory = () => new CollaborationWorkflow(dependencies),
              graph = graphBinding.port,
              ports = effectivePorts
            )
          )
        case _ =>
          // Defensive: every binding was populated immediately above, so this repeats a
          // deterministic report rather than falling back to a fixture. It reports what is absent
          // instead of substituting anything.
          Left(AwsCompositionError.MissingBindings(AwsPorts.missing(effectivePorts)))
      }
    }
  }

  /** The five configuration values the bindings need, or one typed error per absent key.
    *
    * This runs before any client is built, so a deployment with no dataset id, no run id, no export
    * version, no rag bucket or no researcher-profile index is refused without constructing an SDK
    * client. Every error names a configuration key and never a value.
    *
    * The index is chosen deliberately and comes from configuration rather than a literal: the
    * researcher-profile index (`s3Vectors.indexes.researchers`) is the only index the workflow
    * queries for every plan that resolved a researcher and the only index a generic descriptive
    * question queries, and it is the index whose documents carry long text resolved through the
    * [[dev.scholarchain.storage.embedding.SemanticDocumentStore]] this binding builds. The correct
    * index still depends on the document type being retrieved, so this value is the binding's
    * anchor, not a pin: `RetrievalRequest.index` carries the per-request choice.
    */
  private def retrievalSettingsOf(
      appConfig: AppConfig
  ): Either[Vector[AwsCompositionError], RetrievalSettings] = {
    val problems = Vector.newBuilder[AwsCompositionError]

    val datasetId = Option(appConfig.dataset).flatMap(config => nonBlank(config.id))
    if (datasetId.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "dataset.id",
        "no dataset id was supplied; semantic text keys and the supersession ledger are " +
          "dataset-scoped, so the retrieval binding cannot be composed without one",
        "domain-engineer (configuration key)"
      )

    val ragBucket = Option(appConfig.storage).flatMap(config => nonBlank(config.ragBucket))
    if (ragBucket.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "storage.ragBucket",
        "no rag bucket was supplied; semantic text is read from ordinary S3, so the retrieval " +
          "binding cannot be composed without one",
        "domain-engineer (configuration key)"
      )

    val indexName = Option(appConfig.s3Vectors)
      .flatMap(config => Option(config.indexes))
      .flatMap(indexes => nonBlank(indexes.researchers))
    if (indexName.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "s3Vectors.indexes.researchers",
        "no researcher-profile index name was supplied; the vector store is queried by name, so " +
          "the retrieval binding cannot name its anchor index without one",
        "domain-engineer (configuration key)"
      )

    val runId = Option(appConfig.dataset).flatMap(config => nonBlank(config.runId))
    if (runId.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "dataset.runId",
        "no dataset run id was supplied; every exported relation is addressed as " +
          "<prefix>/<dataset>/run=<runId>/v=<version>/<file>, so the workflow ports cannot locate " +
          "their relations without one",
        "domain-engineer (configuration key)"
      )

    val version = Option(appConfig.dataset).flatMap(config => nonBlank(config.version))
    if (version.isEmpty)
      problems += AwsCompositionError.InvalidInput(
        "dataset.version",
        "no dataset export version was supplied; the relation keys are versioned and the mutable " +
          "label 'latest' is refused, so the workflow ports cannot locate their relations without " +
          "an immutable version",
        "domain-engineer (configuration key)"
      )

    (datasetId, ragBucket, indexName, runId, version) match {
      case (Some(dataset), Some(bucket), Some(index), Some(run), Some(exportVersion)) =>
        Right(RetrievalSettings(dataset, bucket, index, run, exportVersion))
      case _ => Left(problems.result())
    }
  }

  /** The validated binding coordinates: all five are non-blank when this value exists. */
  private final case class RetrievalSettings(
      datasetId: String,
      ragBucket: String,
      indexName: String,
      runId: String,
      version: String
  )

  /** The stage objects the bindings and the workflow depend on. */
  private final case class Constructed(
      neptune: NeptuneSdkRuntime,
      vectorIndex: S3VectorsSdkRuntime,
      vectorStore: VectorStore,
      documents: SemanticDocumentStore,
      retrieval: RetrievalService,
      graph: BoundedGraphPort,
      embeddingModel: EmbeddingModel,
      answerModel: AnswerModel,
      readLocation: ReadPortLocation,
      directory: DirectoryBinding,
      metrics: MetricsBinding,
      communities: CommunitiesBinding,
      audit: AuditBinding
  )

  /** A typed refusal for one caller-supplied port, or `None` when none was supplied. */
  private def refusedPort(
      name: String,
      supplied: Boolean
  ): Option[AwsCompositionError] =
    if (!supplied) None
    else
      Some(
        AwsCompositionError.InvalidInput(
          "ports." + name,
          "the aws root composes this binding from configuration and the run's exported " +
            "relations; a supplied port would shadow what this deployment actually reads",
          "service-engineer (composition root)"
        )
      )

  /** Run one constructor, converting any non-fatal failure to a redacted typed error. */
  private def construct[A](
      stage: String
  )(body: => A): Either[AwsCompositionError, A] =
    try Right(body)
    catch {
      case NonFatal(error) =>
        Left(AwsCompositionError.ConstructionFailed(stage, error.getClass.getSimpleName))
    }

  private def nonBlank(value: String): Option[String] =
    Option(value).map(_.trim).filter(_.nonEmpty)
}
