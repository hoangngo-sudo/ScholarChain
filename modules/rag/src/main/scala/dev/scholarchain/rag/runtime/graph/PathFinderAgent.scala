package dev.scholarchain.rag.runtime.graph

import dev.scholarchain.rag.runtime.identity.DirectoryResearcher
import dev.scholarchain.rag.runtime.plan.QueryPlan

/** The bounded graph results a question needs, with what each hop is supported by.
  *
  * @param paths
  *   the paths found, each carrying hop-level work evidence
  * @param truncated
  *   whether the store had more results than the query bound
  * @param timedOut
  *   whether the read hit its wall-clock bound; a timed-out read is incomplete, never "no path"
  * @param missing
  *   human-readable reasons no path was found (unknown node, depth exhausted, …)
  * @param elapsedMillis
  *   the measured elapsed time of the read
  * @param template
  *   the template that produced the result, or `None` when no read ran
  */
final case class PathEvidence(
    paths: Vector[CoauthorPath],
    truncated: Boolean,
    timedOut: Boolean,
    missing: Vector[String],
    elapsedMillis: Long,
    template: Option[GraphQueryTemplate]
) {

  /** Every hop across every path, in path order. */
  def hops: Vector[CoauthorHop] = paths.flatMap(_.hops)

  /** Every supporting work id across every path, de-duplicated in path order. */
  def supportingWorkIds: Vector[String] = paths.flatMap(_.supportingWorkIds).distinct
}

object PathEvidence {

  /** No path evidence, with a reason. */
  def none(reason: String): PathEvidence =
    PathEvidence(Vector.empty, truncated = false, timedOut = false, Vector(reason), 0L, None)
}

/** Runs bounded, parameterised graph templates for a plan.
  *
  * ## What it will not do
  *
  * `find` accepts only a [[QueryPlan]] and a set of **resolved** researchers. It selects the
  * template, builds the bindings from those ids and the plan's bounded limits, and hands them to a
  * [[BoundedGraphPort]]. No user-supplied string reaches the port, no depth exceeds the template
  * bound, and no result count exceeds the configured maximum.
  *
  * ## Depth, results and timeout
  *
  * The agent clamps the requested depth to [[PathFinderAgent.maxDepth]], the requested result count
  * to [[PathFinderAgent.maxResults]], and the timeout to [[BoundedGraphPort.MaxTimeoutMillis]]. A
  * caller cannot raise them: the constructor refuses a configuration above those maxima.
  *
  * ## Honest outcomes
  *
  * A search that exhausted its depth without reaching the target reports that, separately from a
  * timed-out search and from an unknown endpoint. Only a completed search with no path may be
  * described as "no path within N hops".
  */
final class PathFinderAgent(
    graph: BoundedGraphPort,
    maxDepth: Int = PathFinderAgent.DefaultMaxDepth,
    maxResults: Int = PathFinderAgent.DefaultMaxResults,
    timeoutMillis: Long = PathFinderAgent.DefaultTimeoutMillis
) {

  require(graph != null, "a bounded graph port is required")
  require(
    maxDepth >= 1 && maxDepth <= GraphQueryTemplate.ShortestPath.maxDepth,
    "maxDepth must be 1.." + GraphQueryTemplate.ShortestPath.maxDepth.toString
  )
  require(
    maxResults >= 1 && maxResults <= GraphQueryTemplate.ShortestPath.maxResults,
    "maxResults must be 1.." + GraphQueryTemplate.ShortestPath.maxResults.toString
  )
  require(
    timeoutMillis >= 1L && timeoutMillis <= BoundedGraphPort.MaxTimeoutMillis,
    "timeoutMillis must be 1.." + BoundedGraphPort.MaxTimeoutMillis.toString
  )

  /** Find the bounded graph evidence `plan` needs over the resolved researchers. */
  def find(
      plan: QueryPlan,
      resolved: Vector[DirectoryResearcher]
  ): Either[GraphError, PathEvidence] = {
    if (plan == null || plan.operation.isEmpty)
      return Left(GraphError.InvalidBinding("the plan carries no operation"))

    val byName = resolved.map(researcher => researcher.canonicalId -> researcher).toMap
    val ids = resolved.map(_.canonicalId)

    plan.operation.get match {
      case dev.scholarchain.rag.runtime.plan.QueryOperation.ShortestPath =>
        if (ids.size < 2)
          return Left(
            GraphError.InvalidBinding("a shortest-path question needs two resolved researchers")
          )
        // Review round 01 (M2): `topK` is a RESULT count, never a hop count. Binding it as the depth
        // made "top 1 ... shortest path" search a single hop and report a fabricated "no path".
        val bindings = Map[String, TemplateValue](
          "fromId" -> TemplateValue.Researcher(ids.head),
          "toId" -> TemplateValue.Researcher(ids(1)),
          "maxDepth" -> TemplateValue.IntValue(maxDepth),
          "limit" -> TemplateValue.IntValue(maxResults)
        )
        run(GraphQueryTemplate.ShortestPath, bindings, byName)

      case dev.scholarchain.rag.runtime.plan.QueryOperation.DirectCollaborators =>
        if (ids.isEmpty)
          return Left(
            GraphError.InvalidBinding("a collaborator question needs a resolved researcher")
          )
        val bindings = Map[String, TemplateValue](
          "researcherId" -> TemplateValue.Researcher(ids.head),
          "limit" -> TemplateValue.IntValue(
            math.min(plan.topK.max(1), GraphQueryTemplate.DirectCollaborators.maxResults)
          )
        )
        run(GraphQueryTemplate.DirectCollaborators, bindings, byName)

      case dev.scholarchain.rag.runtime.plan.QueryOperation.Components =>
        if (ids.isEmpty)
          return Left(GraphError.InvalidBinding("a component question needs a resolved researcher"))
        val bindings = Map[String, TemplateValue](
          "researcherId" -> TemplateValue.Researcher(ids.head),
          "limit" -> TemplateValue.IntValue(
            math.min(plan.topK.max(1), GraphQueryTemplate.Neighbourhood.maxResults)
          )
        )
        run(GraphQueryTemplate.Neighbourhood, bindings, byName)

      case _ =>
        // The operation does not need a graph read. An empty, complete result is honest: the
        // answer does not claim a path it did not find.
        Right(
          PathEvidence(Vector.empty, truncated = false, timedOut = false, Vector.empty, 0L, None)
        )
    }
  }

  private def run(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      names: Map[String, DirectoryResearcher]
  ): Either[GraphError, PathEvidence] =
    graph.run(template, bindings, timeoutMillis).map { result =>
      val missing =
        if (result.timedOut)
          Vector(
            "the bounded graph read timed out after " + timeoutMillis.toString +
              " ms; the result is incomplete and must not be read as 'no path'"
          )
        else if (result.paths.isEmpty)
          Vector("no path was found within the configured depth bound")
        else Vector.empty
      PathEvidence(
        paths = result.paths,
        truncated = result.truncated,
        timedOut = result.timedOut,
        missing = missing,
        elapsedMillis = result.elapsedMillis,
        template = Some(template)
      )
    }
}

object PathFinderAgent {

  /** The prompt/derivation version recorded on every path-evidence block. */
  val PromptVersion: String = "phase-09-path-finder-1"

  /** The default maximum path depth. */
  val DefaultMaxDepth: Int = 4

  /** The default maximum result count. */
  val DefaultMaxResults: Int = 10

  /** The default wall-clock timeout for one bounded read. */
  val DefaultTimeoutMillis: Long = 1500L
}
