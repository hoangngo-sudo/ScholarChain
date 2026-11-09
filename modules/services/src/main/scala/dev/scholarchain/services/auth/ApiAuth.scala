package dev.scholarchain.services.auth

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import dev.scholarchain.services.http.HttpRequest

/** An authenticated caller. */
final case class Principal(subject: String, scopes: Set[String]) {

  def can(scope: String): Boolean = scopes.contains(scope)
}

/** The scopes the service recognises. */
object Scopes {
  val Query: String = "query:read"
  val Evidence: String = "evidence:read"
  val Graph: String = "graph:read"
  val Explain: String = "explain:read"
  val Jobs: String = "jobs:read"

  /** Every scope one deployment token receives. */
  val All: Set[String] = Set(Query, Evidence, Graph, Explain, Jobs)
}

/** Bearer-token authentication.
  *
  * The comparison is constant-time. A failure is one undifferentiated `None`: the caller is never
  * told whether the token was absent, malformed or wrong, because that distinction only helps an
  * attacker.
  */
final class ApiAuth(expectedToken: String, grantedScopes: Set[String] = Scopes.All) {

  require(expectedToken != null && expectedToken.nonEmpty, "an API token is required")

  private val expectedBytes = expectedToken.getBytes(StandardCharsets.UTF_8)

  def authenticate(request: HttpRequest): Option[Principal] =
    request
      .header("authorization")
      .flatMap(parseBearer)
      .filter(presented =>
        constantTimeEquals(
          digest(expectedBytes),
          digest(presented.getBytes(StandardCharsets.UTF_8))
        )
      )
      .map(_ => Principal("api-token", grantedScopes))

  private def parseBearer(value: String): Option[String] = {
    val trimmed = value.trim
    val prefix = "Bearer "
    if (trimmed.length > prefix.length && trimmed.regionMatches(true, 0, prefix, 0, prefix.length))
      Some(trimmed.substring(prefix.length).trim).filter(_.nonEmpty)
    else None
  }

  private def constantTimeEquals(left: Array[Byte], right: Array[Byte]): Boolean =
    MessageDigest.isEqual(left, right)

  /** Hash first so the comparison is over two fixed-length values. */
  private def digest(value: Array[Byte]): Array[Byte] = {
    val sha = MessageDigest.getInstance("SHA-256")
    sha.digest(value)
  }
}
