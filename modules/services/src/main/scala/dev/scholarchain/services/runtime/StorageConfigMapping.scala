package dev.scholarchain.services.runtime

import dev.scholarchain.core.config.{AppConfig, StorageConfig => CoreStorageConfig}
import dev.scholarchain.rag.semantic.VoyageEmbeddingModel
import dev.scholarchain.storage.config.{StorageConfig => StorageAdapterConfig, StorageNames}

/** Which of the four configured buckets a single-bucket adapter configuration names.
  *
  * This type exists because of a name collision and a modelling gap that a reader must not miss:
  * `dev.scholarchain.core.config.StorageConfig` carries four buckets (raw, curated, graph, rag),
  * while `dev.scholarchain.storage.config.StorageConfig` carries ONE bucket plus a prefix map. The
  * two types are unrelated despite the shared simple name, so every file in this package imports
  * them with an explicit alias and never refers to a bare `StorageConfig`.
  */
sealed trait BucketRole extends Product with Serializable {

  /** The accepted spelling. */
  def name: String

  /** The bucket this role names in the core configuration. */
  def bucket(config: CoreStorageConfig): String
}

object BucketRole {

  /** The raw landing bucket. */
  case object Raw extends BucketRole {
    val name: String = "raw"
    def bucket(config: CoreStorageConfig): String = config.rawBucket
  }

  /** The curated, conformed bucket. */
  case object Curated extends BucketRole {
    val name: String = "curated"
    def bucket(config: CoreStorageConfig): String = config.curatedBucket
  }

  /** The graph-loader artefact bucket. */
  case object Graph extends BucketRole {
    val name: String = "graph"
    def bucket(config: CoreStorageConfig): String = config.graphBucket
  }

  /** The RAG artefact bucket. */
  case object Rag extends BucketRole {
    val name: String = "rag"
    def bucket(config: CoreStorageConfig): String = config.ragBucket
  }

  /** Every role, in declaration order. */
  val known: Vector[BucketRole] = Vector(Raw, Curated, Graph, Rag)

  /** Every accepted spelling, in declaration order. */
  val accepted: Vector[String] = known.map(_.name)
}

/** The adapter storage decisions that `AppConfig` does not carry.
  *
  * Every field is required and none has a default. `AppConfig` has no key for any of them, and a
  * default here would be a guessed deployment decision dressed as configuration. A deployment must
  * state them explicitly, which is what makes the gap visible instead of silent.
  *
  * @param primaryBucket
  *   which of the four configured buckets the single-bucket adapter configuration names
  * @param vectorIndexPrefix
  *   the S3 Vectors index-name prefix
  * @param batchSize
  *   the vector write batch bound
  * @param maxAttempts
  *   the adapter retry bound
  * @param baseDelayMillis
  *   the retry base delay
  */
final case class StoragePolicy(
    primaryBucket: BucketRole,
    vectorIndexPrefix: String,
    batchSize: Int,
    maxAttempts: Int,
    baseDelayMillis: Long
)

/** One adapter storage field with no source in `AppConfig`. */
final case class UnsourcedStorageSetting(field: String, reason: String, owner: String) {

  /** A deterministic, value-free rendering. */
  def line: String = "storage setting '" + field + "': " + reason + "; owner: " + owner
}

/** The explicit `AppConfig` to adapter-storage mapping, with its provenance and its losses.
  *
  * @param config
  *   the constructed adapter configuration
  * @param sources
  *   one `field -> source` entry per target field, so a reviewer can check every value
  * @param droppedBuckets
  *   the configured buckets the adapter type cannot represent, each with the reason
  */
final case class StorageConfigMapping(
    config: StorageAdapterConfig,
    sources: Vector[(String, String)],
    droppedBuckets: Vector[(String, String)]
)

/** Maps the core four-bucket configuration onto the adapter's single-bucket configuration.
  *
  * ## What is sourced
  *
  * `region`, `vectorBucket` and `vectorDimension` have real sources: the first two in `AppConfig`,
  * the last in [[VoyageEmbeddingModel.DefaultDimension]], the embedding contract's pinned output
  * dimension. The DynamoDB table names are the fixed names
  * [[dev.scholarchain.storage.config.StorageNames.RequiredDynamoTables]] requires, and the S3
  * prefix names are [[dev.scholarchain.storage.config.StorageNames.S3Prefixes]]. The optional
  * researcher-metric cache is `None`: the storage contract calls it optional and no access pattern
  * justifies it yet, which is an absent value, not a guess.
  *
  * ## What is not sourced
  *
  * The adapter type carries one `bucket` while `AppConfig` carries four, and it carries no index
  * prefix, batch bound, retry bound or retry delay. Those five decisions come from an explicit
  * [[StoragePolicy]]. With no policy the mapping refuses and names each missing setting and its
  * owner; it never fills one in.
  */
