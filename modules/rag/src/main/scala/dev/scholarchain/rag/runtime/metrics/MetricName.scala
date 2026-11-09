package dev.scholarchain.rag.runtime.metrics

/** The stored metrics a plan may request, as a closed enumeration.
  *
  * Every name is one measure the Phase 6 metric store actually holds (see
  * `spark/metrics/MetricsSchemas.ResearcherMetric`, `bridge/BridgeSchemas`, `community`,
  * `components` and `core`). The runtime never derives a metric from another: a value is read,
  * quoted, and attributed. A measure that the store does not hold is simply absent from this
  * enumeration, so a question about it is refused rather than answered with a guess.
  *
  * `scope` says whether the measure is reported per identity population. The Phase 6 rules (C1)
  * require resolved-only and including-provisional figures to be reported separately, so a scoped
  * metric always carries both columns when both exist, and the runtime never merges them.
  */
sealed trait MetricName extends Product with Serializable {

  /** The stable name used in plans, evidence and audit records. */
  def wireName: String

  /** Whether the metric is reported per identity scope. */
  def isScoped: Boolean
}

object MetricName {

  /** Number of publications a researcher authored. */
  case object PublicationCount extends MetricName {
    val wireName: String = "publication-count"
    val isScoped: Boolean = true
  }

  /** Number of distinct coauthors. */
  case object DistinctCoauthors extends MetricName {
    val wireName: String = "distinct-coauthors"
    val isScoped: Boolean = true
  }

  /** Total coauthor occurrences (sum of team size minus one over all works). */
  case object TotalCoauthorOccurrences extends MetricName {
    val wireName: String = "total-coauthor-occurrences"
    val isScoped: Boolean = true
  }

  /** Mean coauthors per work. */
  case object AverageCoauthorsPerWork extends MetricName {
    val wireName: String = "average-coauthors-per-work"
    val isScoped: Boolean = true
  }

  /** The largest team the researcher appeared on. */
  case object MaxTeamSize extends MetricName {
    val wireName: String = "max-team-size"
    val isScoped: Boolean = true
  }

  /** The sum of edge weights incident to the researcher (repeated collaborations). */
  case object WeightedDegree extends MetricName {
    val wireName: String = "weighted-degree"
    val isScoped: Boolean = true
  }

  /** The connected component the researcher belongs to. */
  case object ComponentId extends MetricName {
    val wireName: String = "component-id"
    val isScoped: Boolean = true
  }

  /** The community the researcher belongs to. */
  case object CommunityId extends MetricName {
    val wireName: String = "community-id"
    val isScoped: Boolean = true
  }

  /** The structural bridge score. */
  case object BridgeScore extends MetricName {
    val wireName: String = "bridge-score"
    val isScoped: Boolean = true
  }

  /** The researcher's k-core shell. */
  case object Coreness extends MetricName {
    val wireName: String = "coreness"
    val isScoped: Boolean = true
  }

  /** The publication year window the metrics were computed over. */
  case object YearWindow extends MetricName {
    val wireName: String = "year-window"
    val isScoped: Boolean = false
  }

  /** The number of researchers in a community. */
  case object CommunitySize extends MetricName {
    val wireName: String = "community-size"
    val isScoped: Boolean = true
  }

  /** The number of edges that leave a community. */
  case object CommunityCrossEdges extends MetricName {
    val wireName: String = "community-cross-edges"
    val isScoped: Boolean = true
  }

  /** The number of researchers in a connected component. */
  case object ComponentSize extends MetricName {
    val wireName: String = "component-size"
    val isScoped: Boolean = true
  }

  /** Every metric, in a fixed order. */
  val All: Vector[MetricName] = Vector(
    PublicationCount,
    DistinctCoauthors,
    TotalCoauthorOccurrences,
    AverageCoauthorsPerWork,
    MaxTeamSize,
    WeightedDegree,
    ComponentId,
    CommunityId,
    BridgeScore,
    Coreness,
    YearWindow,
    CommunitySize,
    CommunityCrossEdges,
    ComponentSize
  )

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)

  /** Resolve a stable metric name, or `None` when it is not stored. */
  def fromWireName(name: String): Option[MetricName] =
    if (name == null) None else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))
}
