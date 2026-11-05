package dev.scholarchain.storage.model

/** A store-neutral row: an ordered list of named attribute values.
  *
  * Accessors are total and return `Option`, never throw. Numeric accessors accept both a native
  * [[StorageValue.Number]] and a [[StorageValue.Text]] that parses as a number, because CSV rows
  * arrive as text and the same accessor must serve both a CSV source and an NDJSON source without
  * the adapter branching on the format.
  */
final case class Row(fields: Vector[(String, StorageValue)]) {

  /** The attribute names, in order. */
  def columnNames: Vector[String] = fields.map(_._1)

  /** The first value for `name`, or `None`. */
  def get(name: String): Option[StorageValue] =
    fields.collectFirst { case (key, value) if key == name => value }

  /** True when the row carries an attribute of that name, regardless of its value. */
  def has(name: String): Boolean = fields.exists(_._1 == name)

  /** The text value for `name`, when that value is text. */
  def text(name: String): Option[String] =
    get(name).collect { case StorageValue.Text(value) => value }

  /** The long value for `name`, parsing text when necessary. */
  def long(name: String): Option[Long] = get(name).flatMap {
    case StorageValue.Number(value) =>
      if (value.isValidLong) Some(value.toLongExact) else None
    case StorageValue.Text(value) => value.trim.toLongOption
    case _ => None
  }

  /** The double value for `name`, parsing text when necessary. */
  def double(name: String): Option[Double] = get(name).flatMap {
    case StorageValue.Number(value) => Some(value.toDouble)
    case StorageValue.Text(value) => value.trim.toDoubleOption
    case _ => None
  }

  /** The boolean value for `name`, parsing text when necessary. */
  def bool(name: String): Option[Boolean] = get(name).flatMap {
    case StorageValue.Bool(value) => Some(value)
    case StorageValue.Text(value) =>
      value.trim.toLowerCase match {
        case "true" => Some(true)
        case "false" => Some(false)
        case _ => None
      }
    case _ => None
  }

  /** The text list value for `name`. A single text value is treated as a one-element list. */
  def textList(name: String): Option[Vector[String]] = get(name).flatMap {
    case StorageValue.TextList(values) => Some(values)
    case StorageValue.Text(value) => Some(Vector(value))
    case _ => None
  }

  /** Every field as a map. Later duplicate names win; `validateUniqueNames` rejects duplicates. */
  def toMap: Map[String, StorageValue] = fields.toMap

  /** Names that occur more than once, in first-seen order. Empty when the row is well formed. */
  def duplicateNames: Vector[String] = {
    val seen = scala.collection.mutable.LinkedHashSet.empty[String]
    val dups = Vector.newBuilder[String]
    fields.foreach { case (name, _) =>
      if (!seen.add(name)) dups += name
    }
    dups.result().distinct
  }
}

object Row {

  /** Build a row from alternating names and values, for concise fixtures. */
  def of(entries: (String, StorageValue)*): Row = Row(entries.toVector)

  /** Reject a row whose names are not unique, naming the table. */
  def validateUniqueNames(table: String, row: Row): Either[String, Row] = {
    val dups = row.duplicateNames
    if (dups.isEmpty) Right(row)
    else Left("duplicate attribute name(s) " + dups.mkString(", ") + " in table '" + table + "'")
  }
}
