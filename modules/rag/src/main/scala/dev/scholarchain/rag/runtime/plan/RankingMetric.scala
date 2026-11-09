package dev.scholarchain.rag.runtime.plan

/** A ranking metric that a plan may request.
  *
  * Each metric names a column or a measure the metric store actually holds. The runtime never
  * invents a composite score: a composite would have to declare its components, normalisation,
  * weights and missing-data behaviour, and the Phase 9 work order allows one only when all of that
  * is explicit. This phase therefore offers only the documented single measures.
  */
sealed trait RankingMetric extends Product with Serializable {

  /** The stable metric name used in plans, prompts and audit records. */
  def wireName: String

  /** The stored metric key this measure reads, in [[dev.scholarchain.rag.runtime.metrics]]. */
  def storedMetric: String
}

object RankingMetric {

  /** Most distinct coauthors. */
  case object DistinctCoauthors extends RankingMetric {
    val wireName: String = "distinct-coauthors"
    val storedMetric: String = "distinct-coauthors"
  }

  /** Strongest repeated collaboration, by weighted degree. */
  case object WeightedDegree extends RankingMetric {
    val wireName: String = "weighted-degree"
    val storedMetric: String = "weighted-degree"
  }

  /** Most publications. */
  case object PublicationCount extends RankingMetric {
    val wireName: String = "publication-count"
    val storedMetric: String = "publication-count"
  }

  /** Largest team on one work. */
  case object MaxTeamSize extends RankingMetric {
    val wireName: String = "max-team-size"
    val storedMetric: String = "max-team-size"
  }

  /** Highest structural bridge score. */
  case object BridgeScore extends RankingMetric {
    val wireName: String = "bridge-score"
    val storedMetric: String = "bridge-score"
  }

  /** Deepest k-core shell. */
  case object Coreness extends RankingMetric {
    val wireName: String = "coreness"
    val storedMetric: String = "coreness"
  }

  /** Every metric, in a fixed order. */
  val All: Vector[RankingMetric] =
    Vector(DistinctCoauthors, WeightedDegree, PublicationCount, MaxTeamSize, BridgeScore, Coreness)

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)

  /** Resolve a stable metric name, or `None` when it is not allow-listed. */
  def fromWireName(name: String): Option[RankingMetric] =
    if (name == null) None else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))
}
