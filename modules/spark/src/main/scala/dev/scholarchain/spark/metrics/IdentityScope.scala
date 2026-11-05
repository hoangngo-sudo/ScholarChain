package dev.scholarchain.spark.metrics

/** The two identity scopes every researcher metric is reported in.
  *
  * Human decision **D1(b)** and identity rule **1a** require that resolved and provisional
  * identities stay distinguishable "in every node table, edge row, metric and ranking", and
  * condition **C1** of the second review round makes that the acceptance condition for S3. The
  * metrics table therefore has **two columns per metric**, one per scope, and never a single
  * "collaboration" figure that mixes them:
  *
  *   - [[ResolvedOnly]] — the population is the `resolved` researcher nodes only, and a coauthor
  *     relationship counts only when it relates two resolved nodes (a coauthorship edge with
  *     `identityProvenance = resolved`). A provisional node has **no** resolved-only value: the
  *     column is `null`, not zero, because the node is not in that population at all.
  *   - [[IncludingProvisional]] — the population is every row of
  *     [[dev.scholarchain.spark.graph.CanonicalTables.researcherNodes]], resolved and provisional,
  *     and every coauthorship edge counts, including `provisional` and `mixed` edges. A value in
  *     this scope is never a verified researcher-level match: a provisional node is a disputed
  *     mention, and a relationship involving one states only that a real work shows those mentions
  *     authoring together.
  *
  * Production code must never read `CanonicalTables.researchers` (the resolved-only slice) to
  * obtain the node population: that table silently omits provisional nodes, which is exactly the
  * defect C1 exists to prevent. The population is always
  * [[dev.scholarchain.spark.graph.CanonicalTables.researcherNodes]].
  *
  * These are plain `val`s in an `object`, not a Scala 3 `enum`, because `sparkAnalytics` is Scala
  * 2.12.21 only.
  */
object IdentityScope {

  /** Metrics over resolved nodes and resolved-only relationships. */
  val ResolvedOnly: String = "resolved-only"

  /** Metrics over every researcher node and every coauthorship edge. */
  val IncludingProvisional: String = "including-provisional"

  /** Every scope, in a fixed order, so counters and reports are deterministic. */
  val values: Vector[String] = Vector(ResolvedOnly, IncludingProvisional)

  /** True when `value` is one of [[values]]; a caller that sees `false` reports, it never guesses.
    */
  def isDefined(value: String): Boolean = values.contains(value)
}

/** The names of the six visible metric components, without a scope suffix.
  *
  * Every component stays its own column: there is deliberately no "collaboration score", no
  * weighted sum of these values and no single figure that could be mistaken for one. A consumer
  * reads one named component in one named scope through [[MetricColumns]].
  */
object MetricName {

  /** `P_r` — publication count: distinct in-window work records the node authored. */
  val PublicationCount: String = "publicationCount"

  /** `C_r` — distinct coauthor count. */
  val DistinctCoauthorCount: String = "distinctCoauthorCount"

  /** `T_r` — total coauthor occurrences: one per (coauthor, work) pair. */
  val TotalCoauthorOccurrences: String = "totalCoauthorOccurrences"

  /** `A_r` — average coauthors per work, `T_r / P_r`. */
  val AverageCoauthorsPerWork: String = "averageCoauthorsPerWork"

  /** `M_r` — maximum coauthors on one work. */
  val MaxCoauthorsOnOneWork: String = "maxCoauthorsOnOneWork"

  /** The sorted, distinct work ids responsible for [[MaxCoauthorsOnOneWork]]. */
  val MaxCoauthorsWorkIds: String = "maxCoauthorsWorkIds"

  /** True when the cap in [[MetricsConfig.maxWorkIdLimit]] truncated the work-id list. */
  val MaxCoauthorsWorkIdsTruncated: String = "maxCoauthorsWorkIdsTruncated"

  /** `W_r` — weighted degree: the sum of `jointPublicationCount` over the node's edges. */
  val WeightedDegree: String = "weightedDegree"

  /** Every metric name, in a fixed order. */
  val values: Vector[String] =
    Vector(
      PublicationCount,
      DistinctCoauthorCount,
      TotalCoauthorOccurrences,
      AverageCoauthorsPerWork,
      MaxCoauthorsOnOneWork,
      MaxCoauthorsWorkIds,
      MaxCoauthorsWorkIdsTruncated,
      WeightedDegree
    )
}

/** The one way to obtain a metric column name.
  *
  * A column exists only for a pair of a known [[MetricName]] and a known [[IdentityScope]]; any
  * other request throws. There is no helper that returns an unsuffixed (that is, silently mixed)
  * column, so a reader cannot accidentally obtain a number whose scope is unstated: the only way to
  * name a metric is to choose a scope.
  *
  * `MetricColumns.column(MetricName.WeightedDegree, IdentityScope.ResolvedOnly)` is
  * `weightedDegreeResolvedOnly`; the other scope gives `weightedDegreeIncludingProvisional`.
  */
object MetricColumns {

  private val suffixes: Vector[(String, String)] =
    Vector(
      IdentityScope.ResolvedOnly -> "ResolvedOnly",
      IdentityScope.IncludingProvisional -> "IncludingProvisional"
    )

  /** The column name of one metric in one scope.
    *
    * @throws IllegalArgumentException
    *   when the metric or the scope is not a member of its closed set, because guessing would
    *   produce a column that does not mean what the caller assumed
    */
  def column(metric: String, scope: String): String = {
    if (!MetricName.values.contains(metric)) {
      throw new IllegalArgumentException(
        "unknown metric name '" + metric + "'; expected one of " + MetricName.values.mkString(", ")
      )
    }
    suffixes.find(entry => entry._1 == scope) match {
      case Some(entry) => metric + entry._2
      case None =>
        throw new IllegalArgumentException(
          "unknown identity scope '" + scope + "'; expected one of " +
            IdentityScope.values.mkString(", ")
        )
    }
  }

  /** The resolved-only column of one metric. */
  def resolvedOnly(metric: String): String = column(metric, IdentityScope.ResolvedOnly)

  /** The including-provisional column of one metric. */
  def includingProvisional(metric: String): String =
    column(metric, IdentityScope.IncludingProvisional)

  /** Every metric column, metric-major, resolved-only first. */
  val all: Vector[String] =
    for {
      metric <- MetricName.values
      scope <- suffixes.map(entry => entry._1)
    } yield column(metric, scope)
}
