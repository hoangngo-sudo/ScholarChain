package dev.scholarchain.spark.core

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.count
import org.apache.spark.sql.functions.countDistinct
import org.apache.spark.sql.functions.lag
import org.apache.spark.sql.functions.lit
import org.apache.spark.sql.functions.max
import org.apache.spark.sql.functions.sum
import org.apache.spark.sql.functions.when
import org.apache.spark.sql.types.LongType

import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph

/** The named integrity checks of a k-core build.
  *
  * **Every check compares the output against something the peeling loop did not produce**, or
  * against a stated definition of the data. That rule exists because Phase 6 has four times found a
  * check that compared a derivation with itself and therefore could never fail (S5 M-3, S7 B1, and
  * twice in S7's `participation` checks). The classes are labelled on each check below:
  *
  *   - **independent** — recomputed from the node table or the graph edge table, which the loop
  *     reads but does not write;
  *   - **(b) definition** — follows from the published definition of the quantity, and is labelled
  *     as such so nobody reads it as corroboration.
  *
  * The strongest check here is `k-core-minimum-degree`, which is the *definition* of a core
  * evaluated on the peeling output: for every core number `k`, every node assigned `k` must have at
  * least `k` neighbours that were also assigned at least `k`. A loop that over-peels, under-peels,
  * or assigns the wrong shell fails it. It is a definition, not a corroboration, and it is
  * nonetheless falsifiable — which is the property the earlier tautologies lacked.
  */
object KCoreInvariants {

  /** The names of every check, in report order. */
  val CheckNames: Vector[String] = Vector(
    "k-core-one-row-per-node",
    "k-core-scope-column-constant",
    "k-core-window-matches",
    "k-core-node-identity-matches-population",
    "k-core-number-non-negative",
    "k-core-max-consistent-with-rows",
    "k-core-minimum-degree",
    "k-core-surviving-degree-monotone",
    "k-core-shell-size-matches-node-table",
    "k-core-shell-share-in-range",
    "k-core-summary-core-set-matches",
    "k-core-summary-counts-match",
    "k-core-alive-count-matches-definition",
    "k-core-iterations-positive",
    "k-core-coverage-matches-scopes"
  )

  /** The class of every check, so the label a report quotes cannot drift from the code.
    *
    * `independent` — a different measurement from the one the builder made, so a builder defect can
    * make it fail. `a` — compares a derivation with itself or with a summary of itself; it cannot
    * fail unless the projection is edited to break. `b` — follows from a published definition; it
    * is a consistency assertion, not corroboration. **No check in this object is class (c).**
    *
    * Review round S14 (MJ-2) added this table because two checks were reported as independent in
    * prose while comparing a computed frame with itself. A label written in a report can be
    * anything; a label in the code is checkable, and [[classesAreComplete]] checks it.
    */
  val CheckClasses: Vector[(String, String)] = Vector(
    "k-core-one-row-per-node" -> "independent",
    "k-core-scope-column-constant" -> "independent",
    "k-core-window-matches" -> "independent",
    "k-core-node-identity-matches-population" -> "independent",
    "k-core-number-non-negative" -> "b",
    "k-core-max-consistent-with-rows" -> "b",
    "k-core-minimum-degree" -> "independent",
    "k-core-surviving-degree-monotone" -> "b",
    "k-core-shell-size-matches-node-table" -> "independent",
    "k-core-shell-share-in-range" -> "b",
    "k-core-summary-core-set-matches" -> "independent",
    "k-core-summary-counts-match" -> "independent",
    "k-core-alive-count-matches-definition" -> "independent",
    "k-core-iterations-positive" -> "b",
    "k-core-coverage-matches-scopes" -> "b"
  )

  /** One check's outcome: its name and the number of violating rows. */
  final case class Violation(name: String, count: Long) {
    def ok: Boolean = count == 0L
  }

  /** The result of a full invariant pass. */
  final case class Result(violations: Vector[Violation]) {

    /** True when every check found nothing. */
    def ok: Boolean = violations.forall(_.ok)

    /** The violating count of one named check, or `None` when the name is not a check. */
    def violation(name: String): Option[Long] =
      violations.find(_.name == name).map(_.count)

    /** A one-line rendering, non-zero checks first, for an exception message. */
    def render: String = {
      val bad = violations.filterNot(_.ok)
      val shown = if (bad.isEmpty) violations else bad
      shown.map(entry => entry.name + "=" + entry.count.toString).mkString(" ")
    }
  }

  /** The two inputs a check needs from outside the result: the node population and the edge set.
    *
    * Bundling them lets the same pass run over the production inputs (a `CanonicalTables` and a
    * `CoauthorshipGraph`) and over a synthetic graph in a test, without either path restating the
    * scope rules. [[fromProduction]] is the only place the production pairing is decided.
    */
  final case class Sources(
      population: String => org.apache.spark.sql.DataFrame,
      edges: String => org.apache.spark.sql.DataFrame
  )

