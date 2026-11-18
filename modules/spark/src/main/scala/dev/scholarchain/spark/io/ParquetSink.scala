package dev.scholarchain.spark.io

import org.apache.spark.HashPartitioner
import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.functions.asc
import org.apache.spark.sql.functions.col
import org.apache.spark.storage.StorageLevel

/** A bounded Parquet writer.
  *
  * ## Why every write is bounded and ordered
  *
  * Two rules from the work order meet here:
  *
  *   - **determinism** — rows are sorted by a stable key before writing, so re-running the same
  *     inputs produces the same file layout rather than whatever the shuffle produced;
  *   - **no full-graph collection** — the write is a Spark `write`, never a `collect` followed by a
  *     driver-side file write. Nothing here reads rows on the driver.
  *
  * ## What "bounded" means for a sink
  *
  * A sink does not decide how many rows a table has; the caller does, by passing a frame that is
  * already bounded. What the sink guarantees is that it never **adds** unlimited work: it writes
  * exactly the frame it is given, into exactly the partition count it is told, with no
  * `coalesce(1)` (which would pull every partition through one task) and no `repartition` beyond
  * the requested count.
  *
  * ## Run-id normalisation
  *
  * The output path contains the run id. Two runs of the same inputs therefore differ in the path
  * and in the file names under it, but not in the row content. That is the property M4 asked for:
  * "Parquet output identical after run-id normalisation."
  */
object ParquetSink {

  /** The default write mode: fail if the target already holds data.
    *
    * `ErrorIfExists` is deliberate. A silent `Overwrite` would let a failed re-run destroy the
    * evidence of the run it replaced, which is exactly what the phase's evidence rules forbid.
    */
  val DefaultMode: String = "errorifexists"

  /** Write `frame` to `path`, sorted by `orderBy` into `partitionCount` files.
    *
    * The write has two sinks. Parquet remains authoritative; beside each Parquet part this also
    * writes an NDJSON sibling through [[NdjsonSink]], which is the row-level format the service
    * read ports consume. The sibling is additive: no Parquet part name, `_SUCCESS` marker or
    * manifest row changes.
    *
    * The prepared frame is persisted before the first write so both sinks read the same cached
    * partitions. That is what makes NDJSON part `i` the same row set as Parquet part `i` rather
    * than merely the same count, and it is released again before this method returns. Rows are
    * dealt onto the parts by their position in the frame, so the part sizes differ by at most one
    * and no part is empty while the frame holds at least `partitionCount` rows.
    *
    * @param frame
    *   the frame to write. It is the caller's responsibility to have bounded it
    * @param path
    *   the destination directory
    * @param partitionCount
    *   the exact number of output partitions. It must be positive; a single-file output is `1`,
    *   which is a decision the caller makes explicitly rather than one the sink makes to make the
    *   file smaller
    * @param orderBy
    *   a non-empty list of stable sort keys. Empty is rejected: an unordered Parquet file is not
    *   reproducible at file level even when its rows are
    * @param mode
    *   the Spark save mode name; defaults to [[DefaultMode]]
    */
  def write(
      frame: DataFrame,
      path: String,
      partitionCount: Int,
      orderBy: Vector[String],
      mode: String = DefaultMode
  ): Unit = {
    require(path != null && path.trim.nonEmpty, "parquet sink path must be non-blank")
    require(
      partitionCount > 0,
      "parquet sink partition count must be positive, found " + partitionCount
    )
    require(orderBy.nonEmpty, "parquet sink needs at least one stable ordering key")
    orderBy.foreach(key =>
      require(
        frame.columns.contains(key),
        "parquet sink ordering key '" + key + "' is not a column"
      )
    )

    // Rows are dealt onto the parts by position, NOT with `frame.repartition(partitionCount)`.
    // Spark's round-robin shuffle keeps one bucket counter per shuffle-map task, seeded from that
    // task's partition id, and advances it once per row (`ShuffleExchangeExec`
    // `prepareShuffleDependency`). A task that holds a single row therefore contributes that row to
    // whichever part its own seed names, so a frame whose tasks each hold one row can put every row
    // in one part and leave the rest empty. Those empty parts then carry empty NDJSON siblings,
    // which is the one thing this pairing cannot have.
    //
    // `sortWithinPartitions`, NOT a global `orderBy`: the ordering keys are not guaranteed unique,
    // and a global sort adds its own range shuffle whose partition count the caller cannot control.
    // Sorting inside the dealt partitions keeps the file count exactly `partitionCount` while
    // keeping the rows of each file in a stable order.
    val prepared = dealOntoPartitions(frame, partitionCount)
      .sortWithinPartitions(orderBy.map(asc): _*)

    prepared.persist(StorageLevel.MEMORY_AND_DISK)
    try {
      prepared.write
        .mode(mode)
        .parquet(path)
      NdjsonSink.writeSiblings(prepared, path)
    } finally {
      prepared.unpersist(blocking = false)
      ()
    }
  }

