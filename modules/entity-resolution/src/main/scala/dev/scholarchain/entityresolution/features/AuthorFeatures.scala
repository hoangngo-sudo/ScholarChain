package dev.scholarchain.entityresolution.features

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.entityresolution.identifiers.IdentifierEvidence
import dev.scholarchain.entityresolution.identifiers.IdentifierRules
import dev.scholarchain.entityresolution.normalize.TextNormalizer

/** Pure, total, deterministic author-identity feature computation.
  *
  * Every feature is a total function of two [[AuthorProfile]] values. There is no I/O, no clock, no
  * random source, no static mutable state and no exception used as control flow. The result is
  * always in [[FeatureNames.AuthorFixedOrder]], so two calls with the same arguments produce equal
  * vectors and swapping the arguments produces the same values in the same order.
  *
  * Availability is separate from value. A feature whose evidence is absent on one or both sides is
  * reported as unavailable with value `0.0`; it is not a penalty, because absence of evidence is
  * not evidence of disagreement. The policy is free to ignore unavailable features.
  *
  * A shared work is **not** evidence here. [[AuthorProfile]] carries no work title, DOI or arXiv id
  * precisely because Phase 4 copies a work's identifiers onto all of its authors: every coauthor
  * would share them, and treating that as identity evidence would merge a whole team.
  */
object AuthorFeatures {

  /** The additive bonus applied when one name token sequence is a prefix of the other. */
  private val PrefixBonus: Double = 0.05

  /** Compute the author feature vector for one candidate pair.
    *
    * A `null` profile is treated as a fully absent side so the function stays total; the resulting
    * vector is in the published order with every evidence feature unavailable.
    *
    * @param left
    *   the first author profile
    * @param right
    *   the second author profile
    * @return
    *   the feature vector in [[FeatureNames.AuthorFixedOrder]]
    */
  def features(left: AuthorProfile, right: AuthorProfile): FeatureVector =
    if (left == null || right == null)
      absentVector(SourceReliability.mean(sourceOf(left), sourceOf(right)))
    else
      FeatureVector(
        Vector(
          nameSimilarity(left, right),
          initialAgreement(left, right),
          authorOrderProximity(left, right),
          coauthorOverlap(left, right),
          affiliationCompatibility(left, right),
          identifierAgreement(left, right),
          yearProximity(left, right),
          venueCompatibility(left, right),
          citationNeighbourhood(),
          sourceReliability(left, right)
        )
      )

  /** Token Jaccard of the two normalised names plus the prefix bonus.
    *
    * Available only when both normalised names are non-empty: two missing names are not a perfect
    * match. The shared helper performs the clamping and rounding.
    */
  private def nameSimilarity(left: AuthorProfile, right: AuthorProfile): FeatureValue = {
    val leftName = stringOrEmpty(left.normalizedName)
    val rightName = stringOrEmpty(right.normalizedName)
    if (leftName.isEmpty || rightName.isEmpty)
      FeatureValue.absent(FeatureNames.NameSimilarity)
    else
      FeatureValue.measured(
        FeatureNames.NameSimilarity,
        TextNormalizer.tokenJaccardWithPrefixBonus(
          TextNormalizer.tokens(leftName),
          TextNormalizer.tokens(rightName),
          PrefixBonus
        )
      )
  }

  /** `1.0` for equal initials, `0.5` when only the first initial agrees, `0.0` otherwise.
    *
    * Available only when both initials are non-empty; a blank name never agrees with anything.
    */
  private def initialAgreement(left: AuthorProfile, right: AuthorProfile): FeatureValue = {
    val leftInitials = stringOrEmpty(left.initials)
    val rightInitials = stringOrEmpty(right.initials)
    if (leftInitials.isEmpty || rightInitials.isEmpty)
      FeatureValue.absent(FeatureNames.InitialAgreement)
    else {
      val value =
        if (leftInitials == rightInitials) 1.0
        else if (leftInitials.charAt(0) == rightInitials.charAt(0)) 0.5
        else 0.0
      FeatureValue.measured(FeatureNames.InitialAgreement, value)
    }
  }

  /** `1/(1+abs(posA-posB))`, available only when both positions are stated. */
  private def authorOrderProximity(left: AuthorProfile, right: AuthorProfile): FeatureValue =
    (left.position, right.position) match {
      case (Some(leftPosition), Some(rightPosition)) =>
        val delta =
          math.abs(leftPosition.toLong - rightPosition.toLong).toDouble
        FeatureValue.measured(
          FeatureNames.AuthorOrderProximity,
          1.0 / (1.0 + delta)
        )
      case _ =>
        FeatureValue.absent(FeatureNames.AuthorOrderProximity)
    }

  /** Jaccard similarity of the two normalised coauthor-context sets.
    *
    * Available when at least one side carries a context. When exactly one side is empty the ratio
    * is `0.0` but the feature is available: the source did report a coauthor list on one side, so
    * its absence on the other is a real finding rather than missing evidence.
    */
  private def coauthorOverlap(left: AuthorProfile, right: AuthorProfile): FeatureValue = {
    val leftSet = vectorOrEmpty(left.coauthorContext).toSet
    val rightSet = vectorOrEmpty(right.coauthorContext).toSet
    if (leftSet.isEmpty && rightSet.isEmpty)
      FeatureValue.absent(FeatureNames.CoauthorOverlap)
    else
      FeatureValue.measured(
        FeatureNames.CoauthorOverlap,
        TextNormalizer.jaccard(leftSet, rightSet)
      )
  }

