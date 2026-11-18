package dev.scholarchain.services.runtime

import java.util.concurrent.atomic.AtomicInteger

class RuntimeBootstrapSpec extends munit.FunSuite {

  test("the default environment selects LocalRuntime and never evaluates the AWS bindings") {
    val evaluations = new AtomicInteger(0)
    val result = RuntimeBootstrap.select(
      Map.empty,
      () => {
        evaluations.incrementAndGet()
        fail("the aws environment must not be evaluated in local mode")
      }
    )
    result match {
      case Right(RuntimeBootstrap.Local(runtime)) =>
        assert(runtime.isInstanceOf[LocalRuntime])
        assert(runtime.workflowFactory() != null)
      case other => fail("expected a local selection, found " + other)
    }
    assertEquals(evaluations.get, 0)
  }

  test("an explicit local value selects LocalRuntime and loads no AWS configuration") {
    val loads = new AtomicInteger(0)
    val clients = new RecordingAwsClients
    val base = AwsFixture.awsEnvironment(clients, new RecordingTransport)
    val counted = base.copy(loadAppConfig = () => {
      loads.incrementAndGet()
      Right(AwsFixture.appConfig)
    })
    val result = RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "local"),
      () => counted
    )
    result match {
      case Right(RuntimeBootstrap.Local(runtime)) =>
        assert(runtime.isInstanceOf[LocalRuntime])
      case other => fail("expected a local selection, found " + other)
    }
    assertEquals(loads.get, 0)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3VectorsFactoryCalls.get, 0)
  }

  test("an explicit aws value selects the AWS root") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val environment = AwsFixture.awsEnvironment(clients, transport)
    val result = RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "aws"),
      () => environment
    )
    result match {
      case Right(RuntimeBootstrap.Aws(runtime)) =>
        assertEquals(runtime.storageConfig.bucket, "scholarchain-curated-fixture")
        assertEquals(AwsPorts.missing(runtime.ports), Vector.empty)
      case other => fail("expected the aws root, found " + other)
    }
    // Composition reads the exported relations through S3 and touches nothing else.
    assertEquals(clients.sdkCalls.get, clients.s3Reads.get)
    assertEquals(clients.dynamoCalls.get, 0)
    assertEquals(transport.sends.get, 0)
  }

  test("an unrecognised mode is rejected before the AWS bindings are evaluated") {
    val evaluations = new AtomicInteger(0)
    val result = RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "staging"),
      () => {
        evaluations.incrementAndGet()
        fail("the aws environment must not be evaluated for an unknown mode")
      }
    )
    val failure = result match {
      case Left(value) => value
      case Right(_) => fail("expected an unknown mode to be refused")
    }
    assert(failure.render.contains(RuntimeMode.EnvironmentVariable), failure.render)
    assert(failure.render.contains("local"), failure.render)
    assert(failure.render.contains("aws"), failure.render)
    assert(!failure.render.contains("staging"), failure.render)
    assertEquals(evaluations.get, 0)
  }

  test("a configuration failure is reported without building a client") {
    val clients = new RecordingAwsClients
    val environment = AwsFixture.awsEnvironment(
      clients,
      new RecordingTransport,
      config = Left(Vector("SCHOLARCHAIN_AWS_REGION is required and must not be blank"))
    )
    val failure = RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "aws"),
      () => environment
    ) match {
      case Left(value) => value
      case Right(_) => fail("expected the configuration failure to stop startup")
    }
    assert(failure.render.contains("SCHOLARCHAIN_AWS_REGION"), failure.render)
    assertEquals(clients.neptuneFactoryCalls.get, 0)
    assertEquals(clients.s3VectorsFactoryCalls.get, 0)
  }

  test("the production defaults refuse startup on the unresolved storage policy and name it") {
    val clients = new RecordingAwsClients
    val transport = new RecordingTransport
    val environment = RuntimeBootstrap.AwsEnvironment(
      loadAppConfig = () => Right(AwsFixture.appConfig),
      loaderRoleArn = AwsFixture.LoaderRoleSentinel,
      storagePolicy = None,
      ports = AwsPorts.none,
      clients = clients,
      transport = transport
    )
    val failure = RuntimeBootstrap.select(
      Map(RuntimeMode.EnvironmentVariable -> "aws"),
      () => environment
    ) match {
      case Left(value) => value
      case Right(_) => fail("expected the aws root to refuse startup")
    }

    // Every port is composed by the root, so the only remaining startup gap in the production
    // defaults is the storage policy, which the process has no approved value for.
    assert(!failure.render.contains("binding '"), failure.render)
    assert(failure.render.contains("storage setting 'bucket'"), failure.render)
    assert(failure.render.contains("storage setting 'vectorIndexPrefix'"), failure.render)
    assert(!failure.render.contains(AwsFixture.LoaderRoleSentinel), failure.render)
    assertEquals(clients.sdkCalls.get, 0)
    assertEquals(transport.sends.get, 0)
  }

  test("the aws environment renders no configured value") {
    val environment =
      AwsFixture.awsEnvironment(new RecordingAwsClients, new RecordingTransport)
    assertEquals(environment.toString, "AwsEnvironment(details=redacted)")
    assert(!environment.toString.contains(AwsFixture.LoaderRoleSentinel))
  }
}
