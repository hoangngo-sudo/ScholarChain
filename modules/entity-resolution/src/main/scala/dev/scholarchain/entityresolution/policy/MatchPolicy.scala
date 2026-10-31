package dev.scholarchain.entityresolution.policy

import dev.scholarchain.entityresolution.features.FeatureNames

/** The kind of entity a match policy scores.
  *
  * Author identity and work identity are separate evidence domains: they use different features and
  * different weights, so a policy carries one weight table per kind instead of one global table.
  * The codes are stable wire values used by reports and by the review queue; renaming one is a
  * contract change, not a refactor.
  *
  * The type is a `sealed abstract class` with `case object` values rather than a Scala 3 `enum`
  * because `entityResolution` is cross-built for Scala 3.3.x and Scala 2.12.x and must satisfy the
  * source-compatibility law.
  */
sealed abstract class MatchEntityKind(val code: String)

object MatchEntityKind {

  /** Researcher (author) identity. */
  case object Author extends MatchEntityKind("author")

  /** Work (publication) identity. */
  case object Work extends MatchEntityKind("work")

  /** Every kind, in the fixed order used by reports. */
  val values: Vector[MatchEntityKind] = Vector(Author, Work)

  /** The kind with `code`, or `None` when the code is unknown or `null`. */
  def fromCode(code: String): Option[MatchEntityKind] =
    if (code == null) None else values.find(kind => kind.code == code)
}

/** A versioned, evidence-bearing matching policy.
  *
  * Every number the decision engine uses lives here, so no threshold is a literal at a call site. A
  * policy is immutable and `policyVersion` pins it: changing any weight or threshold requires a new
  * version string and a fresh gold-set evaluation, because the recorded precision and recall belong
  * to one exact policy, not to "the matcher".
  *
  * The type does not enforce its own invariants on construction, because a decoded or
  * hand-assembled policy must be inspectable before it is rejected. [[MatchPolicy.validate]] is the
  * gate; it returns a human-readable message instead of throwing.
  *
  * @param policyVersion
  *   stable version string, for example `er-policy-1`
  * @param authorWeights
  *   author feature name to weight; each weight is non-negative
  * @param workWeights
  *   work feature name to weight; each weight is non-negative
  * @param acceptThreshold
  *   a score at or above this value is ACCEPTED by the score path
  * @param rejectThreshold
  *   a score strictly below this value is REJECTED by the score path; the interval between the two
  *   thresholds is the unresolved band
  * @param nameFloor
  *   a pair whose `name-similarity` is available and below this value can never be ACCEPTED on name
  *   evidence alone
  * @param commonNameFrequency
  *   a normalised name occurring at least this often disables the deterministic author path
  * @param maxAdjudicationsPerRun
  *   the hard cap on adjudications per run; `0` means none
  * @param adjudicationEnabled
  *   whether the unresolved band may be sent to adjudication at all
  */
final case class MatchPolicy(
    policyVersion: String,
    authorWeights: Map[String, Double],
    workWeights: Map[String, Double],
    acceptThreshold: Double,
    rejectThreshold: Double,
    nameFloor: Double,
    commonNameFrequency: Int,
    maxAdjudicationsPerRun: Int,
    adjudicationEnabled: Boolean
)

/** The published policies and the invariants a policy must satisfy.
  *
  * `MatchPolicy.V1` is the only policy this build publishes. It is reproduced field by field from
  * the Phase 5 work order; nothing here is calibrated or tuned, because calibration requires a
  * human-labelled gold set that does not exist yet.
  */
object MatchPolicy {

  /** The absolute tolerance used when checking that a weight table sums to `1.0`.
    *
    * The tolerance absorbs binary floating-point representation error (`0.45 + 0.25` is not exactly
    * `0.70` in `Double`) without accepting a table that is off by a whole weight unit.
    */
  val WeightSumTolerance: Double = 1e-9

  /** The policy published in the Phase 5 work order.
    *
    * The author weights are, in the order the work order lists them: identifier-agreement `0.30`,
    * name-similarity `0.20`, coauthor-overlap `0.15`, affiliation-compatibility `0.08`,
    * initial-agreement `0.05`, year-proximity `0.05`, venue-compatibility `0.03`,
    * author-order-proximity `0.02`, citation-neighbourhood `0.01`, source-reliability `0.01`.
    *
    * Those published author weights total `0.90`, not `1.0`, so [[validate]] reports a weight-sum
    * error for [[V1]]. The defect is in the published policy, not in the validator: the order says
    * both "sum exactly 1.0" and lists weights that do not. No agent may invent the missing `0.10`,
    * because a weight change is a policy change that needs human ratification and a gold-set
    * evaluation. Scoring renormalises by the weight actually used (see [[Scoring.score]]), so the
    * total does not change any score; the published weights keep their relative proportions.
    *
    * The work weights (`0.45`, `0.25`, `0.12`, `0.08`, `0.06`, `0.04`) do total `1.0`.
    */
  val V1: MatchPolicy = MatchPolicy(
    policyVersion = "er-policy-1",
    authorWeights = Map(
      FeatureNames.IdentifierAgreement -> 0.30,
      FeatureNames.NameSimilarity -> 0.20,
      FeatureNames.CoauthorOverlap -> 0.15,
      FeatureNames.AffiliationCompatibility -> 0.08,
      FeatureNames.InitialAgreement -> 0.05,
      FeatureNames.YearProximity -> 0.05,
      FeatureNames.VenueCompatibility -> 0.03,
      FeatureNames.AuthorOrderProximity -> 0.02,
      FeatureNames.CitationNeighbourhood -> 0.01,
      FeatureNames.SourceReliability -> 0.01
    ),
    workWeights = Map(
      FeatureNames.TitleSimilarity -> 0.45,
      FeatureNames.WorkIdentifierAgreement -> 0.25,
      FeatureNames.AuthorOverlap -> 0.12,
      FeatureNames.WorkYearProximity -> 0.08,
      FeatureNames.WorkVenueCompatibility -> 0.06,
      FeatureNames.WorkSourceReliability -> 0.04
    ),
    acceptThreshold = 0.86,
    rejectThreshold = 0.45,
    nameFloor = 0.35,
    commonNameFrequency = 5,
    maxAdjudicationsPerRun = 1000,
    adjudicationEnabled = false
  )

