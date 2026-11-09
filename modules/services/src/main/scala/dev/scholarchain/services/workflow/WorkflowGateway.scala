package dev.scholarchain.services.workflow

import java.util.concurrent.{
  Callable,
  ExecutionException,
  ExecutorService,
  TimeUnit,
  TimeoutException
}

import dev.scholarchain.rag.runtime.{CollaborationWorkflow, WorkflowResult}
import dev.scholarchain.rag.runtime.audit.{AuditRecord, AuditStore}
import org.slf4j.LoggerFactory

/** A downstream failure, classified so the route layer can map it to a status without inspecting an
  * exception.
  */
sealed trait GatewayFailure extends Product with Serializable {

  /** A safe, non-secret description. */
  def reason: String
}

object GatewayFailure {

  final case class TimedOut(timeoutMillis: Long) extends GatewayFailure {
    def reason: String = "the workflow did not finish within " + timeoutMillis.toString + " ms"
  }

  final case class Downstream(description: String) extends GatewayFailure {
    def reason: String = description
  }

  final case class ShuttingDown() extends GatewayFailure {
    def reason: String = "the workflow executor is shutting down"
  }
}

/** The service's only door into the Phase 9 runtime.
  *
  * The service owns no analytics: it asks this gateway for a completed `WorkflowResult`. A test can
  * substitute a recording or failing gateway without changing a route, and the production adapter
  * runs the real `CollaborationWorkflow`.
  */
trait WorkflowGateway {

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult]

  /** Whether the gateway can currently serve. A readiness check, not a workflow call. */
  def probe(): Either[String, Unit] = Right(())
}

/** The production adapter over the real Phase 9 workflow.
  *
  * ## One workflow instance per call
  *
  * `factory` is invoked per run. Phase 9's agents are immutable, but its in-memory stores are not
  * uniformly thread-safe; a fresh workflow per call plus a synchronised audit store keeps
  * concurrent runs independent without copying any Phase 9 logic.
  *
  * ## Deadline
  *
  * The workflow is submitted to a bounded executor and awaited with the caller's deadline. On
  * expiry the future is cancelled and `TimedOut` is returned; a late result is discarded, never
  * delivered after the caller was told the deadline passed.
  */
final class CollaborationWorkflowGateway(
    factory: () => CollaborationWorkflow,
    executor: ExecutorService
) extends WorkflowGateway {

  private val logger = LoggerFactory.getLogger(classOf[CollaborationWorkflowGateway])

  def run(question: String, timeoutMillis: Long): Either[GatewayFailure, WorkflowResult] = {
    if (executor.isShutdown) return Left(GatewayFailure.ShuttingDown())
    val future =
      try
        executor.submit(new Callable[WorkflowResult] {
          def call(): WorkflowResult = factory().run(question)
        })
      catch {
        case _: java.util.concurrent.RejectedExecutionException =>
          return Left(GatewayFailure.ShuttingDown())
      }
    try Right(future.get(math.max(1L, timeoutMillis), TimeUnit.MILLISECONDS))
    catch {
      case _: TimeoutException =>
        future.cancel(true)
        Left(GatewayFailure.TimedOut(timeoutMillis))
      case error: ExecutionException =>
        // The cause's message can contain store internals; only its class is logged, and nothing
        // from it reaches the response.
        val cause = Option(error.getCause).map(_.getClass.getSimpleName).getOrElse("unknown")
        logger.warn("workflow execution failed: {}", cause)
        Left(GatewayFailure.Downstream("the workflow failed"))
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        future.cancel(true)
        Left(GatewayFailure.ShuttingDown())
    }
  }

  override def probe(): Either[String, Unit] =
    if (executor.isShutdown) Left("workflow executor is shut down") else Right(())
}

/** Serialises access to the shared Phase 9 audit sink.
  *
  * `AuditStore` has a single append operation and no promise of thread safety. Wrapping it here
  * keeps that obligation at the composition root rather than assuming it of a module that never
  * claimed it.
  */
final class SynchronizedAuditStore(underlying: AuditStore) extends AuditStore {

  def append(record: AuditRecord): Either[String, Unit] = synchronized {
    underlying.append(record)
  }

  def size: Int = synchronized {
    underlying.size
  }
}
