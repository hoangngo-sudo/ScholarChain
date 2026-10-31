package dev.scholarchain.entityresolution.policy

import dev.scholarchain.entityresolution.features.FeatureVector
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers

/** The band a score falls into under one policy.
  *
  * Bands are the policy's reading of a score, not a decision: the decision engine may still accept
  * an exact-identifier agreement in the unresolved band, or refuse a name-floor pair that the band
  * would have accepted. The codes are stable wire values.
  */
sealed abstract class ScoreBand(val code: String)

object ScoreBand {

  /** The score is at or above the policy's accept threshold. */
  case object Accepted extends ScoreBand("accepted")

  /** The score is strictly below the policy's reject threshold. */
  case object Rejected extends ScoreBand("rejected")

  /** The score is between the thresholds, or there was no evidence to score at all. */
  case object Unresolved extends ScoreBand("unresolved")

  /** Every band, in the fixed order used by reports. */
  val values: Vector[ScoreBand] = Vector(Accepted, Rejected, Unresolved)

  /** The band with `code`, or `None` when the code is unknown or `null`. */
  def fromCode(code: String): Option[ScoreBand] =
    if (code == null) None else values.find(band => band.code == code)
}

/** One score and the evidence that produced it.
  *
  * @param score
  *   the availability-weighted mean of the measured feature values, rounded to six decimals
  * @param band
  *   always [[ScoreBand.Unresolved]] for a raw score, because thresholds live in a policy that
  *   [[Scoring.score]] does not see; callers re-band with [[Scoring.bandOf]]
  * @param usedWeight
  *   the total weight of the features that were actually measured; `0.0` means no evidence
  * @param availableFeatures
  *   the names of the measured features that carried a usable weight, sorted with the core
  *   validator's comparator and de-duplicated
  */
final case class ScoreResult(
    score: Double,
    band: ScoreBand,
    usedWeight: Double,
    availableFeatures: Vector[String]
)

/** Availability-aware, deterministic scoring of a feature vector.
  *
  * The arithmetic is a weighted mean over the features that were actually observed. An unavailable
  * feature is **absent evidence**, not a measured zero: it is omitted from both the numerator and
  * the denominator, and the remaining weights are renormalised. That is what makes a structurally
  * missing feature harmless. No citation edge is ingested for the accepted Phase 4 snapshot, so
  * `citation-neighbourhood` is unavailable for every author pair; if it were counted as a measured
  * `0.0`, every pair would be pushed down by its weight for a reason that has nothing to do with
  * the pair.
  *
  * Nothing here reads a clock, a random source, the environment, or mutable state. Two calls with
  * equal arguments return equal results, and no input, including `null`, raises.
  */
object Scoring {

  /** Score `vector` under `weights`.
    *
    * Only features that are present, marked `available`, and named in `weights` take part. A weight
    * that is negative or not finite is ignored: it is an invalid policy value, and honouring it
    * would let a malformed policy invert evidence instead of degrading to no evidence.
    *
    * @param vector
    *   the measured feature vector; `null` scores no evidence
    * @param weights
    *   feature name to weight; `null` scores no evidence
    * @return
    *   the score, the unresolved raw band, the used weight and the sorted measured feature names
    */
  def score(vector: FeatureVector, weights: Map[String, Double]): ScoreResult = {
    if (vector == null || weights == null) emptyResult()
    else {
      val values = vector.values
      if (values == null) emptyResult()
      else {
        var weightedTotal = 0.0
        var usedWeight = 0.0
        val used = Vector.newBuilder[String]
        var index = 0
        while (index < values.length) {
          val feature = values(index)
          if (feature != null && feature.available && feature.name != null) {
            weights.get(feature.name) match {
              case Some(weight) if isUsableWeight(weight) =>
                val measured = NormalizationNumbers.clamp01(feature.value)
                weightedTotal = weightedTotal + measured * weight
                usedWeight = usedWeight + weight
                val _ = used += feature.name
              case _ => ()
            }
          }
          index += 1
        }
        val names = sortedNames(used.result())
        val reportedWeight = NormalizationNumbers.round6(usedWeight)
        if (usedWeight == 0.0) {
          ScoreResult(0.0, ScoreBand.Unresolved, 0.0, names)
        } else {
          val mean = weightedTotal / usedWeight
          ScoreResult(
            NormalizationNumbers.round6(NormalizationNumbers.clamp01(mean)),
            ScoreBand.Unresolved,
            reportedWeight,
            names
          )
        }
      }
    }
  }