object StorageConfigMapping {

  /** The five settings reported when no [[StoragePolicy]] is supplied, in a fixed order. */
  val unsourcedWhenAbsent: Vector[UnsourcedStorageSetting] = Vector(
    UnsourcedStorageSetting(
      field = "bucket",
      reason = "no AppConfig key says which of raw, curated, graph and rag the single-bucket " +
        "adapter configuration names",
      owner = "domain-engineer (configuration contract); storage-engineer consumes it"
    ),
    UnsourcedStorageSetting(
      field = "vectorIndexPrefix",
      reason = "no AppConfig key carries the S3 Vectors index-name prefix",
      owner = "domain-engineer (configuration contract)"
    ),
    UnsourcedStorageSetting(
      field = "batchSize",
      reason = "no AppConfig key carries the vector write batch bound",
      owner = "storage-engineer (adapter policy); domain-engineer for the configuration key"
    ),
    UnsourcedStorageSetting(
      field = "maxAttempts",
      reason = "no AppConfig key carries the adapter retry bound",
      owner = "storage-engineer (adapter policy); domain-engineer for the configuration key"
    ),
    UnsourcedStorageSetting(
      field = "baseDelayMillis",
      reason = "no AppConfig key carries the retry base delay",
      owner = "storage-engineer (adapter policy); domain-engineer for the configuration key"
    )
  )

  /** Map `appConfig` and an explicit policy, or report every setting that cannot be sourced. */
  def map(
      appConfig: AppConfig,
      policy: Option[StoragePolicy]
  ): Either[Vector[UnsourcedStorageSetting], StorageConfigMapping] =
    if (appConfig == null)
      Left(
        Vector(
          UnsourcedStorageSetting(
            field = "appConfig",
            reason = "no AppConfig was supplied",
            owner = "service-engineer (composition root)"
          )
        )
      )
    else
      policy match {
        case None => Left(unsourcedWhenAbsent)
        case Some(value) =>
          val selected = value.primaryBucket
          val config = StorageAdapterConfig(
            region = appConfig.application.region,
            bucket = selected.bucket(appConfig.storage),
            prefixes = StorageNames.S3Prefixes.map(name => name -> name).toMap,
            runLedgerTable = "RunLedger",
            entityLinkCacheTable = "EntityLinkCache",
            querySessionTable = "QuerySession",
            evidenceBundleTable = "EvidenceBundle",
            artifactRegistryTable = "ArtifactRegistry",
            researcherMetricCacheTable = None,
            vectorBucket = appConfig.s3Vectors.vectorBucket,
            vectorIndexPrefix = value.vectorIndexPrefix,
            batchSize = value.batchSize,
            maxAttempts = value.maxAttempts,
            baseDelayMillis = value.baseDelayMillis,
            vectorDimension = VoyageEmbeddingModel.DefaultDimension
          )
          Right(StorageConfigMapping(config, sources(selected), dropped(selected)))
      }

  /** The provenance of every target field, in declaration order. */
  private def sources(selected: BucketRole): Vector[(String, String)] =
    Vector(
      "region" -> "application.region",
      "bucket" -> ("storage." + selected.name + "Bucket via StoragePolicy.primaryBucket"),
      "prefixes" -> "StorageNames.S3Prefixes (the fixed prefix names are the key prefixes)",
      "runLedgerTable" -> "StorageNames.RequiredDynamoTables: RunLedger",
      "entityLinkCacheTable" -> "StorageNames.RequiredDynamoTables: EntityLinkCache",
      "querySessionTable" -> "StorageNames.RequiredDynamoTables: QuerySession",
      "evidenceBundleTable" -> "StorageNames.RequiredDynamoTables: EvidenceBundle",
      "artifactRegistryTable" -> "StorageNames.RequiredDynamoTables: ArtifactRegistry",
      "researcherMetricCacheTable" ->
        "absent: StorageNames.OptionalResearcherMetricCache is optional and unjustified",
      "vectorBucket" -> "s3Vectors.vectorBucket",
      "vectorIndexPrefix" -> "StoragePolicy.vectorIndexPrefix",
      "batchSize" -> "StoragePolicy.batchSize",
      "maxAttempts" -> "StoragePolicy.maxAttempts",
      "baseDelayMillis" -> "StoragePolicy.baseDelayMillis",
      "vectorDimension" -> "VoyageEmbeddingModel.DefaultDimension (the embedding contract)"
    )

  /** The three configured buckets the single-bucket adapter type cannot carry. */
  private def dropped(selected: BucketRole): Vector[(String, String)] =
    BucketRole.known
      .filterNot(_ == selected)
      .map(role =>
        role.name -> ("not representable: storage.config.StorageConfig carries one ordinary-S3 " +
          "bucket and no per-layer bucket fields")
      )
}
