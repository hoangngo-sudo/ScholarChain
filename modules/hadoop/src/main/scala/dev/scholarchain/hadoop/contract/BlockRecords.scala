package dev.scholarchain.hadoop.contract

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.SourceType

/** The set of block kinds Phase 4 emits. A kind is a fixed string, never free text. */
object BlockKind {

  /** Normalised full name, the primary blocking key. */
  val Name = "name"

  /** Normalised full name plus publication year. */
  val NameYear = "name-year"

  /** Initial string of the normalised name. */
  val Initials = "initials"

  /** Normalised name plus a bounded co-author context. */
  val Coauthor = "coauthor"

  /** Leading normalised title tokens. */
  val Title = "title"

  /** Normalised venue name plus year. */
  val Venue = "venue"

  /** Normalised affiliation string. */
  val Affiliation = "affiliation"

  /** All kinds, in emission order. */
  val All: Vector[String] = Vector(Name, NameYear, Initials, Coauthor, Title, Venue, Affiliation)
}

/** A blocking key definition produced by [[dev.scholarchain.hadoop.blocking.BlockingKeys]].
  *
  * `key` is an opaque but human-readable string. Its documented shape is
  * `"<kind>:<sourceCode>:<payload>"` (plus further colon-separated payload segments), so two
  * sources never share a key unless the caller deliberately turns the source segment off. `kind` is
  * one of [[BlockKind]].
  */
final case class BlockKey(key: String, kind: String, source: SourceType)

object BlockKey {

  implicit val rw: ReadWriter[BlockKey] = macroRW
}

/** One member assigned to one block.
  *
  * `memberId` is an author-mention id in Phase 4. `memberKind` names the entity class the id refers
  * to (`"author-mention"`), so a later order can block works or institutions without changing the
  * wire shape.
  */
final case class BlockMember(
    blockKey: String,
    memberId: String,
    memberKind: String,
    source: SourceType
)

object BlockMember {

  implicit val rw: ReadWriter[BlockMember] = macroRW
}
