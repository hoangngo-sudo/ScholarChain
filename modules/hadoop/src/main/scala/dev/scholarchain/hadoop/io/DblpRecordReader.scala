package dev.scholarchain.hadoop.io

import java.io.ByteArrayOutputStream
import java.io.IOException

import org.apache.hadoop.fs.FSDataInputStream
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.InputSplit
import org.apache.hadoop.mapreduce.RecordReader
import org.apache.hadoop.mapreduce.TaskAttemptContext
import org.apache.hadoop.mapreduce.lib.input.FileSplit

import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.dblp.DblpRecordScanner
import dev.scholarchain.hadoop.dblp.DblpXmlDecoder
import dev.scholarchain.hadoop.dblp.ScannedItem

/** The value a [[DblpXmlInputFormat]] mapper reads.
  *
  * A record boundary can produce two things, and both must reach the mapper:
  *
  *   - `RECORD`: one complete record element, unmodified, as the scanner cut it;
  *   - `REJECT`: a boundary the scanner could not turn into a record (truncated, mismatched tags,
  *     oversized, or an unsupported element type), carrying the typed reason.
  *
  * The reader therefore has a reject channel of exactly this shape. Hadoop's `RecordReader` has no
  * second channel, so a reject is delivered as an ordinary value with a marker: `TextOutputFormat`
  * never sees it, and the mapper classifies it into `RejectRecord` before writing. A rejected
  * boundary is thus never silently dropped, and it is also never mistaken for a record because the
  * kind is an explicit field, not a heuristic on the payload.
  *
  * On the wire the item is six tab-separated fields:
  *
  * {{{
  * RECORD \t ordinal \t recordType \t reasonCode \t reasonDetail \t rawXml
  * REJECT \t ordinal \t recordType \t reasonCode \t reasonDetail \t marker
  * }}}
  *
  * `reasonDetail` is our own short text and `rawXml` may legitimately contain tabs and newlines, so
  * decoding splits into at most six fields and keeps everything from the sixth onward verbatim.
  *
  * `payload` for a REJECT is a deterministic marker rather than source bytes, and that is a
  * deliberate choice: an oversized record is never buffered ([[DblpRecordScanner]] streams past it)
  * and a truncated or mismatched record has no complete element to quote, so there is no faithful
  * excerpt to carry. The marker names the boundary, and the reject body hashes it, so the reject is
  * still identifiable without inventing or retaining bytes.
  */
final case class DblpInputItem(
    kind: String,
    ordinal: Long,
    recordType: String,
    reasonCode: String,
    reasonDetail: String,
    payload: String
) {

  def isRecord: Boolean = kind == DblpInputItem.RecordKind

  def isReject: Boolean = kind == DblpInputItem.RejectKind
}

object DblpInputItem {

  val RecordKind: String = "RECORD"

  val RejectKind: String = "REJECT"

  private val FieldCount = 6

  private val Separator = "\t"

  def record(ordinal: Long, recordType: String, rawXml: String): DblpInputItem =
    DblpInputItem(RecordKind, ordinal, recordType, "", "", rawXml)

  /** A boundary reject. `marker` replaces the excerpt that no buffered text could supply. */
  def reject(ordinal: Long, recordType: String, reason: RejectReason): DblpInputItem =
    DblpInputItem(
      RejectKind,
      ordinal,
      recordType,
      reason.code,
      reason.detail,
      "<boundary-reject ordinal=" + ordinal + " type=" + bounded(recordType) + " reason=" +
        reason.code + ">"
    )

  def encode(item: DblpInputItem): String =
    Vector(
      item.kind,
      item.ordinal.toString,
      item.recordType,
      item.reasonCode,
      item.reasonDetail,
      item.payload
    ).mkString(Separator)

  def decode(text: String): Either[String, DblpInputItem] = {
    if (text == null || text.isEmpty) {
      Left("input item is empty")
    } else {
      val parts = text.split(Separator, FieldCount)
      if (parts.length != FieldCount) {
        Left("input item is not a six-field DBLP input item")
      } else if (parts(0) != RecordKind && parts(0) != RejectKind) {
        Left("unknown input item kind '" + bounded(parts(0)) + "'")
      } else {
        parseLong(parts(1)) match {
          case None => Left("input item ordinal is not a number: '" + bounded(parts(1)) + "'")
          case Some(ordinal) =>
            Right(
              DblpInputItem(
                kind = parts(0),
                ordinal = ordinal,
                recordType = parts(2),
                reasonCode = parts(3),
                reasonDetail = parts(4),
                payload = parts(5)
              )
            )
        }
      }
    }
  }

