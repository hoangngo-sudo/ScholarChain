package dev.scholarchain.spark.io

import org.apache.spark.rdd.RDD
import org.apache.spark.storage.StorageLevel

import scala.reflect.ClassTag

/** The typed result of reading one input artefact: the decoded records and the refused lines.
  *
  * Both views come from one persisted `RDD[Either[Reject, T]]`, so a job that counts records,
  * counts rejects and then joins the records parses each line once instead of once per action. The
  * persistence level is `MEMORY_AND_DISK` because the Phase 4/5 artefacts are bounded (RR1: 41
  * files, 238,260 bytes) and a cached parse is cheaper than a second pass, but a larger input must
  * still be able to spill instead of failing the job.
  *
  * The class is a `final class`, not a case class: it holds RDDs, for which structural equality
  * would be meaningless.
  */
final class ReadResult[T] private[io] (
    val entity: String,
    private val decoded: RDD[Either[Reject, T]]
)(implicit tag: ClassTag[T]) {

  /** The decoded records. */
  def records: RDD[T] = decoded.flatMap {
    case Right(value) => Iterator.single(value)
    case Left(_) => Iterator.empty
  }

  /** The refused lines, each addressed by file and line number. */
  def rejects: RDD[Reject] = decoded.flatMap {
    case Left(reject) => Iterator.single(reject)
    case Right(_) => Iterator.empty
  }

  /** The number of decoded records. Runs a Spark job. */
  def recordCount: Long = records.count()

  /** The number of refused lines. Runs a Spark job. */
  def rejectCount: Long = rejects.count()

  /** A bounded look at the records. `limit` is required and is stated by the caller. */
  def takeRecords(limit: Int): Array[T] = records.take(limit)

  /** A bounded look at the refuses. `limit` is required and is stated by the caller. */
  def takeRejects(limit: Int): Array[Reject] = rejects.take(limit)

  /** Release the cached parse. Callers do this at the end of a job; a stopped session releases it
    * anyway.
    */
  def release(): Unit = decoded.unpersist()
}

object ReadResult {

  /** Wrap a decoded RDD, persisting it once so the two views do not re-parse the input. */
  def from[T: ClassTag](entity: String, decoded: RDD[Either[Reject, T]]): ReadResult[T] = {
    val persisted = decoded.persist(StorageLevel.MEMORY_AND_DISK)
    new ReadResult[T](entity, persisted)
  }

  /** An empty result, used for an artefact the run legitimately does not carry. */
  def empty[T: ClassTag](entity: String, rdd: RDD[T]): ReadResult[T] =
    from(entity, rdd.map(value => Right(value): Either[Reject, T]))
}
