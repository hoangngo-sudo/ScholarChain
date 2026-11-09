package dev.scholarchain.services.http

/** The route groups a deployment can expose.
  *
  * A role is a launch-time filter over one route table. It is how a single codebase is deployed as
  * query, jobs, evidence, graph, explain and operations services with separate scaling and resource
  * policies without duplicating a route.
  */
sealed trait ServiceRole {

  def name: String

  def groups: Set[String]

  final def allows(group: String): Boolean = groups.contains(group)
}

object ServiceRole {

  val QueryGroup: String = "query"
  val JobsGroup: String = "jobs"
  val EvidenceGroup: String = "evidence"
  val GraphGroup: String = "graph"
  val ExplainGroup: String = "explain"
  val OpsGroup: String = "ops"

  private def role(nameValue: String, groupValues: Set[String]): ServiceRole =
    new ServiceRole {
      val name: String = nameValue
      val groups: Set[String] = groupValues
    }

  val All: ServiceRole =
    role("all", Set(QueryGroup, JobsGroup, EvidenceGroup, GraphGroup, ExplainGroup, OpsGroup))
  val Query: ServiceRole = role("query", Set(QueryGroup))
  val Jobs: ServiceRole = role("jobs", Set(JobsGroup))
  val Evidence: ServiceRole = role("evidence", Set(EvidenceGroup))
  val Graph: ServiceRole = role("graph", Set(GraphGroup))
  val Explain: ServiceRole = role("explain", Set(ExplainGroup))
  val Ops: ServiceRole = role("ops", Set(OpsGroup))

  val known: Vector[ServiceRole] = Vector(All, Query, Jobs, Evidence, Graph, Explain, Ops)

  /** Resolve a role name, or `None`. */
  def fromName(name: String): Option[ServiceRole] = {
    val normalised = Option(name).getOrElse("").trim.toLowerCase(java.util.Locale.ROOT)
    known.find(_.name == normalised)
  }

  /** Resolve `--role=<name>` or a bare positional role argument. */
  def fromArgs(args: Array[String]): Either[String, ServiceRole] = {
    val values = Option(args).getOrElse(Array.empty[String]).toVector
    values.collectFirst {
      case value if value.startsWith("--role=") => value.substring("--role=".length)
    } match {
      case Some(name) => fromName(name).toRight("unknown --role: " + name.take(32))
      case None =>
        values.headOption match {
          case None => Right(All)
          case Some(value) => fromName(value).toRight("unknown role: " + value.take(32))
        }
    }
  }
}
