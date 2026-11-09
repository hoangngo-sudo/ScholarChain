package dev.scholarchain.services.api

/** The typed error model.
  *
  * A code is a stable contract; a message is for a human. Neither ever contains a secret, a stack
  * trace, an exception class, a file path, or a configuration value.
  */
object ErrorCode {

  val InvalidJson: String = "INVALID_JSON"
  val UnsupportedConstraint: String = "UNSUPPORTED_CONSTRAINT"
  val ValidationFailed: String = "VALIDATION_FAILED"
  val InvalidPathParameter: String = "INVALID_PATH_PARAMETER"
  val InvalidParameter: String = "INVALID_PARAMETER"
  val Unauthorized: String = "UNAUTHORIZED"
  val Forbidden: String = "FORBIDDEN"
  val NotFound: String = "NOT_FOUND"
  val MethodNotAllowed: String = "METHOD_NOT_ALLOWED"
  val UnsupportedMediaType: String = "UNSUPPORTED_MEDIA_TYPE"
  val IdempotencyConflict: String = "IDEMPOTENCY_CONFLICT"
  val IdempotencyInProgress: String = "IDEMPOTENCY_IN_PROGRESS"
  val JobNotFinished: String = "JOB_NOT_FINISHED"
  val JobNotSucceeded: String = "JOB_NOT_SUCCEEDED"
  val JobTimedOut: String = "JOB_TIMED_OUT"
  val PayloadTooLarge: String = "PAYLOAD_TOO_LARGE"
  val RateLimited: String = "RATE_LIMITED"
  val QueueSaturated: String = "QUEUE_SATURATED"
  val InternalError: String = "INTERNAL_ERROR"
  val DownstreamFailure: String = "DOWNSTREAM_FAILURE"
  val NotReady: String = "NOT_READY"
  val CircuitOpen: String = "CIRCUIT_OPEN"
  val QueryTimeout: String = "QUERY_TIMEOUT"

  /** The HTTP status a code maps to. This table is the status-code contract. */
  def statusFor(code: String): Int = code match {
    case InvalidJson => 400
    case InvalidParameter => 400
    case UnsupportedConstraint => 422
    case ValidationFailed => 422
    case InvalidPathParameter => 400
    case Unauthorized => 401
    case Forbidden => 403
    case NotFound => 404
    case MethodNotAllowed => 405
    case UnsupportedMediaType => 415
    case IdempotencyConflict => 409
    case IdempotencyInProgress => 409
    case JobNotFinished => 409
    case JobNotSucceeded => 409
    case JobTimedOut => 504
    case PayloadTooLarge => 413
    case RateLimited => 429
    case QueueSaturated => 429
    case InternalError => 500
    case DownstreamFailure => 502
    case NotReady => 503
    case CircuitOpen => 503
    case QueryTimeout => 504
    case _ => 500
  }
}
