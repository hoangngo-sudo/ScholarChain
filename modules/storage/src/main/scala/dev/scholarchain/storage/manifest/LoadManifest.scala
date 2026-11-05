package dev.scholarchain.storage.manifest

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.source.Csv

/** Reader for the four Phase 6 load manifests.
  *
  * ## What a manifest is
  *
  * The Phase 6 export wrote one CSV manifest per target under
  * `export/manifests/{s3,neptune,dynamodb,s3-vectors}/part-*.csv`. Each manifest is a **load
  * index**: one row per exported table, naming the table, its source path, its measured row count
  * and the key columns the target needs. It contains **no records**. This reader turns a manifest
  * into typed rows and validates its invariants, so an adapter can trust the index without
  * re-deriving it.
  *
  * ## Validation
  *
  * A manifest is rejected when its header does not match, a count is not a non-negative integer,
  * `loadState` is anything but `not-loaded`, `policyVersion` is blank, or a table name repeats.
  * Every rejection names the file and the row so a malformed manifest is diagnosable, not merely
  * fatal.
  */
object LoadManifest {

  /** The one state a Phase 6 manifest row may carry. */
  val NotLoaded: String = "not-loaded"

  /** Ordinary-S3 manifest row. */
  final case class S3Row(
      tableName: String,
      prefix: String,
      rowCount: Long,
      fileCount: Int,
      loadState: String,
      policyVersion: String
  )

  /** Neptune bulk-load manifest row. */
  final case class NeptuneRow(
      tableName: String,
      sourcePath: String,
      rowCount: Long,
      idColumn: String,
      labelColumn: String,
      loadState: String,
      policyVersion: String
  )

  /** DynamoDB manifest row. */
  final case class DynamoRow(
      tableName: String,
      sourcePath: String,
      itemCount: Long,
      partitionKey: String,
      sortKey: Option[String],
      loadState: String,
      policyVersion: String
  )

  /** S3 Vectors manifest row. */
  final case class VectorRow(
      tableName: String,
      sourcePath: String,
      vectorCount: Long,
      vectorColumn: Option[String],
      vectorDimension: Int,
      hasVectorIndex: Boolean,
      loadState: String,
      policyVersion: String
  )

  /** Read an ordinary-S3 manifest. */
  def readS3(path: Path): Either[StorageError, Vector[S3Row]] =
    readRecords(path, S3Header).flatMap { records =>
      traverse(records) { record =>
        for {
          table <- record.nonBlank("tableName")
          prefix <- record.nonBlank("prefix")
          rowCount <- record.nonNegativeLong("rowCount")
          fileCount <- record.nonNegativeInt("fileCount")
          state <- record.notLoaded("loadState")
          policy <- record.nonBlank("policyVersion")
        } yield S3Row(table, prefix, rowCount, fileCount, state, policy)
      }
    }

  /** Read a Neptune manifest. */
  def readNeptune(path: Path): Either[StorageError, Vector[NeptuneRow]] =
    readRecords(path, NeptuneHeader).flatMap { records =>
      traverse(records) { record =>
        for {
          table <- record.nonBlank("tableName")
          source <- record.nonBlank("sourcePath")
          rowCount <- record.nonNegativeLong("rowCount")
          idColumn <- record.nonBlank("idColumn")
          labelColumn <- record.nonBlank("labelColumn")
          state <- record.notLoaded("loadState")
          policy <- record.nonBlank("policyVersion")
        } yield NeptuneRow(table, source, rowCount, idColumn, labelColumn, state, policy)
      }
    }

  /** Read a DynamoDB manifest. */
  def readDynamo(path: Path): Either[StorageError, Vector[DynamoRow]] =
    readRecords(path, DynamoHeader).flatMap { records =>
      traverse(records) { record =>
        for {
          table <- record.nonBlank("tableName")
          source <- record.nonBlank("sourcePath")
          itemCount <- record.nonNegativeLong("itemCount")
          partitionKey <- record.nonBlank("partitionKey")
          state <- record.notLoaded("loadState")
          policy <- record.nonBlank("policyVersion")
        } yield DynamoRow(
          table,
          source,
          itemCount,
          partitionKey,
          record.optionalText("sortKey"),
          state,
          policy
        )
      }
    }

  /** Read an S3 Vectors manifest. */
  def readVectors(path: Path): Either[StorageError, Vector[VectorRow]] =
    readRecords(path, VectorHeader).flatMap { records =>
      traverse(records) { record =>
        for {
          table <- record.nonBlank("tableName")
          source <- record.nonBlank("sourcePath")
          count <- record.nonNegativeLong("vectorCount")
          dimension <- record.nonNegativeInt("vectorDimension")
          hasIndex <- record.boolean("hasVectorIndex")
          state <- record.notLoaded("loadState")
          policy <- record.nonBlank("policyVersion")
        } yield VectorRow(
          table,
          source,
          count,
          record.optionalText("vectorColumn"),
          dimension,
          hasIndex,
          state,
          policy
        )
      }
    }

  private val S3Header =
    Vector("tableName", "prefix", "rowCount", "fileCount", "loadState", "policyVersion")

  private val NeptuneHeader =
    Vector(
      "tableName",
      "sourcePath",
      "rowCount",
      "idColumn",
      "labelColumn",
      "loadState",
      "policyVersion"
    )

  private val DynamoHeader =
    Vector(
      "tableName",
      "sourcePath",
      "itemCount",
      "partitionKey",
      "sortKey",
      "loadState",
      "policyVersion"
    )

  private val VectorHeader =
    Vector(
      "tableName",
      "sourcePath",
      "vectorCount",
      "vectorColumn",
      "vectorDimension",
      "hasVectorIndex",
      "loadState",
      "policyVersion"
    )

