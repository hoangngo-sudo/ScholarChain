package dev.scholarchain.hadoop.job

import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.MatchFeature
import dev.scholarchain.hadoop.ids.NameNormalizer

/** The pure, deterministic match features of one blocking member pair.
  *
  * Every function here is a total function of its arguments: no clock, no random source, no locale,
  * no static state and no I/O. The same pair therefore yields the same vector on every run, and a
  * re-run of a job produces byte-identical output.
  *
  * ## Feature rules
  *
  * | Feature                | Rule                                                                                                                |
  * |:-----------------------|:--------------------------------------------------------------------------------------------------------------------|
  * | `name-similarity`      | token Jaccard over the normalised names, plus a 0.05 prefix bonus, clamped to `[0, 1]`, rounded to 6 decimals       |
  * | `initial-agreement`    | `1.0` equal initials, `0.5` equal first initial, else `0.0`; `0.0` when either side is blank                        |
  * | `year-delta`           | absolute difference in years as a double; `-1.0` when either year is absent                                         |
  * | `venue-match`          | `1.0` when both venues are present, non-blank and equal after trimming, else `0.0`                                  |
  * | `coauthor-overlap`     | intersection size divided by union size of the two co-author sets; `0.0` when both are empty, rounded to 6 decimals |
  * | `identifier-agreement` | `1.0` when any of `orcid`, `openalexAuthorId`, `dblpAuthorId` is equal on both sides and non-blank, else `0.0`      |
  *
  * ## Why `identifier-agreement` ignores `doi` and `arxivId`
  *
  * `doi` and `arxivId` are WORK identifiers. `BlockingJob` copies a work's DOI and arXiv id onto
  * every author member observed on that work, so two co-authors of one paper carry the same DOI by
  * construction. Counting it as identity evidence would score every co-author pair 1.0 and turn the
  * feature into a constant "these two people wrote something together", which is the opposite of an
  * identity signal. Only the three AUTHOR identity identifiers (`orcid`, `openalexAuthorId`,
  * `dblpAuthorId`) may agree here. The work identifiers stay on [[BlockFeature]] because other
  * stages use them for work-level blocking and linking; they are simply not read by this feature.
  *
  * The prefix bonus is defined on TOKEN SEQUENCES, not on characters: the bonus applies when one
  * normalised name's token sequence is a prefix of the other's (`alice smith` against
  * `alice smith jr`), which is evidence that one name is the other plus a suffix such as a
  * generational marker or an extra given name. Two names that merely start with the same token but
  * diverge inside the shared length get no bonus, so the bonus never rewards a coincidence.
  *
  * Rounding uses `BigDecimal` with `HALF_UP` at scale 6, so the wire value of a feature is stable
  * across JVM versions, unlike a bare `math.round(value * 1e6) / 1e6` which inherits binary
  * floating-point artefacts.
  */
object MatchFeatures {

  /** Added to the token Jaccard when one token sequence is a prefix of the other. */
  val PrefixBonus: Double = 0.05

  /** Decimal places every ratio feature is rounded to. */
  val Scale: Int = 6

  /** The AUTHOR-IDENTITY fields compared by `identifier-agreement`, read from one member.
    *
    * `doi` and `arxivId` are deliberately absent: they identify the WORK a member was observed on
    * and are shared by every co-author of that work, so they are not identity evidence for the
    * member. See the class comment.
    */
  def identifiers(member: BlockFeature): Vector[Option[String]] =
    Vector(
      member.orcid,
      member.openalexAuthorId,
      member.dblpAuthorId
    )

  /** The full feature vector of one member pair, in [[MatchFeature.FixedOrder]]. */
  def features(first: BlockFeature, second: BlockFeature): Vector[MatchFeature] =
    Vector(
      MatchFeature(
        MatchFeature.NameSimilarity,
        nameSimilarity(first.normalizedName, second.normalizedName)
      ),
      MatchFeature(
        MatchFeature.InitialAgreement,
        initialAgreement(first.initials, second.initials)
      ),
      MatchFeature(
        MatchFeature.YearDelta,
        yearDelta(first.year, second.year)
      ),
      MatchFeature(
        MatchFeature.VenueMatch,
        venueMatch(first.venue, second.venue)
      ),
      MatchFeature(
        MatchFeature.CoauthorOverlap,
        coauthorOverlap(first.coauthorContext, second.coauthorContext)
      ),
      MatchFeature(
        MatchFeature.IdentifierAgreement,
        identifierAgreement(first, second)
      )
    )

