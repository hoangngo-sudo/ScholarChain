package dev.scholarchain.storage.source

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.RowFormat
import dev.scholarchain.storage.port.RowSource

/** Reads a table from newline-delimited JSON: one JSON object per line.
  *
  * This is the interchange format `decisions.md` D1 recommends a Phase 6 amendment emit alongside
  * Parquet, because it is native to Spark (`DataFrame.write.json`) and preserves arrays and nested
  * records that CSV cannot. Reading it needs only `ujson`, which `core` already depends on, so
  * `storage` gains no new library.
  *
  * A line that is not a JSON object, or a value that has no [[StorageValue]] counterpart, is a
  * [[StorageError.MalformedRow]] naming the file and line; it is never skipped.
  */
final case class NdjsonRowSource(tableName: String) extends RowSource {

  def format: RowFormat = RowFormat.Ndjson

  def read(path: Path): Either[StorageError, Vector[Row]] = {
    if (Files.isDirectory(path))
      listJsonFiles(path).flatMap { files =>
        val rows = Vector.newBuilder[Row]
        var error: Option[StorageError] = None
        files.foreach { file =>
          if (error.isEmpty)
            readOneFile(file) match {
              case Left(failure) => error = Some(failure)
              case Right(parsed) => rows ++= parsed
            }
        }
        error.toLeft(rows.result())
      }
    else if (Files.isRegularFile(path)) readOneFile(path)
    else Left(StorageError.MalformedRow(tableName, "path does not exist: " + path.toString))
  }

  private def readOneFile(file: Path): Either[StorageError, Vector[Row]] = {
    val lines =
      new String(Files.readAllBytes(file), StandardCharsets.UTF_8).split("\n", -1).toVector
    val rows = Vector.newBuilder[Row]
    var error: Option[StorageError] = None
    lines.zipWithIndex.foreach { case (line, offset) =>
      val trimmed = line.trim
      if (error.isEmpty && trimmed.nonEmpty) {
        val location = file.getFileName.toString + " line " + (offset + 1).toString
        val parsed =
          try Right(ujson.read(trimmed))
          catch {
            case scala.util.control.NonFatal(failure) =>
              Left(StorageError.MalformedRow(tableName, location + ": " + failure.getMessage))
          }
        parsed match {
          case Left(failure) => error = Some(failure)
          case Right(obj: ujson.Obj) =>
            fromObject(obj) match {
              case Left(detail) =>
                error = Some(StorageError.MalformedRow(tableName, location + ": " + detail))
              case Right(row) => rows += row
            }
          case Right(other) =>
            error = Some(
              StorageError.MalformedRow(
                tableName,
                location + ": expected a JSON object, found " + other.getClass.getSimpleName
              )
            )
        }
      }
    }
    error.toLeft(rows.result())
  }

  private def fromObject(obj: ujson.Obj): Either[String, Row] = {
    val fields = Vector.newBuilder[(String, StorageValue)]
    var error: Option[String] = None
    obj.value.foreach { case (name, json) =>
      if (error.isEmpty)
        toValue(json) match {
          case Left(detail) => error = Some("field '" + name + "': " + detail)
          case Right(value) => fields += (name -> value)
        }
    }
    error.toLeft(Row(fields.result()))
  }

  private def toValue(json: ujson.Value): Either[String, StorageValue] = json match {
    case ujson.Null => Right(StorageValue.NullValue)
    case ujson.Str(s) => Right(StorageValue.Text(s))
    case ujson.Bool(b) => Right(StorageValue.Bool(b))
    case ujson.Num(n) =>
      if (n.isWhole && n >= Long.MinValue.toDouble && n <= Long.MaxValue.toDouble)
        Right(StorageValue.Number(BigDecimal(n.toLong)))
      else Right(StorageValue.Number(BigDecimal(n.toString)))
    case obj: ujson.Obj => fromObject(obj).map(value => StorageValue.Record(value.fields))
    case arr: ujson.Arr =>
      val texts = arr.value.collect { case ujson.Str(s) => s }.toVector
      if (texts.size == arr.value.size) Right(StorageValue.TextList(texts))
      else Left("arrays must contain only strings to map to TextList")
  }

  private def listJsonFiles(directory: Path): Either[StorageError, Vector[Path]] = {
    val stream = Files.list(directory)
    try {
      val files = Vector.newBuilder[Path]
      stream.forEach { candidate =>
        val name = candidate.getFileName.toString
        val jsonLike = name.endsWith(".ndjson") || name.endsWith(".jsonl") || name.endsWith(".json")
        if (jsonLike && !name.startsWith(".") && !name.startsWith("._")) files += candidate
      }
      Right(files.result().sortBy(_.getFileName.toString))
    } finally stream.close()
  }
}
