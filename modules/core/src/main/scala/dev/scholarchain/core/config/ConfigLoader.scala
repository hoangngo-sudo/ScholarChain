package dev.scholarchain.core.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigException
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigResolveOptions
import com.typesafe.config.ConfigValueType

import dev.scholarchain.core.validation.ValidationError
import dev.scholarchain.core.version.SchemaVersion

/** Loads and validates the versioned ScholarChain configuration.
  *
  * The loader is pure: it takes an explicit environment map, reads the one bundled HOCON resource
  * from the classpath, and returns either every typed error it found or a validated [[AppConfig]].
  * It never reads `sys.env` itself (except through [[loadFromSystemEnvironment]], which the caller
  * opts into), never touches the filesystem, never mutates the process environment and never throws
  * a typesafe-config exception to its caller.
  *
  * ==Precedence, exactly as implemented==
  *
  *   1. '''Explicit environment map.''' A key whose [[ConfigKey]] declares an environment variable
  *      takes the value of that variable from the supplied map, when the value is non-blank. For a
  *      key with `envRequired = true`, this is the ONLY source: a value elsewhere is not accepted.
  *   2. '''Resolved HOCON document.''' Otherwise the bundled resource value is used, after optional
  *      substitutions have been resolved against the same environment map. An optional substitution
  *      (`${?NAME}`) that does not resolve makes the key absent; an absent required key is a typed
  *      error, never a default.
  *   3. '''Documented code default.''' This layer exists for the documented non-environment policy
  *      values and is deliberately EMPTY: every such default lives in the versioned resource, so a
  *      policy change is a reviewed resource change. `ConfigKeys` carries no default values.
  *
  * Blank environment values count as absent, because an empty bucket name or port is a missing
  * value, not a value. Values are trimmed before parsing and before being returned.
  *
  * ==Validation, at load==
  *
  * Every check is performed on every key, and every failure is collected; the loader never stops at
  * the first problem. The report is sorted by logical key path, then error code, then environment
  * variable name, so the same broken configuration always produces the same report. Checks are:
  * integer and decimal syntax, finiteness, closed numeric ranges (port `1..65535`, positive limits
  * and timeouts, retry bound `0..10`), threshold ordering `rejectThreshold < llmBandMin <=
  * llmBandMax < acceptThreshold` with every threshold in `[0.0, 1.0]`, non-blank text, S3
  * key-segment safety for `dataset.id`, `dataset.runId` and `dataset.version`, distinct vector
  * index names, and a supported `configSchemaVersion` parsed through [[SchemaVersion.parseConfig]].
  *
  * No configured value is ever rendered: [[ConfigError]] names the key and, when relevant, the
  * environment variable, never the value it held.
  */
object ConfigLoader {

  /** The one bundled configuration resource. */
  val DefaultResourcePath: String = "scholarchain-config.conf"

  /** The documented ordering invariant for the entity-resolution thresholds. */
  val ThresholdRule: String = ConfigKeys.ThresholdRule

  /** The documented safety rule for a value that becomes one S3 key segment. */
  val KeySegmentRule: String = ConfigKeys.KeySegmentRule

  private val PortMinimum: Int = 1
  private val PortMaximum: Int = 65535
  private val TimeoutMinimum: Long = 1L
  private val TimeoutMaximum: Long = 600000L
  private val PositiveLimitMinimum: Int = 1
  private val PositiveLimitMaximum: Int = 1000000
  private val ConcurrencyMinimum: Int = 1
  private val ConcurrencyMaximum: Int = 1000
  private val RetryMinimum: Int = 0
  private val RetryMaximum: Int = 10
  private val ThresholdMinimum: Double = 0.0
  private val ThresholdMaximum: Double = 1.0

  /** Load the configuration from an explicit environment map.
    *
    * @param env
    *   environment variables, supplied by the caller (tests must never mutate `sys.env`)
    * @param resourcePath
    *   classpath resource holding the versioned HOCON document
    */
  def load(
      env: Map[String, String],
      resourcePath: String = DefaultResourcePath
  ): Either[Vector[ConfigError], AppConfig] = {
    val safeEnv: Map[String, String] = if (env == null) Map.empty[String, String] else env
    parseResource(resourcePath) match {
      case Left(error) => Left(Vector(error))
      case Right(document) => loadDocument(document, safeEnv, resourcePath)
    }
  }

