package dev.scholarchain.core.config

import dev.scholarchain.core.version.SchemaVersion

/** The resolved ScholarChain application configuration.
  *
  * One immutable record per configuration section, exactly mirroring the versioned resource
  * `scholarchain-config.conf`. Construction happens only in [[ConfigLoader]], which validates every
  * field before returning; a value obtained from this type has therefore already passed the numeric
  * ranges, threshold ordering, non-blank, key-segment and index-distinctness checks.
  *
  * The configuration carries NO secret. Credentials live in AWS Secrets Manager; this record holds
  * deployment topology (dataset identity, buckets, region, endpoint, model identifiers) and policy
  * values. It is still not rendered into log lines: `AppConfig.toString` deliberately prints only
  * the configuration schema version, because an environment dump in a log is an information leak
  * even when nothing in it is a credential.
  */
final case class AppConfig(
    configSchemaVersion: SchemaVersion,
    application: ApplicationConfig,
    dataset: DatasetConfig,
    storage: StorageConfig,
    neptune: NeptuneConfig,
    s3Vectors: S3VectorsConfig,
    entityResolution: EntityResolutionConfig,
    retrieval: RetrievalConfig,
    models: ModelsConfig,
    operations: OperationsConfig
) extends Product
    with Serializable {

  /** Redacted rendering: the configuration schema version only.
    *
    * `toString` is what an incidental `log.info("config = $appConfig")` prints, so it must not
    * carry the dataset identity, bucket names, endpoints or model identifiers. Use the typed
    * accessors when a specific value is needed.
    */
  override def toString: String =
    "AppConfig(configSchemaVersion=" + configSchemaVersion.version + ", details=redacted)"
}

/** `application.*`: the deployment profile. */
final case class ApplicationConfig(environment: String, region: String)
    extends Product
    with Serializable

/** `dataset.*`: the dataset this deployment serves and the export it reads.
  *
  * All three fields are deployment topology, pinned by configuration, not policy and not per-call
  * state: retrieval, audit and the service runtime must agree on one dataset and one export, and a
  * default for any of them would silently point a deployment at another dataset's data or at a
  * different run's export.
  *
  * `runId` and `version` locate the immutable export prefix. Storage keys address a relation as
  * `<prefix>/<dataset>/run=<runId>/v=<version>/<file>`, so the dataset identity alone cannot locate
  * a relation. [[ConfigLoader]] validates all three as safe S3 key segments.
  */
final case class DatasetConfig(id: String, runId: String, version: String)
    extends Product
    with Serializable

/** `storage.*`: the four S3 buckets the pipeline reads and writes. */
final case class StorageConfig(
    rawBucket: String,
    curatedBucket: String,
    graphBucket: String,
    ragBucket: String
) extends Product
    with Serializable

/** `neptune.*`: the graph endpoint the services query. */
final case class NeptuneConfig(endpoint: String, port: Int, queryTimeoutMs: Long)
    extends Product
    with Serializable

/** `s3Vectors.indexes.*`: the five versioned vector index names.
  *
  * `all` reports them in declaration order so a caller can validate or provision them without
  * repeating the field list.
  */
final case class IndexNames(
    researchers: String,
    communities: String,
    abstracts: String,
    paths: String,
    topicInstitutions: String
) extends Product
    with Serializable {

  def all: Vector[String] =
    Vector(researchers, communities, abstracts, paths, topicInstitutions)
}

/** `s3Vectors.*`: the vector bucket and its indexes. */
final case class S3VectorsConfig(vectorBucket: String, indexes: IndexNames)
    extends Product
    with Serializable

/** `entityResolution.*`: the resolution policy version and its four thresholds.
  *
  * Invariant, enforced by [[ConfigLoader]]:
  * `rejectThreshold < llmBandMin <= llmBandMax < acceptThreshold`, all finite and inside
  * `[0.0, 1.0]`.
  */
final case class EntityResolutionConfig(
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    llmBandMin: Double,
    llmBandMax: Double
) extends Product
    with Serializable

/** `retrieval.*`: the graph/vector retrieval budgets and the fusion policy version. */
final case class RetrievalConfig(
    graphLimit: Int,
    vectorLimit: Int,
    contextTokenBudget: Int,
    fusionPolicyVersion: String
) extends Product
    with Serializable

/** `models.*`: the model identifiers for embedding, synthesis and claim verification. */
final case class ModelsConfig(
    embeddingModel: String,
    synthesisModel: String,
    verificationModel: String
) extends Product
    with Serializable

/** `operations.*`: the interactive deadline, the retry bound and the model-concurrency cap. */
final case class OperationsConfig(
    synchronousDeadlineMs: Long,
    maxWorkflowRetries: Int,
    maxConcurrentLlmCalls: Int
) extends Product
    with Serializable
