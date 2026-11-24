package dev.scholarchain.rag.runtime.graph

import scala.collection.mutable

import dev.scholarchain.rag.runtime.fixture.CollaborationFixture
import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.neptune.NeptuneRuntime

/** Focused tests for the Neptune [[BoundedGraphPort]] adapter.
  *
  * No live Neptune, no network: the runtime is scripted. The suite proves the port's four promises
  * at the wiring boundary: the bounds are in the emitted openCypher, bindings travel only as
  * parameters, the row mapping is deterministic and matches the in-memory contract, and a missing
  * node, an empty result and a failure are three different values.
  */
class NeptuneBoundedGraphSpec extends munit.FunSuite {

  private val Ada = (CollaborationFixture.AdaId, "Ada Lovelace")
  private val Grace = (CollaborationFixture.GraceId, "Grace Hopper")
  private val Alan = (CollaborationFixture.AlanId, "Alan Turing")
  private val Barbara = (CollaborationFixture.BarbaraId, "Barbara Liskov")

  private val direct = GraphQueryTemplate.DirectCollaborators
  private val neighbourhood = GraphQueryTemplate.Neighbourhood
  private val shortest = GraphQueryTemplate.ShortestPath

  // ---------------------------------------------------------------- fixtures

  private final case class Call(cypher: String, params: Map[String, StorageValue])

  /** A scripted [[NeptuneRuntime]] that records every query it is given. */
  private final class ScriptedRuntime(
      respond: (String, Map[String, StorageValue]) => Either[StorageError, Vector[Row]]
  ) extends NeptuneRuntime {

    private val recorded = mutable.ArrayBuffer.empty[Call]

    def calls: Vector[Call] = recorded.toVector

    def startBulkLoad(
        jobName: String,
        s3Url: String,
        updateStrategy: String
    ): Either[StorageError, String] =
      Left(StorageError.UnsupportedFormat("bulk-load", "the bounded graph port never bulk loads"))

    def query(
        cypher: String,
        params: Map[String, StorageValue]
    ): Either[StorageError, Vector[Row]] = {
      recorded += Call(cypher, params)
      respond(cypher, params)
    }
  }

  private def isLookup(cypher: String): Boolean =
    cypher.contains("RETURN id(r) AS researcherId")

  private def lookupRows(known: Set[String]): Vector[Row] =
    known.toVector.sorted.map(id => Row.of("researcherId" -> StorageValue.Text(id)))

  private def responder(
      known: Set[String],
      rows: Vector[Row]
  ): (String, Map[String, StorageValue]) => Either[StorageError, Vector[Row]] =
    (cypher, _) =>
      if (isLookup(cypher)) Right(lookupRows(known))
      else Right(rows)

  private def graphOn(runtime: NeptuneRuntime): BoundedGraphPort =
    new NeptuneBoundedGraph(runtime)

  private def bindingsFor(id: String, limit: Int): Map[String, TemplateValue] =
    Map(
      "researcherId" -> TemplateValue.Researcher(id),
      "limit" -> TemplateValue.IntValue(limit)
    )

  private def pathBindings(
      from: String,
      to: String,
      depth: Int,
      limit: Int
  ): Map[String, TemplateValue] =
    Map(
      "fromId" -> TemplateValue.Researcher(from),
      "toId" -> TemplateValue.Researcher(to),
      "maxDepth" -> TemplateValue.IntValue(depth),
      "limit" -> TemplateValue.IntValue(limit)
    )

  private def hopRow(
      pathKey: String,
      hopCount: Int,
      hopIndex: Int,
      from: (String, String),
      to: (String, String),
      weight: Int,
      years: Vector[Int],
      works: Vector[String]
  ): Row =
    Row.of(
      "pathKey" -> StorageValue.Text(pathKey),
      "hopCount" -> StorageValue.int(hopCount),
      "hopIndex" -> StorageValue.int(hopIndex),
      "fromId" -> StorageValue.Text(from._1),
      "fromName" -> StorageValue.Text(from._2),
      "toId" -> StorageValue.Text(to._1),
      "toName" -> StorageValue.Text(to._2),
      "weight" -> StorageValue.int(weight),
      "firstYear" -> StorageValue.int(years.head),
      "lastYear" -> StorageValue.int(years.last),
      "supportingWorkIds" -> StorageValue.TextList(works)
    )

