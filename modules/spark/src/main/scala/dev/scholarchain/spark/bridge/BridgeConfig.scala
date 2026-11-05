package dev.scholarchain.spark.bridge

import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.model.GraphWindow

/** The configuration of one bridge-detection build.
  *
  * Every field is required, so no call site inherits a default: the window is configuration and
  * never a literal, and the partition count is an explicit number rather than whatever the session
  * or the machine happens to use.
  *
  * [[problems]] is evaluated **before any Spark job runs**, and [[requireValid]] fails loudly, so a
  * non-positive partition count or an out-of-range threshold can never produce a partially scored
  * table that a report then quotes.
  *
  * ## The stated limitation
  *
  * [[MeasureName]] is the participation coefficient of Guimerà and Amaral (2005):
  *
  * {{{
  *   P_i = 1 - Σ_c (k_ic / k_i)^2
  * }}}
  *
  * where `k_ic` is the number of `i`'s in-scope distinct neighbours in community `c` and `k_i` is
  * its in-scope degree. `P_i` is high when a node's collaborations are spread across communities
  * and low when they are concentrated in one.
  *
  * **This is an approximation of a "bridge" and is recorded as one.** The coefficient measures
  * diversity of community membership among a node's neighbours; it does not test whether removing
  * the node disconnects the graph. A structural bridge (an articulation point, or a cut edge) would
  * need a per-edge connectivity computation, which this order does not perform. The two can
  * disagree in both directions:
  *
  *   - a node may sit on a path between communities, so removing it disconnects the graph, while
  *     all its neighbours still lie in one community — low `P_i`, genuine bridge;
  *   - a node may have neighbours spread over several communities while alternative paths exist —
  *     high `P_i`, not a bridge.
  *
  * No figure here may be described as "a bridge" without that qualifier.
  *
  * @param window
  *   the inclusive year window; it must equal the window of the community result being scored
  * @param partitionCount
  *   the exact number of output partitions of every output table of each scope. It never changes
  *   the scores: the coefficient is computed from integer counts over a key set, so the result is
  *   independent of the shuffle width
  * @param highBridgeThreshold
  *   the `P_i` at or above which a node is counted as a *high-bridge* node in the participation
  *   table. It is a reporting threshold only — it never filters a row out of the bridge table, so a
  *   consumer always sees every node and every score; it must lie in `(0, 1]`
  * @param coverage
  *   the identity-coverage figures the run records, carried into the coverage block so a bridge
  *   figure is never quoted without the coverage it was measured under (identity rule 9, C1)
  */
final case class BridgeConfig(
    window: GraphWindow,
    partitionCount: Int,
    highBridgeThreshold: Double,
    coverage: IdentityCoverage
) {

  /** Configuration problems, empty when the configuration is usable. */
  def problems: Vector[String] = {
    val windowProblems = window.problems.toVector
    val partitions =
      if (partitionCount > 0) Vector.empty
      else
        Vector(
          "bridge partition count must be positive, found " + partitionCount.toString
        )
    val threshold =
      if (highBridgeThreshold > 0.0 && highBridgeThreshold <= 1.0) Vector.empty
      else
        Vector(
          "high bridge threshold must lie in (0, 1], found " + highBridgeThreshold.toString +
            "; a coefficient outside that range matches nothing or everything, which is not a" +
            " threshold"
        )
    windowProblems ++ partitions ++ threshold
  }

  /** True when [[problems]] is empty. */
  def isValid: Boolean = problems.isEmpty

  /** @throws IllegalArgumentException
    *   listing every problem when the configuration is not usable
    */
  def requireValid(): Unit =
    if (!isValid) {
      throw new IllegalArgumentException(
        "invalid bridge configuration: " + problems.mkString("; ")
      )
    }
}

object BridgeConfig {

  /** The policy this phase implements. Recorded on every row and in the coverage block. */
  val PolicyVersion: String = "phase-06-s7-bridge-participation-1"

  /** The measure's name, repeated into the coverage block so a consumer cannot read a score without
    * knowing which measure produced it.
    */
  val MeasureName: String = "participation-coefficient (Guimera-Amaral 2005)"

  /** The limitation statement carried into the coverage block. */
  val MeasureLimitation: String =
    "P_i = 1 - sum_c (k_ic/k_i)^2 measures the diversity of community membership among a node's " +
      "in-scope neighbours. It is NOT a structural bridge test: it does not compute whether " +
      "removing the node or an edge disconnects the graph, and a node may be an articulation " +
      "point with a low coefficient, or have a high coefficient without being one. No value in " +
      "this table may be reported as 'a bridge' without this qualifier."

  /** The fixture threshold. Half-way, so a fixture node either is or is not clearly a bridge. */
  val FixtureThreshold: Double = 0.5

  /** A degree-zero node's coefficient is undefined, not zero. Recorded as this counter. */
  val UndefinedDegreeZeroCounter: String = "bridge-undefined-degree-zero"
}
