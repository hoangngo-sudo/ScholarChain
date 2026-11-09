package dev.scholarchain.rag.runtime.plan

/** The closed set of operations a user question may map onto.
  *
  * A plan can name one of these and nothing else. The type is the allow-list: there is no
  * `Other(String)` case, no raw-query case and no case that carries user-supplied query text into a
  * database call. Adding an operation is a source edit that a reviewer can see, which is the whole
  * point of the closed enumeration.
  *
  * `wireName` is the stable string used in plans, prompts, audit records and tests. It is never
  * derived from the case name so that a later rename cannot silently change a stored audit value.
  */
sealed trait QueryOperation extends Product with Serializable {

  /** The stable operation name used in plans, prompts and audit records. */
  def wireName: String

  /** Whether this operation needs at least one resolved researcher to mean anything. */
  def requiresResearcher: Boolean

  /** Whether this operation produces a path between two researchers. */
  def requiresTwoResearchers: Boolean
}

object QueryOperation {

  /** Rank researchers by stored collaboration metrics. */
  case object ResearcherRanking extends QueryOperation {
    val wireName: String = "researcher-ranking"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Report a researcher's collaboration counts, team size and weighted degree. */
  case object CollaborationCounts extends QueryOperation {
    val wireName: String = "collaboration-counts"
    val requiresResearcher: Boolean = true
    val requiresTwoResearchers: Boolean = false
  }

  /** Report direct collaborators of a researcher. */
  case object DirectCollaborators extends QueryOperation {
    val wireName: String = "direct-collaborators"
    val requiresResearcher: Boolean = true
    val requiresTwoResearchers: Boolean = false
  }

  /** Find a shortest coauthorship path between two researchers. */
  case object ShortestPath extends QueryOperation {
    val wireName: String = "shortest-path"
    val requiresResearcher: Boolean = true
    val requiresTwoResearchers: Boolean = true
  }

  /** Report the connected component of a researcher. */
  case object Components extends QueryOperation {
    val wireName: String = "components"
    val requiresResearcher: Boolean = true
    val requiresTwoResearchers: Boolean = false
  }

  /** Compare or describe communities. */
  case object Communities extends QueryOperation {
    val wireName: String = "communities"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Rank researchers by a structural bridge measure, or explain one researcher's bridge score. */
  case object BridgeRanking extends QueryOperation {
    val wireName: String = "bridge-ranking"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Compare a metric between two time windows. */
  case object TemporalComparison extends QueryOperation {
    val wireName: String = "temporal-comparison"
    val requiresResearcher: Boolean = true
    val requiresTwoResearchers: Boolean = false
  }

  /** Rank researchers by their k-core shell. */
  case object CoreRanking extends QueryOperation {
    val wireName: String = "core-ranking"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Retrieve descriptive semantic context for a topic, institution or researcher. */
  case object SemanticExplanation extends QueryOperation {
    val wireName: String = "semantic-explanation"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Diagnostics only: explain the graph structure of the stored dataset. */
  case object DatasetSummary extends QueryOperation {
    val wireName: String = "dataset-summary"
    val requiresResearcher: Boolean = false
    val requiresTwoResearchers: Boolean = false
  }

  /** Every operation, in a fixed order. */
  val All: Vector[QueryOperation] = Vector(
    ResearcherRanking,
    CollaborationCounts,
    DirectCollaborators,
    ShortestPath,
    Components,
    Communities,
    BridgeRanking,
    TemporalComparison,
    CoreRanking,
    SemanticExplanation,
    DatasetSummary
  )

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)

  /** Resolve a stable operation name, or `None` when it is not allow-listed. */
  def fromWireName(name: String): Option[QueryOperation] =
    if (name == null) None else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))
}
