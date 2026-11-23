package dev.scholarchain.services.runtime

import java.lang.reflect.{InvocationHandler, Method, Proxy}
import java.util.concurrent.atomic.AtomicInteger

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3vectors.S3VectorsClient

import dev.scholarchain.core.config.{AppConfig, ConfigLoader}
import dev.scholarchain.rag.remote.{HttpRequest, HttpResponse, HttpTransport, TransportError}
import dev.scholarchain.rag.runtime.audit.InMemoryAuditStore
import dev.scholarchain.services.workflow.SynchronizedAuditStore

/** Fixtures for the AWS composition specs.
  *
  * The `AppConfig` is built through [[ConfigLoader]] from an explicit environment map, never as a
  * hand-rolled case class, so the fixture exercises the same validation a deployment does. No
  * fixture contacts AWS: the clients are recording proxies and the transport only counts calls.
  */
object AwsFixture {

  /** A credential-shaped value that must never appear in a log line, an error or a `toString`. */
  val SampleSecret: String = "sk-scholarchain-fixture-sample-secret"

  /** Every key `ConfigLoader` requires, with `.invalid` endpoints and fixture names only.
    *
    * The two model API-key variables carry [[SampleSecret]] although nothing resolves them at
    * composition time: a rendered error that leaked one would be caught by the redaction spec.
    */
  val Environment: Map[String, String] = Map(
    "SCHOLARCHAIN_AWS_REGION" -> "eu-west-1",
    "SCHOLARCHAIN_DATASET_ID" -> "scholarchain-fixture",
    "SCHOLARCHAIN_DATASET_RUN_ID" -> "run-fixture-0001",
    "SCHOLARCHAIN_DATASET_VERSION" -> "v1",
    "SCHOLARCHAIN_RAW_BUCKET" -> "scholarchain-raw-fixture",
    "SCHOLARCHAIN_CURATED_BUCKET" -> "scholarchain-curated-fixture",
    "SCHOLARCHAIN_GRAPH_BUCKET" -> "scholarchain-graph-fixture",
    "SCHOLARCHAIN_RAG_BUCKET" -> "scholarchain-rag-fixture",
    "SCHOLARCHAIN_NEPTUNE_ENDPOINT" -> "neptune-fixture.example.invalid",
    "SCHOLARCHAIN_NEPTUNE_PORT" -> "8182",
    "SCHOLARCHAIN_VECTOR_BUCKET" -> "scholarchain-vectors-fixture",
    "SCHOLARCHAIN_EMBEDDING_MODEL_ID" -> "voyage-fixture-embedding",
    "SCHOLARCHAIN_SYNTHESIS_MODEL_ID" -> "deepseek-fixture-synthesis",
    "SCHOLARCHAIN_VERIFICATION_MODEL_ID" -> "deepseek-fixture-verification",
    "SCHOLARCHAIN_VOYAGE_API_KEY" -> SampleSecret,
    "SCHOLARCHAIN_DEEPSEEK_API_KEY" -> SampleSecret
  )

  /** A loader role ARN that must never appear in a log line or an error. */
  val LoaderRoleSentinel: String = "arn:aws:iam::000000000000:role/scholarchain-sentinel"

  lazy val appConfig: AppConfig =
    ConfigLoader.load(Environment) match {
      case Right(config) => config
      case Left(errors) =>
        throw new IllegalStateException(
          "the fixture configuration must load: " + errors.map(_.message).mkString("; ")
        )
    }

  /** The explicit storage policy a deployment must supply. */
  val policy: StoragePolicy =
    StoragePolicy(
      primaryBucket = BucketRole.Curated,
      vectorIndexPrefix = "scholarchain-fixture",
      batchSize = 25,
      maxAttempts = 3,
      baseDelayMillis = 50L
    )

  /** The only accepted caller-supplied port set: none. The root composes all six ports itself and
    * refuses any supplied one, so a deployment states "nothing supplied" explicitly.
    */
  def ports: AwsPorts = AwsPorts.none

  /** A port set carrying the in-memory fixtures, used **only** to prove that a supplied port is
    * refused at composition. A successful composition never contains one of these.
    */
  def suppliedPorts: AwsPorts =
    AwsPorts(
      directory = Some(LocalRuntime.directory),
      metrics = Some(LocalRuntime.metricStore),
      communities = Some(LocalRuntime.communityStore),
      audit = Some(new SynchronizedAuditStore(new InMemoryAuditStore())),
      retrieval = None,
      graph = Some(LocalRuntime.graph())
    )

