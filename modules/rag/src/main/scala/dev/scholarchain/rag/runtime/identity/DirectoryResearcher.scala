package dev.scholarchain.rag.runtime.identity

/** One identifier the source datasets hold for a canonical researcher.
  *
  * The triple is preserved exactly as the entity-resolution output recorded it: a scheme, the value
  * and a confidence. The runtime never invents an identifier and never normalises one into another
  * scheme, because two schemes name different populations.
  */
final case class SourceIdentifier(scheme: String, value: String, confidence: Double)

/** One canonical researcher as the directory knows it.
  *
  * `canonicalId` is the stable `sch1:` identifier the graph uses. `displayName` is the name the
  * directory matches against; `aliases` are additional recorded name forms (initials, ordering,
  * diacritic-stripped) and `affiliations` and `coauthorNames` are the disambiguation context the
  * resolver may cite.
  *
  * `identityScope` mirrors the Phase 6 two-population model: a `resolved-only` researcher is part
  * of the resolved population, while an `including-provisional` researcher exists only as a
  * provisional node. Every metric the runtime reports for a provisional identity must carry that
  * caveat, so the scope travels with the record.
  */
final case class DirectoryResearcher(
    canonicalId: String,
    displayName: String,
    aliases: Vector[String] = Vector.empty,
    affiliations: Vector[String] = Vector.empty,
    coauthorNames: Vector[String] = Vector.empty,
    sourceIdentifiers: Vector[SourceIdentifier] = Vector.empty,
    identityScope: String = DirectoryResearcher.ResolvedOnly,
    preferredYearStart: Option[Int] = None,
    preferredYearEnd: Option[Int] = None
)

object DirectoryResearcher {

  /** The `resolved-only` identity scope. */
  val ResolvedOnly: String = "resolved-only"

  /** The `including-provisional` identity scope. */
  val IncludingProvisional: String = "including-provisional"
}

/** The outcome of resolving one name.
  *
  * The three cases are deliberately disjoint: a name either resolves to exactly one confident
  * identity, to a set of plausible candidates, or to nothing. There is no "best guess" case, so a
  * caller cannot accidentally treat a low-confidence match as a resolution.
  *
  * @param name
  *   the name as the plan carried it
  * @param matched
  *   the single confident canonical result
  * @param candidates
  *   every plausible candidate, ordered by descending confidence then ascending id, used when the
  *   result is ambiguous
  * @param confidence
  *   the confidence of the confident result, or the highest candidate confidence
  * @param reason
  *   why the name was not confidently resolved, for audit and for the abstaining answer
  */
final case class NameResolution(
    name: String,
    matched: Option[DirectoryResearcher],
    candidates: Vector[ResolvedCandidate],
    confidence: Double,
    reason: Option[String]
) {

  /** Whether the name resolved to exactly one confident identity. */
  def isResolved: Boolean = matched.nonEmpty && reason.isEmpty

  /** Whether the name matched more than one plausible identity. */
  def isAmbiguous: Boolean = matched.isEmpty && candidates.nonEmpty
}

/** A candidate identity together with the evidence that produced its score. */
final case class ResolvedCandidate(
    researcher: DirectoryResearcher,
    confidence: Double,
    matchedName: String,
    matchKind: String,
    sharedContext: Vector[String]
)
