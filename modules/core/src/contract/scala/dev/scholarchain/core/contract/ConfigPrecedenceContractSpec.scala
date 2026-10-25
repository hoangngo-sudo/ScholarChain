package dev.scholarchain.core.contract

import dev.scholarchain.core.config.AppConfig
import dev.scholarchain.core.config.ConfigError
import dev.scholarchain.core.config.ConfigKeys
import dev.scholarchain.core.config.ConfigLoader

/** End-to-end proof of the configuration precedence rule through the REAL bundled resource.
  *
  * The work order requires the precedence rule to be proven, not asserted: these cases load
  * `scholarchain-config.conf` itself. They supply an explicit environment map, so nothing here
  * depends on (or mutates) the process environment.
  */
class ConfigPrecedenceContractSpec extends munit.FunSuite {

  private val completeEnv: Map[String, String] = Map(
    ConfigKeys.RegionVar -> "contract-region",
    ConfigKeys.RawBucketVar -> "contract-raw-bucket",
    ConfigKeys.CuratedBucketVar -> "contract-curated-bucket",
    ConfigKeys.GraphBucketVar -> "contract-graph-bucket",
    ConfigKeys.RagBucketVar -> "contract-rag-bucket",
    ConfigKeys.NeptuneEndpointVar -> "contract-neptune-endpoint",
    ConfigKeys.NeptunePortVar -> "8182",
    ConfigKeys.VectorBucketVar -> "contract-vector-bucket",
    ConfigKeys.EmbeddingModelVar -> "contract-embedding-model",
    ConfigKeys.SynthesisModelVar -> "contract-synthesis-model",
    ConfigKeys.VerificationModelVar -> "contract-verification-model"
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

  test("precedence: an explicit environment value overrides the value in the bundled resource") {
    // The resource ships `application.environment = "dev"`.
    val withFileValue = config(ConfigLoader.load(completeEnv))
    assertEquals(withFileValue.application.environment, "dev")

    // The same load with the variable supplied takes the environment value.
    val withEnvironment =
      config(ConfigLoader.load(completeEnv.updated(ConfigKeys.EnvironmentVar, "contract-staging")))
    assertEquals(withEnvironment.application.environment, "contract-staging")

    // Everything else is unchanged, so the override changed exactly one key.
    assertEquals(withEnvironment.storage.rawBucket, "contract-raw-bucket")
    assertEquals(withEnvironment.entityResolution.acceptThreshold, 0.97)
  }

  test("precedence: an environment-backed key fails fast when the variable is absent") {
    val found = errors(ConfigLoader.load(completeEnv - ConfigKeys.CuratedBucketVar))
    assertEquals(found.size, 1, "expected exactly one error, got: " + render(found))
    found.head match {
      case ConfigError.MissingRequiredKey(keyPath, envVarName) =>
        assertEquals(keyPath, "storage.curatedBucket")
        assertEquals(envVarName, "SCHOLARCHAIN_CURATED_BUCKET")
      case other => fail("expected MissingRequiredKey, got " + other)
    }
    assert(found.head.message.contains("storage.curatedBucket"))
    assert(found.head.message.contains("SCHOLARCHAIN_CURATED_BUCKET"))
  }

  test("precedence: a blank environment value is absent, never a fallback") {
    val found = errors(ConfigLoader.load(completeEnv.updated(ConfigKeys.RawBucketVar, "  ")))
    assertEquals(found.size, 1)
    assertEquals(found.head.code, "CONFIG_MISSING_ENV")
    assertEquals(found.head.keyPath, "storage.rawBucket")
  }

  test("the bundled resource needs no environment value for policy sections") {
    // Removing every optional variable must not disturb a policy default.
    val loaded = config(ConfigLoader.load(completeEnv - ConfigKeys.EnvironmentVar))
    assertEquals(loaded.entityResolution.rejectThreshold, 0.35)
    assertEquals(loaded.retrieval.contextTokenBudget, 12000)
    assertEquals(loaded.operations.maxWorkflowRetries, 2)
    assertEquals(loaded.s3Vectors.indexes.paths, "collaboration-path-v1")
  }

  test("no supplied environment value is rendered into an error report") {
    val sentinel = "contract-sentinel-must-not-leak"
    val found = errors(ConfigLoader.load(completeEnv.updated(ConfigKeys.NeptunePortVar, sentinel)))
    val text = render(found)
    assert(!text.contains(sentinel), "error report leaked the supplied value")
    assert(text.contains("neptune.port"))
    assertEquals(found.size, 1)
  }

  test("the full required set is enumerated when the environment is empty") {
    val found = errors(ConfigLoader.load(Map.empty[String, String]))
    assertEquals(found.size, ConfigKeys.environmentRequired.size)
    val paths = found.map(_.keyPath)
    assertEquals(paths, paths.sorted)
    assertEquals(found, ConfigError.sorted(found))
  }
}