  private def singleHop(
      from: (String, String),
      to: (String, String),
      weight: Int,
      years: Vector[Int],
      works: Vector[String]
  ): Row =
    hopRow(from._1 + ">" + to._1 + ">", 1, 0, from, to, weight, years, works)

  private def valueOf(
      result: Either[GraphError, GraphQueryResult]
  ): GraphQueryResult =
    result match {
      case Right(value) => value
      case Left(error) => fail("expected a graph result, got " + error.toString)
    }

  private def errorOf(result: Either[GraphError, GraphQueryResult]): GraphError =
    result match {
      case Left(error) => error
      case Right(value) => fail("expected a graph error, got " + value.toString)
    }

  // ---------------------------------------------------------------- query shape

  test("direct collaborators emit a depth-1 bounded query with a LIMIT") {
    val runtime = new ScriptedRuntime(
      responder(Set(Ada._1), Vector(singleHop(Ada, Grace, 5, Vector(2016, 2018), Vector("W-1"))))
    )
    val result = valueOf(graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L))

    val main = runtime.calls.last
    assert(main.cypher.contains("[:COAUTHORED_WITH*1..1]"), main.cypher)
    assert(main.cypher.contains("LIMIT $resultLimit"), main.cypher)
    assert(main.cypher.contains("id(start) = $researcherId"), main.cypher)
    assertEquals(main.params("researcherId"), StorageValue.Text(Ada._1): StorageValue)
    assertEquals(main.params("resultLimit"), StorageValue.int(6): StorageValue)
    assertEquals(runtime.calls.size, 2)
    assertEquals(result.paths.size, 1)
    assertEquals(result.paths.head.depth, 1)
  }

  test("neighbourhood emits the template's declared depth bound") {
    val runtime = new ScriptedRuntime(responder(Set(Ada._1), Vector.empty))
    valueOf(graphOn(runtime).run(neighbourhood, bindingsFor(Ada._1, 5), 1000L))

    val main = runtime.calls.last
    assertEquals(neighbourhood.maxDepth, 2)
    assert(main.cypher.contains("[:COAUTHORED_WITH*1..2]"), main.cypher)
    assert(main.cypher.contains("LIMIT $resultLimit"), main.cypher)
  }

  test("shortest path emits the validated depth bound, never a depth parameter") {
    val three = new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), Vector.empty))
    valueOf(graphOn(three).run(shortest, pathBindings(Ada._1, Barbara._1, 3, 5), 1000L))
    val main = three.calls.last
    assert(main.cypher.contains("[:COAUTHORED_WITH*1..3]"), main.cypher)
    assert(!main.cypher.contains("$maxDepth"), main.cypher)
    assertEquals(main.params("fromId"), StorageValue.Text(Ada._1): StorageValue)
    assertEquals(main.params("toId"), StorageValue.Text(Barbara._1): StorageValue)

    val six = new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), Vector.empty))
    valueOf(graphOn(six).run(shortest, pathBindings(Ada._1, Barbara._1, 6, 5), 1000L))
    assert(six.calls.last.cypher.contains("[:COAUTHORED_WITH*1..6]"), six.calls.last.cypher)
  }

  test("no binding value is interpolated into the query text") {
    val runs = Vector[(GraphQueryTemplate, Map[String, TemplateValue])](
      (direct, bindingsFor(Ada._1, 7)),
      (neighbourhood, bindingsFor(Ada._1, 7)),
      (shortest, pathBindings(Ada._1, Barbara._1, 3, 7))
    )
    runs.foreach { case (template, bindings) =>
      val runtime = new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), Vector.empty))
      val result = graphOn(runtime).run(template, bindings, 1000L)
      assert(result.isRight, result.toString)
      runtime.calls.foreach { call =>
        assert(!call.cypher.contains(Ada._1), call.cypher)
        assert(!call.cypher.contains(Barbara._1), call.cypher)
        assert(!call.cypher.contains("7"), call.cypher)
      }
      // Only the traversal is bounded by a result count; the existence lookup is bounded by LIMIT 1
      // or by the two-endpoint predicate.
      val traversal = runtime.calls.last
      assert(traversal.cypher.contains("LIMIT $resultLimit"), traversal.cypher)
      assertEquals(traversal.params("resultLimit"), StorageValue.int(8): StorageValue)
    }
  }

  // ---------------------------------------------------------------- refusals

  test("an invalid binding is refused before any query is issued") {
    val runtime = new ScriptedRuntime((cypher, _) => fail("no query may be issued: " + cypher))
    val result =
      graphOn(runtime).run(
        direct,
        Map(
          "researcherId" -> TemplateValue.Researcher("Ada Lovelace"),
          "limit" -> TemplateValue.IntValue(5)
        ),
        1000L
      )
    assert(errorOf(result).isInstanceOf[GraphError.InvalidBinding], result.toString)
    assert(runtime.calls.isEmpty)
  }

  test("a missing binding is refused before any query is issued") {
    val runtime = new ScriptedRuntime((cypher, _) => fail("no query may be issued: " + cypher))
    val result =
      graphOn(runtime).run(
        direct,
        Map("researcherId" -> TemplateValue.Researcher(Ada._1)),
        1000L
      )
    assert(errorOf(result).isInstanceOf[GraphError.InvalidBinding], result.toString)
    assert(runtime.calls.isEmpty)
  }

  test("an undeclared parameter is refused before any query is issued") {
    val runtime = new ScriptedRuntime((cypher, _) => fail("no query may be issued: " + cypher))
    val result =
      graphOn(runtime).run(
        direct,
        bindingsFor(Ada._1, 5) + ("cypher" -> TemplateValue.Filter("MATCH (n) RETURN n")),
        1000L
      )
    assert(errorOf(result).isInstanceOf[GraphError.InvalidBinding], result.toString)
    assert(runtime.calls.isEmpty)
  }

  test("a depth above the template bound is refused before any query is issued") {
    val runtime = new ScriptedRuntime((cypher, _) => fail("no query may be issued: " + cypher))
    val result = graphOn(runtime).run(shortest, pathBindings(Ada._1, Barbara._1, 9, 5), 1000L)
    assert(errorOf(result).isInstanceOf[GraphError.InvalidBinding], result.toString)
    assert(runtime.calls.isEmpty)
  }

  // ---------------------------------------------------------------- outcomes

  test("an empty result is a complete result, not a failure") {
    val runtime = new ScriptedRuntime(responder(Set(Ada._1), Vector.empty))
    val result = valueOf(graphOn(runtime).run(neighbourhood, bindingsFor(Ada._1, 5), 1000L))
    assertEquals(result.paths, Vector.empty)
    assert(!result.truncated)
    assert(!result.timedOut)
    assert(result.isComplete)
    assertEquals(result.template, neighbourhood)
    assertEquals(runtime.calls.size, 2)
  }

  test("an unknown researcher is a typed unknown-node error, not an empty result") {
    val runtime = new ScriptedRuntime(responder(Set.empty, Vector.empty))
    val result = graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L)
    assertEquals(errorOf(result), GraphError.UnknownNode(Ada._1): GraphError)
    assertEquals(runtime.calls.size, 1)
  }

  test("the start endpoint is checked before the end endpoint") {
    val bothMissing = new ScriptedRuntime(responder(Set.empty, Vector.empty))
    assertEquals(
      errorOf(
        graphOn(bothMissing).run(shortest, pathBindings(Ada._1, Barbara._1, 2, 5), 1000L)
      ),
      GraphError.UnknownNode(Ada._1): GraphError
    )

    val onlyStart = new ScriptedRuntime(responder(Set(Ada._1), Vector.empty))
    assertEquals(
      errorOf(
        graphOn(onlyStart).run(shortest, pathBindings(Ada._1, Barbara._1, 2, 5), 1000L)
      ),
      GraphError.UnknownNode(Barbara._1): GraphError
    )
    assertEquals(onlyStart.calls.size, 1)
  }

  test("an unavailable backend maps to the retryable store-failure case") {
    val runtime = new ScriptedRuntime((cypher, _) =>
      if (isLookup(cypher)) Right(lookupRows(Set(Ada._1)))
      else Left(StorageError.BackendUnavailable("neptune", "the cluster is unavailable"))
    )
    val error = errorOf(graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L))
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("unavailable"), error.message)
  }

  test("an unavailable lookup maps to the store-failure case too") {
    val runtime =
      new ScriptedRuntime((_, _) => Left(StorageError.BackendUnavailable("neptune", "down")))
    val error = errorOf(graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L))
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assertEquals(runtime.calls.size, 1)
  }

  test("a malformed row is a typed store failure") {
    val row = Row.of(
      "pathKey" -> StorageValue.Text(Ada._1 + ">" + Grace._1 + ">"),
      "hopCount" -> StorageValue.int(1),
      "hopIndex" -> StorageValue.int(0),
      "fromId" -> StorageValue.Text(Ada._1),
      "fromName" -> StorageValue.Text(Ada._2),
      "toId" -> StorageValue.Text(Grace._1),
      "toName" -> StorageValue.Text(Grace._2),
      "supportingWorkIds" -> StorageValue.TextList(Vector("W-1"))
    )
    val runtime = new ScriptedRuntime(responder(Set(Ada._1), Vector(row)))
    val error = errorOf(graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L))
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("weight"), error.message)
  }

  test("a throwing runtime becomes a typed error, never an exception") {
    val runtime = new ScriptedRuntime((_, _) => throw new IllegalStateException("boom"))
    val error = errorOf(graphOn(runtime).run(direct, bindingsFor(Ada._1, 5), 1000L))
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("IllegalStateException"), error.message)
  }

  // ---------------------------------------------------------------- timeout

  test("a call that returns after its budget is reported as a measured timeout") {
    val clock = new MonotonicClock.Manual(0L)
    val runtime = new ScriptedRuntime((cypher, _) =>
      if (isLookup(cypher)) Right(lookupRows(Set(Ada._1)))
      else {
        clock.advance(50L)
        Right(Vector(singleHop(Ada, Grace, 5, Vector(2016), Vector("W-1"))))
      }
    )
    val result =
      valueOf(new NeptuneBoundedGraph(runtime, clock).run(direct, bindingsFor(Ada._1, 5), 10L))
    assert(result.timedOut)
    assert(!result.isComplete)
    assertEquals(result.elapsedMillis, 50L)
    assertEquals(result.paths.size, 1)
  }

  test("a requested timeout above the maximum is clamped to the maximum") {
    val clock = new MonotonicClock.Manual(0L)
    val runtime = new ScriptedRuntime((cypher, _) =>
      if (isLookup(cypher)) Right(lookupRows(Set(Ada._1)))
      else {
        clock.advance(6000L)
        Right(Vector(singleHop(Ada, Grace, 5, Vector(2016), Vector("W-1"))))
      }
    )
    val result =
      valueOf(
        new NeptuneBoundedGraph(runtime, clock).run(direct, bindingsFor(Ada._1, 5), 100000L)
      )
    assertEquals(BoundedGraphPort.MaxTimeoutMillis, 5000L)
    assertEquals(result.elapsedMillis, 6000L)
    assert(result.timedOut, "a 100000 ms request must be clamped to 5000 ms")
  }

  test("a budget spent on the lookup returns an incomplete outcome, not a traversal") {
    val clock = new MonotonicClock.Manual(0L)
    val runtime = new ScriptedRuntime((_, _) => {
      clock.advance(50L)
      Right(lookupRows(Set(Ada._1)))
    })
    val result =
      valueOf(new NeptuneBoundedGraph(runtime, clock).run(direct, bindingsFor(Ada._1, 5), 10L))
    assert(result.timedOut)
    assertEquals(result.paths, Vector.empty)
    assertEquals(runtime.calls.size, 1)
  }

  // ---------------------------------------------------------------- bounds

  test("the result is clipped to the bound and truncation is measured, not guessed") {
    val rows = Vector(
      singleHop(Ada, Grace, 5, Vector(2016, 2018), Vector("W-1")),
      singleHop(Ada, Alan, 4, Vector(2015, 2017), Vector("W-2"))
    )

    val narrow = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), rows)))
        .run(direct, bindingsFor(Ada._1, 1), 1000L)
    )
    assertEquals(narrow.paths.size, 1)
    assert(narrow.truncated)

    val roomy = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), rows)))
        .run(direct, bindingsFor(Ada._1, 2), 1000L)
    )
    assertEquals(roomy.paths.size, 2)
    assert(!roomy.truncated)
  }

  // ---------------------------------------------------------------- mapping

  test("row mapping matches the in-memory fake for the same coauthorship data") {
    val edges = Vector(
      CoauthorHop(Ada._1, Ada._2, Grace._1, Grace._2, 5, Vector(2016, 2018), Vector("W-1")),
      CoauthorHop(Ada._1, Ada._2, Alan._1, Alan._2, 4, Vector(2015, 2017), Vector("W-2"))
    )
    val fake = new InMemoryBoundedGraph(edges)
    val bindings = bindingsFor(Ada._1, 10)
    val expected = valueOf(fake.run(direct, bindings, 1000L))

    val rows = Vector(
      singleHop(Ada, Grace, 5, Vector(2016, 2018), Vector("W-1")),
      singleHop(Ada, Alan, 4, Vector(2015, 2017), Vector("W-2"))
    )
    val actual = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), rows))).run(direct, bindings, 1000L)
    )

    assertEquals(actual.paths, expected.paths)
    assertEquals(actual.truncated, expected.truncated)
    assertEquals(actual.timedOut, expected.timedOut)
  }

  test("shortest-path rows map to the same path as the in-memory fake") {
    val edges = Vector(
      CoauthorHop(Ada._1, Ada._2, Grace._1, Grace._2, 5, Vector(2016, 2018), Vector("W-1")),
      CoauthorHop(Grace._1, Grace._2, Barbara._1, Barbara._2, 4, Vector(2017, 2019), Vector("W-2"))
    )
    val fake = new InMemoryBoundedGraph(edges)
    val bindings = pathBindings(Ada._1, Barbara._1, 3, 10)
    val expected = valueOf(fake.run(shortest, bindings, 1000L))

    val key = Ada._1 + ">" + Grace._1 + ">" + Barbara._1 + ">"
    val rows = Vector(
      hopRow(key, 2, 0, Ada, Grace, 5, Vector(2016, 2018), Vector("W-1")),
      hopRow(key, 2, 1, Grace, Barbara, 4, Vector(2017, 2019), Vector("W-2"))
    )
    val actual = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), rows)))
        .run(shortest, bindings, 1000L)
    )

    assertEquals(actual.paths, expected.paths)
    assertEquals(actual.paths.head.depth, 2)
  }

  test("only the minimum-depth paths are reported for a shortest-path query") {
    val longKey = Ada._1 + ">" + Grace._1 + ">" + Alan._1 + ">" + Barbara._1 + ">"
    val shortKey = Ada._1 + ">" + Grace._1 + ">" + Barbara._1 + ">"
    val rows = Vector(
      hopRow(longKey, 3, 0, Ada, Grace, 5, Vector(2016), Vector("W-1")),
      hopRow(longKey, 3, 1, Grace, Alan, 6, Vector(2019), Vector("W-2")),
      hopRow(longKey, 3, 2, Alan, Barbara, 4, Vector(2020), Vector("W-3")),
      hopRow(shortKey, 2, 0, Ada, Grace, 5, Vector(2016), Vector("W-1")),
      hopRow(shortKey, 2, 1, Grace, Barbara, 4, Vector(2017), Vector("W-2"))
    )
    val result = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), rows)))
        .run(shortest, pathBindings(Ada._1, Barbara._1, 3, 10), 1000L)
    )
    assertEquals(result.paths.size, 1)
    assertEquals(result.paths.head.depth, 2)
  }

  test("rows are mapped deterministically regardless of store order") {
    val rows = Vector(
      singleHop(Ada, Grace, 5, Vector(2016, 2018), Vector("W-1")),
      singleHop(Ada, Alan, 4, Vector(2015, 2017), Vector("W-2"))
    )
    val bindings = bindingsFor(Ada._1, 10)
    val ordered = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), rows))).run(direct, bindings, 1000L)
    )
    val reversed = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), rows.reverse)))
        .run(direct, bindings, 1000L)
    )
    assertEquals(reversed.paths, ordered.paths)
  }

  test("evidence stored as one ';'-joined string maps to the same path as a list") {
    // Neptune's openCypher bulk-load format has no array type and relationship properties are
    // single-valued, so a loaded COAUTHORED_WITH edge returns evidenceWorkIds as ONE string
    // joined by ';' (phase-15/neptune-load-runbook.md). Each id must still be separate evidence.
    val edges = Vector(
      CoauthorHop(Ada._1, Ada._2, Grace._1, Grace._2, 2, Vector(2016, 2018), Vector("W-1", "W-2"))
    )
    val expected =
      valueOf(new InMemoryBoundedGraph(edges).run(direct, bindingsFor(Ada._1, 10), 1000L))

    val joined = Row.of(
      "pathKey" -> StorageValue.Text(Ada._1 + ">" + Grace._1 + ">"),
      "hopCount" -> StorageValue.int(1),
      "hopIndex" -> StorageValue.int(0),
      "fromId" -> StorageValue.Text(Ada._1),
      "fromName" -> StorageValue.Text(Ada._2),
      "toId" -> StorageValue.Text(Grace._1),
      "toName" -> StorageValue.Text(Grace._2),
      "weight" -> StorageValue.int(2),
      "firstYear" -> StorageValue.int(2016),
      "lastYear" -> StorageValue.int(2018),
      "supportingWorkIds" -> StorageValue.Text("W-1;W-2")
    )
    val actual = valueOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), Vector(joined))))
        .run(direct, bindingsFor(Ada._1, 10), 1000L)
    )

    assertEquals(actual.paths, expected.paths)
  }

  test("a ';'-joined evidence string with only separators is refused as no evidence") {
    val row = Row.of(
      "pathKey" -> StorageValue.Text(Ada._1 + ">" + Grace._1 + ">"),
      "hopCount" -> StorageValue.int(1),
      "hopIndex" -> StorageValue.int(0),
      "fromId" -> StorageValue.Text(Ada._1),
      "fromName" -> StorageValue.Text(Ada._2),
      "toId" -> StorageValue.Text(Grace._1),
      "toName" -> StorageValue.Text(Grace._2),
      "weight" -> StorageValue.int(5),
      "firstYear" -> StorageValue.int(2016),
      "lastYear" -> StorageValue.int(2018),
      "supportingWorkIds" -> StorageValue.Text(" ; ;")
    )
    val error = errorOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), Vector(row))))
        .run(direct, bindingsFor(Ada._1, 5), 1000L)
    )
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("supportingWorkIds"), error.message)
  }

  test("a hop with no supporting work evidence is refused") {
    val row = Row.of(
      "pathKey" -> StorageValue.Text(Ada._1 + ">" + Grace._1 + ">"),
      "hopCount" -> StorageValue.int(1),
      "hopIndex" -> StorageValue.int(0),
      "fromId" -> StorageValue.Text(Ada._1),
      "fromName" -> StorageValue.Text(Ada._2),
      "toId" -> StorageValue.Text(Grace._1),
      "toName" -> StorageValue.Text(Grace._2),
      "weight" -> StorageValue.int(5),
      "firstYear" -> StorageValue.int(2016),
      "lastYear" -> StorageValue.int(2018),
      "supportingWorkIds" -> StorageValue.TextList(Vector.empty)
    )
    val error = errorOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1), Vector(row))))
        .run(direct, bindingsFor(Ada._1, 5), 1000L)
    )
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("supportingWorkIds"), error.message)
  }

  test("hop rows that do not chain end to end are refused") {
    val key = Ada._1 + ">" + Grace._1 + ">" + Barbara._1 + ">"
    val rows = Vector(
      hopRow(key, 2, 0, Ada, Grace, 5, Vector(2016), Vector("W-1")),
      hopRow(key, 2, 1, Alan, Barbara, 4, Vector(2017), Vector("W-2"))
    )
    val error = errorOf(
      graphOn(new ScriptedRuntime(responder(Set(Ada._1, Barbara._1), rows)))
        .run(shortest, pathBindings(Ada._1, Barbara._1, 3, 10), 1000L)
    )
    assert(error.isInstanceOf[GraphError.StoreFailure], error.toString)
    assert(error.message.contains("chain"), error.message)
  }

  test("every path query uses a reduce step Neptune accepts: one operator, key + id(n)") {
    // Phase 16 live check: Neptune refused `reduce(key = '', n IN nodes(path) | key + id(n) + '>')`
    // with HTTP 400 "Unsupported reduce expression. Only 'key <op> other' ... are supported".
    val runtime = new ScriptedRuntime(responder(Set(Ada._1, Grace._1), Vector.empty))
    val graph = graphOn(runtime)
    graph.run(GraphQueryTemplate.DirectCollaborators, bindingsFor(Ada._1, 5), 1000L)
    graph.run(GraphQueryTemplate.Neighbourhood, bindingsFor(Ada._1, 5), 1000L)
    (1 to GraphQueryTemplate.ShortestPath.maxDepth).foreach { depth =>
      graph.run(GraphQueryTemplate.ShortestPath, pathBindings(Ada._1, Grace._1, depth, 5), 1000L)
    }
    val pathQueries = runtime.calls.map(_.cypher).filter(_.contains("reduce("))
    assertEquals(pathQueries.size, 2 + GraphQueryTemplate.ShortestPath.maxDepth)
    val allowed = "reduce(key = '', n IN nodes(path) | key + id(n)) AS pathKey"
    pathQueries.foreach { cypher =>
      assert(cypher.contains(allowed), cypher)
      assert(!cypher.contains("+ '>'"), "a second operator in the reduce step: " + cypher)
    }
  }
}