  private def parseLong(raw: String): Option[Long] = {
    var index = 0
    var negative = false
    if (raw.nonEmpty && (raw.charAt(0) == '-' || raw.charAt(0) == '+')) {
      negative = raw.charAt(0) == '-'
      index = 1
    }
    var ok = index < raw.length
    while (ok && index < raw.length) {
      if (!raw.charAt(index).isDigit) ok = false
      index += 1
    }
    if (!ok) None
    else {
      try Some(raw.toLong)
      catch { case _: NumberFormatException => None }
    }
  }

  private def bounded(value: String): String =
    if (value == null) ""
    else if (value.length <= 40) value
    else value.substring(0, 40) + "..."
}

/** Whole-file reader that yields one [[DblpInputItem]] per record boundary.
  *
  * Lifecycle: [[initialize]] reads and decodes the file once, then [[nextKeyValue]] walks the
  * scanner. Nothing is re-read and nothing is buffered twice: the decoded document is retained for
  * the length of the split, which is the price of the whole-file decoder described in
  * [[DblpXmlInputFormat]].
  *
  * Progress is reported from the number of decoded characters of emitted items over the document
  * length, so it is monotone and never exceeds one. It is an estimate, and it is never used to
  * decide which records are emitted.
  */
final class DblpRecordReader extends RecordReader[LongWritable, Text] {

  private val currentKey = new LongWritable()
  private val currentValue = new Text()
  private var stream: FSDataInputStream = null
  private var items: Iterator[DblpInputItem] = Iterator.empty
  private var documentChars: Long = 0L
  private var consumedChars: Long = 0L
  private var finished = false

  override def initialize(split: InputSplit, context: TaskAttemptContext): Unit = {
    val fileSplit = split match {
      case value: FileSplit => value
      case other =>
        throw new IOException(
          "DblpRecordReader requires a FileSplit, got " + (if (other == null) "null"
                                                           else other.getClass.getName)
        )
    }
    val conf = context.getConfiguration
    val path = fileSplit.getPath
    val limit =
      conf.getLong(DblpXmlInputFormat.MaxFileBytesKey, DblpXmlInputFormat.DefaultMaxFileBytes)
    val declaredLength = fileSplit.getLength
    if (declaredLength > limit) {
      throw new IOException(
        "DBLP input file '" + path + "' is " + declaredLength + " bytes, above the " + limit +
          "-byte per-file bound. Split it into files below " + DblpXmlInputFormat.MaxFileBytesKey +
          " before ingestion; this reader never splits an XML record."
      )
    }
    val maxRecordChars = DblpXmlInputFormat.maxRecordChars(conf)
    val fileSystem = path.getFileSystem(conf)
    stream = fileSystem.open(path)
    val bytes = readAll(stream, declaredLength, path, limit)
    val decoded = DblpXmlDecoder.decode(bytes)
    items = decoded match {
      case Left(reason) =>
        Iterator(DblpInputItem.reject(0L, "", reason))
      case Right(document) =>
        documentChars = document.length.toLong
        DblpRecordScanner.scan(document, maxRecordChars).map(toItem)
    }
  }

  override def nextKeyValue(): Boolean = {
    if (items.hasNext) {
      val item = items.next()
      consumedChars += item.payload.length.toLong + item.reasonDetail.length.toLong
      currentKey.set(item.ordinal)
      currentValue.set(DblpInputItem.encode(item))
      true
    } else {
      finished = true
      false
    }
  }

  override def getCurrentKey: LongWritable = currentKey

  override def getCurrentValue: Text = currentValue

  override def getProgress: Float = {
    if (finished) 1.0f
    else if (documentChars <= 0L) 0.0f
    else math.min(0.99, consumedChars.toDouble / documentChars.toDouble).toFloat
  }

  override def close(): Unit = {
    if (stream != null) {
      stream.close()
      stream = null
    }
    items = Iterator.empty
    finished = true
  }

  private def toItem(item: ScannedItem): DblpInputItem =
    item match {
      case ScannedItem.Record(value) =>
        DblpInputItem.record(value.ordinal, value.recordType, value.rawXml)
      case ScannedItem.Reject(value) =>
        DblpInputItem.reject(value.ordinal, "", value.reason)
    }

  private def readAll(
      input: FSDataInputStream,
      declaredLength: Long,
      path: Path,
      limit: Long
  ): Array[Byte] = {
    val initial = math.min(math.max(declaredLength, 8192L), 16L * 1024L * 1024L).toInt
    val buffer = new ByteArrayOutputStream(initial)
    val chunk = new Array[Byte](64 * 1024)
    var total = 0L
    var read = input.read(chunk)
    while (read > 0) {
      total += read
      if (total > limit) {
        throw new IOException(
          "DBLP input file '" + path + "' grew past the " + limit + "-byte per-file bound while reading"
        )
      }
      buffer.write(chunk, 0, read)
      read = input.read(chunk)
    }
    buffer.toByteArray
  }
}