  /** The band of `score` under `policy`'s thresholds.
    *
    * `score >= acceptThreshold` is [[ScoreBand.Accepted]]; `score < rejectThreshold` is
    * [[ScoreBand.Rejected]]; everything else, including `NaN` and a `null` policy, is
    * [[ScoreBand.Unresolved]]. The unresolved band is therefore the half-open interval
    * `[rejectThreshold, acceptThreshold)`.
    */
  def bandOf(policy: MatchPolicy, score: Double): ScoreBand =
    if (policy == null || score.isNaN) ScoreBand.Unresolved
    else if (score >= policy.acceptThreshold) ScoreBand.Accepted
    else if (score < policy.rejectThreshold) ScoreBand.Rejected
    else ScoreBand.Unresolved

  /** Every accept/reject pair that describes a non-empty accepted band.
    *
    * The evaluation harness sweeps thresholds with this: a pair `(accept, reject)` is kept only
    * when both values are finite, inside `[0.0, 1.0]` (a band edge is a point on the unit
    * interval), and `accept > reject` (otherwise the accepted band is empty and the pair describes
    * nothing). The result is sorted ascending by `accept`, then by `reject`, so the sweep is
    * reproducible and independent of how the caller built its value vectors. Duplicate inputs stay
    * duplicated: the grid reports the sweep the caller asked for, it does not silently de-duplicate
    * a caller's experimental design.
    *
    * @param policy
    *   the policy the grid is swept for; `null` yields an empty grid
    * @param acceptValues
    *   candidate accept thresholds; `null` yields an empty grid
    * @param rejectValues
    *   candidate reject thresholds; `null` yields an empty grid
    */
  def sensitivityGrid(
      policy: MatchPolicy,
      acceptValues: Vector[Double],
      rejectValues: Vector[Double]
  ): Vector[(Double, Double)] =
    if (policy == null || acceptValues == null || rejectValues == null) {
      Vector.empty[(Double, Double)]
    } else {
      val pairs = Vector.newBuilder[(Double, Double)]
      var acceptIndex = 0
      while (acceptIndex < acceptValues.length) {
        val accept = acceptValues(acceptIndex)
        if (isBandEdge(accept)) {
          var rejectIndex = 0
          while (rejectIndex < rejectValues.length) {
            val reject = rejectValues(rejectIndex)
            if (isBandEdge(reject) && accept > reject) {
              val _ = pairs += ((accept, reject))
            }
            rejectIndex += 1
          }
        }
        acceptIndex += 1
      }
      pairs.result().sortWith { (left, right) =>
        if (left._1 != right._1) left._1 < right._1 else left._2 < right._2
      }
    }

  /** Total order over feature names: `null` sorts before every non-null name, and non-null names
    * use `String.compareTo`.
    *
    * This is exactly the comparator `dev.scholarchain.core.validation.Validators` uses when it
    * reports the first invalid feature key and when a record writer must emit keys in a stable
    * order. It is re-declared here because the core copy is private, and it must stay byte-for-byte
    * equivalent: `String.compareTo` is locale-independent and identical under Scala 2.12 and Scala
    * 3, which a `Collator` or a case-insensitive order would not be.
    */
  def compareFeatureKeys(left: String, right: String): Int =
    if (left == null) {
      if (right == null) 0 else -1
    } else if (right == null) {
      1
    } else {
      left.compareTo(right)
    }

  /** `names` in the core validator's order, with duplicates removed. */
  def sortedNames(names: Vector[String]): Vector[String] =
    if (names == null) Vector.empty[String]
    else names.sortWith((left, right) => compareFeatureKeys(left, right) < 0).distinct

  private def emptyResult(): ScoreResult =
    ScoreResult(0.0, ScoreBand.Unresolved, 0.0, Vector.empty[String])

  private def isUsableWeight(weight: Double): Boolean =
    !weight.isNaN && !weight.isInfinity && weight >= 0.0

  private def isBandEdge(value: Double): Boolean =
    !value.isNaN && !value.isInfinity && value >= 0.0 && value <= 1.0
}
