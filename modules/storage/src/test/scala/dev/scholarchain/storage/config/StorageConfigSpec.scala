package dev.scholarchain.storage.config

import dev.scholarchain.storage.error.StorageError

class StorageConfigSpec extends munit.FunSuite {

  test("the local placeholder configuration is valid") {
    assert(
      StorageConfig.localPlaceholder.isValid,
      StorageConfig.localPlaceholder.problems.mkString("; ")
    )
  }

  test("a blank region is a problem") {
    val config = StorageConfig.localPlaceholder.copy(region = "  ")
    assert(!config.isValid)
    assert(config.problems.exists(_.contains("region")))
  }

  test("a missing S3 prefix is a problem") {
    val config =
      StorageConfig.localPlaceholder.copy(prefixes =
        StorageConfig.localPlaceholder.prefixes - "logs"
      )
    assert(!config.isValid)
    assert(config.problems.exists(_.contains("logs")))
  }

  test("a batch size outside [1, 100] is a problem") {
    assert(!StorageConfig.localPlaceholder.copy(batchSize = 0).isValid)
    assert(!StorageConfig.localPlaceholder.copy(batchSize = 101).isValid)
    assert(StorageConfig.localPlaceholder.copy(batchSize = 100).isValid)
  }

  test("a non-positive base delay is a problem") {
    assert(!StorageConfig.localPlaceholder.copy(baseDelayMillis = -1L).isValid)
    assert(StorageConfig.localPlaceholder.copy(baseDelayMillis = 0L).isValid)
  }

  test("validated returns a typed error rather than throwing") {
    val result = StorageConfig.localPlaceholder.copy(vectorDimension = 0).validated
    assert(result.left.exists(_.isInstanceOf[StorageError.InvalidConfiguration]))
  }

  test("no configuration field names credential material") {
    val forbidden = Vector("secret", "password", "token", "credential", "accesskey", "privatekey")
    val names = StorageConfig.localPlaceholder.productElementNames.map(_.toLowerCase).toVector
    forbidden.foreach { needle =>
      assert(
        !names.exists(_.contains(needle)),
        "configuration field names must not describe credentials; found a name containing '" +
          needle + "': " + names.mkString(", ")
      )
    }
  }
}