  /** Convenience entry point for a running process: resolves `sys.env` once and delegates.
    *
    * Tests must call [[load]] with an explicit map instead, so a suite can never depend on (or
    * mutate) the process environment.
    */
  def loadFromSystemEnvironment(): Either[Vector[ConfigError], AppConfig] =
    load(sys.env)

  /** Load from an already parsed, possibly unresolved HOCON document.
    *
    * This is the seam the unit tests use to vary one value at a time without inventing extra
    * resources: the test parses an override document and gives the bundled document as its
    * fallback, which exercises exactly the same resolution and validation path as [[load]]. It is
    * `private[core]` because the public contract is "load the versioned resource", not "load
    * arbitrary HOCON".
    */
  private[core] def loadDocument(
      document: Config,
      env: Map[String, String],
      origin: String
  ): Either[Vector[ConfigError], AppConfig] = {
    val safeEnv: Map[String, String] = if (env == null) Map.empty[String, String] else env
    val envValues: Map[String, String] = declaredEnvValues(safeEnv)
    resolve(document, envValues, origin) match {
      case Left(error) => Left(Vector(error))
      case Right(resolved) =>
        val leaves = leafValues(resolved)
        val reader = new Reader(leaves.values, envValues, leaves.invalidPaths)
        val config = build(reader)
        val errors = ConfigError.sorted(leaves.errors ++ reader.errors)
        if (errors.isEmpty) Right(config) else Left(errors)
    }
  }

  // ---------------------------------------------------------------------------
  // Resource, resolution and leaf collection
  // ---------------------------------------------------------------------------

  private def parseResource(resourcePath: String): Either[ConfigError, Config] = {
    val options = ConfigParseOptions.defaults().setAllowMissing(false)
    try {
      Right(ConfigFactory.parseResources(classOf[AppConfig].getClassLoader, resourcePath, options))
    } catch {
      case _: ConfigException.IO => Left(ConfigError.ConfigResourceNotFound(resourcePath))
      case _: ConfigException => Left(ConfigError.MalformedResource(resourcePath))
    }
  }

  /** Resolve optional substitutions against the SUPPLIED map only.
    *
    * `setUseSystemEnvironment(false)` is what makes the loader deterministic: without it,
    * typesafe-config would consult the real process environment for an unresolved name, and a test
    * (or a service) would observe values it never supplied.
    */
  private def resolve(
      document: Config,
      envValues: Map[String, String],
      origin: String
  ): Either[ConfigError, Config] = {
    val javaEnv = new java.util.HashMap[String, String]()
    envValues.foreach { case (name, value) => javaEnv.put(name, value) }
    val envConfig = ConfigFactory.parseMap(javaEnv)
    val options = ConfigResolveOptions
      .defaults()
      .setUseSystemEnvironment(false)
      .setAllowUnresolved(false)
    try {
      Right(document.resolveWith(envConfig, options))
    } catch {
      case _: ConfigException => Left(ConfigError.MalformedResource(origin))
    }
  }

  private final case class Leaves(
      values: Map[String, String],
      errors: Vector[ConfigError],
      invalidPaths: Set[String]
  )

  /** Flatten a resolved document to scalar leaves, keeping every value as text.
    *
    * Keeping everything as text lets one reader parse integers, longs and decimals identically for
    * resource values and environment values, so the two sources cannot diverge in how they are
    * interpreted.
    */
  private def leafValues(config: Config): Leaves = {
    var values = Map.empty[String, String]
    var errors = Vector.empty[ConfigError]
    var invalidPaths = Set.empty[String]
    val iterator = config.entrySet().iterator()
    while (iterator.hasNext) {
      val entry = iterator.next()
      val path = entry.getKey
      val value = entry.getValue
      value.valueType() match {
        case ConfigValueType.STRING =>
          values = values.updated(path, String.valueOf(value.unwrapped()))
        case ConfigValueType.NUMBER =>
          values = values.updated(path, String.valueOf(value.unwrapped()))
        case ConfigValueType.BOOLEAN =>
          values = values.updated(path, String.valueOf(value.unwrapped()))
        case ConfigValueType.NULL => ()
        case other =>
          errors = errors :+ ConfigError.NotAScalar(path, String.valueOf(other))
          invalidPaths = invalidPaths + path
      }
    }
    Leaves(values, errors, invalidPaths)
  }

