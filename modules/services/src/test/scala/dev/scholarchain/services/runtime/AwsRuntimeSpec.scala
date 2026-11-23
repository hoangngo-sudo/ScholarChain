package dev.scholarchain.services.runtime

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

import dev.scholarchain.core.config.{AppConfig, DatasetConfig}
import dev.scholarchain.rag.runtime.answer.DeepSeekAnswerModel
import dev.scholarchain.rag.runtime.audit.{DynamoAuditStore, InMemoryAuditStore}
import dev.scholarchain.rag.runtime.community.{InMemoryCommunityStore, NdjsonCommunityStore}
import dev.scholarchain.rag.runtime.graph.{GraphQueryTemplate, NeptuneBoundedGraph}
import dev.scholarchain.rag.runtime.identity.{
  InMemoryResearcherDirectory,
  NdjsonResearcherDirectory
}
import dev.scholarchain.rag.runtime.metrics.{InMemoryMetricStore, NdjsonMetricStore}
import dev.scholarchain.rag.semantic.{RetrievalService, VoyageEmbeddingModel}
import dev.scholarchain.storage.dynamodb.DynamoTables
import dev.scholarchain.storage.embedding.SemanticDocumentStore

class AwsRuntimeSpec extends munit.FunSuite {

  private val appConfig = AwsFixture.appConfig

  test("the Neptune client is addressed to the configured cluster endpoint and port") {
    // Phase 16 live evaluation: a client built from the region alone resolved a host that does not
    // exist (UnknownHostException on every graph read). The endpoint must reach the factory.
    val clients = new RecordingAwsClients
    composed(clients, new RecordingTransport, AwsFixture.ports, Some(AwsFixture.policy))
    assertEquals(
      clients.neptuneEndpointSeen,
      Some((appConfig.neptune.endpoint, appConfig.neptune.port))
    )
    assertEquals(appConfig.neptune.endpoint, "neptune-fixture.example.invalid")
  }

  test("a complete binding set composes the production root without issuing a request") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val runtime = composed(
      clients = clients,
      transport = transport,
      ports = AwsFixture.ports,
      policy = Some(AwsFixture.policy)
    )

    assertEquals(clients.neptuneFactoryCalls.get, 1)
    assertEquals(clients.s3VectorsFactoryCalls.get, 1)
    assertEquals(clients.s3FactoryCalls.get, 1)
    assertEquals(clients.dynamoFactoryCalls.get, 1)
    // Composition reads the exported relations through ordinary S3 and touches nothing else: no
    // Neptune query, no vector query and no DynamoDB call.
    assertEquals(clients.neptuneCalls.get, 0)
    assertEquals(clients.s3VectorsCalls.get, 0)
    assertEquals(clients.dynamoCalls.get, 0)
    assertEquals(clients.sdkCalls.get, clients.s3Reads.get)
    assert(clients.s3Reads.get > 0, "the NDJSON-backed ports load their relations at construction")
    assertEquals(transport.sends.get, 0)

    // Every workflow port is bound by the root, and none of them is an in-memory fixture.
    assert(runtime.ports.directory.isDefined)
    assert(runtime.ports.metrics.isDefined)
    assert(runtime.ports.communities.isDefined)
    assert(runtime.ports.audit.isDefined)
    assert(runtime.ports.graph.isDefined)
    assert(runtime.ports.retrieval.isDefined)
    assertEquals(AwsPorts.missing(runtime.ports), Vector.empty)

    assertEquals(runtime.storageConfig.region, "eu-west-1")
    assertEquals(runtime.storageConfig.bucket, "scholarchain-curated-fixture")
    assertEquals(runtime.storageConfig.vectorBucket, "scholarchain-vectors-fixture")
    assertEquals(runtime.storageConfig.vectorDimension, VoyageEmbeddingModel.DefaultDimension)
    assertEquals(runtime.mapping.droppedBuckets.map(_._1), Vector("raw", "graph", "rag"))

    runtime.embeddingModel match {
      case model: VoyageEmbeddingModel =>
        assertEquals(model.modelId, "voyage-fixture-embedding")
        assertEquals(model.dimension, VoyageEmbeddingModel.DefaultDimension)
      case other => fail("expected a Voyage embedding model, found " + other.getClass.getSimpleName)
    }
    runtime.answerModel match {
      case model: DeepSeekAnswerModel =>
        assertEquals(model.modelId, "deepseek-fixture-synthesis")
      case other => fail("expected a DeepSeek answer model, found " + other.getClass.getSimpleName)
    }

