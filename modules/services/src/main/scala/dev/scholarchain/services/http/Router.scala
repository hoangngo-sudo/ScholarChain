package dev.scholarchain.services.http

import java.nio.charset.StandardCharsets

import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{
  ApiError,
  ErrorBody,
  ErrorCode,
  ErrorEnvelope,
  QueryAcceptedResponse,
  QueryRequest
}
import dev.scholarchain.services.auth.{ApiAuth, Principal, Scopes}
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.core.{CallContext, MetricsRegistry, RateLimiter}
import dev.scholarchain.services.service.{
  EvidenceService,
  ExplainService,
  GraphService,
  HealthService,
  JobService,
  QueryOutcome,
  QueryService
}
import upickle.default.{read, write}

/** The services a router may call. */
final case class ServiceHandles(
    config: ServiceConfig,
    auth: ApiAuth,
    limiter: RateLimiter,
    query: QueryService,
    jobs: JobService,
    evidence: EvidenceService,
    graph: GraphService,
    explain: ExplainService,
    health: HealthService,
    metrics: MetricsRegistry,
    role: ServiceRole
)

/** The pure HTTP router.
  *
  * A route validates, authorizes, calls one service method and serialises. It contains no
  * retrieval, no graph algorithm and no synthesis. Every failure is a typed `ApiError` serialised
  * with the request and trace ids.
  */
final class Router(handles: ServiceHandles) {

  import Router._

  def handle(request: HttpRequest): HttpResponse = {
    val context = CallContext.from(request)
    val response =
      try route(request, context)
      catch {
        case _: Throwable => errorResponse(ApiError.internal(), context)
      }
    val withIds = response
      .withHeader("X-Request-Id", context.requestId)
      .withHeader("X-Trace-Id", context.traceId)
    handles.metrics.recordStatus(withIds.status)
    withIds
  }

  /** The response an adapter sends when it stopped reading an over-sized body. */
  def payloadTooLarge(request: HttpRequest): HttpResponse = {
    val context = CallContext.from(request)
    val response = errorResponse(
      ApiError(ErrorCode.PayloadTooLarge, "the request body exceeds the configured bound"),
      context
    ).withHeader("X-Request-Id", context.requestId).withHeader("X-Trace-Id", context.traceId)
    handles.metrics.recordStatus(response.status)
    response
  }

  /** The response an adapter sends when its own framing failed. */
  def internalError(request: HttpRequest): HttpResponse = {
    val context = CallContext.from(request)
    val response = errorResponse(ApiError.internal(), context)
      .withHeader("X-Request-Id", context.requestId)
      .withHeader("X-Trace-Id", context.traceId)
    handles.metrics.recordStatus(response.status)
    response
  }

