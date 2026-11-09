package dev.scholarchain.services.api

/** An internal, typed failure with a stable code. The route layer turns it into an HTTP response.
  */
final case class ApiError(
    code: String,
    message: String,
    details: Vector[String] = Vector.empty
) {

  def status: Int = ErrorCode.statusFor(code)
}

object ApiError {

  def invalidJson(message: String): ApiError = ApiError(ErrorCode.InvalidJson, message)

  def unsupportedConstraint(message: String, details: Vector[String] = Vector.empty): ApiError =
    ApiError(ErrorCode.UnsupportedConstraint, message, details)

  def validation(message: String, details: Vector[String] = Vector.empty): ApiError =
    ApiError(ErrorCode.ValidationFailed, message, details)

  def unauthorized(): ApiError =
    ApiError(ErrorCode.Unauthorized, "a valid bearer token is required")

  def forbidden(): ApiError =
    ApiError(ErrorCode.Forbidden, "the token does not grant this operation")

  def notFound(what: String): ApiError = ApiError(ErrorCode.NotFound, what + " was not found")

  def internal(): ApiError =
    ApiError(ErrorCode.InternalError, "an internal error occurred; quote the trace id")

  def downstream(): ApiError =
    ApiError(ErrorCode.DownstreamFailure, "the collaboration workflow failed")

  def timeout(): ApiError =
    ApiError(ErrorCode.QueryTimeout, "the collaboration workflow exceeded its deadline")
}
