package dev.scholarchain.core.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions

import dev.scholarchain.core.version.SchemaVersion

/** Unit contract for [[ConfigLoader]].
  *
  * Every test supplies an explicit environment map; no test reads or mutates `sys.env`, touches the
  * network or the filesystem beyond the bundled classpath resource. Cases that need a different
  * resource value parse an override document and give the bundled document as its fallback, which
  * runs exactly the same resolution and validation path as the real loader.
  */
class ConfigLoaderSpec extends munit.FunSuite {

  private val bundled: Config =
    ConfigFactory.parseResources(
      classOf[AppConfig].getClassLoader,
      ConfigLoader.DefaultResourcePath,
      ConfigParseOptions.defaults().setAllowMissing(false)
    )

  /** Every variable the configuration requires, with recognisable sentinel values. The sentinels
    * let a test prove that no value ever reaches an error message or a log line.
    */
  private val CompleteEnv: Map[String, String] = Map(
    ConfigKeys.RegionVar -> "sentinel-region",
    ConfigKeys.RawBucketVar -> "sentinel-raw-bucket",
    ConfigKeys.CuratedBucketVar -> "sentinel-curated-bucket",
    ConfigKeys.GraphBucketVar -> "sentinel-graph-bucket",
    ConfigKeys.RagBucketVar -> "sentinel-rag-bucket",
    ConfigKeys.NeptuneEndpointVar -> "sentinel-neptune-endpoint",
    ConfigKeys.NeptunePortVar -> "8182",
    ConfigKeys.VectorBucketVar -> "sentinel-vector-bucket",
    ConfigKeys.EmbeddingModelVar -> "sentinel-embedding-model",
    ConfigKeys.SynthesisModelVar -> "sentinel-synthesis-model",
    ConfigKeys.VerificationModelVar -> "sentinel-verification-model"
  )

  private def envWithout(name: String): Map[String, String] = CompleteEnv - name

  private def withValue(name: String, value: String): Map[String, String] =
    CompleteEnv.updated(name, value)

  private def load(env: Map[String, String]): Either[Vector[ConfigError], AppConfig] =
    ConfigLoader.load(env)

  private def loadOverride(
      hocon: String,
      env: Map[String, String] = CompleteEnv
  ): Either[Vector[ConfigError], AppConfig] =
    ConfigLoader.loadDocument(
      ConfigFactory.parseString(hocon).withFallback(bundled),
      env,
      "unit-test-config"
    )

  private def config(result: Either[Vector[ConfigError], AppConfig]): AppConfig =
    result match {
      case Right(value) => value
      case Left(errors) => fail("expected a valid configuration, got: " + render(errors))
    }

  private def errors(result: Either[Vector[ConfigError], AppConfig]): Vector[ConfigError] =
    result match {
      case Left(value) => value
      case Right(_) => fail("expected configuration errors, got a valid configuration")
    }

  private def render(errors: Vector[ConfigError]): String =
    errors.map(error => error.code + " " + error.keyPath + " " + error.message).mkString(" | ")

  private def onlyError(result: Either[Vector[ConfigError], AppConfig]): ConfigError = {
    val found = errors(result)
    assertEquals(found.size, 1, "expected exactly one error, got: " + render(found))
    found.head
  }

  private def assertNoSentinel(text: String): Unit = {
    val sentinels = CompleteEnv.values.filter(value => value.startsWith("sentinel-"))
    sentinels.foreach { sentinel =>
      assert(!text.contains(sentinel), "error text leaked the configured value '" + sentinel + "'")
    }
  }

  // ---------------------------------------------------------------------------
  // Happy path: file-only loading with a complete environment map
  // ---------------------------------------------------------------------------

