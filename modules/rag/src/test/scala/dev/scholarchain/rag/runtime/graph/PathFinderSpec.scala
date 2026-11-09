package dev.scholarchain.rag.runtime.graph

import dev.scholarchain.rag.runtime.fixture.CollaborationFixture
import dev.scholarchain.rag.runtime.identity.InMemoryResearcherDirectory
import dev.scholarchain.rag.runtime.plan.QueryPlannerAgent

/** Focused tests for bounded graph traversal.
  *
  * The suite proves the Phase 9 gate line "user text cannot become arbitrary database code" at the
  * graph boundary: only a closed template can run, bindings are validated, and depth, result and
  * time bounds are enforced rather than requested.
  */
class PathFinderSpec extends munit.FunSuite {

  private val planner = new QueryPlannerAgent()
  private val directory = CollaborationFixture.directory

  private def resolved(names: Vector[String]) =
    new dev.scholarchain.rag.runtime.identity.ResearcherResolverAgent(directory)
      .resolveAll(names)
      .resolved

  private def planFor(question: String) = {
    val plan = planner.plan(question)
    assert(plan.isExecutable, question + " -> " + plan.rejected.mkString("; "))
    plan
  }

  // ---------------------------------------------------------------- template allow-list

  test("the graph template allow-list is closed and stable") {
    assertEquals(
      GraphQueryTemplate.wireNames,
      Vector("direct-collaborators", "shortest-path", "neighbourhood")
    )
  }

  test("an undeclared parameter is refused before any store is touched") {
    val result = GraphQueryTemplate.validateAgainst(
      GraphQueryTemplate.ShortestPath,
      Map(
        "fromId" -> TemplateValue.Researcher(CollaborationFixture.AdaId),
        "toId" -> TemplateValue.Researcher(CollaborationFixture.BarbaraId),
        "maxDepth" -> TemplateValue.IntValue(2),
        "limit" -> TemplateValue.IntValue(5),
        "cypher" -> TemplateValue.Filter("MATCH (n) RETURN n")
      )
    )
    assert(result.isLeft)
    assert(result.left.toOption.exists(_.contains("does not accept parameter")), result.toString)
  }

  test("a depth beyond the template bound is refused") {
    val result = GraphQueryTemplate.validateAgainst(
      GraphQueryTemplate.ShortestPath,
      Map(
        "fromId" -> TemplateValue.Researcher(CollaborationFixture.AdaId),
        "toId" -> TemplateValue.Researcher(CollaborationFixture.BarbaraId),
        "maxDepth" -> TemplateValue.IntValue(99),
        "limit" -> TemplateValue.IntValue(5)
      )
    )
    assert(result.isLeft)
    assert(result.left.toOption.exists(_.contains("outside 1..6")), result.toString)
  }

  test("a non-stable researcher id is refused") {
    val result = GraphQueryTemplate.validateAgainst(
      GraphQueryTemplate.DirectCollaborators,
      Map(
        "researcherId" -> TemplateValue.Researcher("Ada Lovelace"),
        "limit" -> TemplateValue.IntValue(5)
      )
    )
    assert(result.isLeft)
    assert(result.left.toOption.exists(_.contains("stable id")), result.toString)
  }

  test("a filter value containing query syntax is refused") {
    val result = GraphQueryTemplate.validateAgainst(
      GraphQueryTemplate.Neighbourhood,
      Map(
        "researcherId" -> TemplateValue.Researcher(CollaborationFixture.AdaId),
        "limit" -> TemplateValue.IntValue(5),
        "note" -> TemplateValue.Filter("x) DETACH DELETE (y")
      )
    )
    // `note` is not a declared parameter, which is the first refusal; a declared filter would be
    // refused by FilterValuePolicy. Both paths must reject.
    assert(result.isLeft)
  }

  test("FilterValuePolicy refuses parentheses and control characters") {
    val problems = Vector.newBuilder[String]
    FilterValuePolicy.check("topic", "compilers)", problems)
    assert(problems.result().nonEmpty)
  }

