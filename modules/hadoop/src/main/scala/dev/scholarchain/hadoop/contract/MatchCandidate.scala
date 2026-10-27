package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.version.SchemaVersion

/** One named numeric feature of a match candidate.
  *
  * `value` is a raw computed value, never a decision. A feature is deterministic for a fixed pair
  * of inputs; no feature may read a clock or a random source.
  */
final case class MatchFeature(name: String, value: Double)

object MatchFeature {

  /** Name similarity in `[0, 1]`. */
  val NameSimilarity = "name-similarity"

  /** Initial agreement in `[0, 1]`. */
  val InitialAgreement = "initial-agreement"

  /** Absolute year difference, in years; a non-negative integer stored as a double. */
  val YearDelta = "year-delta"

  /** Venue agreement: `1.0` equal, `0.0` different or unknown. */
  val VenueMatch = "venue-match"

  /** Co-author overlap in `[0, 1]`. */
  val CoauthorOverlap = "coauthor-overlap"

  /** Identifier agreement: `1.0` shared identifier, `0.0` none. */
  val IdentifierAgreement = "identifier-agreement"

  /** The fixed feature order. Feature vectors are always written in this order. */
  val FixedOrder: Vector[String] =
    Vector(
      NameSimilarity,
      InitialAgreement,
      YearDelta,
      VenueMatch,
      CoauthorOverlap,
      IdentifierAgreement
    )

  /** Sort index of `name` in the fixed order; unknown names sort last, then by name. */
  def orderOf(name: String): Int = {
    val index = FixedOrder.indexOf(name)
    if (index < 0) FixedOrder.size else index
  }

  /** Sort a feature vector into the fixed order. The sort is stable and deterministic; unknown
    * feature names are kept, after the known ones, ordered by name so the wire output stays stable.
    */
  def sort(features: Vector[MatchFeature]): Vector[MatchFeature] =
    features.sortBy(feature => (orderOf(feature.name), feature.name))

  implicit val rw: ReadWriter[MatchFeature] = macroRW
}

/** One pre-resolution match candidate produced inside one block.
  *
  * `candidateAId` is strictly less than `candidateBId`. `features` is always stored in
  * [[MatchFeature.FixedOrder]] when built through [[MatchCandidate.canonical]]. `policyVersion`
  * pins the feature/comparison rule set so a policy change is visible in the data.
  */
final case class MatchCandidate(
    candidateAId: String,
    candidateBId: String,
    blockKey: String,
    features: Vector[MatchFeature],
    policyVersion: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object MatchCandidate {

  /** Build a candidate with canonical pair ordering and the fixed feature order. */
  def canonical(
      candidateAId: String,
      candidateBId: String,
      blockKey: String,
      features: Vector[MatchFeature],
      policyVersion: String,
      schemaVersion: SchemaVersion,
      provenance: Provenance
  ): MatchCandidate = {
    val (a, b) =
      if (candidateAId.compareTo(candidateBId) <= 0) (candidateAId, candidateBId)
      else (candidateBId, candidateAId)
    MatchCandidate(
      a,
      b,
      blockKey,
      MatchFeature.sort(features),
      policyVersion,
      schemaVersion,
      provenance
    )
  }

  implicit val rw: ReadWriter[MatchCandidate] = macroRW
}
