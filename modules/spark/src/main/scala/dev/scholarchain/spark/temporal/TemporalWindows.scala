package dev.scholarchain.spark.temporal

import dev.scholarchain.spark.model.GraphWindow

/** Turns the `--temporal-windows` job argument into analysis windows.
  *
  * Periods are configuration, never literals in the analysis code (rubric SPARK-09: "the periods
  * are either one per year or come from configuration or job arguments"). Every form is resolved
  * against the run's own window, so no window can claim years the graph does not contain.
  *
  * Accepted forms:
  *
  *   - `halves` (the default): two windows, `[start, mid]` and `[mid + 1, end]`, with
  *     `mid = start + (end - start) / 2`;
  *   - `yearly`: one window per year, `[y, y]` for every year of the run window;
  *   - `every:N`: consecutive windows of `N` years from the run's start year; the last one is
  *     clipped to the end year;
  *   - an explicit list `Y1-Y2,Y3-Y4,...`: ascending, non-overlapping, each inside the run window.
  *
  * The result is never empty and is always ascending and non-overlapping, which is what
  * [[TemporalConfig.requireValid]] checks.
  */
object TemporalWindows {

  /** The default form, matching the windows used before the argument existed. */
  val Default: String = "halves"

  /** The largest number of windows a spec may produce; one run reruns every stage per window. */
  val MaxWindows: Int = 200

  /** Resolve a spec against the run window, or explain why it cannot be used. */
  def resolve(spec: String, run: GraphWindow): Either[String, Vector[GraphWindow]] = {
    val text = Option(spec).map(_.trim).getOrElse("")
    val resolved: Either[String, Vector[GraphWindow]] =
      if (text.isEmpty || text == "halves") Right(halves(run))
      else if (text == "yearly")
        Right((run.startYear to run.endYear).toVector.map(y => GraphWindow(y, y)))
      else if (text.startsWith("every:")) every(text.drop("every:".length), run)
      else explicit(text, run)
    resolved.flatMap(checked(_, run, text))
  }

  private def halves(run: GraphWindow): Vector[GraphWindow] = {
    val mid = run.startYear + (run.endYear - run.startYear) / 2
    Vector(GraphWindow(run.startYear, mid), GraphWindow(mid + 1, run.endYear))
      .filter(window => window.startYear <= window.endYear)
  }

  private def every(size: String, run: GraphWindow): Either[String, Vector[GraphWindow]] =
    scala.util.Try(size.trim.toInt).toOption.filter(_ > 0) match {
      case None => Left("every:N needs a positive whole number of years, found '" + size + "'")
      case Some(n) =>
        Right(
          (run.startYear to run.endYear by n).toVector
            .map(start => GraphWindow(start, math.min(start + n - 1, run.endYear)))
        )
    }

  private val Range = """^\s*(\d{4})\s*-\s*(\d{4})\s*$""".r

  private def explicit(text: String, run: GraphWindow): Either[String, Vector[GraphWindow]] = {
    val parts = text.split(",").toVector
    val parsed = parts.map {
      case Range(a, b) => Right(GraphWindow(a.toInt, b.toInt))
      case other => Left("'" + other.trim + "' is not a window; expected YYYY-YYYY")
    }
    parsed.collectFirst { case Left(problem) => problem } match {
      case Some(problem) =>
        Left(problem + " (forms: halves, yearly, every:N, or Y1-Y2,Y3-Y4)")
      case None => Right(parsed.collect { case Right(window) => window })
    }
  }

  private def checked(
      windows: Vector[GraphWindow],
      run: GraphWindow,
      spec: String
  ): Either[String, Vector[GraphWindow]] = {
    val invalid = windows.flatMap(window => window.problems.toVector)
    val outside =
      windows.filter(window => window.startYear < run.startYear || window.endYear > run.endYear)
    val overlapping = windows.zip(windows.drop(1)).filter { case (earlier, later) =>
      later.startYear <= earlier.endYear
    }
    if (windows.isEmpty) Left("temporal windows '" + spec + "' resolve to no window")
    else if (windows.size > MaxWindows)
      Left(
        "temporal windows '" + spec + "' resolve to " + windows.size + " windows; at most " +
          MaxWindows + " are allowed"
      )
    else if (invalid.nonEmpty) Left(invalid.mkString("; "))
    else if (outside.nonEmpty)
      Left(
        "window(s) " + outside.map(_.label).mkString(", ") + " fall outside the run window " +
          run.label
      )
    else if (overlapping.nonEmpty)
      Left(
        "windows must be ascending and non-overlapping: " +
          overlapping.map { case (a, b) => a.label + " / " + b.label }.mkString(", ")
      )
    else Right(windows)
  }
}
