package dev.scholarchain.entityresolution.cluster

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.entityresolution.policy.EngineDecision
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.RunContext

/** One connected component of accepted identity decisions.
  *
  * A cluster is a *candidate* identity, not a person. `identityId` is minted only when the
  * component is internally consistent; a component that contains a rejected or conflicting pair is
  * emitted with `identityId = None` and `conflicted = true`, so no downstream consumer can mistake
  * the group for a resolved researcher. The members are always recorded: the contradiction is
  * evidence, and hiding it would be worse than failing to resolve.
  *
  * @param clusterId
  *   content address of the member set and policy, always present
  * @param identityId
  *   the minted identity, or `None` when the cluster is conflicted
  * @param memberIds
  *   the distinct member ids, sorted ascending
  * @param conflicted
  *   true when two members of the cluster carry a REJECTED or CONFLICT decision between them
  * @param conflictingPairs
  *   the offending pairs, sorted, each rendered `lowerId|higherId`
  * @param policyVersion
  *   the policy that produced the decisions
  * @param schemaVersion
  *   the record schema version
  * @param provenance
  *   the ScholarChain provenance of the derivation
  */
final case class IdentityCluster(
    clusterId: String,
    identityId: Option[String],
    memberIds: Vector[String],
    conflicted: Boolean,
    conflictingPairs: Vector[String],
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

/** Union-find clustering over ACCEPTED identity decisions, with a contradiction guard.
  *
  * Transitivity is the reason clustering cannot be a simple group-by: `A = B` and `B = C` must
  * imply `A = C`, and the union-find structure is what makes that true in one pass. The guard is
  * the reason clustering cannot be naive: if the decision set also says `A != C`, the component is
  * not a person, and the clusterer must say so instead of silently merging three observations into
  * one researcher.
  *
  * The implementation reads no clock, no random source and no mutable global; every id is derived
  * from content, and the output order is the ascending order of each cluster's smallest member.
  */
object IdentityClusterer {

  /** Build the clusters of `decisions`. */
  def cluster(
      decisions: Vector[EngineDecision],
      policy: MatchPolicy,
      context: RunContext
  ): Vector[IdentityCluster] = {
    val source = if (decisions == null) Vector.empty[EngineDecision] else decisions
    val nodes = distinctMembers(source)
    val positions = nodes.zipWithIndex.toMap
    val parent = new Array[Int](nodes.length)
    var initialise = 0
    while (initialise < parent.length) {
      parent(initialise) = initialise
      initialise = initialise + 1
    }
    var accepted = 0
    while (accepted < source.length) {
      val decision = source(accepted)
      if (decision != null && isAccepted(decision)) {
        val left = positions.getOrElse(decision.decision.sourceId, -1)
        val right = positions.getOrElse(decision.decision.targetId, -1)
        if (left >= 0 && right >= 0) {
          union(parent, left, right)
        }
      }
      accepted = accepted + 1
    }
    val contradictions = contradictoryPairs(source)
    val groups = scala.collection.mutable.LinkedHashMap.empty[Int, Vector[String]]
    var index = 0
    while (index < nodes.length) {
      val root = find(parent, index)
      val existing = groups.getOrElse(root, Vector.empty[String])
      groups.update(root, existing :+ nodes(index))
      index = index + 1
    }
    groups.values.toVector
      .filter(members => members.length >= 2)
      .map { members =>
        build(members.distinct.sorted, contradictions, policy, context)
      }
      .sortWith { (left, right) =>
        val leftHead = if (left.memberIds.isEmpty) "" else left.memberIds.head
        val rightHead = if (right.memberIds.isEmpty) "" else right.memberIds.head
        leftHead.compareTo(rightHead) < 0
      }
  }

  private def isAccepted(decision: EngineDecision): Boolean =
    decision.decision != null && decision.decision.decision == MatchOutcome.Accepted

  private def distinctMembers(decisions: Vector[EngineDecision]): Vector[String] = {
    val seen = scala.collection.mutable.HashSet.empty[String]
    val out = Vector.newBuilder[String]
    var index = 0
    while (index < decisions.length) {
      val decision = decisions(index)
      if (decision != null && decision.decision != null) {
        addOnce(seen, out, decision.decision.sourceId)
        addOnce(seen, out, decision.decision.targetId)
      }
      index = index + 1
    }
    out.result().sorted
  }

  private def addOnce(
      seen: scala.collection.mutable.HashSet[String],
      out: scala.collection.mutable.Builder[String, Vector[String]],
      value: String
  ): Unit =
    if (value != null && value.nonEmpty && !seen.contains(value)) {
      discard(seen.add(value))
      discard(out += value)
    }

  /** Evaluate `value` for its side effect and drop the result.
    *
    * Scala 2.12 rejects a second `val _ = ...` in one block, and this module is cross-built.
    */
  private def discard(value: Any): Unit = ()

  private def contradictoryPairs(
      decisions: Vector[EngineDecision]
  ): scala.collection.mutable.HashSet[String] = {
    val out = scala.collection.mutable.HashSet.empty[String]
    var index = 0
    while (index < decisions.length) {
      val decision = decisions(index)
      if (decision != null && decision.decision != null) {
        val outcome = decision.decision.decision
        if (outcome == MatchOutcome.Rejected || outcome == MatchOutcome.Conflict) {
          val _ = out.add(pairKey(decision.decision.sourceId, decision.decision.targetId))
        }
      }
      index = index + 1
    }
    out
  }

  private def build(
      members: Vector[String],
      contradictions: scala.collection.mutable.HashSet[String],
      policy: MatchPolicy,
      context: RunContext
  ): IdentityCluster = {
    val offending = Vector.newBuilder[String]
    var left = 0
    while (left < members.length) {
      var right = left + 1
      while (right < members.length) {
        val key = pairKey(members(left), members(right))
        if (contradictions.contains(key)) {
          val _ = offending += key
        }
        right = right + 1
      }
      left = left + 1
    }
    val conflicts = offending.result().sorted
    val conflicted = conflicts.nonEmpty
    val policyVersion = if (policy == null) "" else policy.policyVersion
    val clusterId = StableId.of("identity-cluster", policyVersion +: members)
    val identityId =
      if (conflicted) None
      else Some(StableId.of("identity", policyVersion +: members))
    IdentityCluster(
      clusterId = clusterId,
      identityId = identityId,
      memberIds = members,
      conflicted = conflicted,
      conflictingPairs = conflicts,
      policyVersion = policyVersion,
      schemaVersion = SchemaVersion.Current,
      provenance = provenanceOf(clusterId, context)
    )
  }

  private def provenanceOf(clusterId: String, context: RunContext): Provenance =
    Provenance(
      sourceName = SourceType.ScholarChain.code,
      sourceRecordId = clusterId,
      snapshotId = if (context == null) "" else context.snapshotId,
      snapshotDate = if (context == null) "" else context.snapshotDate,
      pipelineRunId = if (context == null) "" else context.pipelineRunId,
      retrievedAtUtc = if (context == null) null else context.decidedAtUtc,
      transformVersion = if (context == null) "" else context.transformVersion,
      checksum = None
    )

  private def pairKey(left: String, right: String): String =
    if (left == null) {
      if (right == null) "|" else "|" + right
    } else if (right == null) {
      left + "|"
    } else if (left.compareTo(right) <= 0) {
      left + "|" + right
    } else {
      right + "|" + left
    }

  private def find(parent: Array[Int], start: Int): Int = {
    var node = start
    while (parent(node) != node) {
      parent(node) = parent(parent(node))
      node = parent(node)
    }
    node
  }

  private def union(parent: Array[Int], left: Int, right: Int): Unit = {
    val leftRoot = find(parent, left)
    val rightRoot = find(parent, right)
    if (leftRoot != rightRoot) {
      if (leftRoot < rightRoot) parent(rightRoot) = leftRoot
      else parent(leftRoot) = rightRoot
    }
  }
}
