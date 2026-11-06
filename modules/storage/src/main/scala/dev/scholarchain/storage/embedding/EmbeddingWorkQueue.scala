package dev.scholarchain.storage.embedding

import scala.collection.mutable

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.s3vectors.VectorIndexSchema

/** One candidate embedding, as offered by a manifest.
  *
  * `entityKey` is the ledger identity. When it is absent the identity is
  * `documentType + "#" + entityId`, so two document types rendered for the same entity never share
  * a ledger entry by accident.
  */
final case class EmbeddingWorkItem(
    entityKind: String,
    entityId: String,
    primaryIdAttribute: String,
    index: String,
    documentType: String,
    sourceDataset: String,
    modelVersion: String,
    runId: String,
    text: String,
    yearStart: Option[Int] = None,
    yearEnd: Option[Int] = None,
    topicId: Option[String] = None,
    institutionId: Option[String] = None,
    entityKey: Option[String] = None
) {

  /** The ledger identity of this item. */
  def ledgerKey: String = entityKey.getOrElse(documentType + "#" + entityId)
}

/** One accepted item with everything the pipeline needs to embed and write it. */
final case class PlannedEmbedding(
    item: EmbeddingWorkItem,
    fingerprint: EmbeddingFingerprint,
    decision: LedgerDecision,
    metadata: EmbeddingMetadata
)

/** The result of planning one embedding run.
  *
  * `offered = toEmbed + skippedUnchanged + rejected` holds by construction, because every offered
  * item is classified exactly once. The identity is asserted by [[isReconciled]] and by tests.
  */
final case class EmbeddingWorkPlan(
    toEmbed: Vector[PlannedEmbedding],
    skippedUnchanged: Vector[PlannedEmbedding],
    batches: Vector[Vector[PlannedEmbedding]],
    rejected: Vector[RejectedRecord],
    offered: Long
) {

  /** Whether `offered = toEmbed + skippedUnchanged + rejected`. */
  def isReconciled: Boolean =
    offered == toEmbed.size.toLong + skippedUnchanged.size.toLong + rejected.size.toLong

  /** The reconciliation identity, rendered for diagnostics. */
  def reconciliationLine: String =
    "offered=" + offered.toString + " toEmbed=" + toEmbed.size.toString +
      " skippedUnchanged=" + skippedUnchanged.size.toString +
      " rejected=" + rejected.size.toString
}

/** Validates embedding work items and partitions them into a bounded, reconcileable plan.
  *
  * ## Order of work
  *
  * Items are validated in a fixed order: declared index, a document type that matches that index,
  * non-blank text, stable `sch1:` entity id, a computable fingerprint, and metadata that satisfies
  * the index's contract. A failure at any step becomes a [[RejectedRecord]] carrying the item's
  * ledger key (or a row label when the key is unusable) and the reason. Rejected items are never
  * dropped silently.
  *
  * ## Duplicates
  *
  * Within one call the first valid item for an entity key wins; later items with the same key are
  * rejected with a fixed reason. Across calls, the stable vector key plus the content-hash ledger
  * make a reload a skip rather than a duplicate.
  *
  * ## Planning writes nothing
  *
  * [[plan]] only asks the ledger what it knows; it never records a fingerprint. Recording is the
  * pipeline's job, performed after the vector was actually written, so a plan cannot claim an
  * embedding that was never produced.
  */
object EmbeddingWorkQueue {

  /** The reason recorded for a later duplicate entity key inside one call. */
  val DuplicateEntityKeyReason: String = "duplicate entityKey in this batch"