  /** The supplied environment, restricted to the variables the key table declares, trimmed, with
    * blank values treated as absent.
    */
  private def declaredEnvValues(env: Map[String, String]): Map[String, String] = {
    var result = Map.empty[String, String]
    ConfigKeys.all.foreach { key =>
      key.envVar match {
        case Some(name) =>
          env.get(name) match {
            case Some(raw) if raw != null && raw.trim.nonEmpty =>
              result = result.updated(name, raw.trim)
            case _ => ()
          }
        case None => ()
      }
    }
    result
  }

  // ---------------------------------------------------------------------------
  // Typed reading: every failure is collected, never thrown
  // ---------------------------------------------------------------------------

  private final class Reader(
      fileValues: Map[String, String],
      envValues: Map[String, String],
      invalidPaths: Set[String]
  ) {

    private var collected: Vector[ConfigError] = Vector.empty

    def errors: Vector[ConfigError] = collected

    def report(error: ConfigError): Unit = {
      collected = collected :+ error
    }

    private def lookup(key: ConfigKey): Option[String] =
      key.envVar match {
        case Some(name) =>
          if (key.envRequired) envValues.get(name)
          else
            envValues.get(name) match {
              case Some(value) => Some(value)
              case None => fileValues.get(key.keyPath)
            }
        case None => fileValues.get(key.keyPath)
      }

    /** `None` means "no usable value"; the reason has already been recorded. A key whose path
      * already failed the scalar-type check is not reported a second time as missing.
      */
    private def read(key: ConfigKey): Option[String] =
      lookup(key) match {
        case some @ Some(_) => some
        case None =>
          if (!invalidPaths.contains(key.keyPath)) missing(key)
          None
      }

    private def missing(key: ConfigKey): Unit =
      key.envVar match {
        case Some(name) if key.envRequired =>
          report(ConfigError.MissingRequiredKey(key.keyPath, name))
        case _ => report(ConfigError.MissingKey(key.keyPath))
      }

    /** A required non-blank text value, trimmed. Returns `""` when the value is unusable; the error
      * has already been recorded and the placeholder is never observed by a caller.
      */
    def text(key: ConfigKey): String =
      read(key) match {
        case None => ""
        case Some(value) =>
          val trimmed = value.trim
          if (trimmed.isEmpty) {
            report(ConfigError.BlankValue(key.keyPath))
            ""
          } else {
            trimmed
          }
      }

    /** A required text value that must also be safe as one S3 key segment.
      *
      * The rule is [[KeySegmentRule]] and mirrors `StorageKeys.requireSegment("dataset", ...)` in
      * `modules/storage`: non-blank, without the `#` delimiter, without the `/` path separator, and
      * without whitespace or a control character. It is mirrored rather than imported because
      * `core` is the base module and a dependency on `storage` would invert the module graph.
      */
    def keySegment(key: ConfigKey): String =
      text(key) match {
        case "" => ""
        case value =>
          if (isKeySegment(value)) value
          else {
            report(ConfigError.InvalidKeySegment(key.keyPath, KeySegmentRule))
            ""
          }
      }

    private def isKeySegment(value: String): Boolean =
      value != null &&
        value.trim.nonEmpty &&
        value.indexOf('#') < 0 &&
        value.indexOf('/') < 0 &&
        !value.exists(character => character.isWhitespace || character.isControl)

    def integer(key: ConfigKey, minimum: Int, maximum: Int): Int =
      read(key) match {
        case None => 0
        case Some(value) =>
          val trimmed = value.trim
          if (trimmed.isEmpty) {
            report(ConfigError.BlankValue(key.keyPath))
            0
          } else {
            parseInt(trimmed) match {
              case None => report(ConfigError.NotAnInteger(key.keyPath)); 0
              case Some(parsed) =>
                if (parsed < minimum || parsed > maximum) {
                  report(
                    ConfigError.NumberOutOfRange(
                      key.keyPath,
                      minimum.toString,
                      maximum.toString
                    )
                  )
                  0
                } else {
                  parsed
                }
            }
          }
      }

    def longValue(key: ConfigKey, minimum: Long, maximum: Long): Long =
      read(key) match {
        case None => 0L
        case Some(value) =>
          val trimmed = value.trim
          if (trimmed.isEmpty) {
            report(ConfigError.BlankValue(key.keyPath))
            0L
          } else {
            parseLong(trimmed) match {
              case None => report(ConfigError.NotAnInteger(key.keyPath)); 0L
              case Some(parsed) =>
                if (parsed < minimum || parsed > maximum) {
                  report(
                    ConfigError.NumberOutOfRange(
                      key.keyPath,
                      minimum.toString,
                      maximum.toString
                    )
                  )
                  0L
                } else {
                  parsed
                }
            }
          }
      }

    /** A required decimal in `[minimum, maximum]`. `None` means the value was missing, malformed,
      * non-finite or out of range; the corresponding error has already been recorded.
      */
    def decimal(key: ConfigKey, minimum: Double, maximum: Double): Option[Double] =
      read(key) match {
        case None => None
        case Some(value) =>
          val trimmed = value.trim
          if (trimmed.isEmpty) {
            report(ConfigError.BlankValue(key.keyPath))
            None
          } else {
            parseDouble(trimmed) match {
              case None => report(ConfigError.NotANumber(key.keyPath)); None
              case Some(parsed) =>
                if (parsed.isNaN || parsed.isInfinity) {
                  report(ConfigError.NonFiniteNumber(key.keyPath))
                  None
                } else if (parsed < minimum || parsed > maximum) {
                  report(
                    ConfigError.NumberOutOfRange(key.keyPath, minimum.toString, maximum.toString)
                  )
                  None
                } else {
                  Some(parsed)
                }
            }
          }
      }
  }