  private def route(request: HttpRequest, context: CallContext): HttpResponse = {
    if (request.path.contains("//")) return notFound(context)
    val segments = request.segments
    val path = "/" + segments.mkString("/")

    if (path == "/healthz" || path == "/readyz" || path == "/metrics") {
      if (!handles.role.allows(ServiceRole.OpsGroup)) notFound(context)
      else if (request.method != "GET") methodNotAllowed("GET", context)
      else
        path match {
          case "/healthz" => json(200, handles.health.live(context))
          case "/readyz" =>
            val (status, view) = handles.health.ready(context)
            json(status, view)
          case _ =>
            if (!handles.config.metricsEnabled) notFound(context)
            else
              HttpResponse(
                200,
                Vector("Content-Type" -> ContentTypes.Text),
                handles.metrics.render
              )
        }
    } else if (path == "/v1/query") {
      gate(request, context, ServiceRole.QueryGroup, Scopes.Query) match {
        case Left(rejection) => rejection
        case Right(principal) =>
          if (request.method != "POST") methodNotAllowed("POST", context)
          else postQuery(request, context, principal)
      }
    } else if (segments.length == 3 && segments(0) == "v1" && segments(1) == "jobs") {
      gate(request, context, ServiceRole.JobsGroup, Scopes.Jobs) match {
        case Left(rejection) => rejection
        case Right(_) =>
          if (request.method != "GET") methodNotAllowed("GET", context)
          else
            withNoQueryParameters(request, context) match {
              case Some(rejection) => rejection
              case None =>
                handles.jobs.view(segments(2)) match {
                  case Right(view) => json(200, view)
                  case Left(error) => errorResponse(error, context)
                }
            }
      }
    } else if (
      segments.length == 4 && segments(0) == "v1" && segments(1) == "jobs" && segments(
        3
      ) == "result"
    ) {
      gate(request, context, ServiceRole.JobsGroup, Scopes.Jobs) match {
        case Left(rejection) => rejection
        case Right(_) =>
          if (request.method != "GET") methodNotAllowed("GET", context)
          else
            withNoQueryParameters(request, context) match {
              case Some(rejection) => rejection
              case None =>
                handles.jobs.result(segments(2)) match {
                  case Right(view) => json(200, view)
                  case Left(error) => errorResponse(error, context)
                }
            }
      }
    } else if (segments.length == 3 && segments(0) == "v1" && segments(1) == "evidence") {
      gate(request, context, ServiceRole.EvidenceGroup, Scopes.Evidence) match {
        case Left(rejection) => rejection
        case Right(_) =>
          if (request.method != "GET") methodNotAllowed("GET", context)
          else
            withNoQueryParameters(request, context) match {
              case Some(rejection) => rejection
              case None =>
                handles.evidence.get(segments(2)) match {
                  case Right(view) => json(200, view)
                  case Left(error) => errorResponse(error, context)
                }
            }
      }
    } else if (
      segments.length >= 4 && segments(0) == "v1" && segments(1) == "graph" && segments(
        2
      ) == "nodes"
    ) {
      gate(request, context, ServiceRole.GraphGroup, Scopes.Graph) match {
        case Left(rejection) => rejection
        case Right(_) =>
          if (request.method != "GET") methodNotAllowed("GET", context)
          else if (segments.length == 4)
            withNoQueryParameters(request, context) match {
              case Some(rejection) => rejection
              case None =>
                handles.graph.node(segments(3)) match {
                  case Right(view) => json(200, view)
                  case Left(error) => errorResponse(error, context)
                }
            }
          else if (segments.length == 5 && segments(4) == "neighbors")
            graphNeighbors(request, context, segments(3))
          else notFound(context)
      }
    } else if (segments.length == 3 && segments(0) == "v1" && segments(1) == "explain") {
      gate(request, context, ServiceRole.ExplainGroup, Scopes.Explain) match {
        case Left(rejection) => rejection
        case Right(_) =>
          if (request.method != "GET") methodNotAllowed("GET", context)
          else
            withNoQueryParameters(request, context) match {
              case Some(rejection) => rejection
              case None =>
                handles.explain.explain(segments(2), context) match {
                  case Right(view) => json(200, view)
                  case Left(error) => errorResponse(error, context)
                }
            }
      }
    } else notFound(context)
  }

  private def postQuery(
      request: HttpRequest,
      context: CallContext,
      principal: Principal
  ): HttpResponse =
    if (hasTooLargeBody(request)) {
      errorResponse(
        ApiError(ErrorCode.PayloadTooLarge, "the request body exceeds the configured bound"),
        context
      )
    } else if (request.query.nonEmpty) {
      errorResponse(
        ApiError.unsupportedConstraint(
          "POST /v1/query does not accept query-string parameters",
          request.query.keys.toVector.sorted.map(key => "unsupported parameter: " + key.take(64))
        ),
        context
      )
    } else
      request.header("content-type") match {
        case Some(value) if !ContentTypes.isJson(value) =>
          errorResponse(
            ApiError(ErrorCode.UnsupportedMediaType, "the request body must be application/json"),
            context
          )
        case _ =>
          decodeQuery(request.body) match {
            case Left(error) => errorResponse(error, context)
            case Right(query) =>
              handles.query.query(
                query,
                request.header("idempotency-key"),
                principal,
                context
              ) match {
                case Left(error) => errorResponse(error, context)
                case Right(QueryOutcome.Synchronous(response)) => json(200, response)
                case Right(QueryOutcome.Accepted(response)) =>
                  json(202, response)
                    .withHeader("Location", response.statusUrl)
                    .withHeader("Retry-After", "1")
                case Right(QueryOutcome.Replay(status, body, _)) =>
                  val replay =
                    HttpResponse(status, Vector("Content-Type" -> ContentTypes.Json), body)
                      .withHeader("Idempotency-Replayed", "true")
                  if (status == 202) {
                    val accepted = read[QueryAcceptedResponse](body)
                    replay
                      .withHeader("Location", accepted.statusUrl)
                      .withHeader("Retry-After", "1")
                  } else replay
              }
          }
      }

  private def graphNeighbors(
      request: HttpRequest,
      context: CallContext,
      nodeId: String
  ): HttpResponse =
    rejectUnknownParameters(
      request,
      Set("depth", "limit", "cursor", "edgeTypes"),
      context
    ) match {
      case Some(rejection) => rejection
      case None =>
        val parsed = for {
          depthValue <- intParameter(request, "depth", 1)
          limitValue <- intParameter(
            request,
            "limit",
            math.min(20, handles.config.graphMaxResults)
          )
        } yield (depthValue, limitValue)
        parsed match {
          case Left(error) => errorResponse(error, context)
          case Right((depthValue, limitValue)) =>
            val edgeTypes = request
              .queryAll("edgeTypes")
              .flatMap(value => value.split(",").toVector)
              .map(_.trim)
              .filter(_.nonEmpty)
            handles.graph.neighbors(
              nodeId,
              depthValue,
              limitValue,
              request.queryOne("cursor"),
              edgeTypes
            ) match {
              case Right(view) =>
                json(200, view.copy(requestId = context.requestId, traceId = context.traceId))
              case Left(error) => errorResponse(error, context)
            }
        }
    }

