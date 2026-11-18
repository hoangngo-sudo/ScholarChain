package dev.scholarchain.core.config

/** One logical configuration key and where its value may come from.
  *
  * `envRequired` is the strict flag: such a key is satisfied ONLY by the named environment
  * variable, and a value for it inside the resource is not accepted. `fileDefaulted` records the
  * CLASSIFICATION only: the versioned resource carries a default for the key. It deliberately
  * carries no value, because the resource `scholarchain-config.conf` is the single source of every
  * policy default; duplicating a value here would let code and resource drift apart silently.
  */
final case class ConfigKey(
    keyPath: String,
    envVar: Option[String],
    envRequired: Boolean,
    fileDefaulted: Boolean
) extends Product
    with Serializable {

  /** True when the key is supplied or overridden by an environment variable. */
  def isEnvironmentBacked: Boolean = envVar.isDefined

  /** The environment variable name, or `""` when the key is not environment-backed. */
  def envVarName: String = envVar.getOrElse("")
}

/** The complete configuration key table: the single source of truth for logical paths, environment
  * variable names and the required/default classification.
  *
  * The table is deliberately data, not code generation. [[ConfigLoader]] resolves exactly these
  * keys, a contract test asserts that the bundled resource declares exactly the environment
  * variables listed here, and the phase report renders the table as the configuration contract.
  *
  * Default policy: no key has a code default. Every documented non-environment default lives in the
  * versioned resource, so changing a policy value is a reviewed resource change rather than a code
  * change. The loader's third precedence layer is therefore real but empty by policy.
  */
object ConfigKeys {

  /** Environment variable names. Upper case, `SCHOLARCHAIN_`-prefixed, and declared first so the
    * key definitions below cannot reference an uninitialised name.
    */
  final val EnvironmentVar: String = "SCHOLARCHAIN_ENVIRONMENT"
  final val RegionVar: String = "SCHOLARCHAIN_AWS_REGION"
  final val DatasetIdVar: String = "SCHOLARCHAIN_DATASET_ID"
  final val DatasetRunIdVar: String = "SCHOLARCHAIN_DATASET_RUN_ID"
  final val DatasetVersionVar: String = "SCHOLARCHAIN_DATASET_VERSION"
  final val RawBucketVar: String = "SCHOLARCHAIN_RAW_BUCKET"
  final val CuratedBucketVar: String = "SCHOLARCHAIN_CURATED_BUCKET"
  final val GraphBucketVar: String = "SCHOLARCHAIN_GRAPH_BUCKET"
  final val RagBucketVar: String = "SCHOLARCHAIN_RAG_BUCKET"
  final val NeptuneEndpointVar: String = "SCHOLARCHAIN_NEPTUNE_ENDPOINT"
  final val NeptunePortVar: String = "SCHOLARCHAIN_NEPTUNE_PORT"
  final val VectorBucketVar: String = "SCHOLARCHAIN_VECTOR_BUCKET"
  final val EmbeddingModelVar: String = "SCHOLARCHAIN_EMBEDDING_MODEL_ID"
  final val SynthesisModelVar: String = "SCHOLARCHAIN_SYNTHESIS_MODEL_ID"
  final val VerificationModelVar: String = "SCHOLARCHAIN_VERIFICATION_MODEL_ID"

  /** The documented safety rule for a value that becomes one S3 key segment.
    *
    * It mirrors `StorageKeys.requireSegment("dataset", ...)` in `modules/storage`: non-blank,
    * without the `#` delimiter, without the `/` path separator, and without whitespace or a control
    * character. The predicate is mirrored rather than imported because `core` is the base module
    * and must not depend on `storage`.
    */
  final val KeySegmentRule: String =
    "a safe S3 key segment: non-blank, without '#', '/', whitespace or control characters"

