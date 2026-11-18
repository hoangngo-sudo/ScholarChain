package dev.scholarchain.spark.io

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

import org.apache.spark.sql.DataFrame

/** The one writer of the row-level NDJSON sibling that accompanies a Parquet relation.
  *
  * ## Why a sibling exists
  *
  * The service read ports cannot read Parquet: `storage` declares no Parquet reader and must not
  * depend on Spark, so a Parquet-only export leaves three read ports with nothing to read. The
  * recorded decision (Dependency D, Option A, authorised 2026-11-12) is to emit a row-level NDJSON
  * sibling beside the accepted Parquet output and leave the Parquet untouched. `storage` already
  * ships `NdjsonRowSource`, so this writer is the producing half of an existing contract, not a new
  * format.
  *
  * ## The format contract
  *
  *   - **Placement** - one sibling in the same directory as the Parquet part it accompanies, with
  *     the Parquet file name's stem and the [[Extension]] appended:
  *     `part-00000-<uuid>-c000.snappy.parquet` becomes `part-00000-<uuid>-c000.snappy.ndjson`. The
  *     partition index (`part-00000`) is shared with the Parquet file, so a reader given the
  *     relation directory finds one sibling per Parquet partition by convention.
  *   - **One object per line** - each line is exactly one JSON object, UTF-8, terminated by `\n`.
  *   - **Names and types** - a column name is the Spark schema field name. A string is a JSON
  *     string, a number is a JSON number, a boolean is a JSON boolean, a null is JSON `null`, and
  *     an array or struct is a JSON array or object. Nothing is flattened or joined into text; that
  *     is the reason NDJSON was chosen over CSV.
  *
  * ## Authority
  *
  * Parquet stays authoritative. This writer only adds files; it does not rename, rewrite or remove
  * a Parquet part, `_SUCCESS` marker or manifest row.
  *
  * ## How the one-for-one pairing is guaranteed
  *
  * The caller passes the exact frame it wrote to Parquet, and [[ParquetSink]] persists that frame
  * before the first write. Both writes therefore read the same cached partitions, so partition `i`
  * of the NDJSON is the same row set as partition `i` of the Parquet. The JSON is staged in a
  * hidden directory under the table and each staged file is moved onto its sibling name only after
  * the part indexes have been compared; a mismatch fails loudly rather than shipping a sibling that
  * pairs with the wrong partition.
  */
object NdjsonSink {

  /** The extension every sibling carries. */
  val Extension: String = ".ndjson"

  /** The prefix every Spark part file carries, Parquet and JSON alike. */
  val PartPrefix: String = "part-"

  /** The Spark JSON writer option that keeps a null-valued field as JSON `null`.
    *
    * Spark defaults it to `true`, which omits the field entirely. An omitted field would make the
    * reader's row lack a column the Parquet schema has, so this writer pins it to `false`.
    */
  val KeepNullFieldsOption: String = "ignoreNullFields"

  /** The hidden staging directory prefix. A leading `_` keeps a leftover staging directory out of
    * any Parquet file listing, so a crashed run cannot corrupt a later read.
    */
  val StagingPrefix: String = "_ndjson-staging-"

  /** The Parquet extension, stripped to build a sibling name. */
  private val ParquetExtension: String = ".parquet"

  /** The JSON extension of the staged part files. */
  private val JsonExtension: String = ".json"

  private val IndexPattern = "^part-(\\d+).*$".r

  /** Write one NDJSON sibling per Parquet part file already present in `tablePath`.
    *
    * @param prepared
    *   the frame that was written to Parquet, with its final partitioning and ordering. It must be
    *   the same frame, so the sibling part indexes pair with the Parquet part files
    * @param tablePath
    *   an existing Parquet table directory that already holds its part files
    * @return
    *   the absolute path of every sibling written, ordered by partition index
    * @throws IllegalArgumentException
    *   when the path is blank, is not a directory, or holds no Parquet part file
    * @throws IllegalStateException
    *   when the JSON writer does not produce exactly one part per Parquet part index
    */
  def writeSiblings(prepared: DataFrame, tablePath: String): Vector[String] = {
    require(tablePath != null && tablePath.trim.nonEmpty, "ndjson sibling path must be non-blank")
    val tableDir = new File(tablePath)
    require(
      tableDir.isDirectory,
      "ndjson siblings need an existing parquet table directory: " + tablePath
    )

    val parquetParts = partFiles(tableDir, ParquetExtension)
    require(parquetParts.nonEmpty, "no parquet part file to pair with in " + tablePath)
    val parquetByIndex = byPartIndex(parquetParts)
    require(
      parquetByIndex.size == parquetParts.size,
      "duplicate parquet partition index in " + tablePath
    )

    val staging = new File(tableDir, StagingPrefix + UUID.randomUUID().toString)
    try {
      prepared.write
        .mode("overwrite")
        .option(KeepNullFieldsOption, "false")
        .json(staging.getAbsolutePath)

      val jsonParts = partFiles(staging, JsonExtension)
      require(jsonParts.nonEmpty, "the json writer produced no part file for " + tablePath)
      val jsonByIndex = byPartIndex(jsonParts)
      require(
        jsonByIndex.size == jsonParts.size,
        "duplicate json partition index for " + tablePath
      )
      require(
        jsonByIndex.keySet == parquetByIndex.keySet,
        "the NDJSON sibling must mirror the parquet partitions one for one: parquet indexes " +
          parquetByIndex.keySet.toVector.sorted.mkString("[", ",", "]") + ", json indexes " +
          jsonByIndex.keySet.toVector.sorted.mkString("[", ",", "]") + " in " + tablePath
      )

      jsonByIndex.toVector.sortBy(_._1).map { case (partitionIndex, jsonFile) =>
        val parquetName = parquetByIndex(partitionIndex).getName
        val sibling = new File(tableDir, parquetName.stripSuffix(ParquetExtension) + Extension)
        Files.move(jsonFile.toPath, sibling.toPath, StandardCopyOption.REPLACE_EXISTING)
        sibling.getAbsolutePath
      }
    } finally deleteQuietly(staging)
  }

  /** The part files of `directory` that carry `extension`, in name order. */
  private def partFiles(directory: File, extension: String): Vector[File] =
    Option(directory.listFiles())
      .map(_.toVector)
      .getOrElse(Vector.empty)
      .filter(file => file.isFile && file.getName.startsWith(PartPrefix))
      .filter(file => file.getName.endsWith(extension))
      .sortBy(_.getName)

  /** Map every part file by the partition index in its name.
    *
    * The index is the number Spark starts the part file name with (`part-00000-...`). It is what
    * pairs a JSON part with the Parquet part of the same partition.
    */
  private def byPartIndex(files: Vector[File]): Map[Int, File] =
    files.map(file => partIndex(file.getName) -> file).toMap

  private def partIndex(name: String): Int =
    IndexPattern.findFirstMatchIn(name) match {
      case Some(matched) => matched.group(1).toInt
      case None =>
        throw new IllegalArgumentException("cannot read a partition index from part file " + name)
    }

  /** Remove the staging directory without masking a failure from the write itself.
    *
    * The staging directory is hidden, so a directory that cannot be removed is untidy but cannot be
    * read as table data. Reporting it would replace the real failure with a cleanup failure.
    */
  private def deleteQuietly(file: File): Unit = {
    val children = file.listFiles()
    if (children != null) children.foreach(deleteQuietly)
    if (file.exists()) {
      file.delete()
      ()
    }
  }
}
