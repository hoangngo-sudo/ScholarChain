package dev.scholarchain.spark.io

import dev.scholarchain.spark.model.ProvenanceRef

/** One Phase 5 `identity-cluster` record: the only permitted source of person identity.
  *
  * A cluster with `conflicted = false` claims that every member mention is the same person, and its
  * `identityId` becomes that person's canonical id. A cluster with `conflicted = true` claims
  * nothing: it carries no `identityId`, its members stay distinct, and Phase 6 counts the decision
  * as `conflicted-cluster-no-claim`.
  */
final case class Phase5IdentityCluster(
    clusterId: String,
    identityId: Option[String],
    memberIds: Seq[String],
    conflicted: Boolean,
    conflictingPairs: Seq[String],
    policyVersion: String,
    provenance: ProvenanceRef
) {

  /** True when this cluster is allowed to create a researcher node. */
  def claimsIdentity: Boolean = !conflicted && identityId.isDefined
}

/** One Phase 5 `decided-pairs` record.
  *
  * The record is decoded so a report can state the Phase 5 outcome distribution (band, decision,
  * reason codes) without re-reading or re-scoring anything. Nothing here is re-scored,
  * re-thresholded or treated as ground truth: M2 forbids using the Phase 5 evaluation as a gold
  * set, and this record carries no evaluation label.
  *
  * @param band
  *   the Phase 5 scoring band as emitted (`accepted`, `rejected`, `unresolved`); this is NOT the
  *   decision and the two must never be conflated
  * @param path
  *   the decision rule path Phase 5 recorded, absent for the floor rule
  * @param decision
  *   the decided outcome code, one of `ACCEPTED`, `REJECTED`, `UNRESOLVED`, `CONFLICT`
  */
final case class Phase5DecidedPair(
    pairKey: String,
    entityKind: String,
    blockKeys: Seq[String],
    featureNames: Seq[String],
    score: Double,
    usedWeight: Double,
    band: String,
    path: Option[String],
    commonNameGuardActive: Boolean,
    sourceId: String,
    targetId: String,
    decision: String,
    confidence: Double,
    reasonCodes: Seq[String],
    rulesFired: Seq[String],
    decisionPolicyVersion: String,
    decisionRunId: String
)

/** Strict, closed decoders for the Phase 5 artefacts Phase 6 consumes. */
object Phase5Decoders {

  private val ClusterFields: Vector[String] = Vector(
    "clusterId",
    "identityId",
    "memberIds",
    "conflicted",
    "conflictingPairs",
    "policyVersion",
    "schemaVersion",
    "provenance"
  )

  private val DecidedPairFields: Vector[String] = Vector(
    "wireVersion",
    "pairKey",
    "entityKind",
    "blockKeys",
    "memberA",
    "memberB",
    "features",
    "score",
    "usedWeight",
    "band",
    "path",
    "commonNameGuardActive",
    "decision"
  )

  private val MemberFields: Vector[String] = Vector(
    "memberId",
    "displayName",
    "normalizedName",
    "initials",
    "orcid",
    "openalexAuthorId",
    "dblpAuthorId",
    "workTitle",
    "year",
    "venue",
    "coauthorContext",
    "affiliation",
    "sourceRecordId"
  )

  private val FeatureFields: Vector[String] = Vector("name", "value", "available")

  private val DecisionFields: Vector[String] = Vector(
    "sourceId",
    "targetId",
    "features",
    "decision",
    "confidence",
    "reasonCodes",
    "policyVersion",
    "runId",
    "rulesFired",
    "modelVersion",
    "decidedAtUtc",
    "schemaVersion",
    "provenance"
  )

