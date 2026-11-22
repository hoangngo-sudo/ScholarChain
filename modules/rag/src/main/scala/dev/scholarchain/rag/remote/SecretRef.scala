package dev.scholarchain.rag.remote

import scala.util.control.NonFatal

/** A typed failure while resolving a credential.
  *
  * No case carries the credential value, only the name of the variable that should hold it.
  */
sealed trait SecretError extends Product with Serializable {

  /** A human-readable description. Never contains the secret value. */
  def message: String
}

object SecretError {

  /** The source the secret should come from is absent or empty. */
  final case class NotConfigured(name: String) extends SecretError {
    def message: String = "secret '" + String.valueOf(name) + "' is not configured"
  }

  /** The source exists but could not be read. */
  final case class Unresolvable(name: String, reason: String) extends SecretError {
    def message: String =
      "secret '" + String.valueOf(name) + "' cannot be resolved: " + String.valueOf(reason)
  }
}

/** A reference to a credential, resolved at call time.
  *
  * A client stores a [[SecretRef]], never a resolved string: the value is fetched only when a
  * request is about to be sent, and it is never a field, a `toString` component or a log line. A
  * missing or unresolvable secret is a [[SecretError]], not an exception.
  */
trait SecretRef {

  /** The name of the source, for diagnostics. Never a secret value. */
  def name: String

  /** Resolve the credential, or explain why it is unavailable. */
  def resolve(): Either[SecretError, String]
}

object SecretRef {

  /** The environment variable that supplies the Voyage AI key. */
  val VoyageApiKeyEnvironment: String = "SCHOLARCHAIN_VOYAGE_API_KEY"

  /** The environment variable that supplies an OpenRouter key (ingestion routed through OpenRouter
    * to the same Voyage model, Phase 15).
    */
  val OpenRouterApiKeyEnvironment: String = "SCHOLARCHAIN_OPENROUTER_API_KEY"

  /** The environment variable that supplies the DeepSeek key. */
  val DeepSeekApiKeyEnvironment: String = "SCHOLARCHAIN_DEEPSEEK_API_KEY"

  /** A reference to an environment variable, read fresh on every call.
    *
    * The environment is the only production source: a secret file on disk would add a second,
    * unaudited copy of the credential.
    */
  def fromEnvironment(name: String): SecretRef = {
    require(name != null && name.trim.nonEmpty, "a secret environment-variable name is required")
    new EnvironmentSecretRef(name)
  }

  /** A value held in memory. **Test-only**: production wiring must use [[fromEnvironment]].
    *
    * The value is held in a private field and never appears in `toString`. A blank value is
    * reported as [[SecretError.NotConfigured]] rather than sent as an empty credential.
    */
  def inMemory(name: String, value: String): SecretRef = {
    require(name != null && name.trim.nonEmpty, "a secret name is required")
    new InMemorySecretRef(name, value)
  }

  private final class EnvironmentSecretRef(val name: String) extends SecretRef {

    def resolve(): Either[SecretError, String] =
      try
        sys.env.get(name).map(_.trim).filter(_.nonEmpty) match {
          case Some(value) => Right(value)
          case None => Left(SecretError.NotConfigured(name))
        }
      catch {
        case NonFatal(error) =>
          Left(SecretError.Unresolvable(name, error.getClass.getSimpleName))
      }

    override def toString: String = "EnvironmentSecretRef(" + name + ")"
  }

  private final class InMemorySecretRef(val name: String, value: String) extends SecretRef {

    def resolve(): Either[SecretError, String] =
      Option(value).map(_.trim).filter(_.nonEmpty) match {
        case Some(secret) => Right(secret)
        case None => Left(SecretError.NotConfigured(name))
      }

    override def toString: String = "InMemorySecretRef(" + name + ", <redacted>)"
  }
}