  /** Plan one bounded embedding run. */
  def plan(
      items: Vector[EmbeddingWorkItem],
      ledger: ContentHashLedger,
      batchSize: Int
  ): Either[StorageError, EmbeddingWorkPlan] =
    if (batchSize <= 0) {
      // A non-positive batch size would otherwise accept every item and submit nothing, which
      // reports a plan that cannot be executed. Reject every item instead of lying.
      val rejected = items.zipWithIndex.map { case (item, offset) =>
        RejectedRecord(
          labelOf(item, offset),
          "batch size must be positive, found " + batchSize.toString +
            "; no vectors were embedded"
        )
      }
      Right(
        EmbeddingWorkPlan(
          toEmbed = Vector.empty,
          skippedUnchanged = Vector.empty,
          batches = Vector.empty,
          rejected = rejected,
          offered = items.size.toLong
        )
      )
    } else {
      val toEmbed = Vector.newBuilder[PlannedEmbedding]
      val skipped = Vector.newBuilder[PlannedEmbedding]
      val rejected = Vector.newBuilder[RejectedRecord]
      val seenKeys = mutable.HashSet.empty[String]
      var failure: Option[StorageError] = None

      var offset = 0
      while (offset < items.size && failure.isEmpty) {
        val item = items(offset)
        if (item == null) {
          rejected += RejectedRecord("row-" + offset.toString, "work item is null")
        } else {
          val key = item.ledgerKey
          prepare(item, key) match {
            case Left(reason) => rejected += RejectedRecord(labelOf(item, offset), reason)
            case Right((fingerprint, metadata)) =>
              if (!seenKeys.add(key)) {
                rejected += RejectedRecord(key, DuplicateEntityKeyReason)
              } else
                ledger.find(key) match {
                  case Left(error) => failure = Some(error)
                  case Right(previous) =>
                    ContentHashLedger.decide(key, previous, fingerprint) match {
                      case Left(error) => failure = Some(error)
                      case Right(decision) =>
                        val planned = PlannedEmbedding(item, fingerprint, decision, metadata)
                        if (decision == LedgerDecision.SkipUnchanged) skipped += planned
                        else toEmbed += planned
                    }
                }
          }
        }
        offset += 1
      }

      failure match {
        case Some(error) => Left(error)
        case None =>
          val embed = toEmbed.result()
          Right(
            EmbeddingWorkPlan(
              toEmbed = embed,
              skippedUnchanged = skipped.result(),
              batches = embed.grouped(batchSize).toVector,
              rejected = rejected.result(),
              offered = items.size.toLong
            )
          )
      }
    }

  private def prepare(
      item: EmbeddingWorkItem,
      key: String
  ): Either[String, (EmbeddingFingerprint, EmbeddingMetadata)] =
    VectorIndexSchema.byName(item.index) match {
      case None =>
        Left("index '" + String.valueOf(item.index) + "' has no declared schema")
      case Some(definition) =>
        if (item.documentType != definition.documentType)
          Left(
            "document type '" + String.valueOf(item.documentType) + "' does not match index '" +
              definition.name + "' document type '" + definition.documentType + "'"
          )
        else if (item.text == null || item.text.trim.isEmpty) Left("text is missing or blank")
        else
          StorageKeys.requireStableId(item.entityId) match {
            case Left(error) => Left(error.message)
            case Right(_) =>
              if (key == null || key.trim.isEmpty) Left("entity key is missing or blank")
              else {
                val textHash = EmbeddingFingerprint.textHashOf(item.text)
                EmbeddingFingerprint
                  .fingerprint(item.entityKind, item.entityId, item.modelVersion, textHash)
                  .left
                  .map(_.message)
                  .flatMap { fingerprint =>
                    val metadata = metadataOf(item, fingerprint)
                    val problems = metadata.problems(definition.name)
                    if (problems.isEmpty) Right((fingerprint, metadata))
                    else Left(problems.mkString("; "))
                  }
              }
          }
    }

  private def metadataOf(
      item: EmbeddingWorkItem,
      fingerprint: EmbeddingFingerprint
  ): EmbeddingMetadata =
    EmbeddingMetadata(
      vectorKey = fingerprint.vectorKey,
      entityId = item.entityId,
      entityKind = item.entityKind,
      primaryIdAttribute = item.primaryIdAttribute,
      documentType = item.documentType,
      sourceDataset = item.sourceDataset,
      modelVersion = item.modelVersion,
      textHash = fingerprint.textHash,
      runId = item.runId,
      yearStart = item.yearStart,
      yearEnd = item.yearEnd,
      topicId = item.topicId,
      institutionId = item.institutionId
    )

  private def labelOf(item: EmbeddingWorkItem, offset: Int): String =
    if (item == null) "row-" + offset.toString
    else {
      val key = item.ledgerKey
      if (key == null || key.trim.isEmpty) "row-" + offset.toString else key
    }
}
