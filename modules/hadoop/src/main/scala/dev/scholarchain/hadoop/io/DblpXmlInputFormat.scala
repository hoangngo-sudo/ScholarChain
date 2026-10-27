package dev.scholarchain.hadoop.io

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.InputSplit
import org.apache.hadoop.mapreduce.JobContext
import org.apache.hadoop.mapreduce.RecordReader
import org.apache.hadoop.mapreduce.TaskAttemptContext
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat

import dev.scholarchain.hadoop.dblp.DblpRecordScanner

/** A whole-file DBLP input format.
  *
  * The file is NOT split, and that is the central correctness decision of the reader: a MapReduce
  * split boundary in the middle of `<article ...>` would hand a mapper a fragment that no
  * well-formedness rule can recover. [[DblpRecordScanner]] guarantees record boundaries inside one
  * decoded document, so the guarantee is only valid when one document is one split. [[isSplitable]]
  * therefore returns `false`, and parallelism comes from having more than one input file (the
  * pipeline partitions a dump into bounded files before ingestion) rather than from arbitrary byte
  * offsets.
  *
  * The cost is stated plainly: the decoder of this phase takes the whole file as one byte array, so
  * one file must fit in the heap of one map task. [[MaxFileBytesKey]] bounds that memory with a
  * loud `IOException` instead of an `OutOfMemoryError`. A streaming decoder is a separate, measured
  * change rather than an untested rewrite here.
  *
  * Negative consequence, recorded so it cannot surprise a caller: an empty file yields exactly one
  * `REJECT` item (`DBLP_DECODE_EMPTY_INPUT`), not zero records, because an empty input is a
  * schema-level failure rather than an empty result.
  */
final class DblpXmlInputFormat extends FileInputFormat[LongWritable, Text] {

  override protected def isSplitable(context: JobContext, filename: Path): Boolean = false

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new DblpRecordReader
}

object DblpXmlInputFormat {

  /** Maximum size of one DBLP input file, in bytes. */
  val MaxFileBytesKey: String = "scholarchain.dblp.max.file.bytes"

  /** Two gibibytes: the largest file one map task is allowed to materialise. */
  val DefaultMaxFileBytes: Long = 2L * 1024L * 1024L * 1024L

  /** Maximum decoded size of one record element, in characters. */
  val MaxRecordCharsKey: String = "scholarchain.dblp.max.record.chars"

  /** Read the per-record character bound, falling back to the scanner default. */
  def maxRecordChars(conf: Configuration): Int = {
    val configured = conf.getInt(MaxRecordCharsKey, DblpRecordScanner.DefaultMaxRecordChars)
    if (configured > 0) configured else DblpRecordScanner.DefaultMaxRecordChars
  }
}
