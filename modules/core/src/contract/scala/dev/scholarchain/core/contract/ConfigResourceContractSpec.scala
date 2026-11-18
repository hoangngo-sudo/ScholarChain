package dev.scholarchain.core.contract

import java.nio.charset.StandardCharsets

import dev.scholarchain.core.config.AppConfig
import dev.scholarchain.core.config.ConfigError
import dev.scholarchain.core.config.ConfigKeys
import dev.scholarchain.core.config.ConfigLoader

/** Contract assertions on the bundled configuration resource itself.
  *
  * Two properties are permanent and are checked against the raw resource text:
  *
  *   - the document parses and loads through the real loader, and
  *   - it contains no deployment identity (bucket URI, account identifier, endpoint literal) and no
  *     undeclared environment variable.
  *
  * The second is a security contract, not a style rule: a literal bucket name, account number or
  * endpoint committed to `core` is a leak that no review catches reliably once the file grows.
  */
class ConfigResourceContractSpec extends munit.FunSuite {

  private def resourceText: String = {
    val stream =
      classOf[AppConfig].getClassLoader.getResourceAsStream(ConfigLoader.DefaultResourcePath)
    assert(stream != null, "bundled resource is missing: " + ConfigLoader.DefaultResourcePath)
    try {
      new String(stream.readAllBytes(), StandardCharsets.UTF_8)
    } finally {
      stream.close()
    }
  }

  private val completeEnv: Map[String, String] = Map(
    ConfigKeys.RegionVar -> "resource-region",
    ConfigKeys.DatasetIdVar -> "resource-dataset",
    ConfigKeys.DatasetRunIdVar -> "resource-dataset-run",
    ConfigKeys.DatasetVersionVar -> "resource-dataset-version",
    ConfigKeys.RawBucketVar -> "resource-raw-bucket",
    ConfigKeys.CuratedBucketVar -> "resource-curated-bucket",
    ConfigKeys.GraphBucketVar -> "resource-graph-bucket",
    ConfigKeys.RagBucketVar -> "resource-rag-bucket",
    ConfigKeys.NeptuneEndpointVar -> "resource-neptune-endpoint",
    ConfigKeys.NeptunePortVar -> "8182",
    ConfigKeys.VectorBucketVar -> "resource-vector-bucket",
    ConfigKeys.EmbeddingModelVar -> "resource-embedding-model",
    ConfigKeys.SynthesisModelVar -> "resource-synthesis-model",
    ConfigKeys.VerificationModelVar -> "resource-verification-model"
  )

  test("the bundled resource parses and loads through the real loader") {
    val result = ConfigLoader.load(completeEnv)
    result match {
      case Right(loaded) =>
        assertEquals(loaded.application.region, "resource-region")
        assertEquals(loaded.dataset.id, "resource-dataset")
        assertEquals(loaded.dataset.runId, "resource-dataset-run")
        assertEquals(loaded.dataset.version, "resource-dataset-version")
        assertEquals(loaded.neptune.port, 8182)
      case Left(errors) =>
        fail(
          "bundled resource did not load: " +
            errors.map(error => error.code + " " + error.keyPath).mkString(" | ")
        )
    }
  }

  test("the resource states its configuration schema version") {
    val text = resourceText
    assert(text.contains("CONFIGURATION SCHEMA VERSION: 1.2.0"))
    assert(text.contains("configSchemaVersion = \"1.2.0\""))
  }

  test("the resource declares the dataset identity and export as environment-only") {
    val text = resourceText
    assert(
      text.contains("${?SCHOLARCHAIN_DATASET_ID}"),
      "the dataset id must be an optional substitution over the declared variable"
    )
    assert(
      text.contains("${?SCHOLARCHAIN_DATASET_RUN_ID}"),
      "the dataset run id must be an optional substitution over the declared variable"
    )
    assert(
      text.contains("${?SCHOLARCHAIN_DATASET_VERSION}"),
      "the dataset version must be an optional substitution over the declared variable"
    )
    assert(
      !text.contains("id = \""),
      "the dataset id must not carry a document literal"
    )
    assert(
      !text.contains("runId = \""),
      "the dataset run id must not carry a document literal"
    )
    assert(
      !text.contains("version = \""),
      "the dataset version must not carry a document literal"
    )
  }

