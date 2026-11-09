package dev.scholarchain.services.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/** Identifier and hashing helpers.
  *
  * None of these values is a credential. A request, trace, job or evidence id is opaque and carries
  * no question text and no clock reading.
  */
object Ids {

  /** A fresh request id. */
  def requestId(): String = "req-" + UUID.randomUUID().toString.replace("-", "").take(20)

  /** A fresh job id. */
  def jobId(): String = "job-" + UUID.randomUUID().toString.replace("-", "").take(20)

  /** Lowercase hex SHA-256 of `text` under UTF-8. */
  def sha256(text: String): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest(Option(text).getOrElse("").getBytes(StandardCharsets.UTF_8))
    bytes.map(byte => String.format("%02x", Integer.valueOf(byte & 0xff))).mkString
  }

  /** A run-scoped evidence id.
    *
    * Bundle ids such as `EV-metric-1` repeat across runs, so the service publishes a registry id
    * derived from the API query id, the bundle id and the item's position. The derivation is
    * deterministic: the same stored run always yields the same registry id.
    */
  def evidenceId(queryId: String, bundleEvidenceId: String, index: Int): String =
    "ev-" + sha256(
      String.valueOf(queryId) + "|" + String.valueOf(bundleEvidenceId) + "|" +
        index.toString
    ).take(16)

  /** A stable request fingerprint for the idempotency store. */
  def fingerprint(question: String, mode: String): String =
    sha256(String.valueOf(question) + "|" + String.valueOf(mode))
}

/** The request and trace identity attached to one call. */
final case class CallContext(requestId: String, traceId: String)

object CallContext {

  private val TraceIdPattern = "^[0-9a-f]{16,32}$".r

  /** Derive a context from the request headers, generating ids when absent.
    *
    * A caller-supplied `traceparent` is honoured only when it is a syntactically valid W3C header;
    * an arbitrary value is not copied into a response or a log.
    */
  def from(request: dev.scholarchain.services.http.HttpRequest): CallContext = {
    val requestId = request.header("x-request-id").filter(isSafeId).getOrElse(Ids.requestId())
    val traceId = request
      .header("traceparent")
      .flatMap(parseTraceparent)
      .orElse(request.header("x-trace-id").filter(isSafeId))
      .getOrElse(requestId)
    CallContext(requestId, traceId)
  }

  private def isSafeId(value: String): Boolean =
    value.nonEmpty && value.length <= 64 &&
      value.forall(ch => ch.isLetterOrDigit || ch == '-' || ch == '_' || ch == '.')

  private def parseTraceparent(value: String): Option[String] = {
    val parts = Option(value).getOrElse("").split("-")
    if (parts.length < 4) None
    else {
      val traceId = parts(2)
      if (TraceIdPattern.matches(traceId) && !traceId.forall(_ == '0')) Some(traceId) else None
    }
  }
}
