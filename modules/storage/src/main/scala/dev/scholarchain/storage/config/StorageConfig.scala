package dev.scholarchain.storage.config

import dev.scholarchain.storage.error.StorageError

/** The configuration every adapter needs, with **no credential material**.
  *
  * Credentials are never a field here. The AWS SDK default credential chain (or an explicit
  * `Secrets Manager`-sourced provider supplied by the caller) resolves them at run time; Phase 7
  * reads no secret and stores none. A configuration file that carried a key would be a defect, and
  * keeping credentials off this type makes that defect impossible to express.
  *
  * Sanity bounds on `batchSize`, `maxAttempts` and `baseDelayMillis` are **policy**, chosen to keep
  * a bounded integration run small. They are not AWS service quotas; the S9 report cites the real
  * limits from current documentation.
  */
final case class StorageConfig(
    region: String,
    bucket: String,
    prefixes: Map[String, String],
    runLedgerTable: String,
    entityLinkCacheTable: String,
    querySessionTable: String,
    evidenceBundleTable: String,
    artifactRegistryTable: String,
    researcherMetricCacheTable: Option[String],
    vectorBucket: String,
    vectorIndexPrefix: String,
    batchSize: Int,
    maxAttempts: Int,
    baseDelayMillis: Long,
    vectorDimension: Int
) {

  /** The prefix path for a named prefix, or `None` when the configuration omits it. */
  def prefix(name: String): Option[String] = prefixes.get(name)

  /** Every configuration problem, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val problems = Vector.newBuilder[String]
    if (isBlank(region)) problems += "region is blank"
    if (isBlank(bucket)) problems += "bucket is blank"
    StorageNames.S3Prefixes.foreach { name =>
      prefixes.get(name) match {
        case None => problems += "missing S3 prefix '" + name + "'"
        case Some(path) if isBlank(path) => problems += "S3 prefix '" + name + "' is blank"
        case Some(_) => ()
      }
    }
    val tables = Vector(
      "runLedgerTable" -> runLedgerTable,
      "entityLinkCacheTable" -> entityLinkCacheTable,
      "querySessionTable" -> querySessionTable,
      "evidenceBundleTable" -> evidenceBundleTable,
      "artifactRegistryTable" -> artifactRegistryTable
    )
    tables.foreach { case (label, value) =>
      if (isBlank(value)) problems += label + " is blank"
    }
    researcherMetricCacheTable.foreach { value =>
      if (isBlank(value)) problems += "researcherMetricCacheTable is present but blank"
    }
    if (isBlank(vectorBucket)) problems += "vectorBucket is blank"
    if (isBlank(vectorIndexPrefix)) problems += "vectorIndexPrefix is blank"
    if (batchSize < 1 || batchSize > 100)
      problems += "batchSize must be in [1, 100], found " + batchSize.toString
    if (maxAttempts < 1 || maxAttempts > 20)
      problems += "maxAttempts must be in [1, 20], found " + maxAttempts.toString
    if (baseDelayMillis < 0L)
      problems += "baseDelayMillis must be >= 0, found " + baseDelayMillis.toString
    if (vectorDimension < 1)
      problems += "vectorDimension must be positive, found " + vectorDimension.toString
    else if (vectorDimension > 4096)
      problems += "vectorDimension must be <= 4096 (S3 Vectors limit), found " +
        vectorDimension.toString
    problems.result()
  }

  /** True when [[problems]] is empty. */
  def isValid: Boolean = problems.isEmpty

  /** Fail loudly before any adapter touches a backend. */
  def requireValid(): Unit =
    if (!isValid)
      throw new IllegalArgumentException(StorageError.InvalidConfiguration(problems).message)

  /** Fail with a typed error instead of throwing. */
  def validated: Either[StorageError, StorageConfig] =
    if (isValid) Right(this) else Left(StorageError.InvalidConfiguration(problems))

  /** Whether the optional metric-cache table is configured. */
  def hasResearcherMetricCache: Boolean = researcherMetricCacheTable.isDefined

  private def isBlank(value: String): Boolean = value == null || value.trim.isEmpty
}

object StorageConfig {

  /** A valid configuration for local tests and fakes.
    *
    * It names no real bucket or table in a way that implies a resource exists: the values are
    * placeholders. It carries no credential.
    */
  val localPlaceholder: StorageConfig = StorageConfig(
    region = "local-placeholder",
    bucket = "scholarchain-local-placeholder",
    prefixes = StorageNames.S3Prefixes.map(name => name -> ("local/" + name)).toMap,
    runLedgerTable = "RunLedger",
    entityLinkCacheTable = "EntityLinkCache",
    querySessionTable = "QuerySession",
    evidenceBundleTable = "EvidenceBundle",
    artifactRegistryTable = "ArtifactRegistry",
    researcherMetricCacheTable = None,
    vectorBucket = "scholarchain-vectors-local-placeholder",
    vectorIndexPrefix = "local",
    batchSize = 25,
    maxAttempts = 3,
    baseDelayMillis = 50L,
    vectorDimension = 8
  )
}
