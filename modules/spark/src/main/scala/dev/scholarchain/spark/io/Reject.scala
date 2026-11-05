package dev.scholarchain.spark.io

/** One input line a decoder refused.
  *
  * A reject is evidence, not an exception: the readers never drop a line silently and never stop a
  * job. Every reject names the entity, the exact file Spark read and the 1-based line number inside
  * that file, plus the decoder's own message (which begins with the JSON path of the offending
  * field).
  *
  * @param entity
  *   the export entity or Phase 5 artefact the line came from
  * @param sourceFile
  *   the file Spark read the line from
  * @param lineNumber
  *   1-based line number inside `sourceFile`
  * @param detail
  *   the decoder's message, beginning with the JSON path
  */
final case class Reject(entity: String, sourceFile: String, lineNumber: Long, detail: String) {

  /** The one-line form written to a rejects report. */
  def message: String =
    entity + " " + sourceFile + ":" + lineNumber.toString + ": " + detail
}
