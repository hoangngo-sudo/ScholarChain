package dev.scholarchain.storage.source

/** A small, dependency-free CSV reader and writer.
  *
  * It handles the RFC 4180 cases the Phase 6 manifests and export tables actually use: quoted
  * fields, doubled quotes inside a quoted field, embedded commas and newlines inside quotes, and
  * both LF and CRLF line endings. Blank lines are skipped. It is not a general CSV engine and does
  * not attempt type inference: every field is text.
  */
object Csv {

  /** Parse CSV text into rows of text fields.
    *
    * Returns `Left` on an unterminated quoted field, so a truncated file fails loudly instead of
    * yielding a plausible-looking short row.
    */
  def parse(text: String): Either[String, Vector[Vector[String]]] = {
    val rows = scala.collection.mutable.ArrayBuffer.empty[Vector[String]]
    var fields = scala.collection.mutable.ArrayBuffer.empty[String]
    val field = new StringBuilder
    var inQuotes = false
    var rowTouched = false
    var index = 0
    var error: Option[String] = None

    def finishField(): Unit = {
      fields += field.toString
      field.setLength(0)
      rowTouched = true
    }

    def finishRow(): Unit = {
      finishField()
      rows += fields.toVector
      fields = scala.collection.mutable.ArrayBuffer.empty[String]
      rowTouched = false
    }

    while (index < text.length && error.isEmpty) {
      val ch = text.charAt(index)
      if (inQuotes) {
        if (ch == '"') {
          if (index + 1 < text.length && text.charAt(index + 1) == '"') {
            field.append('"')
            index += 1
          } else {
            inQuotes = false
          }
        } else {
          field.append(ch)
        }
      } else {
        ch match {
          case '"' => inQuotes = true; rowTouched = true
          case ',' => finishField()
          case '\r' => ()
          case '\n' =>
            if (rowTouched || field.nonEmpty || fields.nonEmpty) finishRow()
          case other =>
            field.append(other)
            rowTouched = true
        }
      }
      index += 1
    }

    if (error.isEmpty && inQuotes) error = Some("unterminated quoted field")
    if (error.isEmpty && (rowTouched || field.nonEmpty || fields.nonEmpty)) finishRow()

    error.toLeft(rows.toVector)
  }

  /** Render rows of fields as CSV text, quoting only where required. */
  def render(rows: Vector[Vector[String]]): String = {
    val builder = new StringBuilder
    rows.foreach { row =>
      row.zipWithIndex.foreach { case (value, column) =>
        if (column > 0) builder.append(',')
        builder.append(quote(value))
      }
      builder.append('\n')
    }
    builder.toString
  }

  private def quote(value: String): String = {
    val needsQuoting =
      value.indexOf(',') >= 0 || value.indexOf('"') >= 0 ||
        value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0
    if (needsQuoting) '"' + value.replace("\"", "\"\"") + '"' else value
  }
}
