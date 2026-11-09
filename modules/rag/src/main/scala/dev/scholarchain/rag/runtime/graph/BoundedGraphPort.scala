package dev.scholarchain.rag.runtime.graph

/** One coauthorship hop: two researchers, the edge weight and the works that support it.
  *
  * Every hop carries `supportingWorkIds`, so a path is never a bare list of names. The years are
  * the publication years of those supporting works, sorted ascending by the store; the runtime
  * never derives a year.
  */
final case class CoauthorHop(
    fromId: String,
    fromName: String,
    toId: String,
    toName: String,
    weight: Int,
    years: Vector[Int],
    supportingWorkIds: Vector[String]
)

/** A complete bounded path between two researchers. */
final case class CoauthorPath(
    fromId: String,
    toId: String,
    hops: Vector[CoauthorHop]
) {

  /** The path length in hops. */
  def depth: Int = hops.size

  /** The researcher ids along the path, endpoints included. */
  def nodeIds: Vector[String] =
    if (hops.isEmpty) Vector(fromId, toId) else (hops.head.fromId +: hops.map(_.toId))

  /** Every supporting work id along the path, de-duplicated in path order. */
  def supportingWorkIds: Vector[String] = hops.flatMap(_.supportingWorkIds).distinct

  /** The minimum and maximum publication year across the path, when known. */
  def yearRange: Option[(Int, Int)] = {
    val allYears = hops.flatMap(_.years)
    if (allYears.isEmpty) None else Some((allYears.min, allYears.max))
  }
}

/** The outcome of one bounded graph template call.
  *
  * `truncated` records that the store had more results than the template's result bound, so an
  * answer can say a path exists but more were found. `timedOut` is a measured wall-clock outcome,
  * never inferred; a timeout yields whatever hops were completed before the deadline and is
  * reported as incomplete rather than as "no path".
  */
final case class GraphQueryResult(
    template: GraphQueryTemplate,
    paths: Vector[CoauthorPath],
    truncated: Boolean,
    timedOut: Boolean,
    elapsedMillis: Long
) {

  /** Whether the call produced a complete answer within its bounds. */
  def isComplete: Boolean = !timedOut
}

/** The graph failure surface. */
sealed trait GraphError extends Product with Serializable {

  /** A human-readable description. Not a programmatic contract. */
  def message: String
}

object GraphError {

  /** The template or its bindings were refused before any store was touched. */
  final case class InvalidBinding(reason: String) extends GraphError {
    def message: String = "graph template refused: " + reason
  }

  /** The store has no such researcher node. */
  final case class UnknownNode(researcherId: String) extends GraphError {
    def message: String = "graph has no researcher node '" + researcherId + "'"
  }

  /** The store refused the read. */
  final case class StoreFailure(reason: String) extends GraphError {
    def message: String = "graph store failure: " + reason
  }
}

/** A clock the bounded port uses, injected so a timeout can be exercised deterministically. */
trait MonotonicClock {

  /** Milliseconds from an arbitrary origin. Only differences are meaningful. */
  def nowMillis(): Long
}

object MonotonicClock {

  /** The system monotonic clock, used in production. */
  val system: MonotonicClock = new MonotonicClock {
    def nowMillis(): Long = System.nanoTime() / 1000000L
  }

  /** A clock that advances only when told to, for tests. */
  final class Manual(startMillis: Long = 0L) extends MonotonicClock {
    private var current = startMillis
    def nowMillis(): Long = current
    def advance(millis: Long): Unit = current += millis
  }
}

/** The bounded graph port.
  *
  * A call names a [[GraphQueryTemplate]] and its bound parameters — never a query string. The port
  * enforces the template's depth and result bounds itself, so a caller cannot widen them, and it
  * reports a wall-clock timeout as a measured outcome.
  */
trait BoundedGraphPort {

  /** Run one template with its bindings. */
  def run(
      template: GraphQueryTemplate,
      bindings: Map[String, TemplateValue],
      timeoutMillis: Long
  ): Either[GraphError, GraphQueryResult]
}

object BoundedGraphPort {

  /** The largest timeout a call may request. */
  val MaxTimeoutMillis: Long = 5000L
}
