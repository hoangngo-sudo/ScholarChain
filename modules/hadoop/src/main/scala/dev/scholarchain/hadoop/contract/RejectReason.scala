package dev.scholarchain.hadoop.contract

/** A typed, in-memory transform failure.
  *
  * The Hadoop module never uses an exception as control flow. Every function that can refuse input
  * returns `Either[RejectReason, A]`; the orchestrating job (Order B2) turns the reason plus the
  * raw record into the serialised [[RejectRecord]] that lands under
  * `reject/schema-version=<v>/reason=<code>/`.
  *
  * `code` is one of the constants in [[ReasonCodes]] and is the stable wire value. `detail` is a
  * short, deterministic explanation. It must never carry a credential, a clock reading or a host
  * name; it may quote bounded fragments of the rejected input because [[RejectRecord]] bounds and
  * escapes that excerpt again.
  */
final case class RejectReason(code: String, detail: String)

object RejectReason {

  /** Build a reason from a [[ReasonCodes]] constant. */
  def of(code: String, detail: String): RejectReason = RejectReason(code, detail)

  /** Build a reason with an empty detail, for cases where the code is self-explanatory. */
  def of(code: String): RejectReason = RejectReason(code, "")
}