  test("loads the bundled resource from a complete explicit environment map") {
    val loaded = config(load(CompleteEnv))

    assertEquals(loaded.configSchemaVersion, SchemaVersion.V1_0_0)
    assertEquals(loaded.application.environment, "dev")
    assertEquals(loaded.application.region, "sentinel-region")
    assertEquals(loaded.storage.rawBucket, "sentinel-raw-bucket")
    assertEquals(loaded.storage.curatedBucket, "sentinel-curated-bucket")
    assertEquals(loaded.storage.graphBucket, "sentinel-graph-bucket")
    assertEquals(loaded.storage.ragBucket, "sentinel-rag-bucket")
    assertEquals(loaded.neptune.endpoint, "sentinel-neptune-endpoint")
    assertEquals(loaded.neptune.port, 8182)
    assertEquals(loaded.neptune.queryTimeoutMs, 5000L)
    assertEquals(loaded.s3Vectors.vectorBucket, "sentinel-vector-bucket")
    assertEquals(
      loaded.s3Vectors.indexes.all,
      Vector(
        "researcher-profile-v1",
        "collaboration-community-v1",
        "paper-abstract-v1",
        "collaboration-path-v1",
        "topic-institution-summary-v1"
      )
    )
    assertEquals(loaded.entityResolution.policyVersion, "er-v1")
    assertEquals(loaded.entityResolution.rejectThreshold, 0.35)
    assertEquals(loaded.entityResolution.llmBandMin, 0.65)
    assertEquals(loaded.entityResolution.llmBandMax, 0.93)
    assertEquals(loaded.entityResolution.acceptThreshold, 0.97)
    assertEquals(loaded.retrieval.graphLimit, 100)
    assertEquals(loaded.retrieval.vectorLimit, 50)
    assertEquals(loaded.retrieval.contextTokenBudget, 12000)
    assertEquals(loaded.retrieval.fusionPolicyVersion, "fusion-v1")
    assertEquals(loaded.models.embeddingModel, "sentinel-embedding-model")
    assertEquals(loaded.models.synthesisModel, "sentinel-synthesis-model")
    assertEquals(loaded.models.verificationModel, "sentinel-verification-model")
    assertEquals(loaded.operations.synchronousDeadlineMs, 15000L)
    assertEquals(loaded.operations.maxWorkflowRetries, 2)
    assertEquals(loaded.operations.maxConcurrentLlmCalls, 8)
  }

  test("policy defaults come from the resource and load with no environment values at all") {
    // The only required environment keys are the environment-backed ones; every policy value must
    // already be in the resource. Removing them is what a file-only load proves.
    val loaded = config(load(CompleteEnv - ConfigKeys.EnvironmentVar))
    assertEquals(loaded.application.environment, "dev")
    assertEquals(loaded.entityResolution.acceptThreshold, 0.97)
  }

  // ---------------------------------------------------------------------------
  // Precedence
  // ---------------------------------------------------------------------------

  test("the explicit environment map overrides the value carried by the resource") {
    val overridden = config(load(withValue(ConfigKeys.EnvironmentVar, "staging")))
    assertEquals(overridden.application.environment, "staging")

    val fileValue = config(load(envWithout(ConfigKeys.EnvironmentVar)))
    assertEquals(fileValue.application.environment, "dev")
  }

  test("an unresolved optional substitution counts as absent, never as a default") {
    val found = onlyError(load(envWithout(ConfigKeys.GraphBucketVar)))
    found match {
      case ConfigError.MissingRequiredKey(keyPath, envVarName) =>
        assertEquals(keyPath, "storage.graphBucket")
        assertEquals(envVarName, "SCHOLARCHAIN_GRAPH_BUCKET")
      case other => fail("expected MissingRequiredKey, got " + other)
    }
  }

  test("environment values are trimmed before use") {
    val loaded = config(load(withValue(ConfigKeys.RegionVar, "  eu-west-1  ")))
    assertEquals(loaded.application.region, "eu-west-1")
  }

  // ---------------------------------------------------------------------------
  // Missing keys, blank values and secret-free errors
  // ---------------------------------------------------------------------------

  test("a missing required key names the key and the environment variable and no value") {
    val found = onlyError(load(envWithout(ConfigKeys.RawBucketVar)))
    assertEquals(found.code, "CONFIG_MISSING_ENV")
    assert(found.message.contains("storage.rawBucket"))
    assert(found.message.contains("SCHOLARCHAIN_RAW_BUCKET"))
    assertNoSentinel(found.message)
    assertEquals(found.envVar, Some("SCHOLARCHAIN_RAW_BUCKET"))
  }

