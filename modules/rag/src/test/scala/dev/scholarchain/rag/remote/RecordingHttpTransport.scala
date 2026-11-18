package dev.scholarchain.rag.remote

import scala.collection.mutable.ArrayBuffer

/** A test-only transport that records every request and returns a canned reply.
  *
  * No connection is opened and no environment value is read. A spec can therefore assert the exact
  * request a model client would send, and can prove that a failure happened before any network call
  * by checking [[requestCount]].
  */
final class RecordingHttpTransport(
    reply: HttpRequest => Either[TransportError, HttpResponse]
) extends HttpTransport {

  private val recorded = ArrayBuffer.empty[HttpRequest]

  def send(request: HttpRequest): Either[TransportError, HttpResponse] = {
    recorded += request
    reply(request)
  }

  /** Every request seen, in call order. */
  def requests: Vector[HttpRequest] = recorded.toVector

  /** How many requests were attempted. */
  def requestCount: Int = recorded.size
}

object RecordingHttpTransport {

  /** A transport that answers every request with `status` and `body`. */
  def replying(status: Int, body: String): RecordingHttpTransport =
    new RecordingHttpTransport(_ => Right(HttpResponse(status, body)))

  /** A transport that fails every request with `error`. */
  def failing(error: TransportError): RecordingHttpTransport =
    new RecordingHttpTransport(_ => Left(error))
}
