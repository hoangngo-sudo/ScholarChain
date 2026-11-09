package dev.scholarchain.services.service

import dev.scholarchain.rag.runtime.graph.{
  BoundedGraphPort,
  GraphError,
  GraphQueryTemplate,
  GraphQueryResult,
  TemplateValue
}
import dev.scholarchain.services.api.{
  ApiError,
  ErrorCode,
  GraphEdgeView,
  GraphNeighborhoodView,
  GraphNodeView
}
import dev.scholarchain.services.config.ServiceConfig

/** Bounded graph exploration over the Phase 9 port.
  *
  * The service never builds a query: it selects the Phase 9 `Neighbourhood` template and binds a
  * validated stable id and an integer limit. Depth, result count and timeout are bounded here and
  * again by the template.
  */
final class GraphService(
    graph: BoundedGraphPort,
    config: ServiceConfig
) {

  /** A node summary. */
  def node(nodeId: String): Either[ApiError, GraphNodeView] =
    withValidId(nodeId) { id =>
      runNeighbourhood(id, config.graphMaxResults).map { result =>
        val hops = result.paths.flatMap(_.hops)
        GraphNodeView(
          nodeId = id,
          displayName =
            hops.headOption.map(hop => if (hop.fromId == id) hop.fromName else hop.toName),
          degree = hops.size
        )
      }
    }

  /** A bounded, cursorable neighbourhood. */
  def neighbors(
      nodeId: String,
      depth: Int,
      limit: Int,
      cursor: Option[String],
      edgeTypes: Vector[String]
  ): Either[ApiError, GraphNeighborhoodView] =
    withValidId(nodeId) { id =>
      for {
        _ <- validateDepth(depth)
        _ <- validateLimit(limit)
        _ <- validateEdgeTypes(edgeTypes)
        offset <- validateCursor(cursor)
        result <- runNeighbourhood(id, math.min(config.graphMaxResults, offset + limit))
      } yield {
        val allHops = result.paths.flatMap(_.hops).distinct
        val page = allHops.drop(offset).take(limit)
        val hasMore = result.truncated || offset + page.size < allHops.size
        val nextCursor =
          if (hasMore && offset + page.size < config.graphMaxResults)
            Some(Cursor.encode(offset + page.size))
          else None
        val nodeIds = (Vector(id) ++ page.flatMap(hop => Vector(hop.fromId, hop.toId))).distinct
        val names: Map[String, String] =
          page.flatMap(hop => Vector(hop.fromId -> hop.fromName, hop.toId -> hop.toName)).toMap
        val degrees: Map[String, Int] =
          page
            .flatMap(hop => Vector(hop.fromId, hop.toId))
            .groupBy(identity)
            .view
            .mapValues(_.size)
            .toMap
        GraphNeighborhoodView(
          nodeId = id,
          depth = if (page.isEmpty) 0 else 1,
          edgeTypes = Vector(GraphQueryTemplate.EdgeType),
          nodes =
            nodeIds.map(node => GraphNodeView(node, names.get(node), degrees.getOrElse(node, 0))),
          edges = page.map(hop =>
            GraphEdgeView(
              fromId = hop.fromId,
              fromName = hop.fromName,
              toId = hop.toId,
              toName = hop.toName,
              weight = hop.weight,
              years = hop.years,
              supportingWorkIds = hop.supportingWorkIds
            )
          ),
          truncated = result.truncated,
          timedOut = result.timedOut,
          nextCursor = nextCursor,
          requestId = "",
          traceId = ""
        )
      }
    }

  private def validateDepth(depth: Int): Either[ApiError, Unit] =
    if (depth == 1) Right(())
    else
      Left(
        ApiError.unsupportedConstraint(
          "depth must be 1: the bounded runtime exposes one coauthor hop per call",
          Vector("received depth: " + depth.toString)
        )
      )

  private def validateLimit(limit: Int): Either[ApiError, Unit] =
    if (limit >= 1 && limit <= config.graphMaxResults) Right(())
    else
      Left(
        ApiError.validation(
          "limit must be between 1 and " + config.graphMaxResults.toString
        )
      )

  private def validateEdgeTypes(edgeTypes: Vector[String]): Either[ApiError, Unit] = {
    val requested = edgeTypes.filter(_.nonEmpty)
    if (requested.isEmpty) Right(())
    else {
      val unsupported = requested.filterNot(_.equalsIgnoreCase(GraphQueryTemplate.EdgeType))
      if (unsupported.isEmpty) Right(())
      else
        Left(
          ApiError.unsupportedConstraint(
            "only the " + GraphQueryTemplate.EdgeType + " edge type is supported",
            unsupported.map(value => "received edge type: " + value.take(32))
          )
        )
    }
  }

  private def validateCursor(cursor: Option[String]): Either[ApiError, Int] =
    cursor match {
      case None => Right(0)
      case Some(value) =>
        Cursor.decode(value) match {
          case Some(offset) if offset >= 0 && offset < config.graphMaxResults => Right(offset)
          case _ =>
            Left(ApiError.validation("cursor is not a cursor this service issued"))
        }
    }

  private def withValidId[A](
      nodeId: String
  )(body: String => Either[ApiError, A]): Either[ApiError, A] =
    if (nodeId != null && GraphQueryTemplate.isStableResearcherId(nodeId)) body(nodeId)
    else
      Left(
        ApiError(
          ErrorCode.InvalidPathParameter,
          "nodeId is not a ScholarChain stable researcher id"
        )
      )

  private def runNeighbourhood(
      id: String,
      limit: Int
  ): Either[ApiError, GraphQueryResult] = {
    val bindings = Map[String, TemplateValue](
      "researcherId" -> TemplateValue.Researcher(id),
      "limit" -> TemplateValue.IntValue(limit)
    )
    // One bounded retry for a read-only call, as the timeout policy states.
    def attempt(): Either[GraphError, GraphQueryResult] =
      graph.run(GraphQueryTemplate.Neighbourhood, bindings, config.graphTimeoutMillis)
    val first = attempt()
    val outcome = first match {
      case Left(_: GraphError.StoreFailure) => attempt()
      case other => other
    }
    outcome match {
      case Right(result) => Right(result)
      case Left(_: GraphError.UnknownNode) => Left(ApiError.notFound("graph node"))
      case Left(_: GraphError.InvalidBinding) =>
        Left(ApiError(ErrorCode.InvalidPathParameter, "the graph rejected the node id"))
      case Left(_: GraphError.StoreFailure) =>
        Left(ApiError(ErrorCode.DownstreamFailure, "the graph store is unavailable"))
    }
  }
}

/** Opaque neighbourhood cursors.
  *
  * The cursor carries an offset only. It is encoded so a caller cannot manufacture a plausible
  * value by accident; it is not a security token and it reveals nothing about the graph.
  */
object Cursor {

  private val Prefix = "o:"

  def encode(offset: Int): String =
    java.util.Base64.getUrlEncoder
      .withoutPadding()
      .encodeToString((Prefix + offset.toString).getBytes(java.nio.charset.StandardCharsets.UTF_8))

  def decode(value: String): Option[Int] = {
    if (value == null || value.isEmpty) None
    else
      try {
        val decoded = new String(
          java.util.Base64.getUrlDecoder.decode(value),
          java.nio.charset.StandardCharsets.UTF_8
        )
        if (!decoded.startsWith(Prefix)) None
        else decoded.substring(Prefix.length).toIntOption.filter(_ >= 0)
      } catch {
        case _: IllegalArgumentException => None
      }
  }
}