  /** Deal `frame`'s rows onto exactly `partitionCount` partitions, one row at a time.
    *
    * The row at position `i` of the frame goes to partition `i % partitionCount`, so the part sizes
    * differ by at most one and every part is non-empty as soon as the frame holds at least
    * `partitionCount` rows. `HashPartitioner` is exact here rather than hashed: an `Int`'s hash
    * code is its own value, so bucket `b` is always placed on partition `b`. `zipWithIndex`
    * measures only the number of rows per partition on the driver, so no row is collected and the
    * rows stay distributed.
    *
    * @param frame
    *   the frame to redistribute. Its schema and column order are kept
    * @param partitionCount
    *   the exact number of partitions to produce
    * @return
    *   a frame with `partitionCount` partitions holding the same rows
    */
  private def dealOntoPartitions(frame: DataFrame, partitionCount: Int): DataFrame = {
    val dealt = frame.rdd
      .zipWithIndex()
      .map { case (row, position) => ((position % partitionCount).toInt, row) }
      .partitionBy(new HashPartitioner(partitionCount))
      .values
    frame.sparkSession.createDataFrame(dealt, frame.schema)
  }

  /** The number of Parquet data files actually written under `path`.
    *
    * Read from the directory rather than derived from the partition count, because a manifest that
    * states a file count must state the one on disk. `isDataFile` excludes `_SUCCESS` and the
    * `_committed_*` bookkeeping.
    */
  def countDataFiles(path: String): Int = {
    val dir = new java.io.File(path)
    if (!dir.isDirectory) 0
    else Option(dir.listFiles()).map(_.toVector.count(f => isDataFile(f.getName))).getOrElse(0)
  }

  /** Write a single-row block (a coverage or manifest frame) as one file.
    *
    * A one-row block has no meaningful ordering key of its own, so it is written with no sort: the
    * row count already bounds the output to one row per partition, and the caller passes `1`.
    */
  def writeSingleRow(frame: DataFrame, path: String, mode: String = DefaultMode): Unit = {
    require(path != null && path.trim.nonEmpty, "parquet sink path must be non-blank")
    frame
      .repartition(1)
      .write
      .mode(mode)
      .parquet(path)
  }

  /** The deterministic file name of the single part file a `writeSingleRow` produces.
    *
    * Spark writes `part-00000-<uuid>.snappy.parquet`; the uuid is a wall-clock-free random value
    * but it still differs between runs. Callers that need a stable name read the directory's single
    * part file rather than guessing, and this helper states the prefix they match.
    */
  val PartFilePrefix: String = "part-"

  /** True when `name` is a Spark part file rather than a Spark metadata entry.
    *
    * The `_SUCCESS` marker and `_committed_*` files are Spark bookkeeping, not data, and a manifest
    * must not list them as outputs.
    */
  def isDataFile(name: String): Boolean =
    name.startsWith(PartFilePrefix) && name.endsWith(".parquet")
}
