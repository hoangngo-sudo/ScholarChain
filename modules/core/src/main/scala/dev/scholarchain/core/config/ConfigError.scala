package dev.scholarchain.core.config

/** A typed configuration failure.
  *
  * `ConfigError` is the only error type [[ConfigLoader]] returns, and like
  * [[dev.scholarchain.core.validation.ValidationError]] it is deliberately NOT an `Exception`:
  * configuration failures are values, not control flow.
  *
  * Every error carries the logical key path, the environment variable NAME when the key is
  * environment-backed, and a rendered `message`. It never carries a configured value: a bucket
  * name, region, endpoint, port or model identifier is data that may be secret-adjacent, and a
  * configuration error is routinely written to a log. The safe diagnostic is *which key is wrong*
  * and *which environment variable supplies it*, not *what it held*.
  *
  * The `code` strings are part of the configuration-report contract; renaming one is a contract
  * change and requires a contract-test update.
  */
sealed abstract class ConfigError(
    val code: String,
    val keyPath: String,
    val envVar: Option[String],
    val message: String
) extends Product
    with Serializable {

  /** Deterministic ordering key: logical key path, then code, then environment variable name.
    *
    * Ordering by key path first is what makes a multi-error report stable and reviewable: the same
    * broken configuration always produces the same report, regardless of map iteration order.
    */
  final def sortKey: String =
    keyPath + "\u0000" + code + "\u0000" + envVar.getOrElse("")
}

object ConfigError {

  /** Sort errors into the documented deterministic order (key path, code, env var name). */
  def sorted(errors: Vector[ConfigError]): Vector[ConfigError] =
    errors.sortBy(error => error.sortKey)

  /** A required environment-backed key has no value in the supplied environment. */
  final case class MissingRequiredKey(override val keyPath: String, envVarName: String)
      extends ConfigError(
        "CONFIG_MISSING_ENV",
        keyPath,
        Some(envVarName),
        "required configuration key '" + keyPath + "' has no value: environment variable '" +
          envVarName + "' is not set or is blank"
      )

  /** A key that must be supplied by the configuration resource has no value. */
  final case class MissingKey(override val keyPath: String)
      extends ConfigError(
        "CONFIG_MISSING_KEY",
        keyPath,
        None,
        "required configuration key '" + keyPath +
          "' is absent from the configuration resource; code supplies no default for it"
      )

  /** A required text value was empty or whitespace only. */
  final case class BlankValue(override val keyPath: String)
      extends ConfigError(
        "CONFIG_BLANK_VALUE",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must not be blank"
      )

  /** A text value that becomes one S3 key segment was not safe for one: blank, or containing the
    * `#` delimiter, the `/` path separator, whitespace or a control character. `rule` is static
    * policy and is safe to render; the rejected value is never echoed.
    */
  final case class InvalidKeySegment(override val keyPath: String, rule: String)
      extends ConfigError(
        "CONFIG_INVALID_KEY_SEGMENT",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must be " + rule
      )

  /** A value that must be an integer was not one. The value itself is never echoed. */
  final case class NotAnInteger(override val keyPath: String)
      extends ConfigError(
        "CONFIG_NOT_AN_INTEGER",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must be an integer"
      )

  /** A value that must be a decimal number was not one. The value itself is never echoed. */
  final case class NotANumber(override val keyPath: String)
      extends ConfigError(
        "CONFIG_NOT_A_NUMBER",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must be a decimal number"
      )

  /** A numeric value was NaN or infinite. Both are rejected because they silently defeat every
    * comparison a threshold check relies on.
    */
  final case class NonFiniteNumber(override val keyPath: String)
      extends ConfigError(
        "CONFIG_NON_FINITE_NUMBER",
        keyPath,
        None,
        "configuration key '" + keyPath +
          "' must be a finite number; NaN and infinity are rejected"
      )

  /** A numeric value was outside its documented inclusive bounds. Bounds are static policy, not
    * configured values, so they are safe to render.
    */
  final case class NumberOutOfRange(
      override val keyPath: String,
      minimum: String,
      maximum: String
  ) extends ConfigError(
        "CONFIG_NUMBER_OUT_OF_RANGE",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must be within [" + minimum + ", " + maximum + "]"
      )

  /** The entity-resolution thresholds were not totally ordered. */
  final case class ThresholdOrderingViolation(override val keyPath: String, rule: String)
      extends ConfigError(
        "CONFIG_THRESHOLD_ORDERING",
        keyPath,
        None,
        "entity-resolution thresholds at '" + keyPath + "' must satisfy " + rule
      )

  /** Two S3 Vectors index names resolved to the same value. Index names are versioned policy, so a
    * collision would silently mix incompatible embeddings.
    */
  final case class DuplicateIndexName(firstKeyPath: String, secondKeyPath: String)
      extends ConfigError(
        "CONFIG_DUPLICATE_INDEX_NAME",
        firstKeyPath,
        None,
        "S3 Vectors index names at '" + firstKeyPath + "' and '" + secondKeyPath +
          "' must be distinct"
      )

  /** `configSchemaVersion` did not parse as a supported configuration schema version.
    *
    * `detail` is the stable code of the underlying
    * [[dev.scholarchain.core.validation.ValidationError]], never the offending value.
    */
  final case class ConfigSchemaVersionRejected(override val keyPath: String, detail: String)
      extends ConfigError(
        "CONFIG_SCHEMA_VERSION_REJECTED",
        keyPath,
        None,
        "configuration key '" + keyPath + "' is not a supported configuration schema version (" +
          detail + ")"
      )

  /** The configuration resource was not found on the classpath. */
  final case class ConfigResourceNotFound(resourcePath: String)
      extends ConfigError(
        "CONFIG_RESOURCE_NOT_FOUND",
        "",
        None,
        "configuration resource '" + resourcePath + "' was not found on the classpath"
      )

  /** The configuration resource could not be parsed or resolved.
    *
    * The parser's own message is deliberately suppressed: a HOCON parser echoes the offending text,
    * and that text can be a value. The stable code plus the resource path is the safe diagnostic.
    */
  final case class MalformedResource(resourcePath: String)
      extends ConfigError(
        "CONFIG_MALFORMED_RESOURCE",
        "",
        None,
        "configuration resource '" + resourcePath +
          "' is not valid HOCON (parser detail suppressed because it may echo a value)"
      )

  /** A key resolved to a HOCON list or object where a scalar is required. */
  final case class NotAScalar(override val keyPath: String, valueType: String)
      extends ConfigError(
        "CONFIG_NOT_A_SCALAR",
        keyPath,
        None,
        "configuration key '" + keyPath + "' must be a scalar value, got a " + valueType
      )
}
