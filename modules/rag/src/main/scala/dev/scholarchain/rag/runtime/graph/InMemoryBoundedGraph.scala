package dev.scholarchain.rag.runtime.graph

import scala.collection.mutable

/** An in-memory [[BoundedGraphPort]] over a fixed coauthorship adjacency.
  *
  * The adapter is a faithful local stand-in for the parameterised Neptune templates: it resolves
  * exactly one template name to one algorithm, validates the bindings through the template, and
  * enforces the template's own depth and result bounds. It never accepts a query string.
  *
  * ## Determinism
  *
  * Neighbours are visited in ascending coauthor id order and, within equal ids, ascending weight,
  * so two runs produce the same path. Breadth-first search therefore returns a shortest path, and
  * the first path found in that order is the canonical one.
  *
  * ## Bounds and timeout
  *
  * Depth is capped at the template's [[GraphQueryTemplate.maxDepth]] (a larger request is refused,
  * not clamped silently). Results are capped at the template's result bound and `truncated` is set
  * when more existed. The clock is consulted between expansions; on expiry the search stops and
  * returns `timedOut = true` with whatever was found, never a fabricated "unreachable".
  */
final class InMemoryBoundedGraph(
    edges: Vector[CoauthorHop],
    names: Map[String, String] = Map.empty,
    clock: MonotonicClock = MonotonicClock.system
) extends BoundedGraphPort {

  private val adjacency: Map[String, Vector[CoauthorHop]] = {
    val out = mutable.LinkedHashMap.empty[String, mutable.ArrayBuffer[CoauthorHop]]
    edges.foreach { hop =>
      out.getOrElseUpdate(hop.fromId, mutable.ArrayBuffer.empty) += hop
      out.getOrElseUpdate(hop.toId, mutable.ArrayBuffer.empty) += CoauthorHop(
        fromId = hop.toId,
        fromName = hop.toName,
        toId = hop.fromId,
        toName = hop.fromName,
        weight = hop.weight,
        years = hop.years,
        supportingWorkIds = hop.supportingWorkIds
      )
    }
    out.view.mapValues(_.toVector.sortBy(hop => (hop.toId, hop.weight))).toMap
  }

  private val knownNodes: Set[String] = adjacency.keySet ++ names.keySet

  def run(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      timeoutMillis: Long
  ): Either[GraphError, GraphQueryResult] = {
    if (template == null) return Left(GraphError.InvalidBinding("no graph template was selected"))
    val timeout = math.max(1L, math.min(timeoutMillis, BoundedGraphPort.MaxTimeoutMillis))
    GraphQueryTemplate.validateAgainst(template, bindings) match {
      case Left(reason) => Left(GraphError.InvalidBinding(reason))
      case Right(_) =>
        val started = clock.nowMillis()
        val result = template match {
          case GraphQueryTemplate.DirectCollaborators =>
            directCollaborators(bindings, timeout, started)
          case GraphQueryTemplate.Neighbourhood =>
            directCollaborators(bindings, timeout, started)
          case GraphQueryTemplate.ShortestPath =>
            shortestPath(bindings, timeout, started)
        }
        result
    }
  }

  // ---------------------------------------------------------------- templates

  private def directCollaborators(
      bindings: Map[String, TemplateValue],
      timeoutMillis: Long,
      started: Long
  ): Either[GraphError, GraphQueryResult] = {
    val id = researcherOf(bindings, "researcherId")
    val limit = intOf(bindings, "limit")
    if (!knownNodes.contains(id)) return Left(GraphError.UnknownNode(id))

    val neighbours = adjacency.getOrElse(id, Vector.empty)
    val deadline = started + timeoutMillis
    val selected = mutable.ArrayBuffer.empty[CoauthorHop]
    var timedOut = false
    val iterator = neighbours.iterator
    while (iterator.hasNext && selected.size < limit && !timedOut) {
      if (clock.nowMillis() > deadline) timedOut = true
      else selected += iterator.next()
    }
    val truncated = neighbours.size > selected.size

    Right(
      GraphQueryResult(
        GraphQueryTemplate.DirectCollaborators,
        paths = singleHopPaths(selected.toVector),
        truncated = truncated,
        timedOut = timedOut,
        elapsedMillis = clock.nowMillis() - started
      )
    )
  }

  private def shortestPath(
      bindings: Map[String, TemplateValue],
      timeoutMillis: Long,
      started: Long
  ): Either[GraphError, GraphQueryResult] = {
    val from = researcherOf(bindings, "fromId")
    val to = researcherOf(bindings, "toId")
    val maxDepth = intOf(bindings, "maxDepth")
    val limit = intOf(bindings, "limit")
    if (!knownNodes.contains(from)) return Left(GraphError.UnknownNode(from))
    if (!knownNodes.contains(to)) return Left(GraphError.UnknownNode(to))
    if (maxDepth > GraphQueryTemplate.ShortestPath.maxDepth)
      return Left(
        GraphError.InvalidBinding(
          "maxDepth " + maxDepth.toString + " exceeds the template bound " +
            GraphQueryTemplate.ShortestPath.maxDepth.toString
        )
      )

    if (from == to)
      return Right(
        GraphQueryResult(
          GraphQueryTemplate.ShortestPath,
          Vector.empty,
          false,
          false,
          clock.nowMillis() - started
        )
      )

    val deadline = started + timeoutMillis
    // Breadth-first search over a bounded frontier. `parent` records the hop that first reached a
    // node, so the path is reconstructed without re-expanding.
    val visited = mutable.LinkedHashSet[String](from)
    val parent = mutable.LinkedHashMap.empty[String, CoauthorHop]
    var frontier = Vector(from)
    var found = false
    var depth = 0
    var timedOut = false

    while (!found && frontier.nonEmpty && depth < maxDepth && !timedOut) {
      val next = mutable.ArrayBuffer.empty[String]
      val iterator = frontier.iterator
      while (iterator.hasNext && !found && !timedOut) {
        if (clock.nowMillis() > deadline) timedOut = true
        else {
          val node = iterator.next()
          val neighbours = adjacency.getOrElse(node, Vector.empty)
          val neighbourIterator = neighbours.iterator
          while (neighbourIterator.hasNext && !found && !timedOut) {
            if (clock.nowMillis() > deadline) timedOut = true
            else {
              val hop = neighbourIterator.next()
              if (!visited.contains(hop.toId)) {
                visited += hop.toId
                parent.update(hop.toId, hop)
                if (hop.toId == to) found = true
                else next += hop.toId
              }
            }
          }
        }
      }
      frontier = next.toVector
      depth += 1
    }

    val paths =
      if (!found) Vector.empty
      else {
        val hops = mutable.ArrayBuffer.empty[CoauthorHop]
        var current = to
        var guard = 0
        while (current != from && guard <= maxDepth) {
          parent.get(current) match {
            case Some(hop) =>
              hops.prepend(hop)
              current = hop.fromId
            case None => guard = maxDepth + 1
          }
          guard += 1
        }
        Vector(CoauthorPath(from, to, hops.toVector))
      }

    Right(
      GraphQueryResult(
        GraphQueryTemplate.ShortestPath,
        paths = paths.take(limit),
        truncated = false,
        timedOut = timedOut,
        elapsedMillis = clock.nowMillis() - started
      )
    )
  }

  // ---------------------------------------------------------------- helpers

  private def singleHopPaths(hops: Vector[CoauthorHop]): Vector[CoauthorPath] =
    hops.map(hop => CoauthorPath(hop.fromId, hop.toId, Vector(hop)))

  private def researcherOf(bindings: Map[String, TemplateValue], name: String): String =
    bindings.get(name) match {
      case Some(TemplateValue.Researcher(id)) => id
      case _ => ""
    }

  private def intOf(bindings: Map[String, TemplateValue], name: String): Int =
    bindings.get(name) match {
      case Some(TemplateValue.IntValue(value)) => value
      case _ => 0
    }
}

object InMemoryBoundedGraph {

  /** Build a graph over `edges`, naming unknown endpoints by their id. */
  def apply(
      edges: Vector[CoauthorHop],
      names: Map[String, String] = Map.empty
  ): InMemoryBoundedGraph = new InMemoryBoundedGraph(edges, names)
}
