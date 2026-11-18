package dev.scholarchain.storage.sdk

import java.time.Duration

import scala.util.control.NonFatal

import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.core.exception.SdkServiceException

import dev.scholarchain.storage.error.StorageError

/** Bounded retry, per-call timeouts and error mapping shared by the AWS SDK runtimes.
  *
  * Retry policy is deliberately small and fixed: at most [[MaxAttempts]] total attempts
  * (`StorageConfig.maxAttempts` may lower that, never raise it), and **only** for throttling,
  * request timeouts, 5xx responses and transport failures. Validation, permission, conflict and
  * not-found responses are attempted exactly once: retrying them cannot succeed and would multiply
  * the caller's latency and cost.
  *
  * No method here logs. An AWS error message can quote a request, so the runtimes never render a
  * request body into a log line, and no credential is read or stored by this object.
  */
private[storage] object SdkCall {

  /** The per-call timeout used when a runtime is constructed without an explicit one. */
  val DefaultTimeout: Duration = Duration.ofSeconds(30L)

  /** The small fixed ceiling on total attempts, including the first one.
    *
    * A configuration may ask for fewer, but never for more: the runtimes are called beneath the
    * adapting `VectorStore`, which has its own bounded retry, so an unbounded multiplying factor
    * here would turn one transient outage into a long tail of duplicate requests.
    */
  val MaxAttempts: Int = 3

  /** The largest backoff exponent, which keeps the delay bounded and overflow-free. */
  private val MaxBackoffExponent: Int = 6

  /** Return `timeout` when it is usable, otherwise [[DefaultTimeout]]. Never throws. */
  def effectiveTimeout(timeout: Duration): Duration =
    if (timeout == null || timeout.isZero || timeout.isNegative) DefaultTimeout else timeout

  /** An override that bounds one logical call and one SDK attempt. */
  def timeouts(timeout: Duration): AwsRequestOverrideConfiguration = {
    val checked = effectiveTimeout(timeout)
    AwsRequestOverrideConfiguration
      .builder()
      .apiCallTimeout(checked)
      .apiCallAttemptTimeout(checked)
      .build()
  }

  /** Run `call`, retrying only transient failures, at most `maxAttempts` times in total.
    *
    * The captured throwable is returned rather than mapped, so each runtime can special-case a
    * response such as `NotFoundException` before falling back to [[failure]].
    */
  def attempt[A](
      maxAttempts: Int,
      baseDelayMillis: Long
  )(call: () => A): Either[Throwable, A] = {
    val cap = math.max(1, math.min(maxAttempts, MaxAttempts))
    val base = math.max(0L, baseDelayMillis)
    var pending: Option[Either[Throwable, A]] = None
    var attemptNumber = 0
    while (pending.isEmpty) {
      attemptNumber += 1
      try pending = Some(Right(call()))
      catch {
        case NonFatal(error) =>
          if (attemptNumber < cap && isTransient(error)) {
            val shift = math.min(attemptNumber - 1, MaxBackoffExponent)
            sleep(base * (1L << shift))
          } else pending = Some(Left(error))
      }
    }
    pending.get
  }

  /** True only for throttling, timeouts, 5xx and transport failures. */
  def isTransient(error: Throwable): Boolean =
    try
      error match {
        case service: SdkServiceException =>
          val status = service.statusCode()
          service.isThrottlingException() || status == 408 || status == 429 || status >= 500
        case _: SdkClientException => true
        case _ => false
      }
    catch {
      // A malformed error object must not turn classification itself into an exception.
      case NonFatal(_) => false
    }

  /** Map an SDK failure to the typed storage contract.
    *
    * `BackendUnavailable` is documented as "unavailable **or returned an unexpected error**", so it
    * is the correct existing case for every non-transient service failure; no new error case is
    * introduced. The detail names the operation, the exception class, the status code and the AWS
    * error code, never a credential or a request body.
    */
  def failure(store: String, operation: String, error: Throwable): StorageError =
    StorageError.BackendUnavailable(store, operation + ": " + describe(error))

  /** Build a request, converting a construction failure into a typed metadata error. */
  def guard[A](store: String, what: String)(body: => A): Either[StorageError, A] =
    try Right(body)
    catch {
      case NonFatal(error) =>
        Left(
          StorageError.MalformedMetadata(
            store,
            what + " could not be built: " + error.getClass.getSimpleName
          )
        )
    }

  private def describe(error: Throwable): String =
    error match {
      case service: AwsServiceException =>
        val code = Option(service.awsErrorDetails())
          .flatMap(details => Option(details.errorCode()))
          .map(_.trim)
          .filter(_.nonEmpty)
          .map(value => " code " + value)
          .getOrElse("")
        nameOf(service) + " (status " + service.statusCode().toString + code + "): " +
          messageOf(service)
      case service: SdkServiceException =>
        nameOf(service) + " (status " + service.statusCode().toString + "): " +
          messageOf(service)
      case other => nameOf(other) + ": " + messageOf(other)
    }

  private def nameOf(error: Throwable): String = error.getClass.getSimpleName

  private def messageOf(error: Throwable): String =
    Option(error.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse("no message")

  private def sleep(delayMillis: Long): Unit =
    if (delayMillis > 0L)
      try Thread.sleep(delayMillis)
      catch { case _: InterruptedException => Thread.currentThread().interrupt() }
}
