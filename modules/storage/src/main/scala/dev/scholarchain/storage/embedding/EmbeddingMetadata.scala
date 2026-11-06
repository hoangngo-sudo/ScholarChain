package dev.scholarchain.storage.embedding

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.VectorRecord
import dev.scholarchain.storage.s3vectors.VectorIndexSchema

/** The closed metadata bundle written beside one embedding vector.
  *
  * The bundle is closed on purpose: every field a filter may use travels here, so an index's
  * allowed-key set can be checked before a write rather than discovered by a rejected upsert.
  * `entityId` is the stable id of the entity the vector describes; it is not written under a fixed
  * name but under `primaryIdAttribute`, because each index names its identity attribute differently
  * (`researcherId`, `communityId`, `workId`, `pathId`, `topicId`, ...).
  *
  * @param vectorKey
  *   the stable vector key this metadata describes
  * @param entityId
  *   ScholarChain stable id (`sch1:` + 64 hex) of the entity
  * @param entityKind
  *   the entity kind carried as the vector key's first segment
  * @param primaryIdAttribute
  *   the metadata key under which `entityId` is stored
  * @param documentType
  *   the rendered document type (`researcher-profile`, ...)
  * @param sourceDataset
  *   the dataset the evidence came from (`openalex`, `dblp`, ...)
  * @param modelVersion
  *   the embedding model that produced the vector
  * @param textHash
  *   full lowercase-hex SHA-256 of the rendered text
  * @param runId
  *   the ingestion run that produced the vector
  * @param yearStart
  *   optional first year of the document's window
  * @param yearEnd
  *   optional last year of the document's window
  * @param topicId
  *   optional topic identifier
  * @param institutionId
  *   optional institution identifier
  * @param textRef
  *   optional ordinary-S3 object key that holds the rendered text this vector was built from; it is
  *   written last in the emitted metadata so a reader can rely on the pointer's position
  */
