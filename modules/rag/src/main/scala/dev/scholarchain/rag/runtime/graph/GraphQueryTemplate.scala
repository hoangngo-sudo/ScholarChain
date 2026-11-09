package dev.scholarchain.rag.runtime.graph

/** The closed set of graph reads the runtime may perform.
  *
  * ## Why templates rather than query strings
  *
  * A user question must never become database code. The runtime therefore does not build Cypher
  * from text at all: it chooses one template from this enumeration, and the template resolves to a
  * **constant** parameterised query held by the graph adapter. The only things that vary are the
  * bound parameter values (researcher ids, a depth, a limit), and each parameter is validated
  * before it is bound.
  *
  * ## Parameters
  *
  * A template declares the parameters it accepts, their kind and their bounds. A call that names a
  * parameter the template does not declare, or omits one it requires, is refused by
  * [[GraphQueryTemplate.validate]] before any store is touched.
  */
sealed trait GraphQueryTemplate extends Product with Serializable {

  /** The stable template name used in plans, evidence and audit records. */
  def wireName: String

  /** The parameters this template requires, in order. */
  def parameters: Vector[TemplateParameter]

  /** The maximum depth this template may traverse. */
  def maxDepth: Int

  /** The maximum number of results this template may return. */
  def maxResults: Int

  /** Validate `bindings` against this template's declared parameters. */
  def validate(bindings: Map[String, TemplateValue]): Either[String, Unit] =
    GraphQueryTemplate.validateAgainst(this, bindings)
}

/** One declared template parameter. */
sealed trait TemplateParameter extends Product with Serializable {

  /** The parameter name used in the binding map. */
  def name: String
}

object TemplateParameter {

  /** A required or optional stable researcher id. */
  final case class ResearcherId(name: String, optional: Boolean = false) extends TemplateParameter

  /** A required or optional bounded integer (depth, limit). */
  final case class BoundedInt(name: String, minimum: Int, maximum: Int) extends TemplateParameter

  /** An optional free-text filter value, bound as data and never as query text. */
  final case class FilterValue(name: String) extends TemplateParameter
}

/** The value bound to a [[TemplateParameter]]. */
sealed trait TemplateValue extends Product with Serializable

object TemplateValue {

  /** A stable researcher id. */
  final case class Researcher(id: String) extends TemplateValue

  /** A bounded integer. */
  final case class IntValue(value: Int) extends TemplateValue

  /** A filter value bound as data. */
  final case class Filter(value: String) extends TemplateValue
}

object GraphQueryTemplate {

  /** The coauthorship edge type every template traverses. */
  val EdgeType: String = "COAUTHORED_WITH"

  /** Direct collaborators of one researcher. */
  case object DirectCollaborators extends GraphQueryTemplate {
    val wireName: String = "direct-collaborators"
    val parameters: Vector[TemplateParameter] =
      Vector(
        TemplateParameter.ResearcherId("researcherId"),
        TemplateParameter.BoundedInt("limit", 1, 100)
      )
    val maxDepth: Int = 1
    val maxResults: Int = 100
  }

  /** A shortest coauthorship path between two researchers, bounded in hops. */
  case object ShortestPath extends GraphQueryTemplate {
    val wireName: String = "shortest-path"
    val parameters: Vector[TemplateParameter] = Vector(
      TemplateParameter.ResearcherId("fromId"),
      TemplateParameter.ResearcherId("toId"),
      TemplateParameter.BoundedInt("maxDepth", 1, 6),
      TemplateParameter.BoundedInt("limit", 1, 20)
    )
    val maxDepth: Int = 6
    val maxResults: Int = 20
  }

  /** The neighbours of a researcher, for neighbourhood context. */
  case object Neighbourhood extends GraphQueryTemplate {
    val wireName: String = "neighbourhood"
    val parameters: Vector[TemplateParameter] = Vector(
      TemplateParameter.ResearcherId("researcherId"),
      TemplateParameter.BoundedInt("limit", 1, 100)
    )
    val maxDepth: Int = 2
    val maxResults: Int = 100
  }

  /** Every template, in a fixed order. */
  val All: Vector[GraphQueryTemplate] = Vector(DirectCollaborators, ShortestPath, Neighbourhood)

  /** The stable names, in fixed order. */
  val wireNames: Vector[String] = All.map(_.wireName)