  /** `1.0` for a shared institution id, `0.5` for equal non-empty affiliation text, else `0.0`.
    *
    * An institution id is stronger evidence than a free-text string, so the id test is evaluated
    * first. Unavailable when neither side carries any affiliation evidence: unknown is `0.0`, never
    * a penalty.
    */
  private def affiliationCompatibility(
      left: AuthorProfile,
      right: AuthorProfile
  ): FeatureValue = {
    val leftIds = vectorOrEmpty(left.affiliationIds).toSet
    val rightIds = vectorOrEmpty(right.affiliationIds).toSet
    val leftText = normaliseOption(left.affiliationText)
    val rightText = normaliseOption(right.affiliationText)
    val available =
      leftIds.nonEmpty || rightIds.nonEmpty || leftText.nonEmpty || rightText.nonEmpty
    if (!available)
      FeatureValue.absent(FeatureNames.AffiliationCompatibility)
    else if (leftIds.nonEmpty && rightIds.nonEmpty && leftIds.intersect(rightIds).nonEmpty)
      FeatureValue.measured(FeatureNames.AffiliationCompatibility, 1.0)
    else if (leftText.nonEmpty && leftText == rightText)
      FeatureValue.measured(FeatureNames.AffiliationCompatibility, 0.5)
    else
      FeatureValue.measured(FeatureNames.AffiliationCompatibility, 0.0)
  }

  /** `1.0` when an ORCID, OpenAlex author id or DBLP key agrees on both sides, else `0.0`.
    *
    * [[IdentifierRules.authorIdentifierEvidence]] owns the precedence and the canonical forms, so
    * an ORCID and an OpenAlex id are never compared with each other. Available when either side
    * carries at least one non-blank author identifier; different present values on the same scheme
    * are a disagreement (`0.0`, available), not an absent identifier.
    */
  private def identifierAgreement(left: AuthorProfile, right: AuthorProfile): FeatureValue = {
    val evidence: IdentifierEvidence =
      IdentifierRules.authorIdentifierEvidence(
        left.orcid,
        right.orcid,
        left.openalexAuthorId,
        right.openalexAuthorId,
        left.dblpAuthorId,
        right.dblpAuthorId
      )
    val available =
      carries(left.orcid) ||
        carries(right.orcid) ||
        carries(left.openalexAuthorId) ||
        carries(right.openalexAuthorId) ||
        carries(left.dblpAuthorId) ||
        carries(right.dblpAuthorId)
    if (!available)
      FeatureValue.absent(FeatureNames.IdentifierAgreement)
    else
      FeatureValue.measured(
        FeatureNames.IdentifierAgreement,
        if (evidence.agreement) 1.0 else 0.0
      )
  }

  /** `1/(1+abs(yearA-yearB))`, available only when both years are stated. */
  private def yearProximity(left: AuthorProfile, right: AuthorProfile): FeatureValue =
    (left.year, right.year) match {
      case (Some(leftYear), Some(rightYear)) =>
        val delta = math.abs(leftYear.toLong - rightYear.toLong).toDouble
        FeatureValue.measured(FeatureNames.YearProximity, 1.0 / (1.0 + delta))
      case _ =>
        FeatureValue.absent(FeatureNames.YearProximity)
    }

  /** `1.0` when both venues normalise to the same non-empty string, else `0.0`.
    *
    * Available only when both venues are non-empty: a missing venue is not a disagreement.
    */
  private def venueCompatibility(left: AuthorProfile, right: AuthorProfile): FeatureValue = {
    val leftVenue = normaliseOption(left.venue)
    val rightVenue = normaliseOption(right.venue)
    if (leftVenue.isEmpty || rightVenue.isEmpty)
      FeatureValue.absent(FeatureNames.VenueCompatibility)
    else
      FeatureValue.measured(
        FeatureNames.VenueCompatibility,
        if (leftVenue == rightVenue) 1.0 else 0.0
      )
  }

  /** Structurally unavailable: Phase 4 ingests works, not citation relations.
    *
    * No citation edge is exported by the accepted Phase 4 run, so no citation neighbourhood can be
    * observed for any author. The feature and its availability flag still exist so the policy and
    * the wire schema are stable when a citation export arrives; until then it is unavailable with
    * value `0.0`, never a silent `0.0` that looks like measured disagreement.
    */
  private def citationNeighbourhood(): FeatureValue =
    FeatureValue.absent(FeatureNames.CitationNeighbourhood)

  /** Mean reliability of the two record sources; always available. */
  private def sourceReliability(left: AuthorProfile, right: AuthorProfile): FeatureValue =
    FeatureValue.measured(
      FeatureNames.SourceReliability,
      SourceReliability.mean(sourceOf(left), sourceOf(right))
    )

  /** The vector for a fully absent side, keeping the published order. */
  private def absentVector(reliability: Double): FeatureVector =
    FeatureVector(
      FeatureNames.AuthorFixedOrder.map { name =>
        if (name == FeatureNames.SourceReliability)
          FeatureValue.measured(name, reliability)
        else FeatureValue.absent(name)
      }
    )

  /** The source of `profile`, or `null` when the profile itself is absent. */
  private def sourceOf(profile: AuthorProfile): SourceType =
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
