package dev.scholarchain.spark.model

/** The closed vocabulary of node and edge kinds the canonical tables can hold.
  *
  * These codes are the wire contract of every table name, counter name and later export column, so
  * they are constants rather than ad-hoc string literals at call sites. They are plain `val`s in
  * `object`s, not a Scala 3 `enum`, because `sparkAnalytics` is Scala 2.12.21 only.
  */
object EntityKind {

  /** A resolved person node, created only from a Phase 5 `identity-cluster` record. */
  val Researcher: String = "researcher"

  /** A bibliographic work node, one per Phase 4 source record (no work merge exists). */
  val Work: String = "work"

  val Venue: String = "venue"

  val Institution: String = "institution"

  val Topic: String = "topic"

  /** An author observation that has no accepted identity claim. Not a person node. */
  val AuthorMention: String = "author-mention"

  /** The `AUTHORED` relation between a mention and a work. */
  val AuthoredEdge: String = "authored-edge"

  /** Every kind, in a fixed order, so counters and reports are deterministic. */
  val values: Vector[String] =
    Vector(Researcher, Work, Venue, Institution, Topic, AuthorMention, AuthoredEdge)
}

/** The relation names used by the graph layer. */
object Relation {

  /** An author mention (resolved or not) wrote a work. */
  val Authored: String = "AUTHORED"
}

/** What the author endpoint of an `AUTHORED` edge points at.
  *
  * The distinction is the whole point of preserving unresolved mentions: an edge whose author did
  * not resolve still records that the mention wrote the work, and it is never silently rewritten as
  * a person edge.
  */
object AuthorKind {

  /** The endpoint is a canonical researcher node (`authorId` is an identity id). */
  val Researcher: String = "RESEARCHER"

  /** The endpoint is the author mention itself (`authorId` is the mention id). */
  val UnresolvedMention: String = "UNRESOLVED_MENTION"

  val values: Vector[String] = Vector(Researcher, UnresolvedMention)
}

/** Whether an author mention carries an accepted identity claim. */
object ResolutionStatus {

  val Resolved: String = "RESOLVED"

  val Unresolved: String = "UNRESOLVED"

  val values: Vector[String] = Vector(Resolved, Unresolved)
}
