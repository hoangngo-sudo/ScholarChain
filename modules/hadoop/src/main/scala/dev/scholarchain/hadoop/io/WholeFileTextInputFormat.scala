package dev.scholarchain.hadoop.io

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.InputSplit
import org.apache.hadoop.mapreduce.JobContext
import org.apache.hadoop.mapreduce.RecordReader
import org.apache.hadoop.mapreduce.TaskAttemptContext
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.FileSplit

/** A non-splittable input format whose one record is a whole file.
  *
  * Used for sources whose published unit is a document rather than a line: an ORCID person record
  * is one multi-line XML document per file. Splitting such a file would produce fragments that the
  * name-space-aware parser cannot interpret, so [[isSplitable]] is `false` for the same reason as
  * [[DblpXmlInputFormat]].
  *
  * The key is the byte offset `0` of the file, and the value is the file decoded as UTF-8 with a
  * leading byte-order mark removed. Encoding selection from an XML declaration is the DBLP
  * decoder's job and is not reused here, because an ORCID record must fail in
  * [[dev.scholarchain.hadoop.normalize.OrcidNormalizer]] (with an ORCID reason code) rather than in
  * a DBLP decoder with a DBLP reason code.
  */
final class WholeFileTextInputFormat extends FileInputFormat[LongWritable, Text] {

  override protected def isSplitable(context: JobContext, filename: Path): Boolean = false

  override def createRecordReader(
      split: InputSplit,
      context: TaskAttemptContext
  ): RecordReader[LongWritable, Text] = new WholeFileTextRecordReader
}

object WholeFileTextInputFormat {

  /** Maximum size of one whole-file input, in bytes. */
  val MaxFileBytesKey: String = "scholarchain.input.max.file.bytes"

  /** Sixty-four mebibytes, comfortably above an ORCID person record. */
  val DefaultMaxFileBytes: Long = 64L * 1024L * 1024L
}

/** One-record reader for [[WholeFileTextInputFormat]]. */
final class WholeFileTextRecordReader extends RecordReader[LongWritable, Text] {

  private val currentKey = new LongWritable(0L)
  private val currentValue = new Text()
  private var delivered = false

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit = {
    val fileSplit = split match {
      case value: FileSplit => value
      case other =>
        throw new IOException(
          "WholeFileTextRecordReader requires a FileSplit, got " +
            (if (other == null) "null" else other.getClass.getName)
        )
    }
    val conf = context.getConfiguration
    val path = fileSplit.getPath
    val limit = conf.getLong(
      WholeFileTextInputFormat.MaxFileBytesKey,
      WholeFileTextInputFormat.DefaultMaxFileBytes
    )
    val declaredLength = fileSplit.getLength
    if (declaredLength > limit) {
      throw new IOException(
        "whole-file input '" + path + "' is " + declaredLength + " bytes, above the " + limit +
          "-byte per-file bound (" + WholeFileTextInputFormat.MaxFileBytesKey + ")"
      )
    }
    val fileSystem = path.getFileSystem(conf)
    val stream = fileSystem.open(path)
    val buffer = new ByteArrayOutputStream(
      math.min(math.max(declaredLength, 8192L), 16L * 1024L * 1024L).toInt
    )
    val chunk = new Array[Byte](64 * 1024)
    try {
      var read = stream.read(chunk)
      while (read > 0) {
        buffer.write(chunk, 0, read)
        read = stream.read(chunk)
      }
    } finally {
      stream.close()
    }
    val text = new String(buffer.toByteArray, StandardCharsets.UTF_8)
    currentValue.set(stripBom(text))
  }

  override def nextKeyValue(): Boolean = {
    if (delivered) false
    else {
      delivered = true
      true
    }
  }

  override def getCurrentKey: LongWritable = currentKey

  override def getCurrentValue: Text = currentValue

  override def getProgress: Float = if (delivered) 1.0f else 0.0f

  override def close(): Unit = delivered = true

  private def stripBom(text: String): String =
    if (text.nonEmpty && text.charAt(0) == '\ufeff') text.substring(1) else text
}
