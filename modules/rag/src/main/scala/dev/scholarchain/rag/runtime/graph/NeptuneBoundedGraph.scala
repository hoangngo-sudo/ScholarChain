package dev.scholarchain.rag.runtime.graph

import scala.util.control.NonFatal

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.neptune.NeptuneRuntime

/** The [[BoundedGraphPort]] over the bounded Neptune openCypher templates.
  *
  * ## Construction
  *
  * It wraps one [[NeptuneRuntime]]. Construction performs no AWS call, resolves no credential and
  * issues no query, because the runtime owns the client and its constructor-level timeout. The
  * clock is injected so a timeout can be exercised without sleeping.
  *
  * ## The port owns the bounds
  *
  * A call names a [[GraphQueryTemplate]] and its bindings; it never names a query. The template
  * validates the bindings first, so an undeclared parameter, a missing parameter, a non-stable
  * researcher id or an out-of-range integer is a [[GraphError.InvalidBinding]] and **no query is
  * issued**.
  *
  * Depth and result bounds are part of the emitted openCypher, never merely of the returned value:
  *
  *   - the variable-length pattern is `*1..1` for `direct-collaborators` (the template's
  *     `maxDepth`), `*1..2` for `neighbourhood` (the template's `maxDepth`) and `*1..N` for
  *     `shortest-path`, where `N` is the validated `maxDepth` binding and can never exceed the
  *     template's bound of 6;
  *   - the result count is the `$resultLimit` parameter of `LIMIT`. It is the validated `limit`
  *     plus one **probe** result, so "exactly the bound" and "more than the bound" are
  *     distinguishable. The probe result is dropped before mapping; the returned
  *     [[GraphQueryResult.paths]] never exceeds the bound.
  *
  * openCypher does not allow a parameter in a variable-length bound, so the depth appears as an
  * integer literal. It is not caller text: an integer in 1..6 selects one of a fixed set of query
  * constants authored in this file. No researcher id, filter value or limit is ever concatenated
  * into a query string; every such value travels in the runtime's `parameters` map.
  *
  * ## Rows
  *
  * One result row is one coauthorship hop. `shortest-path` and `neighbourhood` rows carry a
  * `pathKey` and a zero-based `hopIndex`, so the adapter groups the rows, checks that the hops
  * chain end to end and that their indexes are contiguous, then builds a [[CoauthorPath]]. For
  * `shortest-path` only the paths of the minimum measured depth are results; a longer path is not a
  * shortest path and is not reported as one. Row order from the store is never relied on: rows are
  * sorted by path and hop index, so the same rows produce the same result on every run.
  *
  * Every hop must carry at least one supporting work id. An edge with no evidence is refused as a
  * [[GraphError.StoreFailure]] rather than returned as a bare pair of names.
  *
  * The Phase 7 `Researcher` vertex declares no display-name property, so the queries project the
  * stable id into the `fromName` and `toName` columns: the name slot carries a real identifier,
  * never an invented name. The mapping itself takes the name from the row, so a graph that stores a
  * name only needs that projection changed.
  *
  * ## Errors
  *
  *   - `StorageError.BackendUnavailable` -> [[GraphError.StoreFailure]]; this is the retryable case
  *     (the request is not wrong, the store is), and it is the only general case the port
  *     vocabulary has for an unavailable store.
  *   - `StorageError.MalformedRow` and `StorageError.MalformedMetadata` ->
  *     [[GraphError.StoreFailure]]; the store answered with rows or metadata this contract cannot
  *     map.
  *   - every other [[StorageError]] -> [[GraphError.StoreFailure]].
  *   - an identity the existence lookup does not find -> [[GraphError.UnknownNode]].
  *   - a binding the template refuses -> [[GraphError.InvalidBinding]], before any store call.
  *   - a runtime that throws -> [[GraphError.StoreFailure]]; the port never throws.
  *
  * A missing node, an empty result and a genuine failure are therefore different values: the
  * existence lookup runs first, so zero traversal rows after a successful lookup means "this
  * researcher has no collaborators in the graph", not "unknown node" and not "the read failed".
  *
  * ## Timeout
  *
  * [[NeptuneRuntime.query]] takes no per-call timeout;
  * [[dev.scholarchain.storage.neptune.NeptuneSdkRuntime]] applies a constructor-level one. This
  * adapter therefore measures wall-clock elapsed time around the lookup and the query, and reports
  * `timedOut = true` when the call returned after its budget (a requested budget is clamped to
  * [[BoundedGraphPort.MaxTimeoutMillis]]).
  *
  * **It reports a late timeout; it does not cancel the in-flight query.** The server-side call
  * keeps running until the runtime's own timeout expires, and whatever it returns after the budget
  * is reported as an incomplete outcome instead of being silently discarded. A store failure is
  * never converted into a timeout: [[StorageError]] cannot distinguish a timeout from any other
  * unavailability, so it maps to [[GraphError.StoreFailure]] and the caller cannot read it as
  * "timed out".
  *
  * ## What a live Neptune must still prove
  *
  *   - `id(n)` returns the `~id` the Phase 7 loader wrote (the stable researcher id). The vertex
  *     stores that id as the Neptune id, not as a property, so every query reads it through `id()`.
  *   - the undirected variable-length pattern, `UNWIND range(...)`, list indexing,
  *     `relationships(path)`, `nodes(path)` and `reduce` behave as the openCypher reference
  *     describes.
  *   - `LIMIT $resultLimit` accepts an integer parameter.
  *   - filtering on `id()` is an acceptable access path at the graph's deployed size. No index is
  *     available for it, so the lookup scans the `Researcher` label.
  */
