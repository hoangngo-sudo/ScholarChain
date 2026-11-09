package dev.scholarchain.rag.runtime.plan

/** A single inclusive publication-year window used by a plan.
  *
  * Years are plain integers with no clock: the planner never invents "this year", so a plan is
  * reproducible from its own text. `start <= end` is enforced by [[PublicationYearWindow.parse]],
  * and an impossible window is a typed rejection rather than a silently swapped pair.
  */
final case class PublicationYearWindow(start: Int, end: Int) {

  /** True when `year` falls inside the inclusive window. */
  def contains(year: Int): Boolean = year >= start && year <= end

  /** Deterministic rendering, `start-end`. */
  def render: String = start.toString + "-" + end.toString
}

object PublicationYearWindow {

  /** The largest year any dataset may carry. A later year is treated as a typo. */
  val MaxYear: Int = 2100

  /** The smallest year the bibliographic datasets contain. */
  val MinYear: Int = 1800

  /** Build a window, rejecting an inverted or out-of-range pair. */
  def parse(start: Int, end: Int): Either[String, PublicationYearWindow] =
    if (start < MinYear || end > MaxYear)
      Left(
        "year window " + start.toString + "-" + end.toString + " is outside " +
          MinYear.toString + "-" + MaxYear.toString
      )
    else if (start > end)
      Left("year window start " + start.toString + " is after end " + end.toString)
    else Right(PublicationYearWindow(start, end))
}