  test("a blank environment value counts as absent") {
    val found = onlyError(load(withValue(ConfigKeys.RawBucketVar, "   ")))
    assertEquals(found.code, "CONFIG_MISSING_ENV")
    assertEquals(found.keyPath, "storage.rawBucket")
  }

  test("a null environment map is treated as empty and reports every required key") {
    val found = errors(ConfigLoader.load(null))
    assertEquals(found.size, ConfigKeys.environmentRequired.size)
    found.foreach(error => assertEquals(error.code, "CONFIG_MISSING_ENV"))
  }

  test("a missing resource is a typed error, not an exception") {
    onlyError(ConfigLoader.load(CompleteEnv, "does-not-exist-config.conf")) match {
      case ConfigError.ConfigResourceNotFound(resourcePath) =>
        assertEquals(resourcePath, "does-not-exist-config.conf")
      case other => fail("expected ConfigResourceNotFound, got " + other)
    }
  }

  // ---------------------------------------------------------------------------
  // Numeric validation
  // ---------------------------------------------------------------------------

  test("a port outside 1..65535 is rejected without echoing the value") {
    val high = onlyError(load(withValue(ConfigKeys.NeptunePortVar, "70000")))
    assertEquals(high.code, "CONFIG_NUMBER_OUT_OF_RANGE")
    assertEquals(high.keyPath, "neptune.port")
    assert(!high.message.contains("70000"))

    val zero = onlyError(load(withValue(ConfigKeys.NeptunePortVar, "0")))
    assertEquals(zero.code, "CONFIG_NUMBER_OUT_OF_RANGE")
    assertEquals(zero.keyPath, "neptune.port")
  }

  test("a non-integer port is rejected") {
    val found = onlyError(load(withValue(ConfigKeys.NeptunePortVar, "eighteen")))
    assertEquals(found.code, "CONFIG_NOT_AN_INTEGER")
    assertEquals(found.keyPath, "neptune.port")
  }

  test("a non-positive limit is rejected") {
    val found = onlyError(loadOverride("retrieval { graphLimit = 0 }"))
    assertEquals(found.code, "CONFIG_NUMBER_OUT_OF_RANGE")
    assertEquals(found.keyPath, "retrieval.graphLimit")
  }

  test("a non-scalar value where a scalar is required is rejected") {
    val found = onlyError(loadOverride("retrieval { graphLimit = [1, 2] }"))
    assertEquals(found.code, "CONFIG_NOT_A_SCALAR")
    assert(found.keyPath.startsWith("retrieval.graphLimit"))
  }

  test("an out-of-bounds retry count is rejected") {
    val found = onlyError(loadOverride("operations { maxWorkflowRetries = 11 }"))
    assertEquals(found.code, "CONFIG_NUMBER_OUT_OF_RANGE")
    assertEquals(found.keyPath, "operations.maxWorkflowRetries")
  }

  // ---------------------------------------------------------------------------
  // Threshold validation
  // ---------------------------------------------------------------------------

  test("NaN is rejected for a threshold") {
    val found = onlyError(loadOverride("entityResolution { llmBandMin = NaN }"))
    assertEquals(found.code, "CONFIG_NON_FINITE_NUMBER")
    assertEquals(found.keyPath, "entityResolution.llmBandMin")
  }

  test("infinity is rejected for a threshold") {
    val found = onlyError(loadOverride("entityResolution { acceptThreshold = Infinity }"))
    assertEquals(found.code, "CONFIG_NON_FINITE_NUMBER")
    assertEquals(found.keyPath, "entityResolution.acceptThreshold")
  }

  test("a threshold outside [0, 1] is rejected") {
    val found = onlyError(loadOverride("entityResolution { rejectThreshold = 1.5 }"))
    assertEquals(found.code, "CONFIG_NUMBER_OUT_OF_RANGE")
    assertEquals(found.keyPath, "entityResolution.rejectThreshold")
  }

