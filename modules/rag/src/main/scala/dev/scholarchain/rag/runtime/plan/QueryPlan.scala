package dev.scholarchain.rag.runtime.plan

/** A typed, allow-listed plan derived from a user question.
  *
  * The plan is the only thing downstream stages consume. It contains no raw query string and no raw
  * database text: `researcherNames` are matched against the researcher directory, `topic`, `venue`
  * and `institution` are plain filter values bound as parameters by the graph templates, and
  * `operation` is a member of the closed [[QueryOperation]] enumeration.
  *
  * ## What a plan is not
  *
  * It is not a graph query. It cannot express a Cypher pattern, a vector request, an AWS operation
  * or a ranking formula. Turning a plan into work is the job of the typed agents in
  * [[dev.scholarchain.rag.runtime]], each of which accepts only the operations it implements.
  *
  * @param operation
  *   the allow-listed operation, or `None` when the question could not be classified
  * @param researcherNames
  *   researcher names the question mentions, in question order, de-duplicated, never blank
  * @param yearWindow
  *   optional inclusive publication window
  * @param comparisonWindow
  *   optional second window for [[QueryOperation.TemporalComparison]]
  * @param topic
  *   optional topic filter
  * @param venue
  *   optional venue filter
  * @param institution
  *   optional institution filter
  * @param rankingMetric
  *   optional ranking metric; defaulted per operation by the planner
  * @param topK
  *   maximum number of ranked results the plan asks for, always bounded
  * @param question
  *   the original user text, retained **only** for audit and quoting; no stage parses it again into
  *   work
  * @param rejected
  *   human-readable reasons the question could not be planned; a non-empty list means the plan is
  *   unexecutable and the workflow must abstain
  */
final case class QueryPlan(
    operation: Option[QueryOperation],
    researcherNames: Vector[String],
    yearWindow: Option[PublicationYearWindow],
    comparisonWindow: Option[PublicationYearWindow],
    topic: Option[String],
    venue: Option[String],
    institution: Option[String],
    rankingMetric: Option[RankingMetric],
    topK: Int,
    question: String,
    rejected: Vector[String]
) {

  /** Whether the plan can be executed. */
  def isExecutable: Boolean = operation.nonEmpty && rejected.isEmpty

  /** Whether the plan needs two distinct resolved researchers (a path question). */
  def needsTwoResearchers: Boolean =
    operation.exists(_.requiresTwoResearchers) && researcherNames.size >= 2

  /** A stable, deterministic rendering used in prompts, audit records and tests.
    *
    * The rendering carries `rejected` too, so an audit record of a refused plan says exactly why.
    */
  def render: String = {
    val head = Vector(
      "operation: " + operation.map(_.wireName).getOrElse("none"),
      "researcherNames: " + (if (researcherNames.isEmpty) "none"
                             else researcherNames.mkString(", ")),
      "yearWindow: " + yearWindow.map(_.render).getOrElse("none"),
      "comparisonWindow: " + comparisonWindow.map(_.render).getOrElse("none"),
      "topic: " + topic.getOrElse("none"),
      "venue: " + venue.getOrElse("none"),
      "institution: " + institution.getOrElse("none"),
      "rankingMetric: " + rankingMetric.map(_.wireName).getOrElse("none"),
      "topK: " + topK.toString
    )
    val rejections =
      if (rejected.isEmpty) Vector("rejected: none")
      else Vector("rejected: " + rejected.mkString("; "))
    (head ++ rejections).mkString("\n") + "\n"
  }
}

object QueryPlan {

  /** The largest number of ranked results a plan may request. */
  val MaxTopK: Int = 50

  /** The default number of ranked results. */
  val DefaultTopK: Int = 10

  /** The largest number of researcher names a plan may name. */
  val MaxResearcherNames: Int = 4

  /** The longest researcher name, topic, venue or institution a plan may carry. */
  val MaxFilterLength: Int = 120

  /** An unexecutable plan, carrying the reasons it could not be built. */
  def rejected(question: String, reasons: Vector[String]): QueryPlan =
    QueryPlan(
      operation = None,
      researcherNames = Vector.empty,
      yearWindow = None,
      comparisonWindow = None,
      topic = None,
      venue = None,
      institution = None,
      rankingMetric = None,
      topK = DefaultTopK,
      question = if (question == null) "" else question,
      rejected = if (reasons == null) Vector("no reason supplied") else reasons
    )
}