  private def parseInt(raw: String): Option[Int] =
    try Some(Integer.parseInt(raw))
    catch { case _: NumberFormatException => None }

  private def parseLong(raw: String): Option[Long] =
    try Some(java.lang.Long.parseLong(raw))
    catch { case _: NumberFormatException => None }

  private def parseDouble(raw: String): Option[Double] =
    try Some(java.lang.Double.parseDouble(raw))
    catch { case _: NumberFormatException => None }

  // ---------------------------------------------------------------------------
  // Record construction
  // ---------------------------------------------------------------------------

  /** Build the record.
    *
    * Every key is read unconditionally, so every independent failure is collected before the caller
    * decides. When `reader.errors` is non-empty the record is discarded; a placeholder field value
    * is therefore never observed by a caller.
    */
  private def build(reader: Reader): AppConfig = {
    val schemaVersion = readSchemaVersion(reader)

    val application = ApplicationConfig(
      reader.text(ConfigKeys.Environment),
      reader.text(ConfigKeys.Region)
    )

    val dataset = DatasetConfig(
      reader.keySegment(ConfigKeys.DatasetId),
      reader.keySegment(ConfigKeys.DatasetRunId),
      reader.keySegment(ConfigKeys.DatasetVersion)
    )

    val storage = StorageConfig(
      reader.text(ConfigKeys.RawBucket),
      reader.text(ConfigKeys.CuratedBucket),
      reader.text(ConfigKeys.GraphBucket),
      reader.text(ConfigKeys.RagBucket)
    )

    val neptune = NeptuneConfig(
      reader.text(ConfigKeys.NeptuneEndpoint),
      reader.integer(ConfigKeys.NeptunePort, PortMinimum, PortMaximum),
      reader.longValue(ConfigKeys.NeptuneQueryTimeoutMs, TimeoutMinimum, TimeoutMaximum)
    )

    val indexValues = ConfigKeys.indexKeys.map(key => reader.text(key))
    checkDistinctIndexes(reader, indexValues)
    val indexes = IndexNames(
      indexValues(0),
      indexValues(1),
      indexValues(2),
      indexValues(3),
      indexValues(4)
    )
    val s3Vectors = S3VectorsConfig(reader.text(ConfigKeys.VectorBucket), indexes)

    val acceptThreshold =
      reader.decimal(ConfigKeys.AcceptThreshold, ThresholdMinimum, ThresholdMaximum)
    val rejectThreshold =
      reader.decimal(ConfigKeys.RejectThreshold, ThresholdMinimum, ThresholdMaximum)
    val llmBandMin = reader.decimal(ConfigKeys.LlmBandMin, ThresholdMinimum, ThresholdMaximum)
    val llmBandMax = reader.decimal(ConfigKeys.LlmBandMax, ThresholdMinimum, ThresholdMaximum)
    val entityResolution = EntityResolutionConfig(
      reader.text(ConfigKeys.EntityResolutionPolicyVersion),
      acceptThreshold.getOrElse(ThresholdMinimum),
      rejectThreshold.getOrElse(ThresholdMinimum),
      llmBandMin.getOrElse(ThresholdMinimum),
      llmBandMax.getOrElse(ThresholdMinimum)
    )
    checkThresholdOrdering(reader, rejectThreshold, llmBandMin, llmBandMax, acceptThreshold)

    val retrieval = RetrievalConfig(
      reader.integer(ConfigKeys.GraphLimit, PositiveLimitMinimum, PositiveLimitMaximum),
      reader.integer(ConfigKeys.VectorLimit, PositiveLimitMinimum, PositiveLimitMaximum),
      reader.integer(ConfigKeys.ContextTokenBudget, PositiveLimitMinimum, PositiveLimitMaximum),
      reader.text(ConfigKeys.FusionPolicyVersion)
    )

    val models = ModelsConfig(
      reader.text(ConfigKeys.EmbeddingModel),
      reader.text(ConfigKeys.SynthesisModel),
      reader.text(ConfigKeys.VerificationModel)
    )

    val operations = OperationsConfig(
      reader.longValue(
        ConfigKeys.SynchronousDeadlineMs,
        TimeoutMinimum,
        TimeoutMaximum
      ),
      reader.integer(ConfigKeys.MaxWorkflowRetries, RetryMinimum, RetryMaximum),
      reader.integer(ConfigKeys.MaxConcurrentLlmCalls, ConcurrencyMinimum, ConcurrencyMaximum)
    )

    AppConfig(
      schemaVersion,
      application,
      dataset,
      storage,
      neptune,
      s3Vectors,
      entityResolution,
      retrieval,
      models,
      operations
    )
  }

