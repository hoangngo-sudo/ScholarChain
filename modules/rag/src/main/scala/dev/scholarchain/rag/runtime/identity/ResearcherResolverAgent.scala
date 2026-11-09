package dev.scholarchain.rag.runtime.identity

/** Resolves user-supplied names to canonical researcher ids, or abstains.
  *
  * ## The rule
  *
  * A name resolves only when **one** candidate is unambiguously correct:
  *
  *   - exactly one candidate is found and its score reaches [[ResolutionPolicy.autoResolveScore]];
  *   - or several candidates are found but the best beats every other by more than
  *     [[ResolutionPolicy.ambiguityMargin]] *and* no other candidate is within
  *     [[ResolutionPolicy.ambiguityDistance]] of the best.
  *
  * Anything else is reported as ambiguous with the candidate list. A name that matches nothing is
  * reported unresolved. There is deliberately no "pick the top match" path: the Phase 9 gate
  * requires that ambiguous names never silently resolve to one identity.
  *
  * ## Which signal disambiguates
  *
  * Only evidence the directory actually holds contributes to a score: an exact normalised name
  * match, a token-containment match, shared affiliations and shared coauthor names. A bonus for a
  * shared affiliation or coauthor can separate two people who share a name, but it can never lift a
  * name to a resolution on its own, because both bonuses are capped below the auto-resolve
  * threshold. That is what stops the resolver inventing confidence from context alone.
  *
  * ## Determinism
  *
  * Candidates are ordered by descending score then ascending canonical id, so two runs over the
  * same directory and the same policy always produce the same list. Scores are rounded to six
  * decimal places before comparison so a floating-point difference cannot reorder a tie.
  */
