package dev.scholarchain.storage.model

/** A storage-neutral attribute value.
  *
  * The stores Phase 7 targets disagree on their native type systems (DynamoDB attributes, S3
  * Vectors metadata, Neptune property columns, CSV text). This ADT is the narrow common surface the
  * adapters translate to and from. It deliberately has **no** arbitrary binary blob and **no**
  * unbounded text-without-a-length: long text belongs in ordinary S3, referenced by
  * [[dev.scholarchain.storage.model.VectorRecord.textRef]], never carried as a metadata value.
  *
  * Field order is preserved (`Record` uses a Vector, not a Map) so a round-trip is deterministic.
  */
sealed trait StorageValue extends Product with Serializable

object StorageValue {

  /** An absent or JSON `null` value. Distinct from an empty string. */
  case object NullValue extends StorageValue

  /** A UTF-8 text value. */
  final case class Text(value: String) extends StorageValue

  /** A numeric value. Carried as `BigDecimal` so an integer read from CSV does not drift. */
  final case class Number(value: BigDecimal) extends StorageValue

  /** A boolean value. */
  final case class Bool(value: Boolean) extends StorageValue

  /** An ordered list of text values (evidence ids, author ids, topic ids). */
  final case class TextList(values: Vector[String]) extends StorageValue

  /** A nested record. Used sparingly; stores with flat metadata flatten it before writing. */
  final case class Record(fields: Vector[(String, StorageValue)]) extends StorageValue

  /** Convenience constructor for an integer number. */
  def long(value: Long): Number = Number(BigDecimal(value))

  /** Convenience constructor for an integer number. */
  def int(value: Int): Number = Number(BigDecimal(value))

  /** True when the value can be rendered as a single non-null token. */
  def isScalar(value: StorageValue): Boolean = value match {
    case NullValue => false
    case _: Record => false
    case _: TextList => false
    case _: Text => true
    case _: Number => true
    case _: Bool => true
  }
}