final class NeptuneBoundedGraph(
    runtime: NeptuneRuntime,
    clock: MonotonicClock = MonotonicClock.system
) extends BoundedGraphPort {

  require(runtime != null, "a Neptune runtime is required")
  require(clock != null, "a clock is required")

  def run(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      timeoutMillis: Long
  ): Either[GraphError, GraphQueryResult] = {
    if (template == null)
      return Left(GraphError.InvalidBinding("no graph template was selected"))
    val budget = math.max(1L, math.min(timeoutMillis, BoundedGraphPort.MaxTimeoutMillis))
    GraphQueryTemplate.validateAgainst(template, bindings) match {
      case Left(reason) => Left(GraphError.InvalidBinding(reason))
      case Right(_) =>
        try bounded(template, bindings, budget)
        catch {
          case NonFatal(error) =>
            Left(
              GraphError.StoreFailure(
                "the graph runtime raised " + error.getClass.getSimpleName +
                  Option(error.getMessage).map(message => ": " + message).getOrElse("")
              )
            )
        }
    }
  }

  // ---------------------------------------------------------------- execution

  private def bounded(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      budget: Long
  ): Either[GraphError, GraphQueryResult] = {
    val started = clock.nowMillis()
    endpointsOf(template, bindings).flatMap { endpoints =>
      requireKnownNodes(endpoints).flatMap { _ =>
        val elapsed = clock.nowMillis() - started
        // The budget can be spent by the lookup alone. Reporting an empty timed-out outcome is
        // honest: nothing was read, and issuing the traversal with no budget left would only
        // produce a late answer the port must call incomplete anyway.
        if (elapsed > budget) Right(incomplete(template, elapsed))
        else execute(template, bindings, budget, started)
      }
    }
  }

  private def execute(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      budget: Long,
      started: Long
  ): Either[GraphError, GraphQueryResult] =
    requestOf(template, bindings).flatMap { case (query, params) =>
      runtime.query(query, params) match {
        case Left(error) => Left(storeFailure(error))
        case Right(rows) =>
          val elapsed = clock.nowMillis() - started
          mapRows(template, resultLimit(template, bindings), rows, elapsed, budget)
      }
    }

  // ---------------------------------------------------------------- identity

  /** The researcher ids a call binds, in the order the store is asked about them. */
  private final case class BoundEndpoints(startId: String, endId: Option[String])

  private def endpointsOf(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue]
  ): Either[GraphError, BoundEndpoints] =
    template match {
      case GraphQueryTemplate.ShortestPath =>
        (researcherOf(bindings, "fromId"), researcherOf(bindings, "toId")) match {
          case (Some(from), Some(to)) => Right(BoundEndpoints(from, Some(to)))
          case _ =>
            Left(GraphError.InvalidBinding("shortest-path needs 'fromId' and 'toId' researchers"))
        }
      case _ =>
        researcherOf(bindings, "researcherId") match {
          case Some(id) => Right(BoundEndpoints(id, None))
          case None =>
            Left(GraphError.InvalidBinding("the template needs a 'researcherId' researcher"))
        }
    }

  /** The existence lookup, so a missing node is never reported as an empty result.
    *
    * One read answers for every bound endpoint. The start identity is checked first, matching the
    * in-memory adapter, so a call with two unknown endpoints names the start one.
    */
  private def requireKnownNodes(endpoints: BoundEndpoints): Either[GraphError, Unit] = {
    val (query, params) = endpoints.endId match {
      case None =>
        (
          NeptuneBoundedGraph.SingleNodeLookup,
          Map[String, StorageValue]("researcherId" -> StorageValue.Text(endpoints.startId))
        )
      case Some(endId) =>
        (
          NeptuneBoundedGraph.EndpointLookup,
          Map[String, StorageValue](
            "fromId" -> StorageValue.Text(endpoints.startId),
            "toId" -> StorageValue.Text(endId)
          )
        )
    }
    runtime.query(query, params) match {
      case Left(error) => Left(storeFailure(error))
      case Right(rows) =>
        knownIds(rows).flatMap { known =>
          if (!known.contains(endpoints.startId))
            Left(GraphError.UnknownNode(endpoints.startId))
          else
            endpoints.endId.filterNot(known.contains) match {
              case Some(missing) => Left(GraphError.UnknownNode(missing))
              case None => Right(())
            }
        }
    }
  }

  private def knownIds(rows: Vector[Row]): Either[GraphError, Set[String]] =
    if (rows.exists(row => row.text("researcherId").isEmpty))
      Left(GraphError.StoreFailure("the node lookup returned a row with no 'researcherId'"))
    else Right(rows.flatMap(_.text("researcherId")).toSet)

  // ---------------------------------------------------------------- queries

  private def requestOf(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue]
  ): Either[GraphError, (String, Map[String, StorageValue])] = {
    // `limit` is validated against the template's declared range, so it cannot exceed
    // `maxResults`; the clamp is defensive rather than a second policy.
    val probe = resultLimit(template, bindings) + 1
    val bounded = Map[String, StorageValue]("resultLimit" -> StorageValue.int(probe))
    def researcher(name: String): Either[GraphError, String] =
      researcherOf(bindings, name).toRight(
        GraphError.InvalidBinding("missing researcher id '" + name + "'")
      )
    template match {
      case GraphQueryTemplate.DirectCollaborators =>
        researcher("researcherId").map(id =>
          (
            NeptuneBoundedGraph.DirectCollaboratorsQuery,
            bounded + ("researcherId" -> StorageValue.Text(id))
          )
        )
      case GraphQueryTemplate.Neighbourhood =>
        researcher("researcherId").map(id =>
          (
            NeptuneBoundedGraph.NeighbourhoodQuery,
            bounded + ("researcherId" -> StorageValue.Text(id))
          )
        )
      case GraphQueryTemplate.ShortestPath =>
        val depth = intBinding(bindings, "maxDepth")
        NeptuneBoundedGraph.ShortestPathQueries.get(depth) match {
          case None =>
            Left(
              GraphError.InvalidBinding(
                "maxDepth " + depth.toString + " is outside the shortest-path bound 1.." +
                  GraphQueryTemplate.ShortestPath.maxDepth.toString
              )
            )
          case Some(query) =>
            for {
              from <- researcher("fromId")
              to <- researcher("toId")
            } yield (
              query,
              bounded + ("fromId" -> StorageValue.Text(from)) +
                ("toId" -> StorageValue.Text(to))
            )
        }
    }
  }

  private def resultLimit(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue]
  ): Int =
    math.max(1, math.min(intBinding(bindings, "limit"), template.maxResults))

  private def researcherOf(
      bindings: Map[String, TemplateValue],
      name: String
  ): Option[String] =
    bindings.get(name).collect { case TemplateValue.Researcher(id) => id }

  private def intBinding(bindings: Map[String, TemplateValue], name: String): Int =
    bindings.get(name) match {
      case Some(TemplateValue.IntValue(value)) => value
      case _ => 0
    }

  // ---------------------------------------------------------------- mapping

  /** One row, parsed as one hop of one path. */
  private final case class ParsedHop(
      pathKey: String,
      hopCount: Int,
      hopIndex: Int,
      hop: CoauthorHop
  )

  private def mapRows(
      template: GraphQueryTemplate,
      limit: Int,
      rows: Vector[Row],
      elapsedMillis: Long,
      budget: Long
  ): Either[GraphError, GraphQueryResult] =
    for {
      hops <- sequence(rows.zipWithIndex.map { case (row, offset) => parseRow(row, offset) })
      paths <- pathsOf(hops)
      selected =
        if (template == GraphQueryTemplate.ShortestPath) shortestOf(paths) else paths
    } yield GraphQueryResult(
      template = template,
      paths = selected.take(limit),
      truncated = selected.size > limit,
      timedOut = elapsedMillis > budget,
      elapsedMillis = elapsedMillis
    )

  private def incomplete(template: GraphQueryTemplate, elapsedMillis: Long): GraphQueryResult =
    GraphQueryResult(
      template = template,
      paths = Vector.empty,
      truncated = false,
      timedOut = true,
      elapsedMillis = elapsedMillis
    )

  private def parseRow(row: Row, offset: Int): Either[GraphError, ParsedHop] = {
    val label = "openCypher result " + offset.toString
    for {
      pathKey <- textField(row, "pathKey", label)
      hopCount <- intField(row, "hopCount", label)
      hopIndex <- intField(row, "hopIndex", label)
      fromId <- textField(row, "fromId", label)
      fromName <- textField(row, "fromName", label)
      toId <- textField(row, "toId", label)
      toName <- textField(row, "toName", label)
      weight <- intField(row, "weight", label)
      years <- yearsField(row, label)
      works <- workIdsField(row, label)
    } yield ParsedHop(
      pathKey,
      hopCount,
      hopIndex,
      CoauthorHop(fromId, fromName, toId, toName, weight, years, works)
    )
  }

  private def textField(row: Row, column: String, label: String): Either[GraphError, String] =
    row.text(column).map(_.trim).filter(_.nonEmpty) match {
      case Some(value) => Right(value)
      case None => Left(GraphError.StoreFailure(label + " carried no '" + column + "' text"))
    }

  private def intField(row: Row, column: String, label: String): Either[GraphError, Int] =
    row.long(column) match {
      case Some(value) if value >= Int.MinValue.toLong && value <= Int.MaxValue.toLong =>
        Right(value.toInt)
      case Some(value) =>
        Left(
          GraphError.StoreFailure(
            label + " '" + column + "' = " + value.toString + " does not fit an integer"
          )
        )
      case None =>
        Left(GraphError.StoreFailure(label + " carried no numeric '" + column + "'"))
    }

  /** The publication-year boundaries the store recorded, ascending.
    *
    * The Phase 7 `COAUTHORED_WITH` edge records `firstCollaborationYear` and
    * `lastCollaborationYear`, not one year per supporting work. The adapter reports those two
    * recorded boundaries (de-duplicated when they are equal) and never invents a year in between.
    */
  private def yearsField(row: Row, label: String): Either[GraphError, Vector[Int]] =
    for {
      first <- optionalYear(row, "firstYear", label)
      last <- optionalYear(row, "lastYear", label)
    } yield (first ++ last).distinct.sorted

  private def optionalYear(
      row: Row,
      column: String,
      label: String
  ): Either[GraphError, Vector[Int]] =
    row.get(column) match {
      case None => Right(Vector.empty)
      case Some(StorageValue.NullValue) => Right(Vector.empty)
      case Some(_) => intField(row, column, label).map(Vector(_))
    }

  /** The work ids supporting one hop.
    *
    * Neptune's openCypher bulk-load format has no array type and relationship properties are
    * single-valued, so a loaded `COAUTHORED_WITH` edge stores `evidenceWorkIds` as ONE string
    * joined by `;` (`docs/agent-runs/phase-15/neptune-load-runbook.md`). Each value is therefore
    * split on `;`; a stable id never contains `;`, so the split is lossless, and a value that is
    * already a list is unchanged.
    */
  private def workIdsField(row: Row, label: String): Either[GraphError, Vector[String]] =
    row.textList("supportingWorkIds") match {
      case Some(values) =>
        val cleaned = values.flatMap(_.split(';').toVector).map(_.trim).filter(_.nonEmpty)
        if (cleaned.nonEmpty) Right(cleaned)
        else Left(GraphError.StoreFailure(label + " carried no 'supportingWorkIds' evidence"))
      case None =>
        Left(GraphError.StoreFailure(label + " carried no 'supportingWorkIds' evidence"))
    }

  private def pathsOf(hops: Vector[ParsedHop]): Either[GraphError, Vector[CoauthorPath]] = {
    val ordered = hops.sortBy(hop => (hop.pathKey, hop.hopIndex))
    val keys = ordered.map(_.pathKey).distinct
    sequence(keys.map(key => pathOf(key, ordered.filter(_.pathKey == key))))
  }

  private def pathOf(key: String, hops: Vector[ParsedHop]): Either[GraphError, CoauthorPath] = {
    val hopCount = hops.head.hopCount
    val indexes = hops.map(_.hopIndex)
    val contiguous = indexes == (0 until hopCount).toVector
    val consistent = hops.forall(_.hopCount == hopCount)
    val chained = hops.sliding(2).forall {
      case Vector(left, right) => left.hop.toId == right.hop.fromId
      case _ => true
    }
    if (!contiguous)
      Left(
        GraphError.StoreFailure(
          "path '" + key + "' hop rows are not contiguous from 0 to " +
            (hopCount - 1).toString
        )
      )
    else if (!consistent)
      Left(GraphError.StoreFailure("path '" + key + "' hop rows disagree on the path length"))
    else if (!chained)
      Left(GraphError.StoreFailure("path '" + key + "' hop rows do not chain end to end"))
    else
      Right(
        CoauthorPath(
          fromId = hops.head.hop.fromId,
          toId = hops.last.hop.toId,
          hops = hops.map(_.hop)
        )
      )
  }

  /** A shortest-path query returns every path it found; only those at the minimum depth are
    * shortest paths. Longer paths are dropped rather than labelled as results of the template.
    */
  private def shortestOf(paths: Vector[CoauthorPath]): Vector[CoauthorPath] =
    if (paths.isEmpty) paths
    else {
      val shortest = paths.map(_.depth).min
      paths.filter(_.depth == shortest)
    }

  // ---------------------------------------------------------------- errors

  private def storeFailure(error: StorageError): GraphError.StoreFailure =
    error match {
      case StorageError.BackendUnavailable(store, detail) =>
        GraphError.StoreFailure("graph store '" + store + "' is unavailable: " + detail)
      case StorageError.MalformedRow(table, detail) =>
        GraphError.StoreFailure(
          "graph store returned a row the port cannot map (" + table + "): " + detail
        )
      case StorageError.MalformedMetadata(source, detail) =>
        GraphError.StoreFailure(
          "graph store returned unreadable metadata (" + source + "): " + detail
        )
      case null =>
        GraphError.StoreFailure("graph read failed: the storage layer returned no error value")
      case other =>
        GraphError.StoreFailure("graph read failed: " + other.message)
    }

  private def sequence[A](
      values: Vector[Either[GraphError, A]]
  ): Either[GraphError, Vector[A]] =
    values.collectFirst { case Left(error) => error } match {
      case Some(error) => Left(error)
      case None => Right(values.collect { case Right(value) => value })
    }
}

