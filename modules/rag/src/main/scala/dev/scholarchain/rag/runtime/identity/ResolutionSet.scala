package dev.scholarchain.rag.runtime.identity

/** The complete result of resolving every name a plan carried.
  *
  * `resolved` holds the names that reached a confident identity and `ambiguous` the names that
  * matched several plausible identities. `unresolved` names matched nothing. A workflow resumes
  * only when `resolved.size == requested.size`; otherwise it abstains and names the candidates.
  *
  * @param requested
  *   the names as the plan carried them, in plan order
  * @param resolutions
  *   one [[NameResolution]] per requested name, in the same order
  * @param policyVersion
  *   the resolver policy version that produced the decisions
  */
final case class ResolutionSet(
    requested: Vector[String],
    resolutions: Vector[NameResolution],
    policyVersion: String
) {

  /** The confident researchers, in request order, de-duplicated by canonical id. */
  def resolved: Vector[DirectoryResearcher] =
    resolutions.flatMap(_.matched).distinctBy(_.canonicalId)

  /** The names that matched several plausible identities. */
  def ambiguous: Vector[NameResolution] = resolutions.filter(_.isAmbiguous)

  /** The names that matched nothing. */
  def unresolved: Vector[NameResolution] =
    resolutions.filter(resolution => resolution.matched.isEmpty && resolution.candidates.isEmpty)

  /** Whether every requested name has exactly one confident identity. */
  def isComplete: Boolean =
    requested.nonEmpty && resolutions.size == requested.size && resolutions.forall(_.isResolved)

  /** A deterministic rendering for the prompt, the evidence bundle and the audit record. */
  def render: String = {
    val lines = resolutions.map { resolution =>
      resolution.matched match {
        case Some(researcher) =>
          "- " + resolution.name + " -> " + researcher.canonicalId + " (" +
            researcher.displayName + ") confidence=" + formatConfidence(resolution.confidence) +
            " scope=" + researcher.identityScope
        case None if resolution.candidates.nonEmpty =>
          "- " + resolution.name + " -> ambiguous: " +
            resolution.candidates
              .map(candidate =>
                candidate.researcher.canonicalId + " (" + candidate.researcher.displayName +
                  ", confidence=" + formatConfidence(candidate.confidence) + ")"
              )
              .mkString(" | ")
        case None =>
          "- " + resolution.name + " -> unresolved" +
            resolution.reason.map(reason => ": " + reason).getOrElse("")
      }
    }
    ("resolutionPolicyVersion: " + policyVersion + "\n" + lines.mkString("\n")).trim + "\n"
  }

  private def formatConfidence(value: Double): String =
    String.format(java.util.Locale.ROOT, "%.3f", Double.box(value))
}
