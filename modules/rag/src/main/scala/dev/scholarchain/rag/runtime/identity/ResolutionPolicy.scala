package dev.scholarchain.rag.runtime.identity

/** The threshold policy the resolver applies, declared once so it is auditable.
  *
  * Every number a resolver decision depends on lives here and is recorded on the resolution, so a
  * later change is a visible version change rather than a silent behaviour drift.
  *
  * The policy is deliberately asymmetric: a single exact-name hit resolves only when the name is
  * *unambiguous* in the directory, which is why [[autoResolveScore]] alone is never enough — a tie
  * above the threshold is still ambiguous and is reported as such.
  */
final case class ResolutionPolicy(
    /** The minimum score for a candidate to be offered as a plausible candidate. */
    candidateFloor: Double = 0.55,
    /** The score a single unambiguous candidate must reach to resolve. */
    autoResolveScore: Double = 0.80,
    /** The margin by which the best candidate must beat the runner-up when a name matches more than
      * one identity. A small margin is ambiguity, even above [[autoResolveScore]].
      */
    ambiguityMargin: Double = 0.15,
    /** A second candidate within this distance of the best makes the result ambiguous. */
    ambiguityDistance: Double = 0.10,
    /** The weight of an exact normalised match.
      *
      * It must exceed [[autoResolveScore]]: a full recorded name that matches exactly is the single
      * strongest signal the directory can give, and a policy where it could not resolve on its own
      * would make every unambiguous name abstain.
      */
    exactWeight: Double = 0.90,
    /** The weight of a token-containment match (one name's tokens all occur in the other). */
    containmentWeight: Double = 0.80,
    /** The extra weight for each shared affiliation, capped at [[affiliationCap]]. */
    affiliationBonus: Double = 0.10,
    affiliationCap: Double = 0.20,
    /** The extra weight for each shared coauthor name, capped at [[coauthorCap]]. */
    coauthorBonus: Double = 0.05,
    coauthorCap: Double = 0.15,
    /** The maximum number of candidates reported. */
    maxCandidates: Int = 5
) {

  /** Whether the policy is internally consistent. */
  def isValid: Boolean =
    candidateFloor >= 0.0 && candidateFloor <= 1.0 &&
      autoResolveScore >= candidateFloor && autoResolveScore <= 1.0 &&
      ambiguityMargin >= 0.0 && ambiguityDistance >= 0.0 &&
      maxCandidates >= 1 &&
      exactWeight >= 0.0 && containmentWeight >= 0.0 &&
      affiliationBonus >= 0.0 && coauthorBonus >= 0.0
}

object ResolutionPolicy {

  /** The policy every local run uses. */
  val Default: ResolutionPolicy = ResolutionPolicy()

  /** The policy version recorded on every resolution. */
  val Version: String = "phase-09-resolver-1"
}
