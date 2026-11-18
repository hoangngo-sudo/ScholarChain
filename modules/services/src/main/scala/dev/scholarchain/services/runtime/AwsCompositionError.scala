package dev.scholarchain.services.runtime

/** Why the AWS composition cannot start.
  *
  * Every case is a value, never an exception, and every rendered line is safe to write to a log or
  * return from a startup check. A line names a binding, a configuration key or an owner, and
  * nothing else: no credential, no account id, no ARN and no configured value is ever rendered,
  * because a startup diagnostic is exactly the text most likely to reach a shared log.
  *
  * The failure set is deterministic. Missing bindings are sorted by binding name and storage
  * settings are reported in a fixed field order, so the same broken deployment always produces the
  * same report.
  */
sealed trait AwsCompositionError extends Product with Serializable {

  /** One line per problem, in a stable order. */
  def lines: Vector[String]

  /** The lines joined by newlines. */
  final def render: String = lines.mkString("\n")
}

object AwsCompositionError {

  /** One required workflow port that is absent from the composition record. */
  final case class MissingBindings(missing: Vector[MissingBinding]) extends AwsCompositionError {

    def lines: Vector[String] =
      Vector(
        "the aws runtime cannot start: " + missing.size.toString +
          " required binding(s) have no binding in this composition"
      ) ++ missing.map(binding => "  - " + binding.line)
  }

  /** Storage settings an `AppConfig` cannot source. */
  final case class UnresolvedSettings(fields: Vector[UnsourcedStorageSetting])
      extends AwsCompositionError {

    def lines: Vector[String] =
      Vector(
        "the aws runtime cannot start: " + fields.size.toString +
          " storage setting(s) have no configuration source; no value is guessed"
      ) ++ fields.map(field => "  - " + field.line)
  }

  /** The mapped adapter storage configuration fails its own validation. The problems are field
    * names and bounds, never secrets.
    */
  final case class InvalidStorageConfiguration(problems: Vector[String])
      extends AwsCompositionError {

    def lines: Vector[String] =
      Vector("the aws runtime cannot start: the adapter storage configuration is invalid") ++
        problems.map(problem => "  - " + problem)
  }

  /** A supplied setting or collaborator is unusable before any client is built. */
  final case class InvalidInput(name: String, reason: String, owner: String)
      extends AwsCompositionError {

    def lines: Vector[String] =
      Vector("the aws runtime cannot start: '" + name + "' is unusable: " + reason) ++
        Vector("  - owner: " + owner)
  }

  /** A constructor rejected its inputs or a client factory failed. Only the exception class is
    * recorded: an exception message can carry an endpoint, an account id or a token.
    */
  final case class ConstructionFailed(stage: String, errorClass: String)
      extends AwsCompositionError {

    def lines: Vector[String] =
      Vector(
        "the aws runtime cannot start: constructing " + stage + " failed with " + errorClass
      )
  }

  /** Several independent failures, reported together so one restart does not reveal only the first.
    */
  final case class Combined(errors: Vector[AwsCompositionError]) extends AwsCompositionError {

    def lines: Vector[String] = errors.flatMap(_.lines)
  }

  /** Collapse one error to itself and several to [[Combined]], preserving order. */
  def combine(errors: Vector[AwsCompositionError]): AwsCompositionError =
    if (errors.size == 1) errors.head else Combined(errors)
}
