package dev.scholarchain.services.core

import scala.collection.mutable

/** A cached response for one idempotency key. */
final case class IdempotencyEntry(
    fingerprint: String,
    status: Int,
    body: String,
    queryId: String,
    storedAtMillis: Long
) {

  /** A reservation has status 0 and no response yet. */
  def isPending: Boolean = status == 0
}

/** The outcome of an idempotency reservation. */
sealed trait IdempotencyLookup extends Product with Serializable

object IdempotencyLookup {
  final case class Replay(entry: IdempotencyEntry) extends IdempotencyLookup
  case object Conflict extends IdempotencyLookup
  case object InProgress extends IdempotencyLookup
  case object Reserved extends IdempotencyLookup
}

/** A bounded, expiring idempotency store.
  *
  * A reservation is atomic: exactly one concurrent caller becomes the leader and runs the work.
  * Other callers replay a completed entry, receive `IN_PROGRESS` while the leader runs, or receive
  * `CONFLICT` when the body differs. There is no check-then-act window.
  */
final class IdempotencyStore(capacity: Int, ttlMillis: Long, clock: () => Long) {

  require(capacity > 0, "the idempotency capacity must be positive")
  require(ttlMillis > 0L, "the idempotency ttl must be positive")

  private val entries = mutable.LinkedHashMap.empty[String, IdempotencyEntry]

  /** Atomically reserve a key, or report what is already there. */
  def reserve(principal: String, key: String, fingerprint: String): IdempotencyLookup =
    synchronized {
      evictExpired()
      val compositeKey = composite(principal, key)
      entries.get(compositeKey) match {
        case None =>
          entries.put(compositeKey, IdempotencyEntry(fingerprint, 0, "", "", clock()))
          IdempotencyLookup.Reserved
        case Some(entry) if entry.fingerprint != fingerprint =>
          IdempotencyLookup.Conflict
        case Some(entry) if entry.isPending =>
          IdempotencyLookup.InProgress
        case Some(entry) =>
          IdempotencyLookup.Replay(entry)
      }
    }

  /** Publish the completed response for a reservation. */
  def complete(principal: String, key: String, entry: IdempotencyEntry): Unit = synchronized {
    val compositeKey = composite(principal, key)
    entries.remove(compositeKey)
    entries.put(compositeKey, entry)
    var done = false
    while (!done && entries.size > capacity) {
      entries.iterator.find(!_._2.isPending).map(_._1) match {
        case Some(evictable) => entries.remove(evictable): Unit
        case None => done = true // never evict a live reservation
      }
    }
  }

  /** Release a reservation after a failure, so a retry may run. */
  def release(principal: String, key: String, fingerprint: String): Unit = synchronized {
    val compositeKey = composite(principal, key)
    entries.get(compositeKey).foreach { entry =>
      if (entry.isPending && entry.fingerprint == fingerprint) entries.remove(compositeKey): Unit
    }
  }

  /** The number of live entries, for tests and metrics. */
  def size: Int = synchronized {
    evictExpired()
    entries.size
  }

  private def evictExpired(): Unit = {
    val now = clock()
    val expired = entries.iterator
      .filter { case (_, entry) => now - entry.storedAtMillis >= ttlMillis }
      .map(_._1)
      .toVector
    expired.foreach(entries.remove)
  }

  private def composite(principal: String, key: String): String = principal + "|" + key
}

/** One evidence item stored with its run-scoped registry id. */
final case class StoredEvidence(
    evidenceId: String,
    bundleEvidenceId: String,
    item: dev.scholarchain.rag.runtime.evidence.EvidenceItem
)

/** One completed workflow run, retained so evidence and explain can be served. */
final case class StoredRun(
    queryId: String,
    result: dev.scholarchain.rag.runtime.WorkflowResult,
    evidence: Vector[StoredEvidence],
    requestId: String,
    traceId: String,
    storedAtMillis: Long
) {

  def evidenceById(id: String): Option[StoredEvidence] = evidence.find(_.evidenceId == id)
}

/** A bounded, expiring run registry.
  *
  * It is the only place the service retains a workflow result. Nothing is written to disk and no
  * request text is logged; an expired run is gone and its evidence id returns `404`.
  */
final class ResultRegistry(capacity: Int, ttlMillis: Long, clock: () => Long) {

  require(capacity > 0, "the result capacity must be positive")
  require(ttlMillis > 0L, "the result ttl must be positive")

  private val runs = mutable.LinkedHashMap.empty[String, StoredRun]
  private val evidenceIndex = mutable.LinkedHashMap.empty[String, String]
  private val aliases = mutable.LinkedHashMap.empty[String, String]
  private var sequence: Long = 0L

  def put(
      queryId: String,
      result: dev.scholarchain.rag.runtime.WorkflowResult,
      requestId: String,
      traceId: String
  ): StoredRun = synchronized {
    evictExpired()
    sequence += 1L
    val nonce = queryId + "#" + sequence.toString
    val items = result.bundle.map(_.items).getOrElse(Vector.empty)
    val evidence = items.zipWithIndex.map { case (item, index) =>
      StoredEvidence(
        evidenceId = Ids.evidenceId(nonce, item.evidenceId, index),
        bundleEvidenceId = item.evidenceId,
        item = item
      )
    }
    val stored = StoredRun(queryId, result, evidence, requestId, traceId, clock())
    removeRun(queryId)
    runs.put(queryId, stored)
    evidence.foreach(entry => evidenceIndex.put(entry.evidenceId, queryId))
    while (runs.size > capacity) {
      val eldestQuery = runs.head._1
      removeRun(eldestQuery)
    }
    stored
  }

