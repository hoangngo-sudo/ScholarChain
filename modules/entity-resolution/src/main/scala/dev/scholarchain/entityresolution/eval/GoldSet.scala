package dev.scholarchain.entityresolution.eval

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** The two labels a human may give a pair.
  *
  * The set is closed: `SAME` asserts the two records describe one researcher (or one work), and
  * `DIFFERENT` asserts they do not. There is no "unsure" value, because an unsure row is a row that
  * has not been reviewed yet and must stay out of the label file entirely.
  */
sealed abstract class GoldLabel(val code: String)

object GoldLabel {

  /** The two records are the same entity. */
  case object Same extends GoldLabel("SAME")

  /** The two records are different entities. */
  case object Different extends GoldLabel("DIFFERENT")

  /** Every accepted label, in a fixed order. */
  val values: Vector[GoldLabel] = Vector(Same, Different)

  /** The label with `code`, case-sensitively, or `None`. */
  def fromCode(code: String): Option[GoldLabel] =
    if (code == null) None else values.find(label => label.code == code)
}

/** One human label. A gold row is evidence, so it records who decided and when. */
final case class GoldRow(
    pairKey: String,
    candidateAId: String,
    candidateBId: String,
    label: GoldLabel,
    reviewer: String,
    reviewedAt: String,
    notes: String
)

/** Whether a label set may be scored at all.
  *
  * `INSUFFICIENT_GOLD_SET` is a *result*, not an error: the assignment requires at least 200
  * manually reviewed examples, and a harness that reported a precision computed from twelve labels
  * would be lying with a number. The harness reports the status and computes nothing.
  */
sealed abstract class GoldSetStatus(val code: String)

object GoldSetStatus {

  /** The label set is large enough and internally valid; metrics may be computed. */
  case object Sufficient extends GoldSetStatus("OK")

  /** Fewer than the required number of labels; no metric may be reported. */
  case object Insufficient extends GoldSetStatus("INSUFFICIENT_GOLD_SET")

  /** The label file is malformed; no metric may be reported. */
  case object Invalid extends GoldSetStatus("INVALID_GOLD_SET")

  /** Every status, in a fixed order. */
  val values: Vector[GoldSetStatus] = Vector(Sufficient, Insufficient, Invalid)

  /** The status with `code`, or `None`. */
  def fromCode(code: String): Option[GoldSetStatus] =
    if (code == null) None else values.find(status => status.code == code)
}

/** A parsed label set and the verdict on whether it may be scored. */
final case class GoldSet(status: GoldSetStatus, reason: String, rows: Vector[GoldRow]) {

  /** True only when metrics may be computed. */
  def isSufficient: Boolean = status == GoldSetStatus.Sufficient
}

/** Reader and validator for the human-owned gold label file.
  *
  * The file is tab separated, has exactly the seven columns below in this order, and lives outside
  * this module (under `docs/agent-runs/phase-05/gold-set/` in practice). This object **never**
  * writes, fills, infers or repairs a label: it reads the file the human produced and states
  * whether it is usable. Producing a label is a human responsibility in the assignment, so a code
  * path that could synthesise one is a correctness defect, not a convenience.
  */
object GoldSet {

  /** The minimum number of reviewed pairs the assignment requires. */
  val MinimumLabels: Int = 200

  /** The required columns, in order. */
  val Header: Vector[String] =
    Vector("pairKey", "candidateAId", "candidateBId", "label", "reviewer", "reviewedAt", "notes")

  /** The header line as it must appear in the file. */
  val HeaderLine: String = Header.mkString("\t")

  /** An empty, insufficient set. */
  val Empty: GoldSet =
    GoldSet(
      GoldSetStatus.Insufficient,
      "no gold label file was supplied",
      Vector.empty[GoldRow]
    )

  /** Read the label file at `path`; a `null`, blank or missing path is an insufficient set. */
  def read(path: String): GoldSet =
    if (path == null || path.trim.isEmpty) Empty
    else read(Paths.get(path))

