package dev.scholarchain.services.runtime

import dev.scholarchain.rag.runtime.audit.AuditStore
import dev.scholarchain.rag.runtime.community.CommunityStore
import dev.scholarchain.rag.runtime.graph.BoundedGraphPort
import dev.scholarchain.rag.runtime.identity.ResearcherDirectory
import dev.scholarchain.rag.runtime.metrics.MetricStore
import dev.scholarchain.rag.semantic.RetrievalService

/** One required workflow port with no production implementation yet.
  *
  * @param binding
  *   the `WorkflowDependencies` field name
  * @param requirement
  *   what the port must do and what exists today instead
  * @param owner
  *   the agent that owns the missing adapter artefact
  */
final case class MissingBinding(binding: String, requirement: String, owner: String) {

  /** A deterministic, value-free rendering. */
  def line: String = "binding '" + binding + "': " + requirement + "; owner: " + owner
}

/** The workflow ports a deployment must supply explicitly.
  *
  * A field is `None` when no binding has been supplied. This root never substitutes the in-memory
  * fixtures from [[LocalRuntime]]: serving fabricated researchers, metrics or communities from a
  * deployment labelled `aws` is worse than refusing to start, because the fabricated answer is
  * indistinguishable from a measured one at the API boundary.
  *
  * All six ports are now composed by [[AwsRuntime]] itself - `retrieval` and `graph` from the
  * storage runtimes it builds, `directory`, `metrics` and `communities` from the NDJSON relation
  * stores in `modules/rag`, and `audit` from the DynamoDB adapter - and written into this record
  * with [[AwsPorts.withRetrieval]], [[AwsPorts.withGraph]] and the four `with...` methods below. A
  * caller that supplies any of them is refused at composition rather than shadowed silently,
  * because a hand-built port would hide which dataset, bucket, relation and table the deployment
  * actually reads.
  *
  * The type cannot tell a production adapter from a hand-built fixture, so the only guarantee is
  * structural plus procedural: the only caller in production code is `ServiceMain`, which passes
  * [[AwsPorts.none]], and anything else must name its bindings explicitly in review.
  */
final case class AwsPorts(
    directory: Option[ResearcherDirectory] = None,
    metrics: Option[MetricStore] = None,
    graph: Option[BoundedGraphPort] = None,
    communities: Option[CommunityStore] = None,
    retrieval: Option[RetrievalService] = None,
    audit: Option[AuditStore] = None
) {

  /** This binding set with the retrieval binding the composition root supplies. */
  def withRetrieval(service: RetrievalService): AwsPorts = copy(retrieval = Option(service))

  /** This binding set with the graph binding the composition root supplies. */
  def withGraph(port: BoundedGraphPort): AwsPorts = copy(graph = Option(port))

  /** This binding set with the researcher directory the composition root supplies. */
  def withDirectory(value: ResearcherDirectory): AwsPorts = copy(directory = Option(value))

  /** This binding set with the metric store the composition root supplies. */
  def withMetrics(value: MetricStore): AwsPorts = copy(metrics = Option(value))

  /** This binding set with the community store the composition root supplies. */
  def withCommunities(value: CommunityStore): AwsPorts = copy(communities = Option(value))

  /** This binding set with the audit store the composition root supplies. */
  def withAudit(value: AuditStore): AwsPorts = copy(audit = Option(value))
}

object AwsPorts {

  /** No binding supplied: the production default. */
  val none: AwsPorts = AwsPorts()

  /** The missing bindings, sorted by binding name, each with its owner.
    *
    * This is a presence check on a binding record, not a claim that no adapter exists. Production
    * adapters for all six ports now live in `modules/rag` and `modules/storage`, and [[AwsRuntime]]
    * binds every one of them, so `missing` on a runtime's [[AwsRuntime.ports]] is empty.
    * [[AwsPorts.none]] still reports all six-adjacent absences because `none` carries no binding at
    * all; that is the definition of the value, not a deployment state.
    */
  def missing(ports: AwsPorts): Vector[MissingBinding] = {
    val safe = if (ports == null) none else ports
    Vector(
      entry(
        "audit",
        safe.audit.isDefined,
        "workflow.audit requires an append-only AuditStore; the AWS root composes " +
          "DynamoAuditStore over the DynamoDB adapter and the AuditRecord table",
        "rag-engineer (adapter); service-engineer (binding)"
      ),
      entry(
        "communities",
        safe.communities.isDefined,
        "workflow.communities requires a CommunityStore; the AWS root composes " +
          "NdjsonCommunityStore over the exported community relations",
        "rag-engineer (adapter); service-engineer (binding)"
      ),
      entry(
        "directory",
        safe.directory.isDefined,
        "workflow.directory requires a ResearcherDirectory over the Phase 5 identity outputs; " +
          "the AWS root composes NdjsonResearcherDirectory over the exported identity relation",
        "rag-engineer (adapter); service-engineer (binding)"
      ),
      entry(
        "metrics",
        safe.metrics.isDefined,
        "workflow.metrics requires a MetricStore over the Phase 6 exported tables; the AWS root " +
          "composes NdjsonMetricStore over the exported metric relation",
        "rag-engineer (adapter); service-engineer (binding)"
      ),
      entry(
        "retrieval",
        safe.retrieval.isDefined,
        "workflow.retrieval requires the composed RetrievalService",
        "service-engineer (binding)"
      ),
      entry(
        "graph",
        safe.graph.isDefined,
        "workflow.graph requires the composed bounded graph port",
        "service-engineer (binding)"
      )
    ).collect { case Some(binding) => binding }.sortBy(_.binding)
  }

  private def entry(
      name: String,
      present: Boolean,
      requirement: String,
      owner: String
  ): Option[MissingBinding] =
    if (present) None else Some(MissingBinding(name, requirement, owner))
}