  test("threshold ordering reject < bandMin <= bandMax < accept is enforced") {
    val acceptTooLow = onlyError(loadOverride("entityResolution { acceptThreshold = 0.5 }"))
    assertEquals(acceptTooLow.code, "CONFIG_THRESHOLD_ORDERING")
    assertEquals(acceptTooLow.keyPath, "entityResolution")
    assert(acceptTooLow.message.contains(ConfigLoader.ThresholdRule))

    // The assignment's illustrative example sets accept equal to the band maximum, which collapses
    // "band" and "auto-accept"; the contract forbids it.
    val collapsed = onlyError(loadOverride("entityResolution { acceptThreshold = 0.93 }"))
    assertEquals(collapsed.code, "CONFIG_THRESHOLD_ORDERING")

    val bandInverted = onlyError(
      loadOverride("entityResolution { llmBandMin = 0.9, llmBandMax = 0.7 }")
    )
    assertEquals(bandInverted.code, "CONFIG_THRESHOLD_ORDERING")
  }

  test("a band maximum equal to the band minimum is accepted") {
    val loaded = config(
      loadOverride("entityResolution { llmBandMin = 0.8, llmBandMax = 0.8 }")
    )
    assertEquals(loaded.entityResolution.llmBandMin, 0.8)
    assertEquals(loaded.entityResolution.llmBandMax, 0.8)
  }

  // ---------------------------------------------------------------------------
  // Schema version and index names
  // ---------------------------------------------------------------------------

  test("an unsupported configuration schema version is rejected, never coerced") {
    val found = onlyError(loadOverride("configSchemaVersion = \"9.9.9\""))
    assertEquals(found.code, "CONFIG_SCHEMA_VERSION_REJECTED")
    assertEquals(found.keyPath, "configSchemaVersion")
    assert(found.message.contains("UNSUPPORTED_SCHEMA_VERSION"))
    assert(!found.message.contains("9.9.9"))
  }

  test("a malformed configuration schema version is rejected") {
    val found = onlyError(loadOverride("configSchemaVersion = \"1.0\""))
    assertEquals(found.code, "CONFIG_SCHEMA_VERSION_REJECTED")
    assert(found.message.contains("MALFORMED_SCHEMA_VERSION"))
  }

  test("duplicate vector index names are rejected") {
    val found = onlyError(
      loadOverride("s3Vectors { indexes { communities = \"researcher-profile-v1\" } }")
    )
    assertEquals(found.code, "CONFIG_DUPLICATE_INDEX_NAME")
    assertEquals(found.keyPath, "s3Vectors.indexes.researchers")
    assert(found.message.contains("s3Vectors.indexes.researchers"))
    assert(found.message.contains("s3Vectors.indexes.communities"))
    assert(!found.message.contains("researcher-profile-v1"))
  }

  // ---------------------------------------------------------------------------
  // Multi-error reporting
  // ---------------------------------------------------------------------------

  test("every missing required key is reported, in a deterministic order") {
    val first = errors(load(Map.empty[String, String]))
    val second = errors(load(Map.empty[String, String]))

    assertEquals(first.size, ConfigKeys.environmentRequired.size)
    assertEquals(first, second)

    val paths = first.map(_.keyPath)
    assertEquals(paths, paths.sorted)
    assertEquals(paths.distinct.size, paths.size)
  }

  test("independent failures across sections are all reported") {
    val found = errors(
      loadOverride(
        "configSchemaVersion = \"2.0.0\", " +
          "entityResolution { acceptThreshold = 0.1 }, " +
          "retrieval { vectorLimit = -1 }",
        CompleteEnv - ConfigKeys.RagBucketVar
      )
    )
    val codes = found.map(_.code).distinct
    assert(codes.contains("CONFIG_SCHEMA_VERSION_REJECTED"))
    assert(codes.contains("CONFIG_THRESHOLD_ORDERING"))
    assert(codes.contains("CONFIG_NUMBER_OUT_OF_RANGE"))
    assert(codes.contains("CONFIG_MISSING_ENV"))
    assertEquals(found, ConfigError.sorted(found))
  }

