package dev.scholarchain.spark.model

/** An inclusive year window that scopes every Phase 6 job.
  *
  * The window is configuration, never a literal at a call site: a job receives one, writes its two
  * bounds into every row it emits, and names its tables after it. Nothing here reads a clock, so a
  * record can never carry an observation time that a re-run would change.
  *
  * The type is named `GraphWindow`, not `Window`, because this module also uses Apache Spark's
  * `org.apache.spark.sql.expressions.Window` for `row_number()`/aggregation specs; two types with
  * the same simple name in one module is how a wrong import silently changes a query.
  *
  * The constructor does not throw - [[GraphWindow.problems]] reports an inverted window instead, so
  * a bad configuration surfaces as a reported failure rather than an exception inside a Spark
  * closure.
  */
final case class GraphWindow(startYear: Int, endYear: Int) {

  /** True when `year` lies inside the window. */
  def contains(year: Int): Boolean = year >= startYear && year <= endYear

  /** True when the window is well formed: a start that does not exceed the end. */
  def isValid: Boolean = startYear <= endYear

  /** A configuration problem, or `None` when the window is well formed. */
  def problems: Option[String] =
    if (isValid) None
    else Some("window start " + startYear + " exceeds end " + endYear)

  /** A stable, filesystem-safe label such as `w1900-2026`, used in table names. */
  def label: String = "w" + startYear + "-" + endYear
}

object GraphWindow {

  /** Validate an arbitrary pair of bounds without throwing. */
  def validated(startYear: Int, endYear: Int): Either[String, GraphWindow] = {
    val window = GraphWindow(startYear, endYear)
    window.problems match {
      case None => Right(window)
      case Some(problem) => Left(problem)
    }
  }
}