final case class EmbeddingMetadata(
    vectorKey: String,
    entityId: String,
    entityKind: String,
    primaryIdAttribute: String,
    documentType: String,
    sourceDataset: String,
    modelVersion: String,
    textHash: String,
    runId: String,
    yearStart: Option[Int],
    yearEnd: Option[Int],
    topicId: Option[String],
    institutionId: Option[String],
    textRef: Option[String] = None
) {

  /** The flat metadata pairs in deterministic order, with duplicate keys removed.
    *
    * Order is fixed so two runs of the same input render byte-identical metadata: the primary id
    * attribute, then `source`, `documentType`, `modelVersion`, `textHash`, `runId`, then the year
    * window when present, then `topicId` and `institutionId` when present, and `textRef` last when
    * present.
    *
    * `identityScope` is deliberately **not** written here: it is not part of an embedding's
    * identity, and Phase 7's resolved-only scope is already recorded on the graph rows.
    *
    * A key is emitted at most once. When `primaryIdAttribute` is `topicId` or `institutionId`, the
    * optional field of the same name is therefore not repeated: the primary value wins.
    */
  def toVectorMetadata: Vector[(String, String)] = {
    val seen = mutable.LinkedHashSet.empty[String]
    candidates.filter { case (key, value) =>
      key.nonEmpty && !isBlank(value) && seen.add(key)
    }
  }

  /** Problems against the named index's [[VectorIndexSchema]] entry and the metadata policy.
    *
    * Reported: a missing or blank required value, a metadata key the index does not allow, a
    * duplicate key, an oversized or over-count metadata payload, a vector key that does not parse,
    * a vector key whose entity id or kind disagrees with this bundle, and a year window whose start
    * is after its end. An empty vector means the bundle is well formed and may be planned.
    *
    * `textRef` is optional here on purpose: planning runs before the document is written to
    * ordinary S3, so a bundle cannot require a pointer it does not yet have. When a pointer is
    * present it must be non-blank, live under the semantic-context prefix and contain neither `#`
    * nor whitespace. The "no pointer" case is enforced later by
    * [[dev.scholarchain.storage.s3vectors.VectorBatchPlanner]] for indexes whose `requiresTextRef`
    * is true.
    */
  def problems(index: String): Vector[String] = {
    val out = Vector.newBuilder[String]
    def add(problem: String): Unit = {
      out += problem
      ()
    }

    requiredFields.foreach { case (label, value) =>
      if (isBlank(value)) add(label + " is missing or blank")
    }

    // `toVectorMetadata` already emits each key once (the primary id attribute wins a collision
    // with `topicId`/`institutionId`). Re-check the emitted list anyway, so a future change to the
    // emission rule cannot introduce a duplicate without a problem being reported.
    val emitted = toVectorMetadata
    emitted
      .map(_._1)
      .groupBy(identity)
      .toVector
      .sortBy(_._1)
      .foreach { case (key, occurrences) =>
        if (occurrences.size > 1)
          add("metadata key '" + key + "' is emitted " + occurrences.size.toString + " times")
      }

    // A primary id attribute that shadows a fixed key would silently replace a value that is not
    // an identity, so it is a problem rather than a permutation.
    if (reservedKeys.contains(primaryIdAttribute))
      add(
        "primary id attribute '" + String.valueOf(primaryIdAttribute) +
          "' collides with a reserved metadata key"
      )

    // Reuse the Phase 7 policy: key count, per-value byte cap and total byte cap.
    VectorRecord(vectorKey, Vector.empty, emitted, None).metadataProblems.foreach(add)

    VectorIndexSchema.byName(index) match {
      case None => add("index '" + index + "' has no declared schema")
      case Some(definition) =>
        val unknown = emitted
          .map(_._1)
          .distinct
          .filterNot(definition.allowedMetadataKeys.contains)
          .sorted
        if (unknown.nonEmpty)
          add("metadata keys not allowed by " + definition.name + ": " + unknown.mkString(", "))
    }

    textRef.foreach { value =>
      if (isBlank(value)) add("text ref is blank")
      else {
        if (!value.startsWith(SemanticDocumentStore.Prefix + "/"))
          add(
            "text ref '" + value + "' does not start with " + SemanticDocumentStore.Prefix + "/"
          )
        if (value.contains("#") || value.exists(_.isWhitespace))
          add("text ref '" + value + "' must not contain '#' or whitespace")
        // Guard: after the Phase 8 allow-list extension every index accepts `textRef`, so this
        // only fires if a future index forgets it. The planner would reject such a record anyway.
        VectorIndexSchema.byName(index).foreach { definition =>
          if (!definition.allowedMetadataKeys.contains("textRef"))
            add("metadata keys not allowed by " + definition.name + ": textRef")
        }
        ()
      }
    }

    StorageKeys.validateVectorKey(vectorKey) match {
      case Left(error) => add(error.message)
      case Right(_) =>
        val parts = vectorKey.split(StorageKeys.Delimiter.toString, -1).toVector
        if (parts.size == 3) {
          if (!isBlank(entityKind) && parts(0) != entityKind)
            add(
              "vector key entity kind '" + parts(0) + "' does not match entityKind '" +
                entityKind + "'"
            )
          if (!isBlank(entityId) && parts(1) != entityId)
            add(
              "vector key entity id '" + parts(1) + "' does not match entityId '" + entityId + "'"
            )
        }
    }

    (yearStart, yearEnd) match {
      case (Some(start), Some(end)) if start > end =>
        add("yearStart " + start.toString + " is after yearEnd " + end.toString)
      case _ => ()
    }

    out.result()
  }

  /** True when [[problems]] is empty for the named index. */
  def isWellFormedFor(index: String): Boolean = problems(index).isEmpty

  /** Every pair the bundle would like to write, in order, before duplicate removal. */
  private def candidates: Vector[(String, String)] = {
    val builder = Vector.newBuilder[(String, String)]
    if (!isBlank(primaryIdAttribute) && !isBlank(entityId)) {
      builder += (primaryIdAttribute -> entityId)
      ()
    }
    builder += ("source" -> sourceDataset)
    builder += ("documentType" -> documentType)
    builder += ("modelVersion" -> modelVersion)
    builder += ("textHash" -> textHash)
    builder += ("runId" -> runId)
    yearStart.foreach(value => builder += ("yearStart" -> value.toString))
    yearEnd.foreach(value => builder += ("yearEnd" -> value.toString))
    topicId.foreach(value => builder += ("topicId" -> value))
    institutionId.foreach(value => builder += ("institutionId" -> value))
    textRef.foreach { value =>
      if (!isBlank(value)) builder += ("textRef" -> value)
    }
    builder.result()
  }

  private def requiredFields: Vector[(String, String)] =
    Vector(
      "vector key" -> vectorKey,
      "entity id" -> entityId,
      "entity kind" -> entityKind,
      "primary id attribute" -> primaryIdAttribute,
      "document type" -> documentType,
      "source dataset" -> sourceDataset,
      "model version" -> modelVersion,
      "text hash" -> textHash,
      "run id" -> runId
    )

  /** The keys this bundle writes on its own, besides the primary id attribute. */
  private def reservedKeys: Set[String] =
    Set(
      "source",
      "documentType",
      "modelVersion",
      "textHash",
      "runId",
      "yearStart",
      "yearEnd",
      "textRef"
    )

  private def isBlank(value: String): Boolean = value == null || value.trim.isEmpty
}
