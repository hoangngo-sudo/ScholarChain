package dev.scholarchain.spark.community

import dev.scholarchain.spark.metrics.IdentityScope

/** The scope check of the community module, and the table-name rule.
  *
  * There is no scope value type here because [[IdentityScope]] already is the closed set; this
  * object exists so the community module has exactly **one** place that validates a scope name and
  * one place that forms a window- and scope-qualified table name. Guessing which scope was meant
  * would silently mix two claims: a community in `resolved-only` is a set of Phase 5 identity
  * claims joined by resolved coauthorship edges, while a community in `including-provisional` may
  * be joined through a provisional node, which is a disputed mention and never a verified distinct
  * researcher.
  */
object CommunityScope {

  /** The scope name as given, or an exception naming the closed set.
    *
    * @throws IllegalArgumentException
    *   when the name is not a member of [[IdentityScope.values]]
    */
  def require(scope: String): String = {
    if (!IdentityScope.isDefined(scope)) {
      throw new IllegalArgumentException(
        "unknown identity scope '" + scope + "'; expected one of " +
          IdentityScope.values.mkString(", ")
      )
    }
    scope
  }

  /** The window- and scope-qualified table name, for example
    * `community-membership_w2000-2026_resolved-only`.
    */
  def tableName(prefix: String, windowLabel: String, scope: String): String = {
    require(scope)
    prefix + "_" + windowLabel + "_" + scope
  }
}
