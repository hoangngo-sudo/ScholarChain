package dev.scholarchain.spark.model

import dev.scholarchain.core.ids.StableId

/** A researcher node, resolved or provisional.
  *
  * A `resolved` node exists because a Phase 5 `identity-cluster` record with `conflicted = false`
  * claimed its members. Its `identityId` and `clusterId` are carried from that record and are never
  * re-derived here; `memberMentionIds` is the cluster's `memberIds`, sorted, so the node documents
  * exactly which author observations the Phase 5 decision claimed are one person.
  *
  * A `provisional` node exists because a Phase 5 `identity-cluster` record with `conflicted = true`
  * names the mention and claims nothing else (human decision D1(b)). It represents **one** member
  * mention, its `identityId` is derived from that mention by [[Researcher.provisionalIdFor]], and
  * it asserts only that the mention exists and that its identity is disputed. It is therefore never
  * merged with another node, never shares an identity id with another node, and must never be
  * reported as a distinct real-world researcher. Equal-do-not-merge still holds: the members of a
  * conflicted cluster remain separate nodes.
  *
  * @param identityId
  *   the Phase 5 canonical identity id for a resolved node; the derived provisional id otherwise
  * @param identityStatus
  *   [[IdentityStatus.Resolved]] or [[IdentityStatus.Provisional]]; never blank, never null
  * @param clusterId
  *   the Phase 5 cluster record the row was read from — for a provisional node this records which
  *   conflicted cluster named the mention, and is **not** an identity claim
  * @param memberCount
  *   the number of member mentions, equal to `memberMentionIds.size` (1 for a provisional node)
  * @param memberMentionIds
  *   the member author-mention ids, sorted; exactly one for a provisional node
  * @param clusterPolicyVersion
  *   the Phase 5 policy version that produced the cluster
  * @param window
  *   the graph window this row belongs to
  * @param displayName
  *   a **derived** display name for the node, or `None` when no name is derivable. It is never
  *   invented: [[dev.scholarchain.spark.graph.CanonicalTablesBuilder]] takes the most frequent
  *   normalised name across the node's author mentions and, on a tie, the lexicographically
  *   smallest normalised name. A `None` means "no name derivable from mentions"; downstream must
  *   render an omission, never a placeholder such as the identity id or `"unknown"`.
  */
final case class Researcher(
    identityId: String,
    identityStatus: String,
    clusterId: String,
    memberCount: Int,
    memberMentionIds: Seq[String],
    clusterPolicyVersion: String,
    window: GraphWindow,
    displayName: Option[String]
)

object Researcher {

  /** The stable-id kind of a provisional node id.
    *
    * It is deliberately not `researcher`: the stable-id payload always begins with the kind, so a
    * derived provisional id can never collide with a Phase 5 identity id, whatever the mention id
    * happens to be.
    */
  val ProvisionalIdKind: String = "provisional-researcher"

  /** The deterministic provisional node id for one member mention.
    *
    * The derivation is exactly `StableId.of("provisional-researcher", Vector(mentionId))`: the only
    * input is the author mention the node represents. It therefore invents no identity claim,
    * cannot depend on cluster or partition order, and gives the same id to two rows derived from
    * the same mention — which is what lets the builder collapse a mention named by several
    * conflicted clusters into one node and lets the validator detect a duplicate.
    */
  def provisionalIdFor(mentionId: String): String =
    StableId.of(ProvisionalIdKind, Vector(mentionId))

  /** The provisional node that represents one member mention of a conflicted cluster.
    *
    * @param mentionId
    *   the member mention the node stands for; the node id is derived from it
    * @param clusterId
    *   the conflicted cluster that named the mention, recorded for provenance only
    * @param clusterPolicyVersion
    *   the policy version that produced that cluster
    * @param window
    *   the graph window this row belongs to
    * @param displayName
    *   the derived display name of the single mention the node represents, or `None` when that
    *   mention carries no usable name. It is the mention's own name, not an identity claim.
    */
  def provisional(
      mentionId: String,
      clusterId: String,
      clusterPolicyVersion: String,
      window: GraphWindow,
      displayName: Option[String] = None
  ): Researcher =
    Researcher(
      identityId = provisionalIdFor(mentionId),
      identityStatus = IdentityStatus.Provisional,
      clusterId = clusterId,
      memberCount = 1,
      memberMentionIds = Seq(mentionId),
      clusterPolicyVersion = clusterPolicyVersion,
      window = window,
      displayName = displayName
    )
}
