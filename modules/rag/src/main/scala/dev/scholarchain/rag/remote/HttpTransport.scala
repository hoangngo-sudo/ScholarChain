package dev.scholarchain.rag.remote

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse.BodyHandlers
import java.net.http.{HttpRequest => JavaRequest}
import java.nio.charset.StandardCharsets
import java.time.Duration
import scala.concurrent.duration.FiniteDuration
import scala.util.control.NonFatal

/** One outbound HTTP request, independent of any transport implementation.
  *
  * The request is a value so a test can inspect exactly what a client would send. `headers` may
  * carry a credential (an `Authorization` header), so an implementation must never put a header
  * value into an error message or a log line.
  *
  * @param method
  *   the HTTP method token, for example `POST`
  * @param url
  *   the absolute request URL
  * @param headers
  *   request headers; values are treated as sensitive
  * @param body
  *   the request body, already serialised
  * @param timeout
  *   the per-request timeout the transport must honour
  */
final case class HttpRequest(
    method: String,
    url: String,
    headers: Map[String, String] = Map.empty,
    body: String = "",
    timeout: FiniteDuration = HttpRequest.DefaultTimeout
)

object HttpRequest {

  /** The default per-request timeout: thirty seconds. */
  val DefaultTimeout: FiniteDuration =
    FiniteDuration(30L, java.util.concurrent.TimeUnit.SECONDS)
}

/** One HTTP response: the status code and the body text. */
final case class HttpResponse(status: Int, body: String)

/** A typed transport failure.
  *
  * No case carries a header value, so a credential can never leak into a message.
  */
sealed trait TransportError extends Product with Serializable {

  /** A human-readable description. Not a programmatic contract, and never a credential. */
  def message: String
}

object TransportError {

  /** The request exceeded its timeout. */
  final case class Timeout(url: String, timeoutMillis: Long) extends TransportError {
    def message: String =
      "request to " + String.valueOf(url) + " timed out after " + timeoutMillis.toString + " ms"
  }

  /** The connection could not be established, or the exchange failed before a response. */
  final case class ConnectionFailure(url: String, reason: String) extends TransportError {
    def message: String =
      "request to " + String.valueOf(url) + " failed: " + String.valueOf(reason)
  }

  /** The calling thread was interrupted while the request was in flight. */
  final case class Interrupted(url: String, reason: String) extends TransportError {
    def message: String =
      "request to " + String.valueOf(url) + " was interrupted: " + String.valueOf(reason)
  }
}

/** The transport seam: a request value in, a response or a typed failure out.
  *
  * Implementations never throw. Every recoverable failure is a [[TransportError]], so a caller
  * decides retryability from the case rather than from an exception type.
  */
trait HttpTransport {

  /** Send `request`, or explain why no response was produced. */
  def send(request: HttpRequest): Either[TransportError, HttpResponse]
}

/** The production transport, over `java.net.http.HttpClient`.
  *
  * The client is supplied once and reused, so no new library is introduced. Each request carries
  * its own timeout, which is applied to the Java request, and redirects are never followed: a
  * redirect is a non-2xx status the caller maps explicitly. Every recoverable failure becomes a
  * [[TransportError]]; only fatal JVM errors escape.
  */
final class JavaHttpTransport(client: HttpClient) extends HttpTransport {

  /** A transport over the shared default client. */
  def this() = this(JavaHttpTransport.defaultClient)

  def send(request: HttpRequest): Either[TransportError, HttpResponse] =
    if (request == null)
      Left(TransportError.ConnectionFailure("", "the request is null"))
    else
      build(request) match {
        case Left(error) => Left(error)
        case Right(javaRequest) => exchange(javaRequest)
      }

  private def build(request: HttpRequest): Either[TransportError, JavaRequest] =
    try {
      val uri = URI.create(request.url)
      val builder = JavaRequest
        .newBuilder(uri)
        .timeout(Duration.ofMillis(request.timeout.toMillis))
      request.headers.foreach { case (name, value) =>
        builder.header(name, value)
      }
      val publisher =
        if (request.body == null || request.body.isEmpty) BodyPublishers.noBody()
        else BodyPublishers.ofString(request.body, StandardCharsets.UTF_8)
      builder.method(request.method, publisher)
      Right(builder.build())
    } catch {
      case NonFatal(error) =>
        Left(TransportError.ConnectionFailure(safeUrl(request), describe(error)))
    }

  private def exchange(request: JavaRequest): Either[TransportError, HttpResponse] =
    try {
      val response = client.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8))
      Right(HttpResponse(response.statusCode(), Option(response.body()).getOrElse("")))
    } catch {
      case _: HttpTimeoutException =>
        val timeoutMillis =
          if (request.timeout().isPresent) request.timeout().get().toMillis else 0L
        Left(TransportError.Timeout(request.uri().toString, timeoutMillis))
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        Left(
          TransportError.Interrupted(
            request.uri().toString,
            "the calling thread was interrupted"
          )
        )
      case NonFatal(error) =>
        Left(TransportError.ConnectionFailure(request.uri().toString, describe(error)))
    }

  private def safeUrl(request: HttpRequest): String =
    if (request == null || request.url == null) "" else request.url

  private def describe(error: Throwable): String = {
    val name = error.getClass.getSimpleName
    Option(error.getMessage).filter(_.nonEmpty).map(text => name + ": " + text).getOrElse(name)
  }
}

object JavaHttpTransport {

  /** The shared client: connection timeout from the default request timeout, no redirects. */
  private[remote] lazy val defaultClient: HttpClient =
    HttpClient
      .newBuilder()
      .connectTimeout(Duration.ofMillis(HttpRequest.DefaultTimeout.toMillis))
      .followRedirects(HttpClient.Redirect.NEVER)
      .build()
}
