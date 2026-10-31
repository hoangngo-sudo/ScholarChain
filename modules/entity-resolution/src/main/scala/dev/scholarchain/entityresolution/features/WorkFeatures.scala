package dev.scholarchain.entityresolution.features

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.entityresolution.identifiers.IdentifierEvidence
import dev.scholarchain.entityresolution.identifiers.IdentifierRules
import dev.scholarchain.entityresolution.normalize.TextNormalizer

/** Pure, total, deterministic work-identity feature computation.
  *
  * Every feature is a total function of two [[WorkProfile]] values, with no I/O, clock, random
  * source, static mutable state or exception used as control flow. The result is always in
  * [[FeatureNames.WorkFixedOrder]], so repeated calls agree and swapping the arguments produces the
  * same values in the same order.
  *
  * Availability is separate from value: absent evidence is reported as unavailable with `0.0`,
  * never as a penalty. Author names are consumed only through `author-overlap`; they are not a work
  * identifier.
  */
object WorkFeatures {

  /** The additive bonus applied when one title token sequence is a prefix of the other. */
  private val PrefixBonus: Double = 0.05

  /** Compute the work feature vector for one candidate pair.
    *
    * A `null` profile is treated as a fully absent side so the function stays total; the resulting
    * vector is in the published order with every evidence feature unavailable.
    *
    * @param left
    *   the first work profile
    * @param right
    *   the second work profile
    * @return
    *   the feature vector in [[FeatureNames.WorkFixedOrder]]
    */
  def features(left: WorkProfile, right: WorkProfile): FeatureVector =
    if (left == null || right == null)
      absentVector(SourceReliability.mean(sourceOf(left), sourceOf(right)))
    else
      FeatureVector(
        Vector(
          titleSimilarity(left, right),
          workYearProximity(left, right),
          authorOverlap(left, right),
          workIdentifierAgreement(left, right),
          workVenueCompatibility(left, right),
          workSourceReliability(left, right)
        )
      )

  /** Token Jaccard of the two normalised titles plus the prefix bonus.
    *
    * Available only when both normalised titles are non-empty, so a missing title is not a perfect
    * match. The shared helper owns clamping and rounding.
    */
  private def titleSimilarity(left: WorkProfile, right: WorkProfile): FeatureValue = {
    val leftTitle = stringOrEmpty(left.normalizedTitle)
    val rightTitle = stringOrEmpty(right.normalizedTitle)
    if (leftTitle.isEmpty || rightTitle.isEmpty)
      FeatureValue.absent(FeatureNames.TitleSimilarity)
    else
      FeatureValue.measured(
        FeatureNames.TitleSimilarity,
        TextNormalizer.tokenJaccardWithPrefixBonus(
          vectorOrEmpty(left.titleTokens),
          vectorOrEmpty(right.titleTokens),
          PrefixBonus
        )
      )
  }

  /** `1/(1+abs(yearA-yearB))`, available only when both years are stated. */
  private def workYearProximity(left: WorkProfile, right: WorkProfile): FeatureValue =
    (left.year, right.year) match {
      case (Some(leftYear), Some(rightYear)) =>
        val delta = math.abs(leftYear.toLong - rightYear.toLong).toDouble
        FeatureValue.measured(FeatureNames.WorkYearProximity, 1.0 / (1.0 + delta))
      case _ =>
        FeatureValue.absent(FeatureNames.WorkYearProximity)
    }

  /** Jaccard similarity of the two works' normalised author-name sets.
    *
    * Available when at least one work records an author. When exactly one side is empty the ratio
    * is `0.0` but the feature is available, because the source did report authors on one side.
    */
  private def authorOverlap(left: WorkProfile, right: WorkProfile): FeatureValue = {
    val leftSet = vectorOrEmpty(left.authorNames).toSet
    val rightSet = vectorOrEmpty(right.authorNames).toSet
    if (leftSet.isEmpty && rightSet.isEmpty)
      FeatureValue.absent(FeatureNames.AuthorOverlap)
    else
      FeatureValue.measured(
        FeatureNames.AuthorOverlap,
        TextNormalizer.jaccard(leftSet, rightSet)
      )
  }

  /** `1.0` when a DOI, arXiv id or OpenAlex work id agrees on both sides, else `0.0`.
    *
    * [[IdentifierRules.workIdentifierEvidence]] owns the precedence and canonical forms, so a DOI
    * on one side and an arXiv id on the other is never treated as agreement (or as a conflict).
    * Available when either work carries at least one non-blank work identifier.
    */
  private def workIdentifierAgreement(
      left: WorkProfile,
      right: WorkProfile
  ): FeatureValue = {
    val evidence: IdentifierEvidence =
      IdentifierRules.workIdentifierEvidence(
        left.doi,
        right.doi,
        left.arxivId,
        right.arxivId,
        left.openalexWorkId,
        right.openalexWorkId
      )
    val available =
      carries(left.doi) ||
        carries(right.doi) ||
        carries(left.arxivId) ||
        carries(right.arxivId) ||
        carries(left.openalexWorkId) ||
        carries(right.openalexWorkId)
    if (!available)
      FeatureValue.absent(FeatureNames.WorkIdentifierAgreement)
    else
      FeatureValue.measured(
        FeatureNames.WorkIdentifierAgreement,
        if (evidence.agreement) 1.0 else 0.0
      )
  }

  /** `1.0` when both venues normalise to the same non-empty string, else `0.0`.
    *
    * Available only when both venues are non-empty.
    */
  private def workVenueCompatibility(
      left: WorkProfile,
      right: WorkProfile
  ): FeatureValue = {
    val leftVenue = normaliseOption(left.venue)
    val rightVenue = normaliseOption(right.venue)
    if (leftVenue.isEmpty || rightVenue.isEmpty)
      FeatureValue.absent(FeatureNames.WorkVenueCompatibility)
    else
      FeatureValue.measured(
        FeatureNames.WorkVenueCompatibility,
        if (leftVenue == rightVenue) 1.0 else 0.0
      )
  }

  /** Mean reliability of the two record sources; always available. */
  private def workSourceReliability(
      left: WorkProfile,
      right: WorkProfile
  ): FeatureValue =
    FeatureValue.measured(
      FeatureNames.WorkSourceReliability,
      SourceReliability.mean(sourceOf(left), sourceOf(right))
    )

  /** The vector for a fully absent side, keeping the published order. */
  private def absentVector(reliability: Double): FeatureVector =
    FeatureVector(
      FeatureNames.WorkFixedOrder.map { name =>
        if (name == FeatureNames.WorkSourceReliability)
          FeatureValue.measured(name, reliability)
        else FeatureValue.absent(name)
      }
    )

  /** The source of `profile`, or `null` when the profile itself is absent. */
  private def sourceOf(profile: WorkProfile): SourceType =
    if (profile == null) null else profile.source

  /** `null` becomes `""`; every other value is returned unchanged. */
  private def stringOrEmpty(value: String): String =
    if (value == null) "" else value

  /** `null` becomes an empty vector. */
  private def vectorOrEmpty(value: Vector[String]): Vector[String] =
    if (value == null) Vector.empty[String] else value

  /** Normalise an optional text value, reading `null` as absent. */
  private def normaliseOption(value: Option[String]): String = {
    val text =
      if (value == null) ""
      else
        value match {
          case Some(raw) => stringOrEmpty(raw)
          case None => ""
        }
    TextNormalizer.normalise(text)
  }

  /** True when `value` is present and contains something other than whitespace. */
  private def carries(value: Option[String]): Boolean =
    value != null && value.exists(raw => raw != null && raw.trim.nonEmpty)
}
