package dev.scholarchain.services.service

import dev.scholarchain.services.api.{ApiError, ErrorCode, QueryResponse, Responses}
import dev.scholarchain.services.core.{JobRecord, JobState, JobStore, ResultRegistry}

/** The jobs read surface.
  *
  * A job exists only in this process. An unknown job is `404`; a known job that has not produced a
  * result yet is `409`, not an empty `200`, so a caller cannot mistake "not ready" for "no answer".
  */
final class JobService(jobs: JobStore, registry: ResultRegistry) {

  private val JobIdPattern = "^job-[0-9a-zA-Z]{8,32}$".r

  def get(jobId: String): Either[ApiError, JobRecord] = {
    if (jobId == null || !JobIdPattern.matches(jobId))
      Left(ApiError(ErrorCode.InvalidPathParameter, "jobId is not a job identifier"))
    else jobs.get(jobId).toRight(ApiError.notFound("job " + jobId))
  }

  def view(jobId: String): Either[ApiError, dev.scholarchain.services.api.JobView] =
    get(jobId).map(Responses.jobView)

  def result(jobId: String): Either[ApiError, QueryResponse] =
    get(jobId).flatMap { job =>
      job.status match {
        case JobState.Succeeded =>
          registry
            .get(job.queryId)
            .map(stored =>
              Responses
                .queryResponse(stored, job.requestId, job.traceId)
                .copy(queryId = job.queryId)
            )
            .toRight(
              ApiError.notFound("the result for job " + job.jobId + " has expired")
            )
        case JobState.Failed =>
          Left(
            ApiError(
              ErrorCode.JobNotSucceeded,
              "the job did not succeed",
              job.errorMessage.toVector
            )
          )
        case JobState.TimedOut =>
          Left(
            ApiError(
              ErrorCode.JobTimedOut,
              "the job exceeded its deadline",
              job.errorMessage.toVector
            )
          )
        case _ =>
          Left(
            ApiError(
              ErrorCode.JobNotFinished,
              "the job has not finished",
              Vector("current state: " + job.status)
            )
          )
      }
    }

  /** Wait for a job to reach a terminal state, for tests and for the local smoke path. */
  def await(jobId: String, timeoutMillis: Long): Option[JobRecord] =
    jobs.await(jobId, timeoutMillis)
}