  /** Register an additional public id for a stored run.
    *
    * An asynchronous query is accepted under its job id but the workflow's audit id names the run
    * it produced. The alias lets explain resolve the id the caller was actually given.
    */
  def alias(aliasId: String, queryId: String): Unit = synchronized {
    evictExpired()
    if (runs.contains(queryId) && aliasId != queryId) {
      aliases.put(aliasId, queryId): Unit
    }
  }

  def get(queryId: String): Option[StoredRun] = synchronized {
    evictExpired()
    runs.get(queryId).orElse(aliases.get(queryId).flatMap(runs.get))
  }

  def evidence(id: String): Option[(StoredRun, StoredEvidence)] = synchronized {
    evictExpired()
    for {
      queryId <- evidenceIndex.get(id)
      run <- runs.get(queryId)
      entry <- run.evidenceById(id)
    } yield (run, entry)
  }

  def size: Int = synchronized {
    evictExpired()
    runs.size
  }

  private def evictExpired(): Unit = {
    val now = clock()
    val expired = runs.iterator
      .filter { case (_, run) => now - run.storedAtMillis >= ttlMillis }
      .map(_._1)
      .toVector
    expired.foreach(removeRun)
  }

  private def removeRun(queryId: String): Unit = {
    runs.remove(queryId).foreach { run =>
      run.evidence.foreach(entry => evidenceIndex.remove(entry.evidenceId))
      val staleAliases = aliases.iterator.filter(_._2 == queryId).map(_._1).toVector
      staleAliases.foreach(aliases.remove)
    }
  }
}

/** The lifecycle state of an asynchronous query. */
object JobState {
  val Queued: String = "QUEUED"
  val Running: String = "RUNNING"
  val Succeeded: String = "SUCCEEDED"
  val Failed: String = "FAILED"
  val TimedOut: String = "TIMED_OUT"
}

/** One asynchronous job. */
final case class JobRecord(
    jobId: String,
    queryId: String,
    status: String,
    submittedAtEpochMillis: Long,
    startedAtEpochMillis: Option[Long],
    completedAtEpochMillis: Option[Long],
    stage: Option[String],
    errorCode: Option[String],
    errorMessage: Option[String],
    requestId: String,
    traceId: String
) {

  def isTerminal: Boolean =
    status == JobState.Succeeded || status == JobState.Failed || status == JobState.TimedOut
}

/** A bounded, expiring job store. Terminal jobs keep their record until the result TTL expires. */
final class JobStore(capacity: Int, ttlMillis: Long, clock: () => Long) {

  require(capacity > 0, "the job capacity must be positive")

  private val jobs = mutable.LinkedHashMap.empty[String, JobRecord]
  private val monitor = new Object

  def create(record: JobRecord): Unit = synchronized {
    evictExpired()
    jobs.put(record.jobId, record)
    var done = false
    while (!done && jobs.size > capacity) {
      jobs.iterator.find(_._2.isTerminal).map(_._1) match {
        case Some(terminalId) => jobs.remove(terminalId): Unit
        case None => done = true // a running job is never evicted
      }
    }
  }

  def get(jobId: String): Option[JobRecord] = synchronized {
    evictExpired()
    jobs.get(jobId)
  }

  def update(jobId: String, change: JobRecord => JobRecord): Option[JobRecord] = {
    val updated = synchronized {
      jobs.get(jobId).map { current =>
        val next = change(current)
        jobs.put(jobId, next)
        next
      }
    }
    updated.foreach(_ => monitor.synchronized(monitor.notifyAll()))
    updated
  }

  /** Block until `jobId` is terminal or the deadline passes.
    *
    * Used by tests and the local smoke path. The wait is bounded and never busy-loops.
    */
  def await(jobId: String, timeoutMillis: Long): Option[JobRecord] = {
    val deadline = System.currentTimeMillis() + math.max(0L, timeoutMillis)
    var current = get(jobId)
    while (current.exists(job => !job.isTerminal) && System.currentTimeMillis() < deadline) {
      val remaining = deadline - System.currentTimeMillis()
      if (remaining > 0L) {
        monitor.synchronized {
          try monitor.wait(math.min(remaining, 25L))
          catch { case _: InterruptedException => Thread.currentThread().interrupt() }
        }
      }
      current = get(jobId)
    }
    current
  }

  def size: Int = synchronized {
    evictExpired()
    jobs.size
  }

  private def evictExpired(): Unit = {
    val now = clock()
    val expired = jobs.iterator
      .filter { case (_, job) =>
        job.isTerminal && job.completedAtEpochMillis.exists(done => now - done >= ttlMillis)
      }
      .map(_._1)
      .toVector
    expired.foreach(jobs.remove)
  }
}

/** Request counters exposed on `/metrics` when the deployment enables it.
  *
  * Only fixed labels are used. No route parameter, question text or principal is a label, so the
  * metric surface cannot become a side channel.
  */
final class MetricsRegistry {

  private val counters = mutable.LinkedHashMap.empty[String, Long]

  def increment(name: String): Unit = synchronized {
    counters.put(name, counters.getOrElse(name, 0L) + 1L): Unit
  }

  def recordStatus(status: Int): Unit = increment("http_responses_total_" + status.toString)

  def snapshot: Map[String, Long] = synchronized {
    counters.toMap
  }

  /** A Prometheus text exposition. */
  def render: String = {
    val lines = snapshot.toVector.sortBy(_._1).map { case (name, value) =>
      "scholarchain_" + name + " " + value.toString
    }
    lines.mkString("", "\n", "\n")
  }
}
