package dev.scholarchain.rag.runtime.identity

/** The port the resolver uses to look up canonical researchers by name.
  *
  * The directory returns *candidates*, never a decision: scoring, ambiguity and abstention belong
  * to [[ResearcherResolver]]. A live implementation will read the Phase 5 identity outputs
  * (canonical clusters plus their source identifiers); the local implementation is
  * [[InMemoryResearcherDirectory]].
  *
  * A lookup is keyed on a normalised name so two spellings that normalise the same reach the same
  * candidate set; the directory never widens the query on its own.
  */
trait ResearcherDirectory {

  /** Every researcher whose name or alias normalises to `normalizedName`. */
  def findByNormalizedName(normalizedName: String): Vector[DirectoryResearcher]

  /** The researcher with that canonical id, or `None`. */
  def findById(canonicalId: String): Option[DirectoryResearcher]

  /** Every researcher the directory knows, for diagnostics and ranking explanations. */
  def all: Vector[DirectoryResearcher]
}

/** An in-memory [[ResearcherDirectory]] over a fixed researcher list.
  *
  * The index is built once, on construction, from the display name and every alias. It is a
  * deterministic lookup: two directories over the same list answer identically, and the returned
  * candidates are ordered by canonical id so the result does not depend on map iteration order.
  */
final class InMemoryResearcherDirectory(researchers: Vector[DirectoryResearcher])
    extends ResearcherDirectory {

  private val byId: Map[String, DirectoryResearcher] =
    researchers.map(researcher => researcher.canonicalId -> researcher).toMap

  private val byName: Map[String, Vector[DirectoryResearcher]] = {
    val pairs = for {
      researcher <- researchers
      name <- (researcher.displayName +: researcher.aliases)
    } yield NameNormaliser.normalise(name) -> researcher
    pairs
      .filter(_._1.nonEmpty)
      .groupBy(_._1)
      .view
      .mapValues(entries =>
        entries
          .map(_._2)
          .sortBy(researcher => researcher.canonicalId)
          .distinctBy(_.canonicalId)
      )
      .toMap
  }

  def findByNormalizedName(normalizedName: String): Vector[DirectoryResearcher] =
    if (normalizedName == null) Vector.empty
    else byName.getOrElse(NameNormaliser.normalise(normalizedName), Vector.empty)

  def findById(canonicalId: String): Option[DirectoryResearcher] =
    if (canonicalId == null) None else byId.get(canonicalId)

  def all: Vector[DirectoryResearcher] = researchers.sortBy(_.canonicalId)
}

object InMemoryResearcherDirectory {

  /** A directory over `researchers`; the input is copied and sorted. */
  def apply(researchers: Vector[DirectoryResearcher]): InMemoryResearcherDirectory =
    new InMemoryResearcherDirectory(
      if (researchers == null) Vector.empty else researchers.sortBy(_.canonicalId)
    )
}

/** The one name normalisation the directory and the resolver share.
  *
  * It lower-cases under the root locale, strips combining marks (so `José` and `Jose` agree),
  * removes punctuation, collapses whitespace and orders tokens so `Lovelace, Ada` and
  * `Ada Lovelace` agree. It deliberately does **not** stem, expand initials or drop middle names;
  * those widen a match and belong to scoring, where a widening is visible.
  */
object NameNormaliser {

  /** The normalised form of `value`, or the empty string for a null or blank value. */
  def normalise(value: String): String = {
    if (value == null) ""
    else {
      val decomposed = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
      val stripped = decomposed.replaceAll("\\p{M}+", "")
      val lowered = stripped.toLowerCase(java.util.Locale.ROOT)
      val cleaned = lowered.replaceAll("[^\\p{L}\\p{N}]+", " ").trim
      if (cleaned.isEmpty) ""
      else cleaned.split(" ").toVector.filter(_.nonEmpty).sorted.mkString(" ")
    }
  }

  /** The token set of a normalised name, for overlap scoring. */
  def tokens(normalised: String): Set[String] =
    if (normalised == null || normalised.isEmpty) Set.empty
    else normalised.split(" ").toSet.filter(_.nonEmpty)

  /** Whether every token of `left` also occurs in `right` (or the reverse). */
  def tokenContained(left: String, right: String): Boolean = {
    val a = tokens(left)
    val b = tokens(right)
    a.nonEmpty && b.nonEmpty && (a.subsetOf(b) || b.subsetOf(a))
  }
}
