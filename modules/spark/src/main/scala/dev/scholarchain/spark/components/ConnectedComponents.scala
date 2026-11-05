package dev.scholarchain.spark.components

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.metrics.IdentityScope
import dev.scholarchain.spark.model.GraphWindow

/** The connected-component assignment of **one** identity scope, with its own counters.
  *
  * A scope is computed from its own node population and its own edge set by
  * [[ConnectedComponentsBuilder]]; it is never derived from the other scope's result. That is what
  * makes the two scopes genuinely independent: the resolved-only assignment could not be a
  * filter-and-renumber of the including-provisional assignment, because the two propagate labels
  * over different edge sets.
  *
  * @param scope
  *   `resolved-only` or `including-provisional` ([[IdentityScope]])
  * @param membership
  *   one row per node of the scope, range-partitioned by `researcherId` into the configured number
  *   of partitions and sorted by `researcherId` inside each partition, so the partitions
  *   concatenate into one globally ordered stream and a bounded `take(n)` is the smallest `n` rows
  *   in that order. A node with no in-scope edge is present as a singleton, never dropped
  * @param components
  *   one row per component, range-partitioned and sorted by `componentId` the same way
  * @param counters
  *   the measured counters and the identities they satisfy
  * @param largestComponentId
  *   the id of the largest component, `None` when the scope has no nodes. Ties are broken by the
  *   smallest component id, so the value is deterministic
  * @param largestComponentFraction
  *   the largest component's share of the scope's nodes, rounded half-up to six decimal places;
  *   `0.0` when the scope has no nodes
  */
final case class ScopeComponents(
    window: GraphWindow,
    scope: String,
    membership: DataFrame,
    components: DataFrame,
    counters: ComponentCounters,
    largestComponentId: Option[String],
    largestComponentFraction: Double
) {

  /** The window- and scope-qualified membership table name, for example
    * `component-membership_w2000-2026_resolved-only`.
    */
  def membershipTableName: String =
    ScopeComponents.MembershipPrefix + "_" + window.label + "_" + scope

  /** The window- and scope-qualified component table name. */
  def componentsTableName: String =
    ScopeComponents.ComponentPrefix + "_" + window.label + "_" + scope
}

object ScopeComponents {

  /** The relation name used in the membership table name. */
  val MembershipPrefix: String = "component-membership"

  /** The relation name used in the component table name. */
  val ComponentPrefix: String = "connected-components"
}

/** The connected components of the coauthorship graph in **both** identity scopes.
  *
  * The two scopes are separate values, each with its own tables, counters and reporting. There is
  * deliberately no merged component table and no combined component count: a provisional node is a
  * disputed mention, so a component that contains one states connectivity through disputed
  * mentions, which is a different claim from connectivity between Phase 5 identity claims.
  *
  * @param window
  *   the inclusive window every row and the coverage block carry
  * @param resolvedOnly
  *   components over resolved nodes and `resolved` edges only
  * @param includingProvisional
  *   components over every node and every edge
  * @param coverage
  *   exactly one row: the recorded identity-coverage figures, the component counts measured in each
  *   scope, and the caveat text that must accompany any figure taken from these tables
  * @param checkpointDirectory
  *   the configured lineage-truncation directory, recorded so a report can state where the
  *   iterative build checkpointed
  */
final case class ConnectedComponents(
    window: GraphWindow,
    resolvedOnly: ScopeComponents,
    includingProvisional: ScopeComponents,
    coverage: DataFrame,
    checkpointDirectory: String
) {

  /** Both scopes in [[IdentityScope.values]] order, so a report iterates deterministically. */
  def scopes: Vector[ScopeComponents] = Vector(resolvedOnly, includingProvisional)

  /** The scope-qualified component table name. */
  def componentsTableName(scope: String): String = this.scope(scope).componentsTableName

  /** The scope-qualified membership table name. */
  def membershipTableName(scope: String): String = this.scope(scope).membershipTableName

  /** One scope by name.
    *
    * @throws IllegalArgumentException
    *   when the name is not a member of [[IdentityScope.values]], because guessing which scope was
    *   meant would silently mix two claims
    */
  def scope(name: String): ScopeComponents =
    scopes.find(entry => entry.scope == name) match {
      case Some(entry) => entry
      case None =>
        throw new IllegalArgumentException(
          "unknown identity scope '" + name + "'; expected one of " +
            IdentityScope.values.mkString(", ")
        )
    }

  /** The one-row coverage table name, for example `connected-components-coverage_w2000-2026`. */
  def coverageTableName: String =
    ConnectedComponents.CoveragePrefix + "_" + window.label

  /** Both scopes' counters in one name-ordered vector, scope-prefixed, for a byte-stable manifest.
    */
  def counterLines: Vector[(String, Long)] =
    scopes
      .flatMap(entry => entry.counters.asMap.map(pair => (entry.scope + ":" + pair._1) -> pair._2))
      .sortBy(entry => entry._1)

  /** Both scopes' counters as sorted `name=value` pairs, for evidence files. */
  def renderCounters: String =
    counterLines.map(entry => entry._1 + "=" + entry._2.toString).mkString(" ")
}

object ConnectedComponents {

  /** The relation name used in the coverage table name. */
  val CoveragePrefix: String = "connected-components-coverage"
}