    assert(runtime.workflowFactory() != null)
  }

  test(
    "the root binds every port itself, so a minimal binding record composes and nothing is missing"
  ) {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val runtime = composed(
      clients = clients,
      transport = transport,
      ports = AwsPorts.none,
      policy = Some(AwsFixture.policy)
    )

    assertEquals(AwsPorts.missing(runtime.ports), Vector.empty)
    assert(runtime.ports.directory.isDefined)
    assert(runtime.ports.metrics.isDefined)
    assert(runtime.ports.communities.isDefined)
    assert(runtime.ports.audit.isDefined)

    // The bound adapters are the production ones, not the in-memory fixtures: their load outcomes
    // are typed relation failures because the recording S3 client refuses every call.
    runtime.ports.directory.foreach {
      case value: dev.scholarchain.rag.runtime.identity.NdjsonResearcherDirectory =>
        assert(value.loadResult.isLeft, "the directory reports its typed load outcome")
      case other => fail("expected an NdjsonResearcherDirectory, found " + other.getClass.getName)
    }
    runtime.ports.metrics.foreach {
      case value: dev.scholarchain.rag.runtime.metrics.NdjsonMetricStore =>
        assert(value.loadResult.isLeft, "the metric store reports its typed load outcome")
      case other => fail("expected an NdjsonMetricStore, found " + other.getClass.getName)
    }
    runtime.ports.communities.foreach {
      case value: dev.scholarchain.rag.runtime.community.NdjsonCommunityStore =>
        assert(value.membershipLoad("resolved-only").isLeft)
      case other => fail("expected an NdjsonCommunityStore, found " + other.getClass.getName)
    }
    runtime.ports.audit.foreach {
      case value: dev.scholarchain.rag.runtime.audit.DynamoAuditStore =>
        assertEquals(value.size, 0)
      case other => fail("expected a DynamoAuditStore, found " + other.getClass.getName)
    }
  }

  test("AwsPorts reports every absent binding, and a composed runtime reports none") {
    assertEquals(
      AwsPorts.missing(AwsPorts.none).map(_.binding),
      Vector("audit", "communities", "directory", "graph", "metrics", "retrieval")
    )
    val runtime = composed(
      new RecordingAwsClients,
      new RecordingTransport,
      AwsPorts.none,
      Some(AwsFixture.policy)
    )
    assertEquals(AwsPorts.missing(runtime.ports), Vector.empty)
  }

  test("the four remaining bindings record the relation location and table they read") {
    val runtime = composed(
      new RecordingAwsClients,
      new RecordingTransport,
      AwsPorts.none,
      Some(AwsFixture.policy)
    )

    // One explicit location, shared by every relation-backed port, naming the configured export.
    // None of these values is a literal or a default: each comes from the validated configuration.
    assertEquals(runtime.readLocation.bucket, appConfig.storage.ragBucket)
    assertEquals(runtime.readLocation.dataset, appConfig.dataset.id)
    assertEquals(runtime.readLocation.runId, appConfig.dataset.runId)
    assertEquals(runtime.readLocation.version, appConfig.dataset.version)
    assertEquals(runtime.readLocation.prefixRoot, SemanticDocumentStore.Prefix)
    assertEquals(runtime.readLocation.problems, Vector.empty)

    assert(runtime.directoryBinding.location eq runtime.readLocation)
    assert(runtime.metricsBinding.location eq runtime.readLocation)
    assert(runtime.communitiesBinding.location eq runtime.readLocation)

    assert(runtime.directoryBinding.directory eq runtime.ports.directory.get)
    assert(runtime.metricsBinding.metrics eq runtime.ports.metrics.get)
    assert(runtime.communitiesBinding.communities eq runtime.ports.communities.get)
    assert(runtime.auditBinding.audit eq runtime.ports.audit.get)

    assertEquals(runtime.metricsBinding.catalogue.runId, appConfig.dataset.runId)
    assertEquals(runtime.communitiesBinding.catalogue.runId, appConfig.dataset.runId)
    assertEquals(runtime.auditBinding.table, DynamoTables.AuditRecord.name)

    assertEquals(runtime.directoryBinding.toString, "DirectoryBinding(details=redacted)")
    assertEquals(runtime.metricsBinding.toString, "MetricsBinding(details=redacted)")
    assertEquals(runtime.communitiesBinding.toString, "CommunitiesBinding(details=redacted)")
    assertEquals(runtime.auditBinding.toString, "AuditBinding(details=redacted)")
  }

  test("the four composed ports are the production adapters, never the local fixtures") {
    val runtime = composed(
      new RecordingAwsClients,
      new RecordingTransport,
      AwsPorts.none,
      Some(AwsFixture.policy)
    )

    assert(runtime.ports.directory.get.isInstanceOf[NdjsonResearcherDirectory])
    assert(runtime.ports.metrics.get.isInstanceOf[NdjsonMetricStore])
    assert(runtime.ports.communities.get.isInstanceOf[NdjsonCommunityStore])
    assert(runtime.ports.audit.get.isInstanceOf[DynamoAuditStore])

    // No in-memory fixture from LocalRuntime reaches the aws path.
    assert(!runtime.ports.directory.get.isInstanceOf[InMemoryResearcherDirectory])
    assert(!runtime.ports.metrics.get.isInstanceOf[InMemoryMetricStore])
    assert(!runtime.ports.communities.get.isInstanceOf[InMemoryCommunityStore])
    assert(!runtime.ports.audit.get.isInstanceOf[InMemoryAuditStore])
  }

  test("the root binds retrieval from the configured dataset, rag bucket and index") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val runtime = composed(clients, transport, AwsFixture.ports, Some(AwsFixture.policy))

    assert(runtime.retrievalBinding != null)
    assert(runtime.retrievalBinding.service.isInstanceOf[RetrievalService])
    assert(runtime.retrievalBinding.documents != null)
    assertEquals(runtime.retrievalBinding.datasetId, appConfig.dataset.id)
    assertEquals(runtime.retrievalBinding.ragBucket, appConfig.storage.ragBucket)
    assertEquals(runtime.retrievalBinding.defaultIndex, appConfig.s3Vectors.indexes.researchers)
    assertEquals(runtime.retrievalBinding.toString, "RetrievalBinding(details=redacted)")

    assertEquals(clients.s3FactoryCalls.get, 1)
    assertEquals(clients.neptuneCalls.get, 0)
    assertEquals(clients.s3VectorsCalls.get, 0)
    assertEquals(transport.sends.get, 0)
  }

  test("the root binds graph to a bounded Neptune port built over the runtime it created") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val runtime = composed(clients, transport, AwsFixture.ports, Some(AwsFixture.policy))

    assert(runtime.graph != null)
    assert(runtime.graph.isInstanceOf[NeptuneBoundedGraph])
    assert(runtime.graphBinding != null)
    assert(runtime.graphBinding.port eq runtime.graph)
    assert(runtime.graphBinding.runtime eq runtime.neptune)
    assertEquals(runtime.graphBinding.toString, "GraphBinding(details=redacted)")

    assertEquals(clients.neptuneFactoryCalls.get, 1)
    assertEquals(clients.neptuneCalls.get, 0)
    assertEquals(transport.sends.get, 0)
  }

  test("the composed graph port refuses an unbound template without touching the store") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val runtime = composed(clients, transport, AwsFixture.ports, Some(AwsFixture.policy))

    val refused = runtime.graph.run(GraphQueryTemplate.DirectCollaborators, Map.empty, 1000L)

    assert(refused.isLeft, "a template with no bindings must be refused")
    assertEquals(clients.neptuneCalls.get, 0)
    assertEquals(transport.sends.get, 0)
  }

  test("the binding index name is read from AppConfig instead of being written as a literal") {
    val renamed = appConfig.copy(
      s3Vectors = appConfig.s3Vectors.copy(
        indexes = appConfig.s3Vectors.indexes.copy(researchers = "researcher-profile-fixture-v9")
      )
    )
    val runtime = composedWith(renamed)

    assertEquals(runtime.retrievalBinding.defaultIndex, "researcher-profile-fixture-v9")
    assert(runtime.retrievalBinding.defaultIndex != appConfig.s3Vectors.indexes.researchers)
  }

  test("a blank dataset id is refused with a typed error naming the key and no value") {
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig.copy(dataset = DatasetConfig("   ", "run-fixture-0001", "v1")),
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports,
        clients,
        new RecordingTransport
      )
    )

    assertEquals(namedKeys(error), Vector("dataset.id"))
    assert(error.render.contains("'dataset.id'"), error.render)
    assert(!error.render.contains(appConfig.storage.ragBucket), error.render)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3VectorsFactoryCalls.get, 0)
    assertEquals(clients.s3FactoryCalls.get, 0)
    assertEquals(clients.sdkCalls.get, 0)
  }

  test("a missing dataset section is refused with the same typed error") {
    val error = failure(
      AwsRuntime.compose(
        appConfig.copy(dataset = null),
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports,
        new RecordingAwsClients,
        new RecordingTransport
      )
    )
    assertEquals(
      namedKeys(error),
      Vector("dataset.id", "dataset.runId", "dataset.version")
    )
  }

  test("a blank rag bucket is refused with a typed error naming storage.ragBucket") {
    val error = failure(
      AwsRuntime.compose(
        appConfig.copy(storage = appConfig.storage.copy(ragBucket = " ")),
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports,
        new RecordingAwsClients,
        new RecordingTransport
      )
    )
    assertEquals(namedKeys(error), Vector("storage.ragBucket"))
    assert(error.render.contains("'storage.ragBucket'"), error.render)
  }

  test("a blank researcher-profile index is refused with a typed error naming its key") {
    val error = failure(
      AwsRuntime.compose(
        appConfig.copy(
          s3Vectors = appConfig.s3Vectors.copy(
            indexes = appConfig.s3Vectors.indexes.copy(researchers = "")
          )
        ),
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports,
        new RecordingAwsClients,
        new RecordingTransport
      )
    )
    assertEquals(namedKeys(error), Vector("s3Vectors.indexes.researchers"))
    assert(error.render.contains("'s3Vectors.indexes.researchers'"), error.render)
  }

  test("a caller-supplied retrieval binding is refused instead of shadowing the composed one") {
    val runtime = composed(
      new RecordingAwsClients,
      new RecordingTransport,
      AwsFixture.ports,
      Some(AwsFixture.policy)
    )
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports.copy(retrieval = Some(runtime.retrievalBinding.service)),
        clients,
        new RecordingTransport
      )
    )

    assertEquals(namedKeys(error), Vector("ports.retrieval"))
    assert(error.render.contains("'ports.retrieval'"), error.render)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3FactoryCalls.get, 0)
    assertEquals(clients.sdkCalls.get, 0)
  }

  test("a caller-supplied graph port is refused instead of shadowing the composed one") {
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports.copy(graph = Some(LocalRuntime.graph())),
        clients,
        new RecordingTransport
      )
    )

    assertEquals(namedKeys(error), Vector("ports.graph"))
    assert(error.render.contains("'ports.graph'"), error.render)
    assert(!error.render.contains("ports.retrieval"), error.render)
    // The refusal runs before any client is built, so the supplied port never reached a constructor.
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3VectorsFactoryCalls.get, 0)
    assertEquals(clients.s3FactoryCalls.get, 0)
    assertEquals(clients.sdkCalls.get, 0)
  }

  test("no composition error renders a configured value or a sample secret") {
    val unusable = Vector(
      appConfig.copy(dataset = DatasetConfig("   ", "run-fixture-0001", "v1")),
      appConfig.copy(dataset = null),
      appConfig.copy(storage = appConfig.storage.copy(ragBucket = "")),
      appConfig.copy(
        s3Vectors = appConfig.s3Vectors.copy(
          indexes = appConfig.s3Vectors.indexes.copy(researchers = " ")
        )
      )
    )
    unusable.foreach { config =>
      val rendered = refusal(
        AwsRuntime.compose(
          config,
          AwsFixture.LoaderRoleSentinel,
          Some(AwsFixture.policy),
          AwsFixture.ports,
          new RecordingAwsClients,
          new RecordingTransport
        )
      )
      assert(rendered.nonEmpty, "an unusable configuration must refuse")
      assert(!rendered.contains(AwsFixture.SampleSecret), rendered)
      assert(!rendered.contains("sk-"), rendered)
      assert(!rendered.contains(AwsFixture.LoaderRoleSentinel), rendered)
      assert(!rendered.contains(appConfig.storage.ragBucket), rendered)
      assert(!rendered.contains(appConfig.dataset.id), rendered)
      assert(!rendered.contains(appConfig.s3Vectors.indexes.researchers), rendered)
    }
  }

  test("every caller-supplied workflow port is refused instead of shadowing the composed one") {
    val variants = Vector(
      "directory" -> AwsFixture.suppliedPorts
        .copy(metrics = None, communities = None, audit = None, graph = None, retrieval = None),
      "metrics" -> AwsFixture.suppliedPorts
        .copy(directory = None, communities = None, audit = None, graph = None, retrieval = None),
      "communities" -> AwsFixture.suppliedPorts
        .copy(directory = None, metrics = None, audit = None, graph = None, retrieval = None),
      "audit" -> AwsFixture.suppliedPorts
        .copy(directory = None, metrics = None, communities = None, graph = None, retrieval = None),
      "graph" -> AwsFixture.suppliedPorts
        .copy(directory = None, metrics = None, communities = None, audit = None, retrieval = None)
    )

    variants.foreach { case (name, ports) =>
      val clients = new RecordingAwsClients
      val error = failure(
        AwsRuntime.compose(
          appConfig,
          AwsFixture.LoaderRoleSentinel,
          Some(AwsFixture.policy),
          ports,
          clients,
          new RecordingTransport
        )
      )
      assertEquals(namedKeys(error), Vector("ports." + name))
      assert(error.render.contains("'ports." + name + "'"), error.render)
      // The refusal runs before any client is built, so the supplied port never reached a
      // constructor and nothing was read from AWS.
      assertEquals(clients.neptuneFactoryCalls.get, 0)
      assertEquals(clients.s3VectorsFactoryCalls.get, 0)
      assertEquals(clients.s3FactoryCalls.get, 0)
      assertEquals(clients.dynamoFactoryCalls.get, 0)
      assertEquals(clients.sdkCalls.get, 0)
    }
  }

  test("a blank dataset run id or export version is refused with a typed error naming its key") {
    val cases = Vector(
      "dataset.runId" -> appConfig.copy(dataset = DatasetConfig("scholarchain-fixture", " ", "v1")),
      "dataset.version" -> appConfig.copy(
        dataset = DatasetConfig("scholarchain-fixture", "run-fixture-0001", "")
      )
    )
    cases.foreach { case (key, config) =>
      val clients = new RecordingAwsClients
      val error = failure(
        AwsRuntime.compose(
          config,
          AwsFixture.LoaderRoleSentinel,
          Some(AwsFixture.policy),
          AwsPorts.none,
          clients,
          new RecordingTransport
        )
      )
      assertEquals(namedKeys(error), Vector(key))
      assertEquals(clients.sdkCalls.get, 0)
    }
  }

  test("an unresolved storage policy is reported before any client is built") {
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        None,
        AwsFixture.ports,
        clients,
        new RecordingTransport
      )
    )
    Vector("bucket", "vectorIndexPrefix", "batchSize", "maxAttempts", "baseDelayMillis").foreach {
      field =>
        assert(error.render.contains("storage setting '" + field + "'"), error.render)
    }
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3VectorsFactoryCalls.get, 0)
  }

  test("a blank loader role is refused without echoing any value") {
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig,
        "   ",
        Some(AwsFixture.policy),
        AwsFixture.ports,
        clients,
        new RecordingTransport
      )
    )
    assert(error.render.contains(AwsRuntime.LoaderRoleSetting), error.render)
    assert(error.render.contains("no loader role ARN was supplied"), error.render)
    assert(!error.render.contains("arn:"), error.render)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
  }

  test("an invalid storage policy is refused by the adapter contract's validation") {
    val clients = new RecordingAwsClients
    val error = failure(
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy.copy(batchSize = 0)),
        AwsFixture.ports,
        clients,
        new RecordingTransport
      )
    )
    assert(error.render.contains("batchSize"), error.render)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
  }

  test("a client factory failure becomes a typed, redacted error instead of an exception") {
    val clients = new AwsClientFactory {
      def neptune(region: String, endpoint: String, port: Int): NeptunedataClient =
        throw new IllegalArgumentException(
          "arn:aws:iam::000000000000:role/leaked-credential"
        )
      def s3Vectors(region: String): S3VectorsClient =
        throw new IllegalStateException("arn:aws:iam::000000000000:role/leaked-credential")
      def s3(region: String): S3Client =
        throw new IllegalStateException("arn:aws:iam::000000000000:role/leaked-credential")
      def dynamo(region: String): DynamoDbClient =
        throw new IllegalStateException("arn:aws:iam::000000000000:role/leaked-credential")
    }
    val result = AwsRuntime.compose(
      appConfig,
      AwsFixture.LoaderRoleSentinel,
      Some(AwsFixture.policy),
      AwsFixture.ports,
      clients,
      new RecordingTransport
    )
    assert(result.isLeft)
    val rendered = refusal(result)
    assert(rendered.contains("IllegalArgumentException"), rendered)
    assert(rendered.contains("the Neptune client"), rendered)
    assert(!rendered.contains("arn:"), rendered)
    assert(!rendered.contains("000000000000"), rendered)
    assert(!rendered.contains("leaked-credential"), rendered)
  }

  test("no failure rendering or runtime rendering contains the loader role ARN or a secret") {
    val failures = Vector(
      AwsRuntime.compose(
        appConfig.copy(dataset = DatasetConfig("   ", "run-fixture-0001", "v1")),
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsPorts.none,
        new RecordingAwsClients,
        new RecordingTransport
      ),
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        None,
        AwsPorts.none,
        new RecordingAwsClients,
        new RecordingTransport
      ),
      AwsRuntime.compose(
        appConfig,
        "   ",
        Some(AwsFixture.policy),
        AwsPorts.none,
        new RecordingAwsClients,
        new RecordingTransport
      ),
      AwsRuntime.compose(
        appConfig,
        AwsFixture.LoaderRoleSentinel,
        Some(AwsFixture.policy),
        AwsFixture.ports.copy(graph = Some(LocalRuntime.graph())),
        new RecordingAwsClients,
        new RecordingTransport
      )
    )
    failures.foreach { result =>
      val rendered = refusal(result)
      assert(rendered.nonEmpty, "every case must refuse with a reason")
      assert(!rendered.contains(AwsFixture.LoaderRoleSentinel), rendered)
      assert(!rendered.contains("000000000000"), rendered)
      assert(!rendered.contains(AwsFixture.SampleSecret), rendered)
      assert(!rendered.contains("arn:"), rendered)
    }

    val runtime = composed(
      clients = new RecordingAwsClients,
      transport = new RecordingTransport,
      ports = AwsFixture.ports,
      policy = Some(AwsFixture.policy)
    )
    assertEquals(runtime.toString, "AwsRuntime(details=redacted)")
    assert(!runtime.toString.contains(AwsFixture.LoaderRoleSentinel))
  }

  private def composedWith(config: AppConfig): AwsRuntime =
    AwsRuntime.compose(
      config,
      AwsFixture.LoaderRoleSentinel,
      Some(AwsFixture.policy),
      AwsFixture.ports,
      new RecordingAwsClients,
      new RecordingTransport
    ) match {
      case Right(runtime) => runtime
      case Left(error) => fail("expected the aws runtime to compose, found: " + error.render)
    }

  private def composed(
      clients: RecordingAwsClients,
      transport: RecordingTransport,
      ports: AwsPorts,
      policy: Option[StoragePolicy]
  ): AwsRuntime =
    AwsRuntime.compose(
      appConfig,
      AwsFixture.LoaderRoleSentinel,
      policy,
      ports,
      clients,
      transport
    ) match {
      case Right(runtime) => runtime
      case Left(error) => fail("expected the aws runtime to compose, found: " + error.render)
    }

  private def failure(result: Either[AwsCompositionError, AwsRuntime]): AwsCompositionError =
    result match {
      case Left(error) => error
      case Right(_) => fail("expected the aws runtime to refuse startup")
    }

  private def refusal(result: Either[AwsCompositionError, AwsRuntime]): String =
    result match {
      case Left(error) => error.render
      case Right(_) => ""
    }

  /** The configuration keys every [[AwsCompositionError.InvalidInput]] names, in report order. */
  private def namedKeys(error: AwsCompositionError): Vector[String] =
    error match {
      case AwsCompositionError.InvalidInput(name, _, _) => Vector(name)
      case AwsCompositionError.Combined(errors) => errors.flatMap(namedKeys)
      case _ => Vector.empty
    }
}
