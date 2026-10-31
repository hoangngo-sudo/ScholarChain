package dev.scholarchain.entityresolution.features

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.normalize.PersonNameNormalizer
import dev.scholarchain.entityresolution.normalize.TextNormalizer

/** Stable feature names and the fixed order in which a feature vector is built.
  *
  * The names are wire values: they are the keys of `MatchDecision.features`, of the adjudication
  * cache key and of the review reports. Renaming one is a contract change, not a refactor.
  *
  * Two fixed orders exist because author identity and work identity are separate evidence domains.
  * A work title, work DOI or work arXiv id observed on an author record is not author-identity
  * evidence: Phase 4 copies a work's identifiers onto every one of its authors, so coauthors share
  * them by construction. The author order therefore carries no feature derived from work identity,
  * and the work order carries no feature other than `author-overlap`.
  */
object FeatureNames {

  /** Token similarity of the two normalised author names. */
  val NameSimilarity: String = "name-similarity"

  /** Agreement of the author initials, full or first letter only. */
  val InitialAgreement: String = "initial-agreement"

  /** Proximity of the two author positions within their source record. */
  val AuthorOrderProximity: String = "author-order-proximity"

  /** Jaccard similarity of the two normalised coauthor contexts. */
  val CoauthorOverlap: String = "coauthor-overlap"

  /** Compatibility of the two affiliations, by institution id or by text. */
  val AffiliationCompatibility: String = "affiliation-compatibility"

  /** Agreement of an ORCID, OpenAlex author id or DBLP author key. */
  val IdentifierAgreement: String = "identifier-agreement"

  /** Proximity of the two author publication years. */
  val YearProximity: String = "year-proximity"

  /** Compatibility of the two venues. */
  val VenueCompatibility: String = "venue-compatibility"

  /** Citation-neighbourhood evidence, structurally unavailable in this snapshot. */
  val CitationNeighbourhood: String = "citation-neighbourhood"

  /** Reliability of the two record sources. */
  val SourceReliability: String = "source-reliability"

  /** Token similarity of the two normalised work titles. */
  val TitleSimilarity: String = "title-similarity"

  /** Proximity of the two work publication years. */
  val WorkYearProximity: String = "work-year-proximity"

  /** Jaccard similarity of the two works' normalised author-name sets. */
  val AuthorOverlap: String = "author-overlap"

  /** Agreement of a DOI, arXiv id or OpenAlex work id. */
  val WorkIdentifierAgreement: String = "work-identifier-agreement"

  /** Compatibility of the two work venues. */
  val WorkVenueCompatibility: String = "work-venue-compatibility"

  /** Reliability of the two work record sources. */
  val WorkSourceReliability: String = "work-source-reliability"

  /** The author feature order published in the Phase 5 work order, highest-weight first.
    *
    * The order is fixed so a feature vector, a cache key and a review row are byte-identical for
    * the same inputs regardless of map iteration order or JVM version.
    */
  val AuthorFixedOrder: Vector[String] =
    Vector(
      NameSimilarity,
      InitialAgreement,
      AuthorOrderProximity,
      CoauthorOverlap,
      AffiliationCompatibility,
      IdentifierAgreement,
      YearProximity,
      VenueCompatibility,
      CitationNeighbourhood,
      SourceReliability
    )

  /** The work feature order published in the Phase 5 work order, in the same fixed sense. */
  val WorkFixedOrder: Vector[String] =
    Vector(
      TitleSimilarity,
      WorkYearProximity,
      AuthorOverlap,
      WorkIdentifierAgreement,
      WorkVenueCompatibility,
      WorkSourceReliability
    )
}

/** One named feature observation.
  *
  * `value` is expected to be rounded to six decimal places and clamped into `[0.0, 1.0]` by the
  * producer; [[FeatureValue.measured]] is the only producer path and performs both steps. An
  * unavailable feature carries `0.0` and `available = false`, which is distinct from an available
  * feature that genuinely scores `0.0`: absence of evidence is not evidence of disagreement.
  *
  * @param name
  *   one of the stable names in [[FeatureNames]]
  * @param value
  *   the feature score, rounded and clamped by the producer
  * @param available
  *   whether the underlying evidence was present on both sides
  */