  /** Resolve a stable template name, or `None`. */
  def fromWireName(name: String): Option[GraphQueryTemplate] =
    if (name == null) None else All.find(_.wireName == name.toLowerCase(java.util.Locale.ROOT))

  /** Validate a binding map against `template`.
    *
    * Refused: an undeclared parameter, a missing required parameter, a blank researcher id, a
    * non-stable id, an integer outside its declared bounds and a filter value that fails
    * [[FilterValuePolicy]]. The returned string is the audit reason.
    */
  def validateAgainst(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue]
  ): Either[String, Unit] = {
    if (template == null) return Left("no graph template was selected")
    if (bindings == null) return Left("no parameter bindings were supplied")

    val declared = template.parameters.map(_.name).toSet
    val undeclared = bindings.keys.filterNot(declared.contains).toVector.sorted
    if (undeclared.nonEmpty)
      return Left(
        "template '" + template.wireName + "' does not accept parameter(s) " +
          undeclared.mkString(", ")
      )

    val problems = Vector.newBuilder[String]
    template.parameters.foreach {
      case parameter: TemplateParameter.ResearcherId =>
        bindings.get(parameter.name) match {
          case None if !parameter.optional =>
            problems += "missing parameter '" + parameter.name + "'"
          case None => ()
          case Some(TemplateValue.Researcher(id)) => checkResearcherId(parameter.name, id, problems)
          case Some(_) =>
            problems += "parameter '" + parameter.name + "' must be a researcher id"
        }
      case parameter: TemplateParameter.BoundedInt =>
        bindings.get(parameter.name) match {
          case None => problems += "missing parameter '" + parameter.name + "'"
          case Some(TemplateValue.IntValue(value)) =>
            if (value < parameter.minimum || value > parameter.maximum)
              problems += "parameter '" + parameter.name + "' = " + value.toString + " is outside " +
                parameter.minimum.toString + ".." + parameter.maximum.toString
          case Some(_) =>
            problems += "parameter '" + parameter.name + "' must be an integer"
        }
      case parameter: TemplateParameter.FilterValue =>
        bindings.get(parameter.name) match {
          case None => ()
          case Some(TemplateValue.Filter(value)) =>
            FilterValuePolicy.check(parameter.name, value, problems)
          case Some(_) =>
            problems += "parameter '" + parameter.name + "' must be a filter value"
        }
    }
    val found = problems.result()
    if (found.isEmpty) Right(()) else Left(found.mkString("; "))
  }

  private def checkResearcherId(
      name: String,
      id: String,
      problems: scala.collection.mutable.Builder[String, Vector[String]]
  ): Unit =
    if (id == null || id.trim.isEmpty) problems += "parameter '" + name + "' is blank"
    else if (!isStableResearcherId(id))
      problems += "parameter '" + name + "' is not a ScholarChain stable id"
    else ()

  /** A publisher suffix must be absent and the value must match `sch1:` + 64 hex characters. */
  def isStableResearcherId(id: String): Boolean =
    id != null && StableResearcherIdPattern.matches(id)

  private val StableResearcherIdPattern = "^sch1:[0-9a-f]{64}$".r
}

/** The rule a free-text filter value must satisfy before it is bound.
  *
  * A filter is bound as data, so it cannot alter the query shape. It is still checked for length
  * and for control characters, and a value that looks like query syntax is refused rather than
  * passed to the store, so an attempt is visible.
  */
object FilterValuePolicy {

  /** The longest filter value. */
  val MaxLength: Int = 120

  /** Query-syntax markers a filter value may not contain. */
  val Forbidden: Vector[String] =
    Vector("(", ")", "{", "}", "[", "]", "`", ";", "\\", "$", "<", ">")

  /** Check `value` for `parameter`, appending any problem to `problems`. */
  def check(
      parameter: String,
      value: String,
      problems: scala.collection.mutable.Builder[String, Vector[String]]
  ): Unit =
    if (value == null || value.trim.isEmpty) problems += "parameter '" + parameter + "' is blank"
    else if (value.length > MaxLength)
      problems += "parameter '" + parameter + "' is longer than " + MaxLength.toString + " characters"
    else if (value.exists(ch => Character.isISOControl(ch)))
      problems += "parameter '" + parameter + "' contains control characters"
    else if (Forbidden.exists(marker => value.contains(marker)))
      problems += "parameter '" + parameter + "' contains query syntax characters"
    else ()
}