object NeptuneBoundedGraph {

  /** The relationship type every template traverses. */
  private val RelationType: String = GraphQueryTemplate.EdgeType

  /** The relation and both endpoints are named by `id()`: the Phase 7 `Researcher` vertex carries
    * its stable id as the Neptune id, not as a property.
    */
  private val CollaboratorEndpoints: String =
    "id(start) = $researcherId AND id(finish) <> $researcherId"

  private val ShortestPathEndpoints: String =
    "id(start) = $fromId AND id(finish) = $toId"

  /** One read answers for every bound endpoint. */
  private val SingleNodeLookup: String =
    """MATCH (r:Researcher)
      |WHERE id(r) = $researcherId
      |RETURN id(r) AS researcherId
      |LIMIT 1""".stripMargin

  private val EndpointLookup: String =
    """MATCH (r:Researcher)
      |WHERE id(r) = $fromId OR id(r) = $toId
      |RETURN id(r) AS researcherId""".stripMargin

  /** Direct collaborators: exactly one hop, the template's `maxDepth` of 1. */
  private val DirectCollaboratorsQuery: String =
    pathQuery(GraphQueryTemplate.DirectCollaborators.maxDepth, CollaboratorEndpoints)

  /** Neighbourhood: the template's `maxDepth` of 2. */
  private val NeighbourhoodQuery: String =
    pathQuery(GraphQueryTemplate.Neighbourhood.maxDepth, CollaboratorEndpoints)

