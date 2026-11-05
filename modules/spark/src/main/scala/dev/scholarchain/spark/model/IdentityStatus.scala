package dev.scholarchain.spark.model

/** The closed set of identity statuses a researcher node may carry.
  *
  * The distinction exists because of human decision **D1(b)** (`decisions.md`): identity rule 1 is
  * implemented rather than weakened, so a member of a `conflicted = true` Phase 5 cluster is
  * represented as a node, but that node says only "this mention exists and its identity is
  * disputed".
  *
  *   - [[Resolved]] — the node was created from a `conflicted = false` Phase 5 cluster. The Phase 5
  *     decision claimed that the members are one person, and the node's `identityId` is that
  *     claim's id, copied verbatim.
  *   - [[Provisional]] — the node represents exactly one member mention of a `conflicted = true`
  *     cluster. No sameness is claimed: not with the other members of its own cluster, not with any
  *     other node. The node id derives from the mention it represents (see
  *     [[Researcher.provisionalIdFor]]), so the node invents no identity claim.
  *
  * Neither value is a statement about a real person: `resolved` is a Phase 5 decision's claim and
  * `provisional` is the absence of one. A provisional node must never be reported as a distinct
  * real-world researcher, and no ranking or count may mix the two statuses silently (rule 1a).
  *
  * These are plain `val`s in an `object`, not a Scala 3 `enum`, because `sparkAnalytics` is Scala
  * 2.12.21 only.
  */
object IdentityStatus {

  /** Created from a `conflicted = false` Phase 5 cluster; the cluster's identity id is the node id.
    */
  val Resolved: String = "resolved"

  /** One member of a `conflicted = true` Phase 5 cluster; the node id derives from the mention. */
  val Provisional: String = "provisional"

  /** Every status, in a fixed order, so counters and reports are deterministic. */
  val values: Vector[String] = Vector(Resolved, Provisional)

  /** True when `value` is one of [[values]]; a caller that sees `false` reports, it never guesses.
    */
  def isDefined(value: String): Boolean = values.contains(value)

  /** True only for a provisional node. */
  def isProvisional(value: String): Boolean = value == Provisional
}
