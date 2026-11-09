package dev.scholarchain.services.service

import java.util.concurrent.ExecutorService

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{
  ApiError,
  ErrorCode,
  QueryAcceptedResponse,
  QueryRequest,
  QueryResponse,
  Responses
}
import dev.scholarchain.services.auth.Principal
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.core.{
  CallContext,
  CircuitBreaker,
  IdempotencyEntry,
  IdempotencyLookup,
  IdempotencyStore,
  Ids,
  JobRecord,
  JobState,
  JobStore,
  MetricsRegistry,
  ResultRegistry
}
import dev.scholarchain.services.workflow.{GatewayFailure, WorkflowGateway}
import upickle.default.{read, write}

/** The outcome of a POST `/v1/query`. */
sealed trait QueryOutcome extends Product with Serializable

object QueryOutcome {

  final case class Synchronous(response: QueryResponse) extends QueryOutcome

  final case class Accepted(response: QueryAcceptedResponse) extends QueryOutcome

  /** A replayed idempotent response, returned verbatim. */
  final case class Replay(status: Int, body: String, queryId: String) extends QueryOutcome
}

/** Request validation and the synchronous path.
  *
  * The asynchronous path shares the same validation and the same gateway; it only differs in where
  * the work runs and what is returned.
  */
final class QueryService(
    config: ServiceConfig,
    gateway: WorkflowGateway,
    registry: ResultRegistry,
    idempotency: IdempotencyStore,
    circuit: CircuitBreaker,
    metrics: MetricsRegistry,
    asyncRunner: AsyncQueryRunner,
    clock: () => Long
) {

  import QueryService._

  /** Validate a request into `(question, mode)`. */
  def validate(request: QueryRequest): Either[ApiError, (String, String)] = {
    if (request == null) return Left(ApiError.invalidJson("the request body is empty"))
    val question = Option(request.question).getOrElse("")
    if (question.trim.isEmpty)
      return Left(ApiError.validation("question must not be blank"))
    if (question.length > MaxQuestionChars)
      return Left(
        ApiError.validation(
          "question must be at most " + MaxQuestionChars.toString + " characters"
        )
      )
    val mode = request.mode.map(_.trim.toLowerCase(java.util.Locale.ROOT)).getOrElse(SyncMode)
    mode match {
      case SyncMode | AsyncMode => Right(question -> mode)
      case other =>
        Left(
          ApiError.unsupportedConstraint(
            "mode must be 'sync' or 'async'",
            Vector("received: " + other.take(32).map(ch => if (ch.isLetterOrDigit) ch else '?'))
          )
        )
    }
  }

  /** Validate an idempotency key. */
  def validateIdempotencyKey(key: Option[String]): Either[ApiError, Option[String]] =
    key match {
      case None => Right(None)
      case Some(value) =>
        val trimmed = value.trim
        val valid =
          trimmed.length >= MinIdempotencyKeyLength &&
            trimmed.length <= MaxIdempotencyKeyLength &&
            trimmed.forall(ch => ch.isLetterOrDigit || ch == '-' || ch == '_' || ch == ':')
        if (valid) Right(Some(trimmed))
        else
          Left(
            ApiError.validation(
              "Idempotency-Key must be " + MinIdempotencyKeyLength.toString + ".." +
                MaxIdempotencyKeyLength.toString +
                " characters of letters, digits, '-', '_' or ':'"
            )
          )
    }

  /** Answer or accept a query. */
  def query(
      request: QueryRequest,
      idempotencyKey: Option[String],
      principal: Principal,
      context: CallContext
  ): Either[ApiError, QueryOutcome] =
    for {
      validated <- validate(request)
      key <- validateIdempotencyKey(idempotencyKey)
      outcome <- execute(validated._1, validated._2, key, principal, context)
    } yield outcome

  private def execute(
      question: String,
      mode: String,
      key: Option[String],
      principal: Principal,
      context: CallContext
  ): Either[ApiError, QueryOutcome] = {
    val fingerprint = Ids.fingerprint(question, mode)
    val maybeKey: Option[String] = key match {
      case None => None
      case Some(value) =>
        idempotency.reserve(principal.subject, value, fingerprint) match {
          case IdempotencyLookup.Replay(entry) =>
            return Right(replayOutcome(entry, context))
          case IdempotencyLookup.Conflict =>
            return Left(
              ApiError(
                ErrorCode.IdempotencyConflict,
                "this Idempotency-Key was already used with a different request body"
              )
            )
          case IdempotencyLookup.InProgress =>
            return Left(
              ApiError(
                ErrorCode.IdempotencyInProgress,
                "a request with this Idempotency-Key is still in progress"
              )
            )
          case IdempotencyLookup.Reserved => Some(value)
        }
    }

    val outcome: Either[ApiError, QueryOutcome] =
      try {
        if (mode == AsyncMode) submitAsync(question, maybeKey, principal, context)
        else runSynchronously(question, maybeKey, principal, context)
      } catch {
        case error: Throwable =>
          maybeKey.foreach(value => idempotency.release(principal.subject, value, fingerprint))
          throw error
      }

    outcome match {
      case Right(result) =>
        maybeKey.foreach(value => completeReservation(principal, value, fingerprint, result))
        Right(result)
      case Left(error) =>
        maybeKey.foreach(value => idempotency.release(principal.subject, value, fingerprint))
        Left(error)
    }
  }

  private def completeReservation(
      principal: Principal,
      key: String,
      fingerprint: String,
      result: QueryOutcome
  ): Unit = {
    val entry = result match {
      case QueryOutcome.Synchronous(response) =>
        Some(
          IdempotencyEntry(
            fingerprint = fingerprint,
            status = 200,
            body = write(response),
            queryId = response.queryId,
            storedAtMillis = clock()
          )
        )
      case QueryOutcome.Accepted(response) =>
        Some(
          IdempotencyEntry(
            fingerprint = fingerprint,
            status = 202,
            body = write(response),
            queryId = response.queryId,
            storedAtMillis = clock()
          )
        )
      case _: QueryOutcome.Replay => None
    }
    entry.foreach(value => idempotency.complete(principal.subject, key, value))
  }

  /** Replay a stored response with the current call's correlation ids. */
  private def replayOutcome(entry: IdempotencyEntry, context: CallContext): QueryOutcome = {
    val body =
      entry.status match {
        case 200 =>
          write(
            read[QueryResponse](entry.body)
              .copy(requestId = context.requestId, traceId = context.traceId)
          )
        case 202 =>
          write(
            read[QueryAcceptedResponse](entry.body)
              .copy(requestId = context.requestId, traceId = context.traceId)
          )
        case _ => entry.body
      }
    QueryOutcome.Replay(entry.status, body, entry.queryId)
  }

  private def runSynchronously(
      question: String,
      key: Option[String],
      principal: Principal,
      context: CallContext
  ): Either[ApiError, QueryOutcome] = {
    metrics.increment("query_requests_total")
    metrics.increment("query_sync_total")
    if (!circuit.allow()) {
      metrics.increment("circuit_open_total")
      return Left(ApiError(ErrorCode.CircuitOpen, "the workflow circuit is open"))
    }
    try
      gateway.run(question, config.queryTimeoutMillis) match {
        case Right(result) =>
          val stored =
            registry.put(result.audit.queryId, result, context.requestId, context.traceId)
          circuit.recordSuccess()
          Right(
            QueryOutcome.Synchronous(
              Responses.queryResponse(stored, context.requestId, context.traceId)
            )
          )
        case Left(GatewayFailure.TimedOut(_)) =>
          circuit.recordFailure()
          metrics.increment("query_timeouts_total")
          Left(ApiError.timeout())
        case Left(GatewayFailure.Downstream(_)) =>
          circuit.recordFailure()
          metrics.increment("query_downstream_failures_total")
          Left(ApiError.downstream())
        case Left(_: GatewayFailure.ShuttingDown) =>
          circuit.recordFailure()
          Left(ApiError(ErrorCode.NotReady, "the service is shutting down"))
      }
    catch {
      case error: Throwable =>
        circuit.recordFailure()
        throw error
    }
  }

  private def submitAsync(
      question: String,
      key: Option[String],
      principal: Principal,
      context: CallContext
  ): Either[ApiError, QueryOutcome] = {
    metrics.increment("query_requests_total")
    metrics.increment("query_async_total")
    if (circuit.isOpenNow) {
      metrics.increment("circuit_open_total")
      return Left(ApiError(ErrorCode.CircuitOpen, "the workflow circuit is open"))
    }
    asyncRunner
      .submit(question, context)
      .map(job =>
        QueryOutcome.Accepted(Responses.accepted(job, context.requestId, context.traceId))
      )
  }
}

