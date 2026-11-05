package dev.scholarchain.storage.model

/** A record that a loader deliberately refused to write, with the reason.
  *
  * Rejected records are **recorded**, never silently dropped. A load that rejects a record and does
  * not name it is indistinguishable from a load that wrote it.
  */
final case class RejectedRecord(key: String, reason: String)

/** The measured outcome of one load into one target.
  *
  * Counts are measured, not assumed. `attempted = written + skipped + rejected` holds by
  * construction and is asserted by [[LoadResult.requireReconciled]].
  */
final case class LoadResult(
    target: String,
    table: String,
    attempted: Long,
    written: Long,
    skipped: Long,
    rejected: Vector[RejectedRecord]
) {

  /** The number of rejected records. */
  def rejectedCount: Long = rejected.size.toLong

  /** The reconciliation identity, rendered for diagnostics. */
  def reconciliationLine: String =
    "attempted=" + attempted.toString + " written=" + written.toString +
      " skipped=" + skipped.toString + " rejected=" + rejectedCount.toString

  /** Whether `attempted = written + skipped + rejected`. */
  def isReconciled: Boolean = attempted == written + skipped + rejectedCount

  /** Throw if the identity does not hold.
    *
    * Not called on the Phase 7 production paths, which return a typed error instead of throwing;
    * kept as a defensive helper and used by tests.
    */
  def requireReconciled(): Unit =
    if (!isReconciled)
      throw new IllegalStateException(
        "load counters do not reconcile for " + target + "/" + table + ": " + reconciliationLine
      )
}

object LoadResult {

  /** An empty result, used when a source has no rows. */
  def empty(target: String, table: String): LoadResult =
    LoadResult(target, table, 0L, 0L, 0L, Vector.empty)
}
