package dev.scholarchain.services.runtime

import dev.scholarchain.rag.semantic.VoyageEmbeddingModel
import dev.scholarchain.storage.config.StorageNames

class StorageConfigMappingSpec extends munit.FunSuite {

  private val appConfig = AwsFixture.appConfig

  test("each bucket role names its own configured bucket") {
    assertEquals(BucketRole.Raw.bucket(appConfig.storage), "scholarchain-raw-fixture")
    assertEquals(BucketRole.Curated.bucket(appConfig.storage), "scholarchain-curated-fixture")
    assertEquals(BucketRole.Graph.bucket(appConfig.storage), "scholarchain-graph-fixture")
    assertEquals(BucketRole.Rag.bucket(appConfig.storage), "scholarchain-rag-fixture")
    assertEquals(BucketRole.accepted, Vector("raw", "curated", "graph", "rag"))
  }

  test("the policy bucket becomes the single bucket and the other three are reported") {
    val mapping = mapped(Some(AwsFixture.policy.copy(primaryBucket = BucketRole.Graph)))
    assertEquals(mapping.config.bucket, "scholarchain-graph-fixture")
    assertEquals(mapping.droppedBuckets.map(_._1), Vector("raw", "curated", "rag"))
    mapping.droppedBuckets.foreach { case (_, reason) =>
      assert(reason.contains("not representable"), reason)
    }
  }

  test("region, vector bucket, tables, prefixes and dimension come from their named sources") {
    val mapping = mapped(Some(AwsFixture.policy))
    val config = mapping.config

    assertEquals(config.region, "eu-west-1")
    assertEquals(config.bucket, "scholarchain-curated-fixture")
    assertEquals(config.vectorBucket, "scholarchain-vectors-fixture")
    assertEquals(config.vectorIndexPrefix, "scholarchain-fixture")
    assertEquals(config.batchSize, 25)
    assertEquals(config.maxAttempts, 3)
    assertEquals(config.baseDelayMillis, 50L)
    assertEquals(config.vectorDimension, VoyageEmbeddingModel.DefaultDimension)

    assertEquals(config.runLedgerTable, "RunLedger")
    assertEquals(config.entityLinkCacheTable, "EntityLinkCache")
    assertEquals(config.querySessionTable, "QuerySession")
    assertEquals(config.evidenceBundleTable, "EvidenceBundle")
    assertEquals(config.artifactRegistryTable, "ArtifactRegistry")
    assert(StorageNames.RequiredDynamoTables.contains(config.runLedgerTable))

    assertEquals(config.prefixes.keySet, StorageNames.S3Prefixes.toSet)
    StorageNames.S3Prefixes.foreach(name => assertEquals(config.prefix(name), Some(name)))

    val fields = mapping.sources.map(_._1)
    assertEquals(fields.size, 15)
    assert(fields.contains("vectorDimension"))
    assert(fields.contains("bucket"))
    assert(mapping.sources.exists { case (field, source) =>
      field == "bucket" && source.contains("StoragePolicy.primaryBucket")
    })
  }

  test("the optional researcher-metric cache is absent rather than invented") {
    val mapping = mapped(Some(AwsFixture.policy))
    assertEquals(mapping.config.researcherMetricCacheTable, None)
    assert(!mapping.config.hasResearcherMetricCache)
  }

  test("every setting with no AppConfig source is named when no policy is supplied") {
    val unsourced = StorageConfigMapping.map(appConfig, None) match {
      case Left(value) => value
      case Right(_) => fail("expected the mapping to refuse without a policy")
    }
    assertEquals(
      unsourced.map(_.field),
      Vector("bucket", "vectorIndexPrefix", "batchSize", "maxAttempts", "baseDelayMillis")
    )
    unsourced.foreach { setting =>
      assert(setting.reason.nonEmpty)
      assert(setting.owner.nonEmpty)
      assert(setting.line.contains(setting.field))
    }
    assertEquals(StorageConfigMapping.unsourcedWhenAbsent.map(_.field), unsourced.map(_.field))
  }

  test("a policy outside the adapter contract's bounds fails the contract's own validation") {
    val mapping = mapped(Some(AwsFixture.policy.copy(batchSize = 0)))
    assert(!mapping.config.isValid)
    assert(mapping.config.problems.exists(_.contains("batchSize")))
  }

  private def mapped(policy: Option[StoragePolicy]): StorageConfigMapping =
    StorageConfigMapping.map(appConfig, policy) match {
      case Right(value) => value
      case Left(unsourced) =>
        fail(
          "expected a mapping, found unsourced settings: " + unsourced.map(_.field).mkString(", ")
        )
    }
}