final case class FeatureValue(name: String, value: Double, available: Boolean)

/** Constructors that enforce the rounding and clamping contract of [[FeatureValue]]. */
object FeatureValue {

  /** A measured feature: `value` is clamped into `[0.0, 1.0]` and rounded to six decimals. */
  def measured(name: String, value: Double): FeatureValue =
    FeatureValue(
      name,
      NormalizationNumbers.round6(NormalizationNumbers.clamp01(value)),
      available = true
    )

  /** A feature whose evidence was absent: `0.0` and `available = false`. */
  def absent(name: String): FeatureValue =
    FeatureValue(name, 0.0, available = false)
}

/** An ordered, immutable feature vector for one candidate pair.
  *
  * The vector is a plain sequence rather than a map so the published order is preserved exactly.
  * All accessors are total: an unknown name reads as `0.0` and as unavailable instead of raising,
  * because a policy that asks a stale question must degrade to "no evidence", never to a crash.
  *
  * @param values
  *   the feature values, normally in [[FeatureNames.AuthorFixedOrder]] or
  *   [[FeatureNames.WorkFixedOrder]]
  */
final case class FeatureVector(values: Vector[FeatureValue]) {

  /** The value of `name`, or `0.0` when the vector does not contain it. */
  def apply(name: String): Double = {
    val found = find(name)
    found match {
      case Some(feature) => feature.value
      case None => 0.0
    }
  }

  /** True only when `name` is present and its evidence was available. */
  def isAvailable(name: String): Boolean =
    find(name) match {
      case Some(feature) => feature.available
      case None => false
    }

  /** The available features as a name-to-value map; unavailable features are omitted. */
  def toMap: Map[String, Double] = {
    val out = Vector.newBuilder[(String, Double)]
    var index = 0
    while (index < values.length) {
      val feature = values(index)
      if (feature != null && feature.available) {
        val _ = out += ((feature.name, feature.value))
      }
      index += 1
    }
    out.result().toMap
  }

  /** The feature names in vector order. */
  def names: Vector[String] =
    values.filter(feature => feature != null).map(feature => feature.name)

  /** True when `other` carries the same names, values and availability flags in the same order.
    *
    * This is the equality the symmetry and determinism requirements are stated with: it compares
    * position by position, so reordering the same features is a difference.
    */
  def sameAs(other: FeatureVector): Boolean =
    if (other == null) false
    else if (values.length != other.values.length) false
    else {
      var index = 0
      var same = true
      while (index < values.length && same) {
        val left = values(index)
        val right = other.values(index)
        same =
          if (left == null && right == null) true
          else if (left == null || right == null) false
          else
            left.name == right.name &&
            left.value == right.value &&
            left.available == right.available
        index += 1
      }
      same
    }

  /** The first feature named `name`, or `None`. */
  private def find(name: String): Option[FeatureValue] =
    if (name == null) None
    else values.find(feature => feature != null && feature.name == name)
}

/** The author-identity evidence for one author member.
  *
  * Every field is evidence, not a display convenience. The normalised name, initials, family key
  * and person key are derived by
  * [[dev.scholarchain.entityresolution.normalize.PersonNameNormalizer]] from the raw display name,
  * and the coauthor context and institution ids are normalised, de-duplicated and sorted so set
  * order can never leak into a feature value.
  *
  * This type deliberately has **no** `title`, `doi` or `arxivId` field. Phase 4 copies a work's
  * identifiers onto every author of that work, so a shared work DOI or title is not evidence that
  * two authors are the same person; exposing those fields here would invite exactly that mistake.
  *
  * @param memberId
  *   the stable member id of the source record
  * @param displayName
  *   the author name exactly as the source spelled it
  * @param normalizedName
  *   the folded `given family` form used for token similarity
  * @param initials
  *   one initial per given token followed by the family initial, lowercased
  * @param familyKey
  *   the folded family token including its particles
  * @param personKey
  *   `initials|familyKey`, the bucket key used to count common names
  * @param position
  *   the author's position in the source record, when the source states one
  * @param coauthorContext
  *   the normalised, distinct, sorted names of the coauthors recorded by the source
  * @param affiliationIds
  *   the normalised, distinct, sorted institution ids recorded by the source
  * @param affiliationText
  *   the affiliation string as observed, used only after normalisation
  * @param year
  *   the publication year associated with the author record, when present
  * @param venue
  *   the venue as observed, compared only after normalisation
  * @param orcid
  *   the ORCID observed for this author, when present
  * @param openalexAuthorId
  *   the OpenAlex author id observed for this author, when present
  * @param dblpAuthorId
  *   the DBLP author key observed for this author, when present
  * @param source
  *   the catalogue the record came from
  */
