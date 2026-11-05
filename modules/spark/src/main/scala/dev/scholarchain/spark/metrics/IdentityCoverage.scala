package dev.scholarchain.spark.metrics

/** The identity-coverage figures a run records, carried into the metrics output.
  *
  * Identity rule **9** requires every person-counting metric to be read next to the measured
  * coverage, and condition **C1** requires the caveat inside the metrics output itself. This value
  * is supplied by the caller from the run's own record — it is never read from a Phase 5 evaluation
  * artefact and never computed here, because §M2 of the work order makes the Phase 5 gold file
  * non-compliant and forbids using it as an evaluation input.
  *
  * **The fields are the recorded figures, kept apart on purpose.**
  *
  *   - `decidedPairRows` is every row of the Phase 5 `decided-pairs` output (1,544 in the widened
  *     run).
  *   - `authorCandidatePairs` (1,469) and `workCandidatePairs` (75) split that file by entity kind;
  *     the work rows are RR4's 75 work pairs, none of which merged.
  *   - `acceptedAuthorPairs` (396), `conflictedAuthorPairs` (598) and `unresolvedAuthorPairs` (475)
  *     are the three author-pair classes; RR3 reports 26.9%, 40.7% and 32.3% of the 1,469 author
  *     pairs. The three class counts therefore sum to `authorCandidatePairs`, and the author and
  *     work populations together sum to `decidedPairRows`.
  *   - `recordedAcceptedSharePercent` is the accepted share **as recorded** (26.9 in the widened
  *     run). It is quoted, never recomputed: the recorded percentages do not all correspond to the
  *     same rounding of the counts, and deriving a new percentage would be exactly the conflation
  *     RR3 and RR7 forbid.
  *
  * None of these figures is a matcher-quality measure. The accepted share is a **coverage** figure:
  * it states how much of the candidate population carries an identity claim. It is not precision,
  * recall, F1 or any other accuracy number (§M2, RR5, RR6).
  *
  * @param source
  *   where the figures were recorded, for example a run-manifest path; blank is rejected
  * @param decidedPairRows
  *   every decided-pairs row the run recorded
  * @param authorCandidatePairs
  *   author-pair rows inside those rows
  * @param workCandidatePairs
  *   work-pair rows inside those rows (RR4: 75, none accepted)
  * @param acceptedAuthorPairs
  *   author pairs whose Phase 5 decision accepted an identity
  * @param conflictedAuthorPairs
  *   author pairs whose Phase 5 decision conflicted (no identity claim)
  * @param unresolvedAuthorPairs
  *   author pairs whose Phase 5 decision left unresolved
  * @param recordedAcceptedSharePercent
  *   the accepted share of `authorCandidatePairs`, exactly as recorded
  */
final case class IdentityCoverage(
    source: String,
    decidedPairRows: Long,
    authorCandidatePairs: Long,
    workCandidatePairs: Long,
    acceptedAuthorPairs: Long,
    conflictedAuthorPairs: Long,
    unresolvedAuthorPairs: Long,
    recordedAcceptedSharePercent: Double
) {

  /** Configuration problems, empty when the recorded figures are internally consistent.
    *
    * The two arithmetic identities are checked because a caller that mixes populations (for example
    * by putting work pairs into the author denominator) would otherwise publish a figure that
    * cannot be reconciled with the classes next to it. The recorded share is deliberately not
    * checked against the counts: see the class documentation.
    */
  def problems: Vector[String] = {
    val negatives =
      Vector(
        "decidedPairRows" -> decidedPairRows,
        "authorCandidatePairs" -> authorCandidatePairs,
        "workCandidatePairs" -> workCandidatePairs,
        "acceptedAuthorPairs" -> acceptedAuthorPairs,
        "conflictedAuthorPairs" -> conflictedAuthorPairs,
        "unresolvedAuthorPairs" -> unresolvedAuthorPairs
      ).collect { case (name, value) if value < 0L => name + " is negative: " + value.toString }

    val blankSource =
      if (source == null || source.trim.isEmpty) Vector("coverage source is blank")
      else Vector.empty

    val authorClasses =
      if (
        acceptedAuthorPairs + conflictedAuthorPairs + unresolvedAuthorPairs != authorCandidatePairs
      )
        Vector(
          "author classes do not sum to authorCandidatePairs: " +
            (acceptedAuthorPairs + conflictedAuthorPairs + unresolvedAuthorPairs).toString +
            " != " + authorCandidatePairs.toString +
            " (RR3 reports the three classes of one population; do not mix work pairs in)"
        )
      else Vector.empty

    val populations =
      if (authorCandidatePairs + workCandidatePairs != decidedPairRows)
        Vector(
          "author + work candidate pairs do not sum to decidedPairRows: " +
            (authorCandidatePairs + workCandidatePairs).toString + " != " +
            decidedPairRows.toString + " (RR4: 75 work pairs, 0 accepted)"
        )
      else Vector.empty

    val share =
      if (recordedAcceptedSharePercent < 0.0 || recordedAcceptedSharePercent > 100.0)
        Vector(
          "recordedAcceptedSharePercent is outside [0, 100]: " +
            recordedAcceptedSharePercent.toString
        )
      else Vector.empty

    negatives ++ blankSource ++ authorClasses ++ populations ++ share
  }

  /** Fail loudly when the recorded figures cannot be reconciled with each other. */
  def requireValid(): Unit =
    if (problems.nonEmpty) {
      throw new IllegalArgumentException(
        "invalid identity coverage: " + problems.mkString("; ")
      )
    }
}

object IdentityCoverage {

  /** The RR3/RR4 figures recorded for the Phase 5 widened run.
    *
    * They are carried here so no Phase 6 job can silently substitute "we have no coverage data": a
    * caller that does not have the run's own record must still pass explicit figures, and these are
    * the ones the phase's evidence documents record. Keeping them in one named value also keeps the
    * three class counts and the two populations visibly separate (RR3, RR7).
    */
  val PhaseFiveWidened: IdentityCoverage =
    IdentityCoverage(
      source = "Phase 5 widened run: RR3 identity coverage, RR4 work identity",
      decidedPairRows = 1544L,
      authorCandidatePairs = 1469L,
      workCandidatePairs = 75L,
      acceptedAuthorPairs = 396L,
      conflictedAuthorPairs = 598L,
      unresolvedAuthorPairs = 475L,
      recordedAcceptedSharePercent = 26.9
    )
}