  /** Shortest path: one constant query per admissible depth. openCypher rejects a parameter in a
    * variable-length bound, so a validated depth in 1..6 selects a constant; it is never
    * concatenated from a binding value at call time.
    */
  private val ShortestPathQueries: Map[Int, String] =
    (1 to GraphQueryTemplate.ShortestPath.maxDepth)
      .map(depth => depth -> pathQuery(depth, ShortestPathEndpoints))
      .toMap

  /** Build one constant path query.
    *
    * Every row is one hop: the bounded path list is limited first, then each path is unwound into
    * its relationships so a row carries only scalars and a string array, which the storage row
    * model can represent.
    */
  /** The path key is the concatenation of the path's node ids. Neptune's openCypher accepts a
    * `reduce` step only of the form `key <op> other` (one operator); `key + id(n) + '>'` was
    * refused with HTTP 400 "Unsupported reduce expression" on every graph read (Phase 16 live
    * check). No separator is needed: every node id is a stable id of fixed length (`sch1:` plus 64
    * hex characters, `StorageKeys.requireStableId`), so the concatenation is unambiguous. The key
    * is only used to group and order hop rows, never parsed.
    */
  private def pathQuery(depth: Int, endpoints: String): String =
    s"""MATCH (start:Researcher)
      |MATCH (finish:Researcher)
      |WHERE $endpoints
      |MATCH path = (start)-[:$RelationType*1..$depth]-(finish)
      |WITH path,
      |     length(path) AS hopCount,
      |     reduce(key = '', n IN nodes(path) | key + id(n)) AS pathKey
      |ORDER BY hopCount ASC, pathKey ASC
      |LIMIT $$resultLimit
      |UNWIND range(0, hopCount - 1) AS hopIndex
      |WITH path, pathKey, hopCount, hopIndex,
      |     nodes(path) AS pathNodes,
      |     relationships(path) AS pathEdges
      |RETURN pathKey,
      |       hopCount,
      |       hopIndex,
      |       id(pathNodes[hopIndex]) AS fromId,
      |       id(pathNodes[hopIndex]) AS fromName,
      |       id(pathNodes[hopIndex + 1]) AS toId,
      |       id(pathNodes[hopIndex + 1]) AS toName,
      |       pathEdges[hopIndex].jointPublicationCount AS weight,
      |       pathEdges[hopIndex].firstCollaborationYear AS firstYear,
      |       pathEdges[hopIndex].lastCollaborationYear AS lastYear,
      |       pathEdges[hopIndex].evidenceWorkIds AS supportingWorkIds
      |ORDER BY pathKey ASC, hopIndex ASC""".stripMargin
}