  /** Check every invariant a usable policy must satisfy.
    *
    * The rules are: `policyVersion` non-blank; every weight finite and non-negative; each weight
    * table totals `1.0` within [[WeightSumTolerance]]; both thresholds inside `[0, 1]`;
    * `acceptThreshold > rejectThreshold`; `nameFloor` inside `[0, 1]`; `commonNameFrequency >= 1`;
    * `maxAdjudicationsPerRun >= 0`.
    *
    * All problems are collected in a documented order and joined into one message, so a caller sees
    * every defect in one pass instead of fixing them one restart at a time.
    *
    * @param policy
    *   the policy to check; `null` is rejected rather than raising
    * @return
    *   `Right(())` when the policy is usable, otherwise `Left` with a human-readable message
    */
  def validate(policy: MatchPolicy): Either[String, Unit] =
    if (policy == null) {
      Left("policy must not be null")
    } else {
      val problems = Vector.newBuilder[String]
      if (isBlank(policy.policyVersion)) {
        val _ = problems += "policyVersion must not be blank"
      }
      checkWeights("author", policy.authorWeights, problems)
      checkWeights("work", policy.workWeights, problems)
      if (!inUnit(policy.acceptThreshold)) {
        val _ = problems += "acceptThreshold must be within [0,1], got " + policy.acceptThreshold
      }
      if (!inUnit(policy.rejectThreshold)) {
        val _ = problems += "rejectThreshold must be within [0,1], got " + policy.rejectThreshold
      }
      if (!(policy.acceptThreshold > policy.rejectThreshold)) {
        val _ = problems += "acceptThreshold (" + policy.acceptThreshold +
          ") must be greater than rejectThreshold (" + policy.rejectThreshold + ")"
      }
      if (!inUnit(policy.nameFloor)) {
        val _ = problems += "nameFloor must be within [0,1], got " + policy.nameFloor
      }
      if (policy.commonNameFrequency < 1) {
        val _ =
          problems += "commonNameFrequency must be at least 1, got " + policy.commonNameFrequency
      }
      if (policy.maxAdjudicationsPerRun < 0) {
        val _ = problems +=
          "maxAdjudicationsPerRun must be non-negative, got " + policy.maxAdjudicationsPerRun
      }
      val found = problems.result()
      if (found.isEmpty) Right(()) else Left(found.mkString("; "))
    }

  /** The weight table for `kind`.
    *
    * Total: a `null` policy or kind, or a `null` table, yields an empty map, so a caller that has
    * lost its policy scores no evidence instead of raising.
    */
  def weightsFor(policy: MatchPolicy, kind: MatchEntityKind): Map[String, Double] =
    if (policy == null || kind == null) Map.empty[String, Double]
    else if (kind == MatchEntityKind.Author) tableOrEmpty(policy.authorWeights)
    else tableOrEmpty(policy.workWeights)

  /** The sum of the finite weights in `weights`; a `null` table sums to `0.0`. */
  def weightTotal(weights: Map[String, Double]): Double =
    if (weights == null) 0.0
    else
      weights.values.foldLeft(0.0) { (total, weight) =>
        if (isFinite(weight)) total + weight else total
      }

  /** True when `score` lies in the unresolved band `[rejectThreshold, acceptThreshold)`.
    *
    * The band is half-open so the two thresholds belong to exactly one band each: a score equal to
    * `acceptThreshold` is ACCEPTED, and a score equal to `rejectThreshold` is still UNRESOLVED.
    * `NaN` is not in any band and therefore reports `false`.
    */
  def isInUnresolvedBand(policy: MatchPolicy, score: Double): Boolean =
    policy != null && !score.isNaN && score >= policy.rejectThreshold && score < policy.acceptThreshold

  private def checkWeights(
      kindLabel: String,
      weights: Map[String, Double],
      problems: scala.collection.mutable.Builder[String, Vector[String]]
  ): Unit =
    if (weights == null) {
      val _ = problems += kindLabel + "Weights must not be null"
    } else {
      val names = weights.keys.toVector.filter(name => name != null).sorted
      var index = 0
      while (index < names.length) {
        val name = names(index)
        val weight = weights(name)
        if (!isFinite(weight) || weight < 0.0) {
          val _ = problems +=
            "weights." + kindLabel + "[" + name + "] must be a finite, non-negative number, got " +
              weight
        }
        index += 1
      }
      val total = weightTotal(weights)
      if (Math.abs(total - 1.0) > WeightSumTolerance) {
        val _ = problems += "weights." + kindLabel + " must sum to 1.0 within " +
          WeightSumTolerance + ", got " + total
      }
    }

  private def tableOrEmpty(weights: Map[String, Double]): Map[String, Double] =
    if (weights == null) Map.empty[String, Double] else weights

  private def inUnit(value: Double): Boolean = isFinite(value) && value >= 0.0 && value <= 1.0

  private def isFinite(value: Double): Boolean = !value.isNaN && !value.isInfinity

  private def isBlank(value: String): Boolean = value == null || value.trim.isEmpty
}