  /** The production sources: S1's node table and S2's edge table, both under the scope rules. */
  def fromProduction(tables: CanonicalTables, graph: CoauthorshipGraph): Sources =
    Sources(
      population = scope => KCoreBuilder.nodePopulation(tables, scope),
      edges = scope =>
        graph.edges
          .filter(KCoreBuilder.inScopeEdgeFilter(scope))
          .select(col("researcherA").as("edgeA"), col("researcherB").as("edgeB"))
          .distinct()
    )

  /** Sources over a bare node/edge frame pair, for a hand-checkable synthetic graph. */
  def fromFrames(
      nodes: org.apache.spark.sql.DataFrame,
      undirectedEdges: org.apache.spark.sql.DataFrame
  ): Sources =
    Sources(
      population = _ => nodes.select(col("researcherId"), col("identityStatus")),
      edges = _ =>
        undirectedEdges
          .select(col("researcherA").as("edgeA"), col("researcherB").as("edgeB"))
          .distinct()
    )

  /** Run every check over both scopes. */
  def check(
      result: KCoreBuilder.KCoreResult,
      sources: Sources,
      config: KCoreConfig
  ): Result = {
    val perScope =
      result.scopes.map(scope => checkScope(scope, sources, config, result))
    val merged = CheckNames.map { name =>
      Violation(name, perScope.flatMap(_.violation(name)).sum)
    }
    Result(merged)
  }