  /** One manifest data row with its header, so accessors can name columns. */
  private final case class Record(header: Vector[String], values: Vector[String], source: String) {
    private def indexOf(name: String): Int = header.indexOf(name)

    def text(name: String): String = {
      val index = indexOf(name)
      if (index >= 0 && index < values.length) values(index) else ""
    }

    def optionalText(name: String): Option[String] = {
      val value = text(name).trim
      if (value.isEmpty) None else Some(value)
    }

    def nonBlank(name: String): Either[StorageError, String] = {
      val value = text(name).trim
      if (value.isEmpty) Left(malformed("'" + name + "' is blank"))
      else Right(value)
    }

    def nonNegativeLong(name: String): Either[StorageError, Long] = {
      val raw = text(name).trim
      raw.toLongOption match {
        case Some(value) if value >= 0L => Right(value)
        case Some(value) => Left(malformed("'" + name + "' is negative: " + value.toString))
        case None => Left(malformed("'" + name + "' is not an integer: '" + raw + "'"))
      }
    }

    def nonNegativeInt(name: String): Either[StorageError, Int] = {
      val raw = text(name).trim
      raw.toIntOption match {
        case Some(value) if value >= 0 => Right(value)
        case Some(value) => Left(malformed("'" + name + "' is negative: " + value.toString))
        case None => Left(malformed("'" + name + "' is not an integer: '" + raw + "'"))
      }
    }

    def boolean(name: String): Either[StorageError, Boolean] = {
      text(name).trim.toLowerCase match {
        case "true" => Right(true)
        case "false" => Right(false)
        case other => Left(malformed("'" + name + "' is not a boolean: '" + other + "'"))
      }
    }

    def notLoaded(name: String): Either[StorageError, String] = {
      val value = text(name).trim
      if (value == NotLoaded) Right(value)
      else Left(malformed("'" + name + "' must be '" + NotLoaded + "', found '" + value + "'"))
    }

    private def malformed(detail: String): StorageError =
      StorageError.MalformedMetadata(source, detail + " (row: " + values.mkString("|") + ")")
  }

  private def readRecords(
      path: Path,
      expectedHeader: Vector[String]
  ): Either[StorageError, Vector[Record]] = {
    manifestFiles(path).flatMap { files =>
      val records = Vector.newBuilder[Record]
      var error: Option[StorageError] = None
      var header: Option[Vector[String]] = None

      files.foreach { file =>
        if (error.isEmpty)
          readOneFile(file) match {
            case Left(failure) => error = Some(failure)
            case Right((fileHeader, rows)) =>
              header match {
                case None => header = Some(fileHeader)
                case Some(existing) if existing != fileHeader =>
                  error = Some(
                    StorageError.MalformedMetadata(
                      file.toString,
                      "header differs from a previous manifest file"
                    )
                  )
                case Some(_) => ()
              }
              val source = file.getFileName.toString
              rows.foreach(row => records += Record(fileHeader, row, source))
          }
      }

      error.toLeft(records.result()).flatMap { collected =>
        header match {
          case None => Left(StorageError.MalformedMetadata(path.toString, "manifest is empty"))
          case Some(actual) if actual != expectedHeader =>
            Left(
              StorageError.MalformedMetadata(
                path.toString,
                "unexpected header " + actual.mkString(",") + "; expected " +
                  expectedHeader.mkString(",")
              )
            )
          case Some(_) =>
            duplicateNames(collected)
        }
      }
    }
  }

  private def duplicateNames(records: Vector[Record]): Either[StorageError, Vector[Record]] = {
    val seen = scala.collection.mutable.HashSet.empty[String]
    val duplicate = records.collectFirst {
      case record if !seen.add(record.text("tableName")) => record.text("tableName")
    }
    duplicate match {
      case Some(name) =>
        Left(StorageError.MalformedMetadata("manifest", "duplicate tableName '" + name + "'"))
      case None => Right(records)
    }
  }

  private def readOneFile(
      file: Path
  ): Either[StorageError, (Vector[String], Vector[Vector[String]])] = {
    val text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
    Csv.parse(text) match {
      case Left(detail) =>
        Left(StorageError.MalformedMetadata(file.toString, detail))
      case Right(rows) =>
        rows.headOption match {
          case None => Left(StorageError.MalformedMetadata(file.toString, "file has no header"))
          case Some(header) => Right((header.map(_.trim), rows.tail))
        }
    }
  }

  private def manifestFiles(path: Path): Either[StorageError, Vector[Path]] = {
    if (Files.isDirectory(path)) {
      val stream = Files.list(path)
      try {
        val files = Vector.newBuilder[Path]
        stream.forEach { candidate =>
          val name = candidate.getFileName.toString
          if (name.endsWith(".csv") && !name.startsWith(".") && !name.startsWith("._"))
            files += candidate
        }
        val result = files.result().sortBy(_.getFileName.toString)
        if (result.isEmpty)
          Left(StorageError.MalformedMetadata(path.toString, "directory has no .csv manifest"))
        else Right(result)
      } finally stream.close()
    } else if (Files.isRegularFile(path)) Right(Vector(path))
    else Left(StorageError.MalformedMetadata(path.toString, "manifest path does not exist"))
  }

  /** Apply `f` to each record, stopping at the first error. */
  private def traverse[A](
      records: Vector[Record]
  )(f: Record => Either[StorageError, A]): Either[StorageError, Vector[A]] = {
    val out = Vector.newBuilder[A]
    var error: Option[StorageError] = None
    records.foreach { record =>
      if (error.isEmpty)
        f(record) match {
          case Left(failure) => error = Some(failure)
          case Right(value) => out += value
        }
    }
    error.toLeft(out.result())
  }
}
