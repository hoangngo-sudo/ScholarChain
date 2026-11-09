package dev.scholarchain.services.config

/** The service's configuration, loaded from the environment only.
  *
  * ## Secrets
  *
  * `apiToken` is the sole secret. It is never part of `toString`, never written to a response and
  * never written to a log. A configuration error names a key, never a value.
  *
  * ## Bounds
  *
  * Every timeout and capacity has a hard ceiling as well as a default, so an environment value
  * cannot remove a bound. A value outside its range is a startup error, not a silent clamp, except
  * where `fromEnvironment` states that it clamps.
  */
final case class ServiceConfig(
    host: String,
    port: Int,
    apiToken: String,
    queryTimeoutMillis: Long,
    maxRequestBytes: Int,
    jobWorkers: Int,
    jobQueueCapacity: Int,
    idempotencyTtlMillis: Long,
    idempotencyCapacity: Int,
    resultTtlMillis: Long,
    resultCapacity: Int,
    rateLimitPerMinute: Int,
    metricsEnabled: Boolean,
    graphTimeoutMillis: Long,
    graphMaxDepth: Int,
    graphMaxResults: Int,
    circuitFailureThreshold: Int,
    circuitCooldownMillis: Long
) {

  /** A redacted rendering. The token is replaced, never shortened or partially shown. */
  override def toString: String =
    "ServiceConfig(host=" + host + ", port=" + port.toString + ", apiToken=<redacted>, " +
      "queryTimeoutMillis=" + queryTimeoutMillis.toString + ", maxRequestBytes=" +
      maxRequestBytes.toString + ", jobWorkers=" + jobWorkers.toString + ", jobQueueCapacity=" +
      jobQueueCapacity.toString + ", idempotencyTtlMillis=" + idempotencyTtlMillis.toString +
      ", idempotencyCapacity=" + idempotencyCapacity.toString + ", resultTtlMillis=" +
      resultTtlMillis.toString + ", resultCapacity=" + resultCapacity.toString +
      ", rateLimitPerMinute=" + rateLimitPerMinute.toString + ", metricsEnabled=" +
      metricsEnabled.toString + ", graphTimeoutMillis=" + graphTimeoutMillis.toString +
      ", graphMaxDepth=" + graphMaxDepth.toString + ", graphMaxResults=" + graphMaxResults.toString +
      ", circuitFailureThreshold=" + circuitFailureThreshold.toString +
      ", circuitCooldownMillis=" + circuitCooldownMillis.toString + ")"
}

object ServiceConfig {

  /** The smallest accepted API token. Short tokens are refused at startup. */
  val MinTokenLength: Int = 16

  /** The hard ceiling on a query deadline. */
  val MaxQueryTimeoutMillis: Long = 30000L

  /** The hard ceiling on a request body. */
  val MaxRequestBytesCeiling: Int = 1048576

  /** A safe local default used by tests and by a deliberately unsecured local demo. */
  def localDefault(apiToken: String): ServiceConfig =
    ServiceConfig(
      host = "127.0.0.1",
      port = 8080,
      apiToken = apiToken,
      queryTimeoutMillis = 10000L,
      maxRequestBytes = 65536,
      jobWorkers = 2,
      jobQueueCapacity = 8,
      idempotencyTtlMillis = 300000L,
      idempotencyCapacity = 512,
      resultTtlMillis = 900000L,
      resultCapacity = 256,
      rateLimitPerMinute = 60,
      metricsEnabled = false,
      graphTimeoutMillis = 2000L,
      graphMaxDepth = 2,
      graphMaxResults = 100,
      circuitFailureThreshold = 3,
      circuitCooldownMillis = 15000L
    )

