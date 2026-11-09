package dev.scholarchain.rag.runtime.evidence

/** One typed, addressable figure inside an evidence item.
  *
  * The Phase 9 review (B1) found that a verifier reading *any* number out of a rendered string
  * accepts a wrong claim: a community item that also contains `window=2015-2024` lets a claim of
  * "2015" verify as a community size. The fix is to stop treating an item's `value` as the source
  * of truth for numbers and give each figure a **name**.
  *
  * A [[DeclaredValue]] is therefore a `(measure, value)` pair where `measure` is the stable metric
  * name (or `hops`, `weight`, …) and `value` is the exact rendered figure. A numeric claim must
  * cite the item *and* name the same measure; only that measure's value is compared.
  *
  * `isNumeric` is stated by the producer, not guessed: a component id is a declared value with no
  * number in it, and it can never satisfy a numeric claim.
  */
final case class DeclaredValue(measure: String, value: String) {

  /** Whether the value is a bare number that a numeric claim may compare. */
  def isNumeric: Boolean = DeclaredValue.NumericPattern.matches(value.trim)

  /** The value as a number, when it is one. */
  def asNumber: Option[Double] = if (isNumeric) value.trim.toDoubleOption else None
}

object DeclaredValue {

  /** A bare, optionally negative, optionally decimal number. */
  val NumericPattern = "-?\\d+(?:\\.\\d+)?".r

  /** Build a numeric or textual declared value. */
  def of(measure: String, value: String): DeclaredValue = DeclaredValue(measure, value)
}