  /** Authenticate, authorize and rate-limit one protected route. */
  private def gate(
      request: HttpRequest,
      context: CallContext,
      group: String,
      scope: String
  ): Either[HttpResponse, Principal] =
    handles.auth.authenticate(request) match {
      case None => Left(unauthorized(context))
      case Some(principal) if !principal.can(scope) =>
        Left(errorResponse(ApiError.forbidden(), context))
      case Some(principal) =>
        if (!handles.role.allows(group)) Left(notFound(context))
        else if (!handles.limiter.tryAcquire(principal.subject))
          Left(
            errorResponse(ApiError(ErrorCode.RateLimited, "the rate limit was exceeded"), context)
          )
        else Right(principal)
    }

  private def hasTooLargeBody(request: HttpRequest): Boolean =
    request.body.getBytes(StandardCharsets.UTF_8).length > handles.config.maxRequestBytes

  private def decodeQuery(body: String): Either[ApiError, QueryRequest] = {
    if (body == null || body.trim.isEmpty)
      Left(ApiError.invalidJson("the request body is empty"))
    else
      try {
        val json = ujson.read(body)
        val obj = json.obj
        val unknown = QueryRequest.unsupportedFields(json)
        if (unknown.nonEmpty)
          Left(
            ApiError.unsupportedConstraint(
              "the request contains an unsupported field",
              unknown.map(key => "unsupported field: " + key.take(64))
            )
          )
        else if (!obj.contains("question"))
          Left(ApiError.validation("question is required"))
        else Right(read[QueryRequest](body))
      } catch {
        case _: ujson.ParseException =>
          Left(ApiError.invalidJson("the request body is not valid JSON"))
        case _: upickle.core.Abort =>
          Left(ApiError.invalidJson("the request body is not a valid query request"))
        case _: NoSuchElementException =>
          Left(ApiError.invalidJson("the request body must be a JSON object"))
        case _: Throwable =>
          Left(ApiError.invalidJson("the request body is not a valid query request"))
      }
  }

  private def intParameter(
      request: HttpRequest,
      name: String,
      default: Int
  ): Either[ApiError, Int] =
    request.queryOne(name) match {
      case None => Right(default)
      case Some(value) =>
        value.toIntOption match {
          case Some(parsed) => Right(parsed)
          case None => Left(ApiError(ErrorCode.InvalidParameter, name + " must be an integer"))
        }
    }

  private def withNoQueryParameters(
      request: HttpRequest,
      context: CallContext
  ): Option[HttpResponse] =
    rejectUnknownParameters(request, Set.empty, context)

  private def rejectUnknownParameters(
      request: HttpRequest,
      allowed: Set[String],
      context: CallContext
  ): Option[HttpResponse] = {
    val unknown = request.query.keys.filterNot(allowed.contains).toVector.sorted
    if (unknown.isEmpty) None
    else
      Some(
        errorResponse(
          ApiError.unsupportedConstraint(
            "the request has unsupported query parameters",
            unknown.map(key => "unsupported parameter: " + key.take(64))
          ),
          context
        )
      )
  }

  private def json[A](status: Int, value: A)(implicit
      writer: upickle.default.Writer[A]
  ): HttpResponse =
    HttpResponse(status, Vector("Content-Type" -> ContentTypes.Json), write(value))

  private def notFound(context: CallContext): HttpResponse =
    errorResponse(ApiError.notFound("route"), context)

  private def methodNotAllowed(allowed: String, context: CallContext): HttpResponse =
    errorResponse(
      ApiError(ErrorCode.MethodNotAllowed, "method not allowed for this path"),
      context
    ).withHeader("Allow", allowed)

  private def unauthorized(context: CallContext): HttpResponse =
    errorResponse(ApiError.unauthorized(), context).withHeader("WWW-Authenticate", "Bearer")

  private def errorResponse(error: ApiError, context: CallContext): HttpResponse = {
    val envelope = ErrorEnvelope(
      ErrorBody(
        code = error.code,
        message = error.message,
        requestId = context.requestId,
        traceId = context.traceId,
        details = error.details
      )
    )
    HttpResponse(
      error.status,
      Vector("Content-Type" -> ContentTypes.Json),
      write(envelope)
    )
  }
}

object Router {}