  test("the resource contains no bucket URI") {
    assert(!resourceText.contains("s3://"), "the resource must not contain an s3:// URI")
    assert(!resourceText.contains("s3a://"), "the resource must not contain an s3a:// URI")
    assert(!resourceText.contains("arn:aws"), "the resource must not contain an ARN")
  }

  test("the resource contains no account identifier") {
    val twelveDigits = "\\b[0-9]{12}\\b".r
    twelveDigits.findFirstIn(resourceText) match {
      case Some(_) => fail("the resource must not contain a 12-digit account identifier")
      case None => ()
    }
  }

  test("the resource contains no endpoint or port literal") {
    val text = resourceText
    assert(!text.contains("://"), "the resource must not contain a scheme-qualified endpoint")
    assert(!text.contains(".amazonaws.com"), "the resource must not contain an AWS endpoint")
    assert(!text.contains(":8182"), "the resource must not contain a port literal")
    assert(!text.contains("endpoint = \""), "the endpoint must come from the environment")
  }

  test("the resource declares exactly the required environment variables of the key table") {
    val declared = "\\$\\{\\?([A-Z0-9_]+)\\}".r
      .findAllMatchIn(resourceText)
      .map(found => found.group(1))
      .toSet
    val expected = ConfigKeys.environmentRequired.map(key => key.envVarName).toSet
    assertEquals(declared, expected)
  }

  test("the resource documents every environment override, including the loader-applied one") {
    val text = resourceText
    ConfigKeys.environmentBacked.foreach { key =>
      assert(
        text.contains(key.envVarName),
        "the resource must document the environment variable for '" + key.keyPath + "'"
      )
    }
  }

  test("every required environment key is an optional substitution, not a literal") {
    val text = resourceText
    ConfigKeys.environmentRequired.foreach { key =>
      val name = key.envVarName
      assert(
        text.contains("${?" + name + "}"),
        "required environment key '" + key.keyPath + "' must use ${?" + name + "}"
      )
    }
  }

  test("the resource documents the precedence rule and the policy-default rule") {
    val text = resourceText
    assert(text.contains("PRECEDENCE"))
    assert(text.contains("POLICY DEFAULTS"))
    assert(text.contains("ENVIRONMENT CONTRACT"))
  }

  test("the resource carries no error-shaped placeholder and no value substitution form") {
    // Only the optional (`${?...}`) form is allowed: a required substitution would make an absent
    // environment variable a parse failure instead of a typed CONFIG_MISSING_ENV error.
    val requiredSubstitution = "\\$\\{[A-Z0-9_]+\\}".r
    requiredSubstitution.findFirstIn(resourceText) match {
      case Some(_) => fail("the resource must not use a required substitution")
      case None => ()
    }
  }

  test("the key table maps every section named in the assignment") {
    val sections = Vector(
      "application",
      "storage",
      "neptune",
      "s3Vectors",
      "entityResolution",
      "retrieval",
      "models",
      "operations"
    )
    sections.foreach { section =>
      assert(ConfigKeys.section(section).nonEmpty, "no keys declared for section " + section)
    }
  }

  test("a load failure is reported as typed errors, never as an exception") {
    val result: Either[Vector[ConfigError], AppConfig] =
      ConfigLoader.load(completeEnv - ConfigKeys.VectorBucketVar)
    result match {
      case Left(errors) => assertEquals(errors.head.keyPath, "s3Vectors.vectorBucket")
      case Right(_) => fail("expected a typed error for the missing vector bucket")
    }
  }
}