  /** Read configuration from an environment map.
    *
    * The returned error list names keys only. It never includes a value, so a misconfigured token
    * cannot appear in a startup log.
    */
  def fromEnvironment(env: Map[String, String]): Either[Vector[String], ServiceConfig] = {
    val problems = Vector.newBuilder[String]

    def raw(key: String): Option[String] =
      env.get(key).map(_.trim).filter(_.nonEmpty)

    def int(key: String, default: Int, min: Int, max: Int): Int =
      raw(key) match {
        case None => default
        case Some(value) =>
          value.toIntOption match {
            case Some(parsed) if parsed >= min && parsed <= max => parsed
            case _ =>
              problems += (key + " must be an integer in " + min.toString + ".." + max.toString)
              default
          }
      }

    def long(key: String, default: Long, min: Long, max: Long): Long =
      raw(key) match {
        case None => default
        case Some(value) =>
          value.toLongOption match {
            case Some(parsed) if parsed >= min && parsed <= max => parsed
            case _ =>
              problems += (key + " must be an integer in " + min.toString + ".." + max.toString)
              default
          }
      }

    def flag(key: String, default: Boolean): Boolean =
      raw(key) match {
        case None => default
        case Some(value) if value.equalsIgnoreCase("true") => true
        case Some(value) if value.equalsIgnoreCase("false") => false
        case Some(_) =>
          problems += (key + " must be 'true' or 'false'")
          default
      }

    val token = raw("SCHOLARCHAIN_API_TOKEN")
    token match {
      case None => problems += "SCHOLARCHAIN_API_TOKEN is required and must not be blank"
      case Some(value) if value.length < MinTokenLength =>
        problems += ("SCHOLARCHAIN_API_TOKEN must be at least " + MinTokenLength.toString +
          " characters")
      case _ => ()
    }

    val config = ServiceConfig(
      host = raw("SCHOLARCHAIN_SERVICE_HOST").getOrElse("0.0.0.0"),
      port = int("SCHOLARCHAIN_SERVICE_PORT", 8080, 1, 65535),
      apiToken = token.getOrElse(""),
      queryTimeoutMillis = long(
        "SCHOLARCHAIN_QUERY_TIMEOUT_MS",
        10000L,
        100L,
        MaxQueryTimeoutMillis
      ),
      maxRequestBytes = int(
        "SCHOLARCHAIN_MAX_REQUEST_BYTES",
        65536,
        1024,
        MaxRequestBytesCeiling
      ),
      jobWorkers = int("SCHOLARCHAIN_JOB_WORKERS", 2, 1, 16),
      jobQueueCapacity = int("SCHOLARCHAIN_JOB_QUEUE", 8, 0, 128),
      idempotencyTtlMillis = long("SCHOLARCHAIN_IDEMPOTENCY_TTL_MS", 300000L, 1000L, 3600000L),
      idempotencyCapacity = int("SCHOLARCHAIN_IDEMPOTENCY_CAPACITY", 512, 1, 100000),
      resultTtlMillis = long("SCHOLARCHAIN_RESULT_TTL_MS", 900000L, 1000L, 86400000L),
      resultCapacity = int("SCHOLARCHAIN_RESULT_CAPACITY", 256, 1, 100000),
      rateLimitPerMinute = int("SCHOLARCHAIN_RATE_LIMIT_PER_MINUTE", 60, 1, 100000),
      metricsEnabled = flag("SCHOLARCHAIN_METRICS_ENABLED", default = false),
      graphTimeoutMillis = long("SCHOLARCHAIN_GRAPH_TIMEOUT_MS", 2000L, 50L, 5000L),
      graphMaxDepth = int("SCHOLARCHAIN_GRAPH_MAX_DEPTH", 1, 1, 1),
      graphMaxResults = int("SCHOLARCHAIN_GRAPH_MAX_RESULTS", 100, 1, 100),
      circuitFailureThreshold = int("SCHOLARCHAIN_CIRCUIT_FAILURES", 3, 1, 1000),
      circuitCooldownMillis = long("SCHOLARCHAIN_CIRCUIT_COOLDOWN_MS", 15000L, 100L, 3600000L)
    )

    val found = problems.result()
    if (found.isEmpty) Right(config) else Left(found)
  }
}
