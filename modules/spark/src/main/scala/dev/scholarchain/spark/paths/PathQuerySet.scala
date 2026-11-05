package dev.scholarchain.spark.paths

/** A bounded set of researcher-id pairs to answer with shortest paths.
  *
  * The input is a **set of pairs**, never a product: a query costs one bounded search per pair, so
  * the caller decides the scale. A pair may name an id that does not exist in the scope, the same
  * id twice, or two ids in different components; every such pair still produces exactly one result
  * row (see [[PathOutcome]]), because silently dropping a pair would make the result table an
  * unreliable record of what was asked.
  *
  * @param scope
  *   the one [[dev.scholarchain.spark.metrics.IdentityScope]] this set is answered in. There is no
  *   default and no way to answer one set in two scopes: a mixed-scope path is not a thing this API
  *   can express
  * @param pairs
  *   one row per pair, in [[PathSchemas.Query]] form
  */
final case class PathQuerySet(scope: String, pairs: org.apache.spark.sql.DataFrame) {

  if (!dev.scholarchain.spark.metrics.IdentityScope.isDefined(scope)) {
    throw new IllegalArgumentException(
      "unknown identity scope '" + scope + "'; expected one of " +
        dev.scholarchain.spark.metrics.IdentityScope.values.mkString(", ")
    )
  }

  /** The number of distinct query keys; bounded but never collected, so it is a `count()`. */
  def size: Long = pairs.count()
}

object PathQueries {

  /** A pair set from explicit triples `(queryKey, sourceId, targetId)`.
    *
    * The triples are a **bounded** collection: a hand-checkable test or a CLI reads a small file.
    * This helper is for building an input, never for shipping a result; the build itself collects
    * nothing (see [[BoundedPathSearch.plan]]).
    */
  def fromPairs(
      session: org.apache.spark.sql.SparkSession,
      scope: String,
      pairs: Seq[(String, String, String)]
  ): PathQuerySet = {
    require(pairs.nonEmpty, "a path query set must contain at least one pair")
    val rows = pairs.map { case (key, source, target) =>
      org.apache.spark.sql.Row(key, source, target)
    }
    val frame = session.createDataFrame(
      session.sparkContext.parallelize(rows, 1),
      PathSchemas.Query
    )
    PathQuerySet(scope, frame)
  }
}
