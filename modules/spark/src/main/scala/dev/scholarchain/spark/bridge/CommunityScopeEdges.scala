package dev.scholarchain.spark.bridge

import org.apache.spark.sql.DataFrame

import dev.scholarchain.spark.community.LabelPropagation
import dev.scholarchain.spark.graph.CoauthorshipGraph

/** The scope's own edge set, filtered by exactly the predicate S6 used.
  *
  * The bridge layer must score a node against the same neighbours that determined its community. If
  * it used a wider edge set, a resolved-only node could be pulled toward a provisional neighbour
  * that S6 excluded, and the coefficient would then describe a graph the partition was never
  * computed on.
  *
  * The predicate is therefore **delegated** to
  * [[dev.scholarchain.spark.community.LabelPropagation.inScopeEdgeFilter]] rather than restated
  * here. A second copy of the rule is a second thing to keep in step, and the two would eventually
  * disagree silently; delegating means the community layer and the bridge layer agree by
  * construction.
  *
  * Public because it is the definition of "the scope's edges", and a test that checks `k_ic`
  * against a node's degree must reconstruct counts over the same population.
  */
object CommunityScopeEdges {

  /** The in-scope edges of one identity scope.
    *
    * @throws IllegalArgumentException
    *   when `scope` is not a member of [[dev.scholarchain.spark.metrics.IdentityScope.values]],
    *   raised by the delegated filter
    */
  def of(graph: CoauthorshipGraph, scope: String): DataFrame =
    graph.edges.filter(LabelPropagation.inScopeEdgeFilter(scope))
}