  /** An AWS environment wired to the supplied recording stubs. */
  def awsEnvironment(
      clients: AwsClientFactory,
      transport: HttpTransport,
      policyValue: Option[StoragePolicy] = Some(policy),
      portsValue: AwsPorts = ports,
      loaderRoleArn: String = LoaderRoleSentinel,
      config: Either[Vector[String], AppConfig] = Right(appConfig)
  ): RuntimeBootstrap.AwsEnvironment =
    RuntimeBootstrap.AwsEnvironment(
      loadAppConfig = () => config,
      loaderRoleArn = loaderRoleArn,
      storagePolicy = policyValue,
      ports = portsValue,
      clients = clients,
      transport = transport
    )
}

/** An [[AwsClientFactory]] that builds recording clients and counts every SDK invocation.
  *
  * `neptuneFactoryCalls`, `s3VectorsFactoryCalls`, `s3FactoryCalls` and `dynamoFactoryCalls` count
  * client *construction*, which composition is allowed to do. `sdkCalls` counts any method any SDK
  * client is asked to perform, and `s3Reads`, `neptuneCalls`, `s3VectorsCalls` and `dynamoCalls`
  * break that total down per client. Composition may read: the NDJSON-backed ports load their
  * relations in their own constructors, so S3 list/get calls at startup are expected. Any Neptune,
  * S3 Vectors or DynamoDB call at composition time is not.
  */
final class RecordingAwsClients extends AwsClientFactory {

  val neptuneFactoryCalls = new AtomicInteger(0)

  /** The cluster endpoint and port the last `neptune` call received. */
  @volatile var neptuneEndpointSeen: Option[(String, Int)] = None
  val s3VectorsFactoryCalls = new AtomicInteger(0)
  val s3FactoryCalls = new AtomicInteger(0)
  val dynamoFactoryCalls = new AtomicInteger(0)

  val sdkCalls = new AtomicInteger(0)
  val s3Reads = new AtomicInteger(0)
  val neptuneCalls = new AtomicInteger(0)
  val s3VectorsCalls = new AtomicInteger(0)
  val dynamoCalls = new AtomicInteger(0)

  private val neptuneClient = RecordingAwsClients.recording(
    classOf[NeptunedataClient],
    "NeptunedataClient",
    neptuneCalls,
    sdkCalls
  )
  private val s3VectorsClient = RecordingAwsClients.recording(
    classOf[S3VectorsClient],
    "S3VectorsClient",
    s3VectorsCalls,
    sdkCalls
  )
  private val s3Client =
    RecordingAwsClients.recording(classOf[S3Client], "S3Client", s3Reads, sdkCalls)
  private val dynamoClient =
    RecordingAwsClients.recording(classOf[DynamoDbClient], "DynamoDbClient", dynamoCalls, sdkCalls)

  def neptune(region: String, endpoint: String, port: Int): NeptunedataClient = {
    neptuneFactoryCalls.incrementAndGet()
    neptuneEndpointSeen = Some((endpoint, port))
    neptuneClient
  }

  def s3Vectors(region: String): S3VectorsClient = {
    s3VectorsFactoryCalls.incrementAndGet()
    s3VectorsClient
  }

  def s3(region: String): S3Client = {
    s3FactoryCalls.incrementAndGet()
    s3Client
  }

  def dynamo(region: String): DynamoDbClient = {
    dynamoFactoryCalls.incrementAndGet()
    dynamoClient
  }
}

object RecordingAwsClients {

  /** A dynamic proxy that counts every SDK call and fails loudly if one is made. */
  def recording[A](
      interface: Class[A],
      label: String,
      own: AtomicInteger,
      total: AtomicInteger
  ): A = {
    val handler: InvocationHandler = new InvocationHandler {
      def invoke(self: AnyRef, method: Method, args: Array[AnyRef]): AnyRef =
        method.getName match {
          case "toString" => label + "<recording>"
          case "hashCode" => Integer.valueOf(System.identityHashCode(self))
          case "equals" =>
            val other = if (args == null || args.isEmpty) null else args(0)
            java.lang.Boolean.valueOf(self eq other)
          case name =>
            own.incrementAndGet()
            total.incrementAndGet()
            throw new IllegalStateException("recording client: " + label + "." + name)
        }
    }
    interface.cast(Proxy.newProxyInstance(interface.getClassLoader, Array(interface), handler))
  }
}

/** A transport that counts sends and never performs one. */
final class RecordingTransport extends HttpTransport {

  val sends = new AtomicInteger(0)

  def send(request: HttpRequest): Either[TransportError, HttpResponse] = {
    sends.incrementAndGet()
    Left(
      TransportError.ConnectionFailure(
        if (request == null) "" else request.url,
        "recording transport"
      )
    )
  }
}