  /** `configSchemaVersion` must parse through the configuration-specific
    * [[SchemaVersion.parseConfig]]; an unsupported or malformed version is a typed error and is
    * never coerced to the current version.
    */
  private def readSchemaVersion(reader: Reader): SchemaVersion = {
    val raw = reader.text(ConfigKeys.ConfigSchemaVersion)
    if (raw.isEmpty) {
      SchemaVersion.ConfigCurrent
    } else {
      SchemaVersion.parseConfig(raw) match {
        case Right(version) => version
        case Left(error) =>
          val detail = error match {
            case ValidationError.UnsupportedSchemaVersion(_) => "UNSUPPORTED_SCHEMA_VERSION"
            case ValidationError.MalformedSchemaVersion(_) => "MALFORMED_SCHEMA_VERSION"
            case other => other.code
          }
          reader.report(
            ConfigError.ConfigSchemaVersionRejected(ConfigKeys.ConfigSchemaVersion.keyPath, detail)
          )
          SchemaVersion.ConfigCurrent
      }
    }
  }

  /** Ordering is checked only when all four thresholds parsed individually, so a single bad value
    * yields one error instead of a cascade.
    */
  private def checkThresholdOrdering(
      reader: Reader,
      rejectThreshold: Option[Double],
      llmBandMin: Option[Double],
      llmBandMax: Option[Double],
      acceptThreshold: Option[Double]
  ): Unit = {
    (rejectThreshold, llmBandMin, llmBandMax, acceptThreshold) match {
      case (Some(reject), Some(bandMin), Some(bandMax), Some(accept)) =>
        val ordered = reject < bandMin && bandMin <= bandMax && bandMax < accept
        if (!ordered) {
          reader.report(
            ConfigError.ThresholdOrderingViolation(
              ConfigKeys.EntityResolutionSection,
              ThresholdRule
            )
          )
        }
      case _ => ()
    }
  }

  private def checkDistinctIndexes(reader: Reader, values: Vector[String]): Unit = {
    val complete = values.forall(value => value.nonEmpty)
    if (complete) {
      var i = 0
      while (i < values.size) {
        var j = i + 1
        while (j < values.size) {
          if (values(i) == values(j)) {
            reader.report(
              ConfigError.DuplicateIndexName(
                ConfigKeys.indexKeys(i).keyPath,
                ConfigKeys.indexKeys(j).keyPath
              )
            )
          }
          j += 1
        }
        i += 1
      }
    }
  }
}