final case class AuthorProfile(
    memberId: String,
    displayName: String,
    normalizedName: String,
    initials: String,
    familyKey: String,
    personKey: String,
    position: Option[Int],
    coauthorContext: Vector[String],
    affiliationIds: Vector[String],
    affiliationText: Option[String],
    year: Option[Int],
    venue: Option[String],
    orcid: Option[String],
    openalexAuthorId: Option[String],
    dblpAuthorId: Option[String],
    source: SourceType
)

/** Factory for [[AuthorProfile]] that derives every normalised field from raw inputs.
  *
  * The factory is the only supported construction path: it guarantees that `normalizedName`,
  * `initials`, `familyKey`, `personKey` and the two sorted sets are consistent with the raw
  * evidence, so two call sites can never disagree about the same author.
  */
object AuthorProfile {

  /** Build a profile from the raw fields observed in a source record.
    *
    * `null` is read as absent for every reference field, so a partial export cannot make the
    * factory throw. `source` is stored as supplied; [[SourceReliability.of]] treats a `null` source
    * as the documented default.
    */
  def of(
      memberId: String,
      displayName: String,
      position: Option[Int],
      coauthorContext: Vector[String],
      affiliationIds: Vector[String],
      affiliationText: Option[String],
      year: Option[Int],
      venue: Option[String],
      orcid: Option[String],
      openalexAuthorId: Option[String],
      dblpAuthorId: Option[String],
      source: SourceType
  ): AuthorProfile = {
    val rawDisplay = ProfileDerivation.stringOrEmpty(displayName)
    val parts = PersonNameNormalizer.split(rawDisplay)
    AuthorProfile(
      memberId = memberId,
      displayName = rawDisplay,
      normalizedName = TextNormalizer.normalise(parts.normalised),
      initials = PersonNameNormalizer.initials(parts),
      familyKey = PersonNameNormalizer.familyKey(parts),
      personKey = PersonNameNormalizer.personKey(rawDisplay),
      position = ProfileDerivation.option(position),
      coauthorContext = ProfileDerivation.normalisedSet(coauthorContext),
      affiliationIds = ProfileDerivation.normalisedSet(affiliationIds),
      affiliationText = ProfileDerivation.option(affiliationText),
      year = ProfileDerivation.option(year),
      venue = ProfileDerivation.option(venue),
      orcid = ProfileDerivation.option(orcid),
      openalexAuthorId = ProfileDerivation.option(openalexAuthorId),
      dblpAuthorId = ProfileDerivation.option(dblpAuthorId),
      source = source
    )
  }
}

/** The work-identity evidence for one work record.
  *
  * Work matching compares titles, years, venues, identifiers and - through `author-overlap` only -
  * author names. The type deliberately does not expose a position or a person key: a work is not an
  * author, and an author name is not a work identifier.
  *
  * @param workId
  *   the stable id of the source work record
  * @param title
  *   the title exactly as the source spelled it
  * @param normalizedTitle
  *   the folded title used for token similarity
  * @param titleTokens
  *   the tokens of [[normalizedTitle]], in order and with duplicates
  * @param year
  *   the publication year, when present
  * @param venue
  *   the venue as observed, compared only after normalisation
  * @param doi
  *   the DOI observed for the work, when present
  * @param arxivId
  *   the arXiv id observed for the work, when present
  * @param openalexWorkId
  *   the OpenAlex work id observed for the work, when present
  * @param authorNames
  *   the normalised, distinct, sorted author names recorded by the source
  * @param firstAuthorName
  *   the first author name exactly as the source ordered it, or `None` when the source listed no
  *   author. `authorNames` is a sorted set, so it cannot answer "who was first"; this field keeps
  *   the observed order for the deterministic work rule.
  * @param source
  *   the catalogue the record came from
  */
