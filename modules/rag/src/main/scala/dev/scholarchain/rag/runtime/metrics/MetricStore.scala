package dev.scholarchain.rag.runtime.metrics

/** The read-only port the metrics agent uses.
  *
  * The port knows three reads and no writes: a per-researcher metric lookup, a bounded ranking over
  * one metric, and the run/catalogue metadata that describes the dataset. A live implementation
  * will read the Phase 6 exported tables; [[InMemoryMetricStore]] is the local implementation and
  * returns values the fixture states verbatim.
  *
  * Every read returns [[MetricQueryResult]] so the caller can tell a metric that was measured to be
  * absent from one that was never asked for.
  */
trait MetricStore {

  /** Read the named metrics for the named researchers. */
  def metrics(query: MetricQuery): Either[MetricError, MetricQueryResult]

  /** Rank researchers by one metric, descending, at most `limit` rows.
    *
    * A ranking is measured over the whole stored population that matches the filter, then cut to
    * `limit`; `MetricQueryResult` records how many were ranked so the answer can say "top N of M".
    */
  def rank(
      name: MetricName,
      filter: MetricQueryFilter,
      limit: Int
  ): Either[MetricError, MetricQueryResult]

  /** The dataset-level description the runtime may quote (run id, version, coverage counts). */
  def catalogue: DatasetCatalogue
}

/** The dataset-level facts an answer is allowed to state.
  *
  * These are not derived by the runtime; they are recorded by the producing run. `null` is
  * prohibited in favour of `Option`, so a count the run did not record is missing rather than zero.
  */
final case class DatasetCatalogue(
    runId: String,
    metricVersion: String,
    policyVersion: String,
    windowStartYear: Int,
    windowEndYear: Int,
    resolvedResearcherCount: Long,
    provisionalResearcherCount: Long,
    researcherNodeCount: Long,
    workCount: Long,
    coauthorshipEdgeCount: Long,
    communityCount: Long,
    componentCount: Long,
    caveat: String
)