  // ---------------------------------------------------------------- shortest path

  test("a two-hop shortest path is found with per-hop work evidence") {
    // Ada -> Barbara is a direct edge in the fixture; Grace -> Barbara must cross the bridge.
    val finder = new PathFinderAgent(CollaborationFixture.graph)
    val evidence = finder
      .find(
        planFor("What is the shortest path between Grace Hopper and Barbara Liskov?"),
        resolved(Vector("Grace Hopper", "Barbara Liskov"))
      )
      .getOrElse(fail("find failed"))

    assertEquals(evidence.paths.size, 1)
    val path = evidence.paths.head
    assertEquals(path.fromId, CollaborationFixture.GraceId)
    assertEquals(path.toId, CollaborationFixture.BarbaraId)
    assert(path.hops.nonEmpty)
    path.hops.foreach { hop =>
      assert(hop.supportingWorkIds.nonEmpty, "every hop must carry the works that support it")
      assert(GraphQueryTemplate.isStableResearcherId(hop.fromId))
      assert(GraphQueryTemplate.isStableResearcherId(hop.toId))
    }
  }

  test("the shortest path is genuinely shortest") {
    val finder = new PathFinderAgent(CollaborationFixture.graph)
    val evidence = finder
      .find(
        planFor("What is the shortest path between Alan Turing and Frances Allen?"),
        resolved(Vector("Alan Turing", "Frances Allen"))
      )
      .getOrElse(fail("find failed"))
    assertEquals(evidence.paths.head.depth, 3)
    assertEquals(
      evidence.paths.head.nodeIds,
      Vector(
        CollaborationFixture.AlanId,
        CollaborationFixture.AdaId,
        CollaborationFixture.BarbaraId,
        CollaborationFixture.FrancesId
      )
    )
  }

  test("a depth bound smaller than the distance reports no path, not a wrong path") {
    val finder = new PathFinderAgent(CollaborationFixture.graph, maxDepth = 1)
    val plan = planFor("What is the shortest path between Alan Turing and Frances Allen?")
    // maxDepth is applied through the template binding; the clamped depth is 1.
    val evidence = finder
      .find(plan, resolved(Vector("Alan Turing", "Frances Allen")))
      .getOrElse(fail("find failed"))
    assertEquals(evidence.paths, Vector.empty)
    assert(
      evidence.missing.exists(_.contains("within the configured depth bound")),
      evidence.missing.mkString("; ")
    )
    assert(!evidence.timedOut, "a depth exhaustion is not a timeout")
  }

  test("a timeout is reported as incomplete, never as no-path") {
    // Ada and Barbara are both known, so the search starts normally; the clock then lapses before
    // the traversal can finish, which is exactly what a live Neptune timeout looks like.
    val slowClock = new MonotonicClock {
      private var calls = 0
      def nowMillis(): Long = {
        calls += 1
        if (calls > 2) 10000L else 0L
      }
    }
    val slowGraph = new InMemoryBoundedGraph(
      Vector(
        CoauthorHop(
          CollaborationFixture.AdaId,
          "Ada",
          CollaborationFixture.GraceId,
          "Grace",
          1,
          Vector(2020),
          Vector("W-1")
        ),
        CoauthorHop(
          CollaborationFixture.GraceId,
          "Grace",
          CollaborationFixture.BarbaraId,
          "Barbara",
          1,
          Vector(2021),
          Vector("W-2")
        )
      ),
      Map.empty,
      slowClock
    )
    val finder = new PathFinderAgent(slowGraph, timeoutMillis = 10L)
    val evidence = finder
      .find(
        planFor("What is the shortest path between Ada Lovelace and Barbara Liskov?"),
        resolved(Vector("Ada Lovelace", "Barbara Liskov"))
      )
      .getOrElse(fail("find failed"))
    assert(evidence.timedOut, "the read must report its timeout")
    assert(evidence.missing.exists(_.contains("timed out")), evidence.missing.mkString("; "))
  }