final case class WorkProfile(
    workId: String,
    title: String,
    normalizedTitle: String,
    titleTokens: Vector[String],
    year: Option[Int],
    venue: Option[String],
    doi: Option[String],
    arxivId: Option[String],
    openalexWorkId: Option[String],
    authorNames: Vector[String],
    source: SourceType,
    firstAuthorName: Option[String] = None
)

/** Factory for [[WorkProfile]] that derives the folded title, its tokens and author names. */
object WorkProfile {

  /** Build a profile from the raw fields observed in a source record.
    *
    * `null` is read as absent for every reference field. The title tokens are derived from the
    * stored normalised title, so they can never drift from it.
    */
  def of(
      workId: String,
      title: String,
      year: Option[Int],
      venue: Option[String],
      doi: Option[String],
      arxivId: Option[String],
      openalexWorkId: Option[String],
      authorNames: Vector[String],
      source: SourceType
  ): WorkProfile = {
    val rawTitle = ProfileDerivation.stringOrEmpty(title)
    val normalisedTitle = TextNormalizer.normaliseTitle(rawTitle)
    val rawAuthors = if (authorNames == null) Vector.empty[String] else authorNames
    WorkProfile(
      workId = workId,
      title = rawTitle,
      normalizedTitle = normalisedTitle,
      titleTokens = TextNormalizer.tokens(normalisedTitle),
      year = ProfileDerivation.option(year),
      venue = ProfileDerivation.option(venue),
      doi = ProfileDerivation.option(doi),
      arxivId = ProfileDerivation.option(arxivId),
      openalexWorkId = ProfileDerivation.option(openalexWorkId),
      authorNames = ProfileDerivation.normalisedSet(rawAuthors),
      source = source,
      firstAuthorName = rawAuthors.find(value => value != null && value.trim.nonEmpty)
    )
  }
}

/** The fixed source-reliability table used by both feature families.
  *
  * The values are policy data, not measurements of the current run: ORCID is the most reliable
  * because the researcher controls it, OpenAlex and Crossref are curated bibliographic catalogues,
  * DBLP is curated but author-key based, OpenCitations carries relations rather than identity, and
  * ScholarChain records are derived. A `null` source is treated as ScholarChain's value, the
  * documented default, so a partial record never produces a hostile score.
  */
object SourceReliability {

  /** The value used when the source is absent or unknown. */
  val Default: Double = 0.5

  private val BySource: Map[SourceType, Double] =
    Map(
      SourceType.Orcid -> 1.0,
      SourceType.OpenAlex -> 0.9,
      SourceType.Crossref -> 0.85,
      SourceType.Dblp -> 0.8,
      SourceType.OpenCitations -> 0.6,
      SourceType.ScholarChain -> 0.5
    )

  /** The reliability of one source, or [[Default]] when it is absent or unknown. */
  def of(source: SourceType): Double =
    if (source == null) Default
    else BySource.getOrElse(source, Default)

  /** The mean reliability of two sources, rounded to six decimal places. */
  def mean(left: SourceType, right: SourceType): Double =
    NormalizationNumbers.round6((of(left) + of(right)) / 2.0)
}

/** Null-safe derivations shared by the two profile factories.
  *
  * The object is package-private because it is an implementation detail of the factories, not part
  * of the feature contract.
  */
private[features] object ProfileDerivation {

  /** `null` becomes `""`; every other value is returned unchanged. */
  def stringOrEmpty(value: String): String =
    if (value == null) "" else value

  /** A `null` [[Option]] becomes `None`; a present value is kept verbatim. */
  def option[A](value: Option[A]): Option[A] =
    if (value == null) None else value

  /** Normalise each entry, drop nulls and blanks, then de-duplicate and sort.
    *
    * Sorting makes a set-shaped field independent of source order, and de-duplication makes the
    * Jaccard ratio independent of how often a source repeated a name.
    */
  def normalisedSet(values: Vector[String]): Vector[String] = {
    val source = if (values == null) Vector.empty[String] else values
    val normalised = source.map(value => TextNormalizer.normalise(value))
    normalised.filter(value => value.nonEmpty).distinct.sorted
  }
}
