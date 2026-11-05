package dev.scholarchain.storage.port

import dev.scholarchain.storage.error.StorageError
import dev.scholarchain.storage.model.Row

/** The row-level interchange formats Phase 7 can read.
  *
  * `csv` and `ndjson` are implemented locally with the JDK and the existing `uPickle`/`ujson`
  * dependency. `parquet` is deliberately **not** implemented: the Phase 6 export writes Parquet,
  * but `storage` declares no Parquet reader and must not depend on `sparkAnalytics`. See
  * `docs/agent-runs/phase-07/decisions.md` D1 for the recorded decision and the prerequisite that
  * would make Parquet readable (a Phase 6 NDJSON sibling export, or a `parquet-hadoop` pin).
  */
sealed trait RowFormat extends Product with Serializable

object RowFormat {

  /** Comma-separated values with a header row. */
  case object Csv extends RowFormat

  /** Newline-delimited JSON, one object per line. */
  case object Ndjson extends RowFormat

  /** Parse a format name, refusing Parquet with the recorded dependency implication. */
  def parse(name: String): Either[StorageError, RowFormat] = {
    val normalised = Option(name).getOrElse("").trim.toLowerCase
    normalised match {
      case "csv" => Right(Csv)
      case "ndjson" | "jsonl" => Right(Ndjson)
      case "parquet" =>
        Left(
          StorageError.UnsupportedFormat(
            "parquet",
            "storage declares no Parquet reader; reading the Phase 6 Parquet export requires " +
              "either a Phase 6 NDJSON sibling export (spark-engineer) or a parquet-hadoop pin " +
              "(dependency-updater). See phase-07 decisions.md D1."
          )
        )
      case other =>
        Left(
          StorageError.UnsupportedFormat(
            if (other.isEmpty) "<blank>" else other,
            "known formats are csv and ndjson"
          )
        )
    }
  }
}

/** A source of rows for one table.
  *
  * A `RowSource` reads one table directory and yields rows. It is the port that keeps the adapters
  * independent of the Phase 6 export format: an adapter asks a `RowSource` for rows and never asks
  * whether the bytes underneath were CSV, NDJSON or something else.
  */
trait RowSource {

  /** The format this source reads. */
  def format: RowFormat

  /** Read every row from one table directory. */
  def read(path: java.nio.file.Path): Either[StorageError, Vector[Row]]
}