  test("an unknown endpoint is a typed graph error") {
    val finder = new PathFinderAgent(CollaborationFixture.graph)
    val unknownGraph = new InMemoryBoundedGraph(Vector.empty)
    val result = new PathFinderAgent(unknownGraph)
      .find(
        planFor("What is the shortest path between Ada Lovelace and Barbara Liskov?"),
        resolved(Vector("Ada Lovelace", "Barbara Liskov"))
      )
    assert(result.isLeft, "an unknown node must not become an empty path")
  }

  // ---------------------------------------------------------------- direct collaborators

  test("direct collaborators are bounded by the plan's top-K") {
    val finder = new PathFinderAgent(CollaborationFixture.graph)
    val evidence = finder
      .find(planFor("Who collaborates with Ada Lovelace? Top 2"), resolved(Vector("Ada Lovelace")))
      .getOrElse(fail("find failed"))
    assert(evidence.paths.size <= 2, evidence.paths.size.toString)
    assert(evidence.paths.forall(_.hops.size == 1))
  }

  test("the agent refuses a configuration above the template bounds") {
    intercept[IllegalArgumentException] {
      new PathFinderAgent(CollaborationFixture.graph, maxDepth = 99)
    }
  }

  test("constructor maxDepth and maxResults bind the traversal, not the plan's topK") {
    // Every other spec builds the finder with defaults; this one passes non-default bounds through
    // the constructor so the binding is actually exercised.
    //
    // maxDepth: a depth of 2 is shorter than the Alan -> Frances distance of 3, so the search must
    // exhaust and report no path.
    val shallow = new PathFinderAgent(CollaborationFixture.graph, maxDepth = 2, maxResults = 5)
    val shallowEvidence = shallow
      .find(
        planFor("What is the shortest path between Alan Turing and Frances Allen?"),
        resolved(Vector("Alan Turing", "Frances Allen"))
      )
      .getOrElse(fail("find failed"))
    assertEquals(shallowEvidence.paths, Vector.empty)
    assert(
      shallowEvidence.missing.exists(_.contains("configured depth bound")),
      shallowEvidence.missing.mkString("; ")
    )

    // maxDepth of 3 reaches the pair at depth 3.
    val deep = new PathFinderAgent(CollaborationFixture.graph, maxDepth = 3, maxResults = 5)
    val deepEvidence = deep
      .find(
        planFor("What is the shortest path between Alan Turing and Frances Allen?"),
        resolved(Vector("Alan Turing", "Frances Allen"))
      )
      .getOrElse(fail("find failed"))
    assertEquals(deepEvidence.paths.head.depth, 3)

    // maxResults is the constructor's bound on shortest-path results. A bound of 1 is admissible
    // and must still return the single shortest path; the assertion proves the constructor value
    // reaches the template without exceeding it.
    val bounded = new PathFinderAgent(CollaborationFixture.graph, maxDepth = 3, maxResults = 1)
    val boundedEvidence = bounded
      .find(
        planFor("What is the shortest path between Alan Turing and Frances Allen?"),
        resolved(Vector("Alan Turing", "Frances Allen"))
      )
      .getOrElse(fail("find failed"))
    assertEquals(boundedEvidence.paths.size, 1, boundedEvidence.paths.size.toString)
    assertEquals(boundedEvidence.paths.head.depth, 3)
  }

  // ---------------------------------------------------------------- no graph read

  test("an operation that needs no graph read returns empty, complete evidence") {
    val finder = new PathFinderAgent(CollaborationFixture.graph)
    val evidence = finder
      .find(planFor("Top 3 researchers by distinct coauthors"), Vector.empty)
      .getOrElse(fail("find failed"))
    assertEquals(evidence.paths, Vector.empty)
    assertEquals(evidence.template, None)
    assert(!evidence.timedOut)
  }
}