  /** Token Jaccard of two normalised names, with the prefix bonus, clamped and rounded. */
  def nameSimilarity(left: String, right: String): Double = {
    val leftTokens = tokensOf(left)
    val rightTokens = tokensOf(right)
    if (leftTokens.isEmpty || rightTokens.isEmpty) {
      0.0
    } else {
      val leftSet = leftTokens.toSet
      val rightSet = rightTokens.toSet
      val intersection = leftSet.count(rightSet.contains)
      val union = leftSet.size + rightSet.size - intersection
      val jaccard = if (union == 0) 0.0 else intersection.toDouble / union.toDouble
      val bonus =
        if (isTokenPrefix(leftTokens, rightTokens) || isTokenPrefix(rightTokens, leftTokens))
          PrefixBonus
        else 0.0
      round6(clamp01(jaccard + bonus))
    }
  }

  /** `1.0` equal initials, `0.5` equal first initial, `0.0` otherwise or when either is blank. */
  def initialAgreement(left: String, right: String): Double = {
    val a = trimmedLower(left)
    val b = trimmedLower(right)
    if (a.isEmpty || b.isEmpty) {
      0.0
    } else if (a == b) {
      1.0
    } else if (a.charAt(0) == b.charAt(0)) {
      0.5
    } else {
      0.0
    }
  }

  /** Absolute year difference, `-1.0` when either year is absent. */
  def yearDelta(left: Option[Int], right: Option[Int]): Double =
    (left, right) match {
      case (Some(a), Some(b)) => math.abs(a.toLong - b.toLong).toDouble
      case _ => -1.0
    }

  /** `1.0` when both venues are present and equal after trimming, else `0.0`. */
  def venueMatch(left: Option[String], right: Option[String]): Double =
    (left, right) match {
      case (Some(a), Some(b)) =>
        val first = if (a == null) "" else a.trim
        val second = if (b == null) "" else b.trim
        if (first.nonEmpty && first == second) 1.0 else 0.0
      case _ => 0.0
    }

  /** Jaccard overlap of the two co-author sets, `0.0` when both are empty, rounded to 6 decimals.
    */
  def coauthorOverlap(left: Vector[String], right: Vector[String]): Double = {
    val first = contextSet(left)
    val second = contextSet(right)
    if (first.isEmpty && second.isEmpty) {
      0.0
    } else {
      val intersection = first.count(second.contains)
      val union = first.size + second.size - intersection
      if (union == 0) 0.0 else round6(intersection.toDouble / union.toDouble)
    }
  }

  /** `1.0` when any identifier field is present on both sides and equal, else `0.0`. */
  def identifierAgreement(left: BlockFeature, right: BlockFeature): Double = {
    val pairs = identifiers(left).zip(identifiers(right))
    val shared = pairs.exists { case (first, second) =>
      (first, second) match {
        case (Some(a), Some(b)) => a.trim.nonEmpty && a.trim == b.trim
        case _ => false
      }
    }
    if (shared) 1.0 else 0.0
  }

  /** Round a ratio to [[Scale]] decimals with `HALF_UP`, deterministically. */
  def round6(value: Double): Double =
    BigDecimal(value).setScale(Scale, BigDecimal.RoundingMode.HALF_UP).toDouble

  private def tokensOf(raw: String): Vector[String] =
    NameNormalizer
      .normalizeName(raw)
      .split(' ')
      .toVector
      .filter(_.nonEmpty)

  private def isTokenPrefix(candidate: Vector[String], full: Vector[String]): Boolean =
    candidate.size <= full.size && candidate == full.take(candidate.size)

  private def contextSet(raw: Vector[String]): Set[String] =
    if (raw == null) Set.empty[String]
    else raw.filter(entry => entry != null && entry.trim.nonEmpty).map(_.trim).toSet

  private def trimmedLower(raw: String): String =
    if (raw == null) "" else raw.trim.toLowerCase(java.util.Locale.ROOT)

  private def clamp01(value: Double): Double =
    if (value < 0.0) 0.0 else if (value > 1.0) 1.0 else value
}