final class ResearcherResolverAgent(
    directory: ResearcherDirectory,
    policy: ResolutionPolicy = ResolutionPolicy.Default
) {

  require(policy != null && policy.isValid, "resolution policy is invalid")

  /** Resolve every name in `names`, preserving order. */
  def resolveAll(names: Vector[String]): ResolutionSet =
    resolveAll(names, context = "")

  /** Resolve every name in `names`, using `context` (the question) for disambiguation.
    *
    * Review round 01 (M4): the workflow previously passed only `plan.researcherNames`, so an
    * institution named in the question ("J. Smith at Analytical Engine Institute") was stripped
    * before scoring and the affiliation branch could never fire. The caller now supplies the
    * question text as context; the names themselves still come from the plan.
    */
  def resolveAll(names: Vector[String], context: String): ResolutionSet = {
    val requested = if (names == null) Vector.empty else names.filter(_ != null)
    val contextText = if (context == null) "" else context
    val resolutions = requested.map(name => resolve(name, contextText))
    ResolutionSet(requested, resolutions, ResolutionPolicy.Version)
  }

  /** Resolve one name with no disambiguating context. */
  def resolve(name: String): NameResolution = resolve(name, "")

  /** Resolve one name, using `context` for affiliation and coauthor disambiguation. */
  def resolve(name: String, context: String): NameResolution = {
    if (name == null || name.trim.isEmpty)
      return NameResolution("", None, Vector.empty, 0.0, Some("the name is blank"))

    val normalisedQuery = NameNormaliser.normalise(name)
    if (normalisedQuery.isEmpty)
      return NameResolution(
        name,
        None,
        Vector.empty,
        0.0,
        Some("the name has no letters or digits")
      )

    val candidates = candidatesFor(name, normalisedQuery, context)
    val plausible = candidates.filter(_.confidence >= policy.candidateFloor)

    if (plausible.isEmpty)
      NameResolution(
        name,
        None,
        Vector.empty,
        0.0,
        Some("no researcher in the directory matches '" + name + "'")
      )
    else {
      val best = plausible.head
      val runnerUp = plausible.drop(1).headOption
      val separated = runnerUp.forall { other =>
        best.confidence - other.confidence > round(policy.ambiguityMargin) ||
        best.confidence - other.confidence >= round(policy.ambiguityDistance)
      }
      val strongEnough = best.confidence >= policy.autoResolveScore

      if (best.confidence >= policy.candidateFloor && separated && strongEnough)
        NameResolution(
          name,
          Some(best.researcher),
          plausible.take(policy.maxCandidates),
          best.confidence,
          None
        )
      else {
        val reason =
          if (!strongEnough)
            "the best match scores " + format(best.confidence) + ", below the " +
              format(policy.autoResolveScore) + " resolution threshold"
          else
            "several researchers match '" + name + "' and none is clearly the intended one"
        NameResolution(
          name,
          None,
          plausible.take(policy.maxCandidates),
          best.confidence,
          Some(reason)
        )
      }
    }
  }

  // ---------------------------------------------------------------- scoring

  private def candidatesFor(
      name: String,
      normalisedQuery: String,
      context: String
  ): Vector[ResolvedCandidate] = {
    val direct = directory.findByNormalizedName(normalisedQuery)
    // Token containment widens the pool: a directory key whose tokens are contained in the query
    // (or vice versa) may be the same person under a different name form.
    val contained = directory.all.filter { researcher =>
      val names = researcher.displayName +: researcher.aliases
      names.exists(entry =>
        NameNormaliser.tokenContained(NameNormaliser.normalise(entry), normalisedQuery)
      )
    }
    (direct ++ contained)
      .distinctBy(_.canonicalId)
      .map(researcher => score(name, context, normalisedQuery, researcher))
      .sortBy(candidate => (-candidate.confidence, candidate.researcher.canonicalId))
      .filter(candidate => candidate.confidence > 0.0)
  }

  private def score(
      name: String,
      context: String,
      normalisedQuery: String,
      researcher: DirectoryResearcher
  ): ResolvedCandidate = {
    val recordedNames = (researcher.displayName +: researcher.aliases).map(NameNormaliser.normalise)
    val exact = recordedNames.contains(normalisedQuery)
    val contained =
      !exact && recordedNames.exists(entry => NameNormaliser.tokenContained(entry, normalisedQuery))

    val base =
      if (exact) policy.exactWeight
      else if (contained) policy.containmentWeight
      else 0.0

    val sharedAffiliations = shared(context, researcher.affiliations)
    val sharedCoauthors = shared(context, researcher.coauthorNames)
    val affiliationPart =
      math.min(policy.affiliationCap, policy.affiliationBonus * sharedAffiliations.size)
    val coauthorPart = math.min(policy.coauthorCap, policy.coauthorBonus * sharedCoauthors.size)

    val matchKind =
      if (exact) "exact"
      else if (contained) "token-containment"
      else if (affiliationPart > 0.0 || coauthorPart > 0.0) "context-only"
      else "none"

    val confidence =
      if (base == 0.0) 0.0
      else round(math.min(1.0, base + affiliationPart + coauthorPart))

    ResolvedCandidate(
      researcher,
      confidence,
      matchedName = if (exact) researcher.displayName else name,
      matchKind = matchKind,
      sharedContext = (sharedAffiliations ++ sharedCoauthors).sorted
    )
  }

  /** The context values named inside the user text, compared case-insensitively. */
  private def shared(query: String, context: Vector[String]): Vector[String] = {
    val normalisedQuery = " " + NameNormaliser.normalise(query) + " "
    context
      .filter(value => value != null && value.trim.nonEmpty)
      .filter(value => normalisedQuery.contains(" " + NameNormaliser.normalise(value) + " "))
      .distinct
  }

  private def round(value: Double): Double = math.round(value * 1000000.0) / 1000000.0

  private def format(value: Double): String =
    String.format(java.util.Locale.ROOT, "%.3f", Double.box(value))
}

object ResearcherResolverAgent {

  /** The prompt version recorded on every resolution set. */
  val PromptVersion: String = "phase-09-resolver-1"

  /** Build a resolver over `researchers`. */
  def overDirectory(
      researchers: Vector[DirectoryResearcher],
      policy: ResolutionPolicy = ResolutionPolicy.Default
  ): ResearcherResolverAgent =
    new ResearcherResolverAgent(InMemoryResearcherDirectory(researchers), policy)
}
