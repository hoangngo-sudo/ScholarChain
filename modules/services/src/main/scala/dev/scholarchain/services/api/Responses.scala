package dev.scholarchain.services.api

import dev.scholarchain.services.core.{JobRecord, JobState, StoredRun}

/** Assembling wire responses from stored state.
  *
  * Kept together so a change to a response shape is one diff, and so query, job and result
  * endpoints cannot disagree about the same answer.
  */
object Responses {

  def queryResponse(stored: StoredRun, requestId: String, traceId: String): QueryResponse = {
    val result = stored.result
    QueryResponse(
      queryId = stored.queryId,
      status = "completed",
      answer = Views.answerView(result, stored),
      plan = Views.planView(result.plan),
      resolutions = Views.resolutionViews(result.resolutions),
      stages = result.stages,
      evidenceIds = stored.evidence.map(_.evidenceId),
      verificationStatus = Views.verificationStatus(result),
      auditPersisted = result.auditPersisted,
      requestId = requestId,
      traceId = traceId
    )
  }

  def accepted(job: JobRecord, requestId: String, traceId: String): QueryAcceptedResponse =
    QueryAcceptedResponse(
      queryId = job.queryId,
      jobId = job.jobId,
      status = job.status,
      submittedAtEpochMillis = job.submittedAtEpochMillis,
      statusUrl = "/v1/jobs/" + job.jobId,
      resultUrl = "/v1/jobs/" + job.jobId + "/result",
      requestId = requestId,
      traceId = traceId
    )

  def jobView(job: JobRecord): JobView =
    JobView(
      jobId = job.jobId,
      queryId = job.queryId,
      status = job.status,
      submittedAtEpochMillis = job.submittedAtEpochMillis,
      startedAtEpochMillis = job.startedAtEpochMillis,
      completedAtEpochMillis = job.completedAtEpochMillis,
      stage = job.stage,
      error = for {
        code <- job.errorCode
        message <- job.errorMessage
      } yield JobErrorView(code, message),
      resultUrl =
        if (job.status == JobState.Succeeded) Some("/v1/jobs/" + job.jobId + "/result") else None,
      requestId = job.requestId,
      traceId = job.traceId
    )
}
