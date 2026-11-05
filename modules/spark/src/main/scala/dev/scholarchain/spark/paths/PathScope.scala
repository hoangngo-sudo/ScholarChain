package dev.scholarchain.spark.paths

import dev.scholarchain.spark.metrics.IdentityScope

/** The scope a path query runs in, plus the scope's population and adjacency as the search needs
  * them.
  *
  * **One query, one scope.** A [[PathQuerySet]] names exactly one [[IdentityScope]]. There is
  * deliberately no method that returns a path mixing the two scopes and no default scope, because a
  * path that leaves `resolved-only` and re-enters it through a disputed mention is a different
  * claim from a path inside `resolved-only`. The scope is part of the input, part of every result
  * row and part of every table name.
  *
  * @param name
  *   `resolved-only` or `including-provisional` ([[IdentityScope]])
  * @param populations
  *   one row per **distinct** id of the scope with the number of scope nodes carrying it
  *   (`occurrences`). Exactly one row per id, so the endpoint-presence test is one bounded lookup
  *   and a doubly assigned id is visible as `occurrences > 1` rather than silently resolved to
  *   whichever node the join happened to return
  * @param adjacency
  *   the scope's undirected edge set as **two directed rows per edge**, `fromId` → `toId`. It is
  *   the scope's own edge set: in `resolved-only` the edges whose endpoint statuses are both
  *   `resolved`, in `including-provisional` every coauthorship edge
  */
final case class PathScope(
    name: String,
    populations: org.apache.spark.sql.DataFrame,
    adjacency: org.apache.spark.sql.DataFrame
) {

  if (!IdentityScope.isDefined(name)) {
    throw new IllegalArgumentException(
      "unknown identity scope '" + name + "'; expected one of " + IdentityScope.values.mkString(
        ", "
      )
    )
  }
}
