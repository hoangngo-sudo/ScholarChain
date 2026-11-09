package dev.scholarchain.services.service

import dev.scholarchain.services.api.{ApiError, ErrorCode, EvidenceView, ExplainView, Views}
import dev.scholarchain.services.core.{CallContext, ResultRegistry}

/** The evidence read surface. */
final class EvidenceService(registry: ResultRegistry) {

  private val EvidenceIdPattern = "^ev-[0-9a-f]{16}$".r

  def get(evidenceId: String): Either[ApiError, EvidenceView] = {
    if (evidenceId == null || !EvidenceIdPattern.matches(evidenceId))
      Left(ApiError(ErrorCode.InvalidPathParameter, "evidenceId is not an evidence identifier"))
    else
      registry
        .evidence(evidenceId)
        .map { case (run, entry) => Views.evidenceView(run, entry) }
        .toRight(ApiError.notFound("evidence " + evidenceId))
  }
}

/** The explain and audit read surface. */
final class ExplainService(registry: ResultRegistry) {

  private val QueryIdPattern = "^(q-[0-9a-f]{32}|job-[0-9a-zA-Z]{8,32})$".r

  def explain(queryId: String, context: CallContext): Either[ApiError, ExplainView] = {
    if (queryId == null || !QueryIdPattern.matches(queryId))
      Left(ApiError(ErrorCode.InvalidPathParameter, "queryId is not a query identifier"))
    else
      registry
        .get(queryId)
        .map(stored =>
          Views.explainView(stored, context.requestId, context.traceId).copy(queryId = queryId)
        )
        .toRight(ApiError.notFound("query " + queryId))
  }
}

/** One readiness check. `required` checks decide the status; informational ones are reported. */
final case class ReadinessCheck(name: String, required: Boolean, run: () => Either[String, Unit])

/** Liveness, readiness and the circuit state.
  *
  * Liveness answers "is this process running". Readiness answers "can it serve a query now". The
  * two are deliberately different: a process whose workflow dependency is unavailable is live but
  * not ready, and a load balancer must stop sending it traffic without a restart.
  */
final class HealthService(
    checks: Vector[ReadinessCheck],
    circuitState: () => String
) {

  def live(context: CallContext): dev.scholarchain.services.api.HealthView =
    dev.scholarchain.services.api.HealthView(
      status = "ok",
      checks = Vector.empty,
      requestId = context.requestId,
      traceId = context.traceId
    )

  /** Returns the HTTP status and the view. */
  def ready(context: CallContext): (Int, dev.scholarchain.services.api.HealthView) = {
    val results = checks.map { check =>
      val outcome =
        try check.run()
        catch { case _: Throwable => Left("the check failed unexpectedly") }
      (check, outcome)
    }
    val requiredFailed = results.exists { case (check, outcome) =>
      check.required && outcome.isLeft
    }
    val views = results.map { case (check, outcome) =>
      dev.scholarchain.services.api.CheckView(
        name = check.name,
        status = outcome match {
          case Right(_) => "ok"
          case Left(_) => "failed"
        }
      )
    } ++ Vector(
      dev.scholarchain.services.api.CheckView("workflow.circuit", circuitState())
    )
    val status = if (requiredFailed) 503 else 200
    (
      status,
      dev.scholarchain.services.api.HealthView(
        status = if (requiredFailed) "not-ready" else "ready",
        checks = views,
        requestId = context.requestId,
        traceId = context.traceId
      )
    )
  }
}
