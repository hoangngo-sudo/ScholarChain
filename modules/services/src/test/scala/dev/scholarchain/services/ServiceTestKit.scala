package dev.scholarchain.services

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger

import dev.scholarchain.rag.runtime.WorkflowResult
import dev.scholarchain.services.api.ApiJson._
import dev.scholarchain.services.api.{ErrorEnvelope, QueryRequest}
import dev.scholarchain.services.auth.Scopes
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.core.CallContext
import dev.scholarchain.services.http.{HttpRequest, HttpResponse, ServiceRole, ServiceStack}
import dev.scholarchain.services.runtime.LocalRuntime
import dev.scholarchain.services.service.ReadinessCheck
import dev.scholarchain.services.workflow.{
  CollaborationWorkflowGateway,
  GatewayFailure,
  WorkflowGateway
}
import upickle.default.{read, write}

/** A configured service over the real Phase 9 workflow, for tests.
  *
  * The kit owns every resource it creates and `close()` releases them. It never touches a network
  * port unless a test explicitly starts `JdkHttpServer`.
  */
final class ServiceTestKit(
    val config: ServiceConfig,
    val runtime: LocalRuntime,
    role: ServiceRole = ServiceRole.All,
    clock: () => Long = () => System.currentTimeMillis(),
    checks: Vector[ReadinessCheck] = Vector.empty,
    decorate: WorkflowGateway => WorkflowGateway = (gateway: WorkflowGateway) => gateway,
    scopes: Set[String] = Scopes.All
) extends AutoCloseable {

  private val gatewayExecutor =
    Executors.newFixedThreadPool(2, ServiceStack.daemonThreads("test-gateway"))
  val baseGateway: CollaborationWorkflowGateway =
    new CollaborationWorkflowGateway(runtime.workflowFactory, gatewayExecutor)
  val gateway: WorkflowGateway = decorate(baseGateway)
  val stack: ServiceStack =
    new ServiceStack(
      config,
      gateway,
      runtime.graph,
      role,
      clock,
      checks,
      Some(gatewayExecutor),
      scopes
    )

  def request(
      method: String,
      path: String,
      body: String = "",
      token: Option[String] = Some(config.apiToken),
      headers: Map[String, String] = Map.empty,
      query: Map[String, Vector[String]] = Map.empty,
      contentType: Option[String] = Some("application/json")
  ): HttpResponse = {
    val authorization =
      token.map(value => Map("authorization" -> ("Bearer " + value))).getOrElse(Map.empty)
    val content = contentType.map(value => Map("content-type" -> value)).getOrElse(Map.empty)
    val all = (authorization ++ content ++ headers).map { case (key, value) =>
      key.toLowerCase(java.util.Locale.ROOT) -> value
    }
    stack.router.handle(HttpRequest(method, path, query, all, body))
  }

  def postQuery(
      question: String,
      mode: Option[String] = None,
      idempotencyKey: Option[String] = None,
      token: Option[String] = Some(config.apiToken)
  ): HttpResponse =
    request(
      "POST",
      "/v1/query",
      write(QueryRequest(question, mode)),
      token = token,
      headers = idempotencyKey.map(key => Map("idempotency-key" -> key)).getOrElse(Map.empty)
    )

  def json[A](response: HttpResponse)(implicit reader: upickle.default.Reader[A]): A =
    read[A](response.body)

  def error(response: HttpResponse): ErrorEnvelope = json[ErrorEnvelope](response)

  def contextOf(response: HttpResponse): CallContext =
    CallContext(
      response.header("X-Request-Id").getOrElse(""),
      response.header("X-Trace-Id").getOrElse("")
    )

  def close(): Unit = stack.close()
}

object ServiceFixture {

  /** The token every test uses. It is a test literal, not a credential. */
  val Token: String = "test-token-0123456789"

  def config: ServiceConfig =
    ServiceConfig
      .localDefault(Token)
      .copy(
        port = 0,
        maxRequestBytes = 4096,
        jobWorkers = 2,
        jobQueueCapacity = 2,
        rateLimitPerMinute = 1000,
        resultCapacity = 64,
        idempotencyCapacity = 64,
        circuitFailureThreshold = 3,
        circuitCooldownMillis = 60000L
      )

  def realKit(
      configValue: ServiceConfig = config,
      role: ServiceRole = ServiceRole.All,
      clock: () => Long = () => System.currentTimeMillis(),
      checks: Vector[ReadinessCheck] = Vector.empty
  ): ServiceTestKit =
    new ServiceTestKit(configValue, new LocalRuntime, role, clock, checks)

  def fakeKit(
      decorate: WorkflowGateway => WorkflowGateway,
      configValue: ServiceConfig = config,
      role: ServiceRole = ServiceRole.All,
      clock: () => Long = () => System.currentTimeMillis(),
      checks: Vector[ReadinessCheck] = Vector.empty,
      scopes: Set[String] = Scopes.All
  ): ServiceTestKit =
    new ServiceTestKit(configValue, new LocalRuntime, role, clock, checks, decorate, scopes)
}

/** Counts every gateway call and delegates. */
final class RecordingGateway(delegate: WorkflowGateway) extends WorkflowGateway {

  val calls = new AtomicInteger(0)

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    calls.incrementAndGet()
    delegate.run(question, timeoutMillis)
  }

  override def probe(): Either[String, Unit] = delegate.probe()
}

/** Fails every call with one classified failure. */
final class FailingGateway(failure: GatewayFailure) extends WorkflowGateway {

  val calls = new AtomicInteger(0)

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    calls.incrementAndGet()
    Left(failure)
  }

  override def probe(): Either[String, Unit] = Right(())
}

/** Fails a fixed number of calls, then delegates. */
final class FailThenSucceedGateway(
    failures: Int,
    failure: GatewayFailure,
    delegate: WorkflowGateway
) extends WorkflowGateway {

  val calls = new AtomicInteger(0)

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    val call = calls.incrementAndGet()
    if (call <= failures) Left(failure) else delegate.run(question, timeoutMillis)
  }

  override def probe(): Either[String, Unit] = Right(())
}

/** Blocks inside `run` until the test releases it, so a "still running" state is observable. */
final class BlockingGateway(delegate: WorkflowGateway) extends WorkflowGateway {

  val started = new CountDownLatch(1)
  val release = new CountDownLatch(1)

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    started.countDown()
    release.await(5, TimeUnit.SECONDS)
    delegate.run(question, timeoutMillis)
  }

  override def probe(): Either[String, Unit] = Right(())
}

/** Throws on the first call, then delegates. */
final class ThrowThenSucceedGateway(delegate: WorkflowGateway) extends WorkflowGateway {

  val calls = new AtomicInteger(0)

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    val call = calls.incrementAndGet()
    if (call == 1) throw new RuntimeException("synthetic gateway failure")
    else delegate.run(question, timeoutMillis)
  }

  override def probe(): Either[String, Unit] = Right(())
}