  /** Read the label file at `path`; a missing file is an invalid set, never an exception. */
  def read(path: Path): GoldSet =
    if (path == null) Empty
    else if (!Files.isRegularFile(path)) {
      GoldSet(
        GoldSetStatus.Insufficient,
        "gold label file does not exist: " + path.toString,
        Vector.empty[GoldRow]
      )
    } else {
      val lines =
        try {
          val read = Files.readAllLines(path, StandardCharsets.UTF_8)
          val builder = Vector.newBuilder[String]
          var index = 0
          while (index < read.size()) {
            val _ = builder += read.get(index)
            index = index + 1
          }
          Right(builder.result())
        } catch {
          case error: java.io.IOException => Left("unreadable gold label file: " + error.getMessage)
        }
      lines match {
        case Left(reason) => GoldSet(GoldSetStatus.Invalid, reason, Vector.empty[GoldRow])
        case Right(values) => fromLines(values)
      }
    }

  /** Parse tab-separated content. */
  def fromText(text: String): GoldSet =
    if (text == null) Empty
    else fromLines(text.split("\n", -1).toVector)

  /** Parse the lines of a label file. */
  def fromLines(lines: Vector[String]): GoldSet = {
    val cleaned = if (lines == null) Vector.empty[String] else lines.filter(line => line != null)
    val header = cleaned.headOption.map(line => line.trim)
    header match {
      case None => Empty
      case Some(value) =>
        if (value.isEmpty) Empty
        else if (value != HeaderLine) {
          GoldSet(
            GoldSetStatus.Invalid,
            "gold label header must be: " + HeaderLine,
            Vector.empty[GoldRow]
          )
        } else parseRows(cleaned.drop(1))
    }
  }

  private def parseRows(lines: Vector[String]): GoldSet = {
    val rows = Vector.newBuilder[GoldRow]
    val seen = scala.collection.mutable.HashSet.empty[String]
    var index = 0
    var failure: Option[String] = None
    while (index < lines.length && failure.isEmpty) {
      val line = lines(index)
      if (line.trim.isEmpty) {
        ()
      } else {
        val cells = line.split("\t", -1)
        val lineNumber = (index + 2).toString
        if (cells.length != Header.length) {
          failure = Some(
            "line " + lineNumber + ": expected " + Header.length.toString + " columns, found " +
              cells.length.toString
          )
        } else {
          val pairKey = cells(0).trim
          val candidateAId = cells(1).trim
          val candidateBId = cells(2).trim
          val labelText = cells(3).trim
          val reviewer = cells(4).trim
          val reviewedAt = cells(5).trim
          val notes = cells(6).trim
          if (pairKey.isEmpty) {
            failure = Some("line " + lineNumber + ": pairKey must not be blank")
          } else if (!seen.contains(pairKey)) {
            val _ = seen.add(pairKey)
            GoldLabel.fromCode(labelText) match {
              case None =>
                failure = Some(
                  "line " + lineNumber + ": label must be SAME or DIFFERENT, found '" +
                    labelText + "'"
                )
              case Some(label) =>
                if (reviewer.isEmpty) {
                  failure = Some("line " + lineNumber + ": reviewer must not be blank")
                } else if (reviewedAt.isEmpty) {
                  failure = Some("line " + lineNumber + ": reviewedAt must not be blank")
                } else if (candidateAId.isEmpty || candidateBId.isEmpty) {
                  failure = Some("line " + lineNumber + ": both candidate ids are required")
                } else {
                  val _ = rows += GoldRow(
                    pairKey,
                    candidateAId,
                    candidateBId,
                    label,
                    reviewer,
                    reviewedAt,
                    notes
                  )
                }
            }
          } else {
            failure = Some("line " + lineNumber + ": duplicate pairKey '" + pairKey + "'")
          }
        }
      }
      index = index + 1
    }
    failure match {
      case Some(reason) => GoldSet(GoldSetStatus.Invalid, reason, Vector.empty[GoldRow])
      case None =>
        val parsed = rows.result()
        if (parsed.length < MinimumLabels) {
          GoldSet(
            GoldSetStatus.Insufficient,
            "only " + parsed.length.toString + " labelled pairs; at least " +
              MinimumLabels.toString + " are required",
            parsed
          )
        } else {
          GoldSet(
            GoldSetStatus.Sufficient,
            parsed.length.toString + " labelled pairs",
            parsed
          )
        }
    }
  }
}