  /** Configuration schema version, validated through the D1 schema-version parser. */
  val ConfigSchemaVersion: ConfigKey =
    ConfigKey(
      "configSchemaVersion",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  /** The deployment profile. Environment-overridable, with the resource's `dev` default. */
  val Environment: ConfigKey =
    ConfigKey(
      "application.environment",
      Some(EnvironmentVar),
      envRequired = false,
      fileDefaulted = true
    )

  /** The AWS region. Deployment topology, so environment-only. */
  val Region: ConfigKey =
    ConfigKey(
      "application.region",
      Some(RegionVar),
      envRequired = true,
      fileDefaulted = false
    )

  /** The bibliographic dataset this deployment serves. Deployment topology, so environment-only.
    *
    * The value is validated as an S3 key segment ([[ConfigKeys.KeySegmentRule]]) because storage
    * keys embed it as `<prefix>/<dataset>/run=<runId>/v=<version>/<file>`.
    */
  val DatasetId: ConfigKey =
    ConfigKey(
      "dataset.id",
      Some(DatasetIdVar),
      envRequired = true,
      fileDefaulted = false
    )

  /** The exported run this deployment serves, the `run=<runId>` segment of every relation key.
    *
    * Deployment topology pinned by configuration, not per-call state: the deployment reads the
    * export of exactly one run. Validated as an S3 key segment ([[ConfigKeys.KeySegmentRule]]).
    */
  val DatasetRunId: ConfigKey =
    ConfigKey(
      "dataset.runId",
      Some(DatasetRunIdVar),
      envRequired = true,
      fileDefaulted = false
    )

  /** The immutable export version inside that run, the `v=<version>` segment of every relation key.
    *
    * Deployment topology pinned by configuration, for the same reason as [[DatasetRunId]]: the
    * deployment serves one immutable export prefix. Validated as an S3 key segment
    * ([[ConfigKeys.KeySegmentRule]]).
    */
  val DatasetVersion: ConfigKey =
    ConfigKey(
      "dataset.version",
      Some(DatasetVersionVar),
      envRequired = true,
      fileDefaulted = false
    )

  val RawBucket: ConfigKey =
    ConfigKey(
      "storage.rawBucket",
      Some(RawBucketVar),
      envRequired = true,
      fileDefaulted = false
    )

  val CuratedBucket: ConfigKey =
    ConfigKey(
      "storage.curatedBucket",
      Some(CuratedBucketVar),
      envRequired = true,
      fileDefaulted = false
    )

  val GraphBucket: ConfigKey =
    ConfigKey(
      "storage.graphBucket",
      Some(GraphBucketVar),
      envRequired = true,
      fileDefaulted = false
    )

  val RagBucket: ConfigKey =
    ConfigKey(
      "storage.ragBucket",
      Some(RagBucketVar),
      envRequired = true,
      fileDefaulted = false
    )

  val NeptuneEndpoint: ConfigKey =
    ConfigKey(
      "neptune.endpoint",
      Some(NeptuneEndpointVar),
      envRequired = true,
      fileDefaulted = false
    )

  val NeptunePort: ConfigKey =
    ConfigKey(
      "neptune.port",
      Some(NeptunePortVar),
      envRequired = true,
      fileDefaulted = false
    )

  val NeptuneQueryTimeoutMs: ConfigKey =
    ConfigKey(
      "neptune.queryTimeoutMs",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val VectorBucket: ConfigKey =
    ConfigKey(
      "s3Vectors.vectorBucket",
      Some(VectorBucketVar),
      envRequired = true,
      fileDefaulted = false
    )

  val ResearchersIndex: ConfigKey =
    ConfigKey(
      "s3Vectors.indexes.researchers",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val CommunitiesIndex: ConfigKey =
    ConfigKey(
      "s3Vectors.indexes.communities",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val AbstractsIndex: ConfigKey =
    ConfigKey(
      "s3Vectors.indexes.abstracts",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val PathsIndex: ConfigKey =
    ConfigKey(
      "s3Vectors.indexes.paths",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val TopicInstitutionsIndex: ConfigKey =
    ConfigKey(
      "s3Vectors.indexes.topicInstitutions",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  /** The S3 Vectors index keys, in declaration order, for the distinctness check. */
  val indexKeys: Vector[ConfigKey] =
    Vector(ResearchersIndex, CommunitiesIndex, AbstractsIndex, PathsIndex, TopicInstitutionsIndex)

  /** Section path, used as the key path of a cross-key invariant error. */
  final val EntityResolutionSection: String = "entityResolution"

  /** The documented ordering invariant for the four thresholds. */
  final val ThresholdRule: String =
    "rejectThreshold < llmBandMin <= llmBandMax < acceptThreshold, all finite and within [0.0, 1.0]"

  val EntityResolutionPolicyVersion: ConfigKey =
    ConfigKey(
      "entityResolution.policyVersion",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val AcceptThreshold: ConfigKey =
    ConfigKey(
      "entityResolution.acceptThreshold",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val RejectThreshold: ConfigKey =
    ConfigKey(
      "entityResolution.rejectThreshold",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val LlmBandMin: ConfigKey =
    ConfigKey(
      "entityResolution.llmBandMin",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val LlmBandMax: ConfigKey =
    ConfigKey(
      "entityResolution.llmBandMax",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val GraphLimit: ConfigKey =
    ConfigKey(
      "retrieval.graphLimit",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val VectorLimit: ConfigKey =
    ConfigKey(
      "retrieval.vectorLimit",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val ContextTokenBudget: ConfigKey =
    ConfigKey(
      "retrieval.contextTokenBudget",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val FusionPolicyVersion: ConfigKey =
    ConfigKey(
      "retrieval.fusionPolicyVersion",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val EmbeddingModel: ConfigKey =
    ConfigKey(
      "models.embeddingModel",
      Some(EmbeddingModelVar),
      envRequired = true,
      fileDefaulted = false
    )

  val SynthesisModel: ConfigKey =
    ConfigKey(
      "models.synthesisModel",
      Some(SynthesisModelVar),
      envRequired = true,
      fileDefaulted = false
    )

  val VerificationModel: ConfigKey =
    ConfigKey(
      "models.verificationModel",
      Some(VerificationModelVar),
      envRequired = true,
      fileDefaulted = false
    )

  val SynchronousDeadlineMs: ConfigKey =
    ConfigKey(
      "operations.synchronousDeadlineMs",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val MaxWorkflowRetries: ConfigKey =
    ConfigKey(
      "operations.maxWorkflowRetries",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  val MaxConcurrentLlmCalls: ConfigKey =
    ConfigKey(
      "operations.maxConcurrentLlmCalls",
      None,
      envRequired = false,
      fileDefaulted = true
    )

  /** Every configuration key, in the order of the resource document. */
  val all: Vector[ConfigKey] = Vector(
    ConfigSchemaVersion,
    Environment,
    Region,
    DatasetId,
    DatasetRunId,
    DatasetVersion,
    RawBucket,
    CuratedBucket,
    GraphBucket,
    RagBucket,
    NeptuneEndpoint,
    NeptunePort,
    NeptuneQueryTimeoutMs,
    VectorBucket,
    ResearchersIndex,
    CommunitiesIndex,
    AbstractsIndex,
    PathsIndex,
    TopicInstitutionsIndex,
    EntityResolutionPolicyVersion,
    AcceptThreshold,
    RejectThreshold,
    LlmBandMin,
    LlmBandMax,
    GraphLimit,
    VectorLimit,
    ContextTokenBudget,
    FusionPolicyVersion,
    EmbeddingModel,
    SynthesisModel,
    VerificationModel,
    SynchronousDeadlineMs,
    MaxWorkflowRetries,
    MaxConcurrentLlmCalls
  )

  /** Every environment-backed key, in table order. */
  val environmentBacked: Vector[ConfigKey] = all.filter(key => key.isEnvironmentBacked)

  /** Every key the environment must supply. */
  val environmentRequired: Vector[ConfigKey] = all.filter(key => key.envRequired)

  /** Configuration keys grouped by section, for documentation and reports. */
  def section(sectionName: String): Vector[ConfigKey] =
    all.filter(_.keyPath.startsWith(sectionName + "."))
}