  /** Decode one `identity-cluster` line and enforce the cluster's own contract. */
  def identityCluster(line: String, path: String): Either[String, Phase5IdentityCluster] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, ClusterFields, path)
      clusterId <- JsonFields.requiredId(fields, "clusterId", path)
      identityId <- JsonFields.optionalString(fields, "identityId", path)
      memberIds <- JsonFields.stringArray(fields, "memberIds", path)
      conflicted <- JsonFields.requiredBoolean(fields, "conflicted", path)
      conflictingPairs <- JsonFields.stringArray(fields, "conflictingPairs", path)
      policyVersion <- JsonFields.requiredString(fields, "policyVersion", path)
      _ <- JsonFields.schemaVersion(fields, path)
      provenance <- JsonFields.provenance(fields, path)
      _ <- clusterContract(clusterId, identityId, conflicted, path)
    } yield Phase5IdentityCluster(
      clusterId = clusterId,
      identityId = identityId,
      memberIds = memberIds,
      conflicted = conflicted,
      conflictingPairs = conflictingPairs,
      policyVersion = policyVersion,
      provenance = provenance
    )

  private def clusterContract(
      clusterId: String,
      identityId: Option[String],
      conflicted: Boolean,
      path: String
  ): Either[String, Unit] =
    if (!conflicted && identityId.isEmpty) {
      Left(path + ": cluster " + clusterId + " is not conflicted but carries no identityId")
    } else if (conflicted && identityId.isDefined) {
      Left(path + ": conflicted cluster " + clusterId + " must carry no identityId")
    } else Right(())

  /** Decode one `decided-pairs` line. */
  def decidedPair(line: String, path: String): Either[String, Phase5DecidedPair] =
    for {
      fields <- JsonFields.fieldsOf(line, path)
      _ <- JsonFields.close(fields, DecidedPairFields, path)
      _ <- JsonFields.wireVersion(fields, path)
      pairKey <- JsonFields.requiredString(fields, "pairKey", path)
      entityKind <- JsonFields.requiredString(fields, "entityKind", path)
      _ <- entityKindOf(entityKind, path)
      blockKeys <- JsonFields.stringArray(fields, "blockKeys", path)
      memberA <- JsonFields.nestedObject(fields, "memberA", MemberFields, path)
      memberB <- JsonFields.nestedObject(fields, "memberB", MemberFields, path)
      featureNames <- JsonFields.objectNames(fields, "features", FeatureFields, path)
      score <- JsonFields.requiredDouble(fields, "score", path)
      usedWeight <- JsonFields.requiredDouble(fields, "usedWeight", path)
      band <- JsonFields.requiredString(fields, "band", path)
      decisionPath <- JsonFields.optionalString(fields, "path", path)
      guardActive <- JsonFields.requiredBoolean(fields, "commonNameGuardActive", path)
      decision <- JsonFields.nestedObject(fields, "decision", DecisionFields, path)
      decisionSourceId <- JsonFields.requiredId(decision, "sourceId", path)
      decisionTargetId <- JsonFields.requiredId(decision, "targetId", path)
      _ <- JsonFields.requiredId(memberA, "memberId", path)
      _ <- JsonFields.requiredId(memberB, "memberId", path)
      decisionCode <- JsonFields.requiredString(decision, "decision", path)
      confidence <- JsonFields.requiredDouble(decision, "confidence", path)
      reasonCodes <- JsonFields.stringArray(decision, "reasonCodes", path)
      rulesFired <- JsonFields.stringArray(decision, "rulesFired", path)
      decisionPolicyVersion <- JsonFields.requiredString(decision, "policyVersion", path)
      decisionRunId <- JsonFields.requiredString(decision, "runId", path)
      _ <- JsonFields.schemaVersion(decision, path)
    } yield Phase5DecidedPair(
      pairKey = pairKey,
      entityKind = entityKind,
      blockKeys = blockKeys,
      featureNames = featureNames,
      score = score,
      usedWeight = usedWeight,
      band = band,
      path = decisionPath,
      commonNameGuardActive = guardActive,
      sourceId = decisionSourceId,
      targetId = decisionTargetId,
      decision = decisionCode,
      confidence = confidence,
      reasonCodes = reasonCodes,
      rulesFired = rulesFired,
      decisionPolicyVersion = decisionPolicyVersion,
      decisionRunId = decisionRunId
    )

  private def entityKindOf(entityKind: String, path: String): Either[String, Unit] =
    if (entityKind == "author" || entityKind == "work") Right(())
    else Left(JsonFields.at(path, "entityKind") + ": unknown entity kind '" + entityKind + "'")
}