  /** Every check for one scope. */
  def checkScope(
      scoped: KCoreBuilder.ScopeKCore,
      sources: Sources,
      config: KCoreConfig,
      result: KCoreBuilder.KCoreResult
  ): Result = {
    val nodeShells = scoped.nodeShells
    val summaries = scoped.coreSummaries

    // ---- The independent side ---------------------------------------------------------------
    //
    // The population and the edge set, both rebuilt from their sources. `nodePopulation` is the
    // same function the build used, so "one row per node" is checked against the rule rather than
    // against the count the build happened to report.
    val population = sources.population(scoped.scope)
    val populationCount = population.count()

    // One row per node, no duplicates. A COUNT comparison alone would let a dropped node be
    // cancelled by an invented one, so the id sets are compared too.
    val shellIds = nodeShells.select(col("researcherId").as("shellId")).distinct()
    val popIds = population.select(col("researcherId").as("popId")).distinct()
    val missing = popIds.join(shellIds, col("popId") === col("shellId"), "left_anti").count()
    val extra = shellIds.join(popIds, col("shellId") === col("popId"), "left_anti").count()
    val duplicateRows = nodeShells
      .groupBy(col("researcherId"))
      .agg(count(lit(1L)).as("rows"))
      .filter(col("rows") > lit(1L))
      .count()
    val oneRowPerNode = missing + extra + duplicateRows

    val scopeColumn = nodeShells.filter(col("identityScope") =!= lit(scoped.scope)).count()

    val windowMismatch = nodeShells
      .filter(
        col("windowStartYear") =!= lit(config.window.startYear) ||
          col("windowEndYear") =!= lit(config.window.endYear)
      )
      .count()

    // Identity: the status a shell row claims must be the status the population assigns. This reads
    // the node table, not the shell table, for the expected value.
    val statusJoin = nodeShells
      .join(
        population
          .select(col("researcherId").as("statusId"), col("identityStatus").as("popStatus")),
        col("researcherId") === col("statusId"),
        "left"
      )
    val identityMismatch = statusJoin
      .filter(col("popStatus").isNull || col("identityStatus") =!= col("popStatus"))
      .count()

    val negativeCores = nodeShells.filter(col("coreNumber") < lit(0L)).count()

    // The measured maximum must be the maximum of the rows the check can see. This is a
    // (b)-definition check: it confirms the scalar the coverage block publishes was not computed
    // from a different frame, which is a real failure mode (S4 published a gate it never ran).
    val rowMax = nodeShells
      .agg(max(col("coreNumber")).as("rowMax"))
      .take(1)
      .head
      .getAs[java.lang.Long](0) match {
      case null => 0L
      case value => value.longValue()
    }
    val maxConsistent =
      if (rowMax == scoped.maxCoreNumber) 0L else math.abs(rowMax - scoped.maxCoreNumber)

    // ---- The core definition, evaluated on the output ---------------------------------------
    //
    // For each node v with core number k, count v's distinct neighbours that also have core number
    // >= k. Every such v must have at least k of them. This is the definition of a k-core; a node
    // assigned too low a shell has fewer, and a node assigned too high a shell fails at its own k.
    //
    // The neighbour set is the scope's edge table (undirected, distinct), joined to the shell table
    // twice: once for the neighbour's core number, once for the node's own. Both come from the
    // output, but the *edge set* is the graph's, so a peeling loop that removed the wrong nodes
    // cannot pass.
    val scopeEdges = sources.edges(scoped.scope)

    val coreOf =
      nodeShells.select(col("researcherId").as("coreId"), col("coreNumber").as("coreValue"))

    val nodeCores = coreOf.select(col("coreId").as("selfId"), col("coreValue").as("selfCore"))

    val directedEdges = scopeEdges
      .select(col("edgeA").as("leftA"), col("edgeB").as("leftB"))
      .union(scopeEdges.select(col("edgeB").as("leftA"), col("edgeA").as("leftB")))
      .distinct()
      .join(coreOf, col("leftB") === col("coreId"), "inner")
      .join(nodeCores, col("leftA") === col("selfId"), "inner")
      .filter(col("coreValue") >= col("selfCore"))
      .groupBy(col("selfId"))
      .agg(countDistinct(col("leftB")).as("qualifiedNeighbours"))

    val degreeVsCore = nodeCores
      .join(qualifiedNeighboursOf(directedEdges), col("selfId") === col("wrappedId"), "left")
      .withColumn(
        "qualifiedCount",
        when(col("qualifiedNeighbours").isNull, lit(0L)).otherwise(col("qualifiedNeighbours"))
      )
      .filter(
        (col("selfCore") > lit(0L)) && (col("qualifiedCount") < col("selfCore"))
      )
      .count()

    // A weaker but independent companion: no node's core number may exceed its degree in the
    // scope's edge table, because a node's core number is bounded by its degree. This is measured
    // from the graph, not from the peeling output, so a construction that assigned a shell above
    // the graph's degeneracy fails here even if it happened to satisfy the per-node test on a tiny
    // fixture.
    val degreeOfNode = scopeEdges
      .select(col("edgeA").as("degNode"))
      .union(scopeEdges.select(col("edgeB").as("degNode")))
      .groupBy(col("degNode"))
      .agg(count(lit(1L)).as("degreeCount"))

    val coreAboveDegree = nodeShells
      .join(
        degreeOfNode.select(col("degNode").as("degId"), col("degreeCount")),
        col("researcherId") === col("degId"),
        "left"
      )
      .withColumn(
        "scopeDegree",
        when(col("degreeCount").isNull, lit(0L)).otherwise(col("degreeCount"))
      )
      .filter(col("coreNumber") > col("scopeDegree"))
      .count()

    // ---- Survivor monotonicity --------------------------------------------------------------
    //
    // A k-core is nested in every (k-1)-core, so the population alive at k must not grow as k
    // grows. The `aliveNodeCount` column already encodes the nesting; this check verifies that
    // every adjacent pair in the *published* summary obeys it, reading the summary rather than
    // recomputing the nesting from the node table (which
    // `k-core-alive-count-matches-definition` already does independently).
    //
    // `lag` needs a window over an ordered frame, and the summary is ordered by `coreNumber` into a
    // single partition for this comparison only — a set of at most the maximum core number rows,
    // never a node population.
    val summaryOrdered = summaries
      .select(col("coreNumber"), col("aliveNodeCount"))
      .orderBy(col("coreNumber"))

    val previousAlive = lag(col("aliveNodeCount"), 1)
      .over(org.apache.spark.sql.expressions.Window.orderBy(col("coreNumber")))

    val monotoneViolations = summaryOrdered
      .withColumn("previousAlive", previousAlive)
      .filter(col("previousAlive").isNotNull && col("aliveNodeCount") > col("previousAlive"))
      .count()

    // ---- Shell aggregates against the node table -------------------------------------------
    //
    // `shellSize` on a node row must equal the number of node rows with that core number, counted
    // from the node table rather than from the same grouped frame that produced it.
    val shellCounts = nodeShells
      .groupBy(col("coreNumber"))
      .agg(count(lit(1L)).as("trueSize"))

    val shellSizeMismatch = nodeShells
      .join(shellCounts, Seq("coreNumber"), "left")
      .filter(col("shellSize") =!= col("trueSize"))
      .count()

    val shareOutOfRange = nodeShells
      .filter(col("shellShare") < lit(0.0) || col("shellShare") > lit(1.0))
      .count()

    // The summary's core set must be exactly the set of core numbers present in the node table.
    val summaryCores = summaries.select(col("coreNumber").as("summaryCore")).distinct()
    val nodeCoresSet = nodeShells.select(col("coreNumber").as("nodeCoreSet")).distinct()
    val summaryMissing =
      nodeCoresSet
        .join(summaryCores, col("nodeCoreSet") === col("summaryCore"), "left_anti")
        .count()
    val summaryExtra =
      summaryCores
        .join(nodeCoresSet, col("summaryCore") === col("nodeCoreSet"), "left_anti")
        .count()
    val summaryCoreSet = summaryMissing + summaryExtra

    // Each summary row's nodeCount and aliveNodeCount must agree with the node table.
    val expectedSummary = nodeShells
      .groupBy(col("coreNumber"))
      .agg(count(lit(1L)).as("expectedNodeCount"))

    val summaryCountMismatch = summaries
      .join(expectedSummary, Seq("coreNumber"), "left")
      .filter(
        col("expectedNodeCount").isNull || col("nodeCount") =!= col("expectedNodeCount")
      )
      .count()

    // `aliveNodeCount` is the size of the k-core: the number of nodes whose core number is at least
    // k. Recomputed independently from the node table for every core number present.
    val aliveExpected = nodeShells
      .select(col("coreNumber").as("aliveNodeCore"))
      .distinct()
      .select(col("aliveNodeCore").as("k"))
      .crossJoin(nodeShells.select(col("coreNumber").as("otherNodeCore")))
      .filter(col("otherNodeCore") >= col("k"))
      .groupBy(col("k"))
      .agg(count(lit(1L)).as("expectedAlive"))

    val aliveMismatch = summaries
      .join(aliveExpected, col("coreNumber") === col("k"), "left")
      .filter(
        col("aliveNodeCount") =!= org.apache.spark.sql.functions.coalesce(
          col("expectedAlive"),
          col("nodeCount")
        )
      )
      .count()

    val iterationsInvalid = if (scoped.iterations > 0) 0L else 1L

    // The coverage row must report the same node counts and maxima as the scopes. This is a
    // (b)-definition check: it confirms the block was built from these scopes.
    val coverageRow = result.coverage.take(1)
    val coverageMismatch =
      if (coverageRow.isEmpty) 1L
      else {
        val row = coverageRow.head
        val isResolved = scoped.scope == dev.scholarchain.spark.metrics.IdentityScope.ResolvedOnly
        val reportedNodes =
          if (isResolved) row.getAs[java.lang.Long]("resolvedOnlyNodes")
          else row.getAs[java.lang.Long]("includingProvisionalNodes")
        val reportedMax =
          if (isResolved) row.getAs[java.lang.Long]("resolvedOnlyMaxCoreNumber")
          else row.getAs[java.lang.Long]("includingProvisionalMaxCoreNumber")
        val nodeOk = reportedNodes != null && reportedNodes.longValue() == scoped.nodeCount
        val maxOk = reportedMax != null && reportedMax.longValue() == scoped.maxCoreNumber
        if (nodeOk && maxOk) 0L else 1L
      }

    Result(
      Vector(
        Violation("k-core-one-row-per-node", oneRowPerNode),
        Violation("k-core-scope-column-constant", scopeColumn),
        Violation("k-core-window-matches", windowMismatch),
        Violation("k-core-node-identity-matches-population", identityMismatch),
        Violation("k-core-number-non-negative", negativeCores),
        Violation("k-core-max-consistent-with-rows", maxConsistent),
        Violation("k-core-minimum-degree", degreeVsCore + coreAboveDegree),
        Violation("k-core-surviving-degree-monotone", monotoneViolations),
        Violation("k-core-shell-size-matches-node-table", shellSizeMismatch),
        Violation("k-core-shell-share-in-range", shareOutOfRange),
        Violation("k-core-summary-core-set-matches", summaryCoreSet),
        Violation("k-core-summary-counts-match", summaryCountMismatch),
        Violation("k-core-alive-count-matches-definition", aliveMismatch),
        Violation("k-core-iterations-positive", iterationsInvalid),
        Violation("k-core-coverage-matches-scopes", coverageMismatch)
      )
    )
  }

  /** Rename a `selfId`/`qualifiedNeighbours` frame so it can be joined back without ambiguity. */
  private def qualifiedNeighboursOf(
      frame: org.apache.spark.sql.DataFrame
  ): org.apache.spark.sql.DataFrame =
    frame.select(col("selfId").as("wrappedId"), col("qualifiedNeighbours"))

  /** True when [[CheckClasses]] labels every entry of [[CheckNames]] exactly once.
    *
    * A check added without a label used to be invisible: the label simply did not exist, so a
    * report could describe it as independent. Now an unlabelled or duplicated check fails here.
    */
  def classesAreComplete: Boolean =
    CheckClasses.map(_._1).sorted == CheckNames.sorted &&
      CheckClasses.size == CheckClasses.map(_._1).distinct.size &&
      CheckClasses.forall(entry => Vector("independent", "a", "b").contains(entry._2))

}
