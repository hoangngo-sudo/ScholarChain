package dev.scholarchain.storage.dynamodb

import dev.scholarchain.storage.config.StorageNames
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.Key
import dev.scholarchain.storage.port.TableSchema

/** One DynamoDB table: its keys, the access patterns those keys serve, and whether it has a TTL.
  *
  * `accessPatterns` is documentation that a test asserts against: the gate requires keys to support
  * the *stated* access patterns, so each pattern is written next to the key shape that serves it.
  *
  * `ttlAttribute` is `Some` only for genuinely disposable data (caches, sessions, evidence
  * bundles). The run ledger and the artifact registry are durable and have none.
  */
final case class TableDefinition(
    name: String,
    partitionKey: String,
    sortKey: Option[String],
    accessPatterns: Vector[String],
    ttlAttribute: Option[String]
) {

  /** The schema this definition declares. */
  def schema: TableSchema = TableSchema(name, partitionKey, sortKey)
}

/** The DynamoDB table catalogue.
  *
  * Five tables are required by the assignment. `ResearcherMetricCache` is optional and is offered
  * only when an access pattern justifies it; the pattern is recorded here so the justification is
  * visible rather than assumed.
  */
object DynamoTables {

  val RunLedger: TableDefinition = TableDefinition(
    name = "RunLedger",
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "get one run by id (pk = RUN#<runId>, sk = META)",
      "list the stages of one run in order (query pk = RUN#<runId>, sk begins_with STAGE#)"
    ),
    ttlAttribute = None
  )

  val EntityLinkCache: TableDefinition = TableDefinition(
    name = "EntityLinkCache",
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "list the identity links known for one source entity (query pk = ENTITY#<id>, " +
        "sk begins_with LINK#)"
    ),
    ttlAttribute = Some("expiresAtEpochSeconds")
  )

  val QuerySession: TableDefinition = TableDefinition(
    name = "QuerySession",
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "get one session header (pk = SESSION#<sessionId>, sk = META)",
      "list the turns of one session in order (query pk = SESSION#<sessionId>, " +
        "sk begins_with TURN#)"
    ),
    ttlAttribute = Some("expiresAtEpochSeconds")
  )

  val EvidenceBundle: TableDefinition = TableDefinition(
    name = "EvidenceBundle",
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "get one bundle header (pk = BUNDLE#<bundleId>, sk = META)",
      "list the evidence items of one bundle (query pk = BUNDLE#<bundleId>, " +
        "sk begins_with EVIDENCE#)"
    ),
    ttlAttribute = Some("expiresAtEpochSeconds")
  )

  val ArtifactRegistry: TableDefinition = TableDefinition(
    name = "ArtifactRegistry",
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "get one artifact version (pk = ARTIFACT#<type>, sk = <artifactId>#v<version>)",
      "list the versions of one artifact (query pk = ARTIFACT#<type>, " +
        "sk begins_with <artifactId>#v)"
    ),
    ttlAttribute = None
  )

  /** Optional. Justified only if a measured hot read pattern for researcher metrics exists. */
  val ResearcherMetricCache: TableDefinition = TableDefinition(
    name = StorageNames.OptionalResearcherMetricCache,
    partitionKey = "pk",
    sortKey = Some("sk"),
    accessPatterns = Vector(
      "get the metrics of one researcher in one identity scope (pk = METRIC#<researcherId>, " +
        "sk = SCOPE#<scope>)"
    ),
    ttlAttribute = Some("expiresAtEpochSeconds")
  )

  val Required: Vector[TableDefinition] =
    Vector(RunLedger, EntityLinkCache, QuerySession, EvidenceBundle, ArtifactRegistry)

  val Optional: Vector[TableDefinition] = Vector(ResearcherMetricCache)

  def all(includeOptional: Boolean): Vector[TableDefinition] =
    if (includeOptional) Required ++ Optional else Required

  def byName(name: String): Option[TableDefinition] = (Required ++ Optional).find(_.name == name)
}

/** Concrete key builders for each access pattern.
  *
  * Each builder returns a [[Key]] whose attribute names match the table's schema, so a key cannot
  * be built against the wrong table by accident: the attributes are `pk`/`sk` and the shapes are
  * documented on [[DynamoTables]].
  */
object DynamoKeys {

  private def key(
      partitionParts: Vector[String],
      sortParts: Vector[String]
  ): Either[StorageError, Key] =
    for {
      pk <- StorageKeys.composite(partitionParts: _*)
      sk <- StorageKeys.composite(sortParts: _*)
    } yield Key(
      Vector("pk" -> (StorageValue.Text(pk): StorageValue), "sk" -> StorageValue.Text(sk))
    )

  /** RunLedger header row for a run. */
  def runMeta(runId: String): Either[StorageError, Key] =
    key(Vector("RUN", runId), Vector("META"))

  /** RunLedger stage row. */
  def runStage(runId: String, stage: String): Either[StorageError, Key] =
    key(Vector("RUN", runId), Vector("STAGE", stage))

  /** EntityLinkCache row. */
  def entityLink(
      sourceId: String,
      targetSystem: String,
      targetId: String
  ): Either[StorageError, Key] =
    key(Vector("ENTITY", sourceId), Vector("LINK", targetSystem, targetId))

  /** QuerySession header row. */
  def sessionMeta(sessionId: String): Either[StorageError, Key] =
    key(Vector("SESSION", sessionId), Vector("META"))

  /** QuerySession turn row. The sequence is zero-padded to 12 digits so lexical order matches
    * numeric order far beyond any realistic session length.
    */
  def sessionTurn(sessionId: String, sequence: Long): Either[StorageError, Key] =
    if (sequence < 0L)
      Left(StorageError.IllegalIdentifier(sequence.toString, "turn sequence must be >= 0"))
    else key(Vector("SESSION", sessionId), Vector("TURN", f"$sequence%012d"))

  /** EvidenceBundle header row. */
  def bundleMeta(bundleId: String): Either[StorageError, Key] =
    key(Vector("BUNDLE", bundleId), Vector("META"))

  /** EvidenceBundle item row. */
  def bundleEvidence(bundleId: String, evidenceId: String): Either[StorageError, Key] =
    key(Vector("BUNDLE", bundleId), Vector("EVIDENCE", evidenceId))

  /** ArtifactRegistry row. */
  def artifact(
      artifactType: String,
      artifactId: String,
      version: String
  ): Either[StorageError, Key] =
    key(Vector("ARTIFACT", artifactType), Vector(artifactId, "v" + version))

  /** ResearcherMetricCache row. */
  def researcherMetric(researcherId: String, scope: String): Either[StorageError, Key] =
    key(Vector("METRIC", researcherId), Vector("SCOPE", scope))
}
