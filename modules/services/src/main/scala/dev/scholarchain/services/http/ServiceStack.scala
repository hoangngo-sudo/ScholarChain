package dev.scholarchain.services.http

import java.util.concurrent.{ExecutorService, Executors, ThreadFactory}
import java.util.concurrent.atomic.AtomicInteger

import dev.scholarchain.rag.runtime.CollaborationWorkflow
import dev.scholarchain.rag.runtime.graph.BoundedGraphPort
import dev.scholarchain.services.auth.ApiAuth
import dev.scholarchain.services.config.ServiceConfig
import dev.scholarchain.services.core.{
  CircuitBreaker,
  IdempotencyStore,
  JobStore,
  MetricsRegistry,
  RateLimiter,
  ResultRegistry
}
import dev.scholarchain.services.service.{
  AsyncQueryRunner,
  EvidenceService,
  ExplainService,
  GraphService,
  HealthService,
  JobService,
  QueryService,
  ReadinessCheck
}
import dev.scholarchain.services.workflow.{CollaborationWorkflowGateway, WorkflowGateway}

/** The runtime composition root.
  *
  * It owns the bounded executors, the stores and the router. It owns no analytics: the gateway is
  * the only path to Phase 9.
  */
final class ServiceStack(
    val config: ServiceConfig,
    gateway: WorkflowGateway,
    graphPort: BoundedGraphPort,
    val role: ServiceRole,
    clock: () => Long,
    additionalChecks: Vector[ReadinessCheck] = Vector.empty,
    ownsGatewayExecutor: Option[ExecutorService] = None,
    scopes: Set[String] = dev.scholarchain.services.auth.Scopes.All
) extends AutoCloseable {

  private val metrics = new MetricsRegistry
  private val circuit =
    new CircuitBreaker(config.circuitFailureThreshold, config.circuitCooldownMillis, clock)
  private val registry = new ResultRegistry(config.resultCapacity, config.resultTtlMillis, clock)
  private val idempotency =
    new IdempotencyStore(config.idempotencyCapacity, config.idempotencyTtlMillis, clock)
  private val jobs = new JobStore(config.resultCapacity, config.resultTtlMillis, clock)
  private val jobExecutor: ExecutorService =
    Executors.newFixedThreadPool(config.jobWorkers, ServiceStack.daemonThreads("scholarchain-job"))
  private val asyncRunner =
    new AsyncQueryRunner(config, gateway, registry, jobs, metrics, circuit, jobExecutor, clock)

  val queryService = new QueryService(
    config,
    gateway,
    registry,
    idempotency,
    circuit,
    metrics,
    asyncRunner,
    clock
  )
  val jobService = new JobService(jobs, registry)
  val evidenceService = new EvidenceService(registry)
  val graphService = new GraphService(graphPort, config)
  val explainService = new ExplainService(registry)
  val healthService = new HealthService(
    Vector(
      ReadinessCheck(
        "configuration",
        required = true,
        () => if (config.apiToken.nonEmpty) Right(()) else Left("the API token is not configured")
      ),
      ReadinessCheck("workflow", required = true, () => gateway.probe())
    ) ++ additionalChecks,
    () => circuit.state
  )

  private val auth = new ApiAuth(config.apiToken, scopes)
  private val limiter = new RateLimiter(config.rateLimitPerMinute, clock)

  val router = new Router(
    ServiceHandles(
      config = config,
      auth = auth,
      limiter = limiter,
      query = queryService,
      jobs = jobService,
      evidence = evidenceService,
      graph = graphService,
      explain = explainService,
      health = healthService,
      metrics = metrics,
      role = role
    )
  )

  def close(): Unit = {
    jobExecutor.shutdownNow()
    ownsGatewayExecutor.foreach(_.shutdownNow())
  }
}

object ServiceStack {

  /** Build the local stack over the real Phase 9 workflow.
    *
    * This is [[composed]] over [[dev.scholarchain.services.runtime.LocalRuntime]]'s factory. It
    * selects no backend itself: the factory owns that decision, so an AWS composition root can use
    * the same stack without this class knowing which one it is.
    */
  def local(
      config: ServiceConfig,
      workflowFactory: () => CollaborationWorkflow,
      graph: BoundedGraphPort,
      role: ServiceRole,
      clock: () => Long,
      additionalChecks: Vector[ReadinessCheck] = Vector.empty
  ): ServiceStack =
    composed(config, workflowFactory, graph, role, clock, additionalChecks)

  /** Build a stack over any composed workflow factory.
    *
    * The stack owns the bounded executors, the stores and the router, and nothing else. The factory
    * decides which backend answers: the local runtime or a composed AWS root.
    */
  def composed(
      config: ServiceConfig,
      workflowFactory: () => CollaborationWorkflow,
      graph: BoundedGraphPort,
      role: ServiceRole,
      clock: () => Long,
      additionalChecks: Vector[ReadinessCheck] = Vector.empty
  ): ServiceStack = {
    val executor = Executors.newFixedThreadPool(
      math.max(2, config.jobWorkers),
      daemonThreads("scholarchain-gateway")
    )
    val gateway = new CollaborationWorkflowGateway(workflowFactory, executor)
    new ServiceStack(
      config,
      gateway,
      graph,
      role,
      clock,
      additionalChecks,
      Some(executor)
    )
  }

  private[services] def daemonThreads(prefix: String): ThreadFactory = {
    val counter = new AtomicInteger(0)
    new ThreadFactory {
      def newThread(runnable: Runnable): Thread = {
        val thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet().toString)
        thread.setDaemon(true)
        thread
      }
    }
  }
}