object QueryService {

  val SyncMode: String = "sync"
  val AsyncMode: String = "async"
  val MaxQuestionChars: Int = 2000
  val MinIdempotencyKeyLength: Int = 8
  val MaxIdempotencyKeyLength: Int = 128
}

/** The bounded asynchronous runner.
  *
  * A semaphore admits one permit per worker-plus-queue slot. A full service refuses new work with
  * `429` rather than growing an unbounded queue; the client can retry with the same
  * `Idempotency-Key`.
  */
final class AsyncQueryRunner(
    config: ServiceConfig,
    gateway: WorkflowGateway,
    registry: ResultRegistry,
    jobs: JobStore,
    metrics: MetricsRegistry,
    circuit: CircuitBreaker,
    executor: ExecutorService,
    clock: () => Long
) {

  private val permits = new java.util.concurrent.Semaphore(
    config.jobWorkers + config.jobQueueCapacity,
    true
  )

  def submit(question: String, context: CallContext): Either[ApiError, JobRecord] = {
    if (!permits.tryAcquire()) {
      metrics.increment("jobs_rejected_total")
      return Left(
        ApiError(ErrorCode.QueueSaturated, "the asynchronous queue is full; retry later")
      )
    }
    val jobId = Ids.jobId()
    val record = JobRecord(
      jobId = jobId,
      queryId = jobId,
      status = JobState.Queued,
      submittedAtEpochMillis = clock(),
      startedAtEpochMillis = None,
      completedAtEpochMillis = None,
      stage = Some("queued"),
      errorCode = None,
      errorMessage = None,
      requestId = context.requestId,
      traceId = context.traceId
    )
    jobs.create(record)
    metrics.increment("jobs_started_total")
    try {
      executor.execute(new Runnable {
        def run(): Unit = runJob(jobId, question, context)
      })
    } catch {
      case _: java.util.concurrent.RejectedExecutionException =>
        permits.release()
        jobs.update(
          jobId,
          _.copy(
            status = JobState.Failed,
            completedAtEpochMillis = Some(clock()),
            stage = Some("rejected"),
            errorCode = Some(ErrorCode.NotReady),
            errorMessage = Some("the service is shutting down")
          )
        )
        return Left(ApiError(ErrorCode.NotReady, "the service is shutting down"))
    }
    Right(record)
  }

  private def runJob(jobId: String, question: String, context: CallContext): Unit =
    try {
      jobs.update(
        jobId,
        _.copy(
          status = JobState.Running,
          startedAtEpochMillis = Some(clock()),
          stage = Some("workflow")
        )
      )
      if (!circuit.allow()) {
        jobs.update(
          jobId,
          _.copy(
            status = JobState.Failed,
            completedAtEpochMillis = Some(clock()),
            stage = Some("circuit-open"),
            errorCode = Some(ErrorCode.CircuitOpen),
            errorMessage = Some("the workflow circuit is open")
          )
        )
        metrics.increment("jobs_failed_total")
        return
      }
      gateway.run(question, config.queryTimeoutMillis) match {
        case Right(result) =>
          val stored =
            registry.put(result.audit.queryId, result, context.requestId, context.traceId)
          registry.alias(jobId, stored.queryId)
          circuit.recordSuccess()
          jobs.update(
            jobId,
            _.copy(
              status = JobState.Succeeded,
              completedAtEpochMillis = Some(clock()),
              stage = Some("complete")
            )
          )
          metrics.increment("jobs_succeeded_total")
        case Left(GatewayFailure.TimedOut(_)) =>
          circuit.recordFailure()
          jobs.update(
            jobId,
            _.copy(
              status = JobState.TimedOut,
              completedAtEpochMillis = Some(clock()),
              stage = Some("timeout"),
              errorCode = Some(ErrorCode.QueryTimeout),
              errorMessage = Some("the workflow exceeded its deadline")
            )
          )
          metrics.increment("jobs_failed_total")
        case Left(GatewayFailure.Downstream(_)) =>
          circuit.recordFailure()
          jobs.update(
            jobId,
            _.copy(
              status = JobState.Failed,
              completedAtEpochMillis = Some(clock()),
              stage = Some("failed"),
              errorCode = Some(ErrorCode.DownstreamFailure),
              errorMessage = Some("the workflow failed")
            )
          )
          metrics.increment("jobs_failed_total")
        case Left(_: GatewayFailure.ShuttingDown) =>
          circuit.recordFailure()
          jobs.update(
            jobId,
            _.copy(
              status = JobState.Failed,
              completedAtEpochMillis = Some(clock()),
              stage = Some("shutdown"),
              errorCode = Some(ErrorCode.NotReady),
              errorMessage = Some("the service shut down before the job finished")
            )
          )
          metrics.increment("jobs_failed_total")
      }
    } catch {
      case _: Throwable =>
        circuit.recordFailure()
        jobs.update(
          jobId,
          _.copy(
            status = JobState.Failed,
            completedAtEpochMillis = Some(clock()),
            stage = Some("failed"),
            errorCode = Some(ErrorCode.InternalError),
            errorMessage = Some("the job failed unexpectedly")
          )
        )
        metrics.increment("jobs_failed_total")
    } finally permits.release()
}
