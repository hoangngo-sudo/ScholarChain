package dev.scholarchain.storage.source

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row
import dev.scholarchain.storage.model.StorageValue
import dev.scholarchain.storage.port.RowFormat
import dev.scholarchain.storage.port.RowSource

/** Reads a table from one CSV file or a directory of `*.csv` files.
  *
  * The first non-empty row is the header. Every later row must have exactly the header's column
  * count; a short or long row is a [[StorageError.MalformedRow]] naming the table and the row
  * number, because a silently pad-or-truncate would put values under the wrong column names.
  *
  * All values are text. Numeric and boolean accessors on [[Row]] parse text on demand, so a CSV
  * source and an NDJSON source feed the same adapters without branching.
  */
final case class CsvRowSource(tableName: String) extends RowSource {

  def format: RowFormat = RowFormat.Csv

  def read(path: Path): Either[StorageError, Vector[Row]] = {
    val files =
      if (Files.isDirectory(path))
        listCsvFiles(path)
      else if (Files.isRegularFile(path)) Right(Vector(path))
      else Left(StorageError.MalformedRow(tableName, "path does not exist: " + path.toString))

    files.flatMap { paths =>
      val rows = Vector.newBuilder[Row]
      var error: Option[StorageError] = None
      paths.foreach { file =>
        if (error.isEmpty)
          readOneFile(file) match {
            case Left(failure) => error = Some(failure)
            case Right(parsed) => rows ++= parsed
          }
      }
      error.toLeft(rows.result())
    }
  }

  private def readOneFile(file: Path): Either[StorageError, Vector[Row]] = {
    val text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
    Csv.parse(text) match {
      case Left(detail) =>
        Left(StorageError.MalformedRow(tableName, file.getFileName.toString + ": " + detail))
      case Right(rows) =>
        rows.headOption match {
          case None => Right(Vector.empty)
          case Some(header) if header.distinct.size != header.length =>
            Left(
              StorageError.MalformedRow(
                tableName,
                file.getFileName.toString + ": header declares a duplicate column name: " +
                  header.mkString(",")
              )
            )
          case Some(header) =>
            val dataRows = rows.tail
            val parsed = Vector.newBuilder[Row]
            var error: Option[StorageError] = None
            dataRows.zipWithIndex.foreach { case (data, offset) =>
              if (error.isEmpty) {
                if (data.length != header.length)
                  error = Some(
                    StorageError.MalformedRow(
                      tableName,
                      file.getFileName.toString + " row " + (offset + 2).toString + " has " +
                        data.length.toString + " fields, header has " + header.length.toString
                    )
                  )
                else
                  parsed += Row(
                    header
                      .zip(data)
                      .map { case (name, value) =>
                        name -> (StorageValue.Text(value): StorageValue)
                      }
                      .toVector
                  )
              }
            }
            error.toLeft(parsed.result())
        }
    }
  }

  private def listCsvFiles(directory: Path): Either[StorageError, Vector[Path]] = {
    val stream = Files.list(directory)
    try {
      val files = Vector.newBuilder[Path]
      stream.forEach { candidate =>
        val name = candidate.getFileName.toString
        if (name.endsWith(".csv") && !name.startsWith(".") && !name.startsWith("._"))
          files += candidate
      }
      Right(files.result().sortBy(_.getFileName.toString))
    } finally stream.close()
  }
}