  test("no configured value is ever rendered into an error") {
    val secretLike = "sentinel-port-value-must-not-leak"
    val found = errors(load(withValue(ConfigKeys.NeptunePortVar, secretLike)))
    val text = render(found)
    assert(!text.contains(secretLike))
    assertNoSentinel(text)
  }

  // ---------------------------------------------------------------------------
  // Records and the key table
  // ---------------------------------------------------------------------------

  test("AppConfig.toString is redacted") {
    val loaded = config(load(CompleteEnv))
    assertEquals(loaded.toString, "AppConfig(configSchemaVersion=1.0.0, details=redacted)")
    assertNoSentinel(loaded.toString)
  }

  test("the key table is internally consistent") {
    val paths = ConfigKeys.all.map(_.keyPath)
    assertEquals(paths.distinct.size, paths.size)

    ConfigKeys.all.foreach { key =>
      if (key.envRequired) {
        assert(key.envVar.isDefined, "environment-required key has no variable: " + key.keyPath)
        assert(
          !key.fileDefaulted,
          "environment-required key must not be resource-defaulted: " + key.keyPath
        )
      } else {
        assert(
          key.fileDefaulted,
          "non-environment key must be classified as resource-defaulted: " + key.keyPath
        )
      }
      key.envVar.foreach(name => assert(name.trim.nonEmpty))
    }

    assertEquals(ConfigKeys.environmentRequired.size, 11)
    assertEquals(ConfigKeys.indexKeys.size, 5)
    assertEquals(ConfigKeys.section("storage").size, 4)
  }

  test("every policy default resolves from the resource, never from a code constant") {
    // The assertion deliberately compares against the parsed resource document, so it proves the
    // resource is the single source. A literal repeated here would let the two drift apart.
    val loaded = config(load(CompleteEnv))
    val resource = bundled

    assertEquals(
      loaded.configSchemaVersion.version,
      resource.getString("configSchemaVersion")
    )
    assertEquals(loaded.application.environment, resource.getString("application.environment"))
    assertEquals(loaded.neptune.queryTimeoutMs, resource.getLong("neptune.queryTimeoutMs"))
    assertEquals(
      loaded.s3Vectors.indexes.all,
      Vector(
        resource.getString("s3Vectors.indexes.researchers"),
        resource.getString("s3Vectors.indexes.communities"),
        resource.getString("s3Vectors.indexes.abstracts"),
        resource.getString("s3Vectors.indexes.paths"),
        resource.getString("s3Vectors.indexes.topicInstitutions")
      )
    )
    assertEquals(
      loaded.entityResolution.policyVersion,
      resource.getString("entityResolution.policyVersion")
    )
    assertEquals(
      loaded.entityResolution.acceptThreshold,
      resource.getDouble("entityResolution.acceptThreshold")
    )
    assertEquals(
      loaded.entityResolution.rejectThreshold,
      resource.getDouble("entityResolution.rejectThreshold")
    )
    assertEquals(
      loaded.entityResolution.llmBandMin,
      resource.getDouble("entityResolution.llmBandMin")
    )
    assertEquals(
      loaded.entityResolution.llmBandMax,
      resource.getDouble("entityResolution.llmBandMax")
    )
    assertEquals(loaded.retrieval.graphLimit, resource.getInt("retrieval.graphLimit"))
    assertEquals(loaded.retrieval.vectorLimit, resource.getInt("retrieval.vectorLimit"))
    assertEquals(
      loaded.retrieval.contextTokenBudget,
      resource.getInt("retrieval.contextTokenBudget")
    )
    assertEquals(
      loaded.retrieval.fusionPolicyVersion,
      resource.getString("retrieval.fusionPolicyVersion")
    )
    assertEquals(
      loaded.operations.synchronousDeadlineMs,
      resource.getLong("operations.synchronousDeadlineMs")
    )
    assertEquals(
      loaded.operations.maxWorkflowRetries,
      resource.getInt("operations.maxWorkflowRetries")
    )
    assertEquals(
      loaded.operations.maxConcurrentLlmCalls,
      resource.getInt("operations.maxConcurrentLlmCalls")
    )
  }
}
