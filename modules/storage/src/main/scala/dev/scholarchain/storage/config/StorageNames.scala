package dev.scholarchain.storage.config

/** The fixed names Phase 7 must honour. These are contracts from the assignment, not defaults.
  *
  * Keeping them in one object lets a contract test assert that the code uses exactly the names the
  * assignment requires, and lets a reviewer diff the names against the README without reading every
  * adapter.
  */
object StorageNames {

  /** The six ordinary-S3 prefixes the assignment requires. */
  val S3Prefixes: Vector[String] =
    Vector("raw", "curated", "graph", "semantic-context", "reports", "logs")

  /** The five required S3 Vectors indexes, in assignment order. */
  val RequiredVectorIndexes: Vector[String] =
    Vector(
      "researcher-profile-v1",
      "collaboration-community-v1",
      "paper-abstract-v1",
      "collaboration-path-v1",
      "topic-institution-summary-v1"
    )

  /** The five required DynamoDB tables. */
  val RequiredDynamoTables: Vector[String] =
    Vector("RunLedger", "EntityLinkCache", "QuerySession", "EvidenceBundle", "ArtifactRegistry")

  /** The one optional DynamoDB table, implemented only when an access pattern justifies it. */
  val OptionalResearcherMetricCache: String = "ResearcherMetricCache"

  /** The Neptune vertex labels the graph model exposes: the five assignment labels plus
    * `SourceRecord`, the sixth label ratified as Option C1 on 2026-11-12 so `DERIVED_FROM` can
    * target a real vertex. `SourceRecord` is defined and empty today; no Phase 6 job emits it.
    */
  val NeptuneVertexLabels: Vector[String] =
    Vector("Researcher", "Work", "Venue", "Institution", "Topic", "SourceRecord")

  /** The eight Neptune relationship types the assignment requires. */
  val NeptuneRelationshipTypes: Vector[String] =
    Vector(
      "AUTHORED",
      "COAUTHORED_WITH",
      "PUBLISHED_IN",
      "AFFILIATED_WITH",
      "HAS_TOPIC",
      "RESOLVES_TO",
      "DERIVED_FROM",
      "SUPPORTED_BY"
    )
}
