package dev.scholarchain.storage.s3vectors

import dev.scholarchain.storage.ids.StorageKeys
import dev.scholarchain.storage.model.RejectedRecord
import dev.scholarchain.storage.model.VectorRecord

/** The result of planning a vector upsert: batches to write, duplicates skipped, rows rejected. */
final case class VectorPlan(
    accepted: Vector[VectorRecord],
    batches: Vector[Vector[VectorRecord]],
    skippedDuplicates: Long,
    rejected: Vector[RejectedRecord]
) {

  /** Whether `offered = accepted + skippedDuplicates + rejected`. */
  def isReconciled(offered: Long): Boolean =
    offered == accepted.size.toLong + skippedDuplicates + rejected.size.toLong
}

/** Validates vector records and groups them into write batches.
  *
  * ## Duplicate keys
  *
  * Within one upsert call the **last** record for a key wins; earlier records for the same key are
  * counted as `skippedDuplicates`, not silently overwritten without a trace. Across calls the
  * stable key makes an identical reload overwrite the same vector, which is the idempotency the
  * assignment requires.
  *
  * ## Malformed metadata
  *
  * A record is rejected when its metadata is too large, carries a key the index does not allow, or
  * when the index requires long-text-behind-a-reference and the record has none. Rejections carry
  * the vector key and a reason.
  */
object VectorBatchPlanner {

  /** Plan an upsert for one index. */
  def plan(index: String, records: Vector[VectorRecord], batchSize: Int): VectorPlan = {
    if (batchSize <= 0) {
      // A non-positive batch size would otherwise accept every record and submit nothing, which
      // reports written == attempted while zero vectors were sent. Reject instead of lying.
      val rejected = records.zipWithIndex.map { case (record, offset) =>
        RejectedRecord(
          keyLabel(record, offset),
          "batch size must be positive, found " + batchSize.toString +
            "; no vectors were written"
        )
      }
      VectorPlan(Vector.empty, Vector.empty, 0L, rejected)
    } else {
      val definition = VectorIndexSchema.byName(index)
      val rejected = Vector.newBuilder[RejectedRecord]
      val valid = Vector.newBuilder[(Int, VectorRecord)]

      records.zipWithIndex.foreach { case (record, offset) =>
        problems(index, definition, record) match {
          case Some(reason) => rejected += RejectedRecord(keyLabel(record, offset), reason)
          case None => valid += (offset -> record)
        }
      }

      val validated = valid.result()

      // Keep the last occurrence of each key; count the earlier ones as skipped duplicates.
      val lastOffsetByKey = validated.groupBy(_._2.key).map { case (key, entries) =>
        key -> entries.map(_._1).max
      }

      val accepted = Vector.newBuilder[VectorRecord]
      var skipped = 0L
      validated.foreach { case (offset, record) =>
        if (lastOffsetByKey.getOrElse(record.key, -1) == offset) accepted += record
        else skipped += 1L
      }

      val acceptedRecords = accepted.result()
      val batches = acceptedRecords.grouped(batchSize).toVector

      VectorPlan(acceptedRecords, batches, skipped, rejected.result())
    }
  }

  private def problems(
      index: String,
      definition: Option[IndexDefinition],
      record: VectorRecord
  ): Option[String] = {
    val metadataProblems = record.metadataProblems
    if (record.key.trim.isEmpty) Some("vector key is blank")
    else if (record.embedding.isEmpty) Some("embedding is empty")
    else if (metadataProblems.nonEmpty) Some(metadataProblems.mkString("; "))
    else
      StorageKeys.validateVectorKey(record.key) match {
        case Left(error) => Some(error.message)
        case Right(_) =>
          definition match {
            case None => Some("index '" + index + "' has no declared schema")
            case Some(defn) =>
              val unknown = record.metadata.map(_._1).filterNot(defn.allowedMetadataKeys.contains)
              if (unknown.nonEmpty)
                Some("metadata keys not allowed by " + defn.name + ": " + unknown.mkString(", "))
              else if (defn.requiresTextRef && record.textRef.forall(_.trim.isEmpty))
                Some(
                  defn.name + " requires a textRef to ordinary S3; long text may not be metadata"
                )
              else None
          }
      }
  }

  private def keyLabel(record: VectorRecord, offset: Int): String =
    if (record.key.trim.nonEmpty) record.key else "row-" + offset.toString
}
