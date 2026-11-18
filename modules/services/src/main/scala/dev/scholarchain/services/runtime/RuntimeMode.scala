package dev.scholarchain.services.runtime

/** The runtime the service process composes.
  *
  * Selection is explicit and defaults to [[RuntimeMode.Local]]: a process that does not set
  * [[RuntimeMode.EnvironmentVariable]] composes [[LocalRuntime]] and cannot contact AWS. There is
  * no silent fallback in either direction. An unrecognised value is a startup error naming the
  * accepted values, because guessing would turn a typo in a deployment manifest into one of two
  * failures this role exists to prevent: a local fixture served as production, or an unintended AWS
  * composition.
  */
sealed trait RuntimeMode extends Product with Serializable {

  /** The accepted spelling of this mode. */
  def name: String
}

object RuntimeMode {

  /** Compose the in-memory [[LocalRuntime]]; the default. */
  case object Local extends RuntimeMode {
    val name: String = "local"
  }

  /** Compose the production AWS root, [[AwsRuntime]]. */
  case object Aws extends RuntimeMode {
    val name: String = "aws"
  }

  /** The environment variable that selects a mode. */
  val EnvironmentVariable: String = "SCHOLARCHAIN_RUNTIME"

  /** The mode selected when the variable is absent or blank. */
  val default: RuntimeMode = Local

  /** Every accepted mode, in declaration order. */
  val known: Vector[RuntimeMode] = Vector(Local, Aws)

  /** The accepted spellings, in declaration order. */
  val accepted: Vector[String] = known.map(_.name)

  /** Resolve one value, treating `None` and a blank value as [[default]].
    *
    * Matching is trimmed and case-insensitive for the same reason
    * [[dev.scholarchain.services.http .ServiceRole]] is: an environment variable written `AWS` by a
    * deployment tool is the same instruction, and refusing it would be a surprise rather than a
    * safety measure.
    *
    * The error names no value. A rejected value is whatever a deployment manifest happened to hold,
    * and the accepted spellings are the actionable diagnostic.
    */
  def parse(value: Option[String]): Either[String, RuntimeMode] = {
    val text = Option(value).flatten.map(_.trim).filter(_.nonEmpty)
    text match {
      case None => Right(default)
      case Some(raw) =>
        val normalised = raw.toLowerCase(java.util.Locale.ROOT)
        known.find(_.name == normalised).toRight(problem)
    }
  }

  /** Resolve the mode from an explicit environment map. Tests must call this rather than read
    * `sys.env`, so a suite never depends on the process environment.
    */
  def fromEnvironment(env: Map[String, String]): Either[String, RuntimeMode] =
    parse(Option(env).getOrElse(Map.empty[String, String]).get(EnvironmentVariable))

  private def problem: String =
    EnvironmentVariable + " must be one of: " + accepted.mkString(", ")
}
