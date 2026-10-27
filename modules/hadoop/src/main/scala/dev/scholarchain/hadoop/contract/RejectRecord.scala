package dev.scholarchain.hadoop.contract

import java.nio.charset.StandardCharsets

import upickle.default.ReadWriter
import upickle.default.macroRW

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.core.version.SchemaVersion

/** The serialised record written under `reject/schema-version=<v>/reason=<code>/`.
  *
  * `rawExcerpt` is a bounded, control-character-escaped prefix of the rejected input, so a reject
  * record never contains a whole 1 GiB document and never contains a raw newline that would break a
  * JSON-lines file. `rawSha256` is the SHA-256 of the FULL raw input (not of the excerpt), so a
  * rejected record can still be identified byte-exactly.
  *
  * `snapshotId` and `transformVersion` are hoisted copies of the same values in `provenance`. They
  * exist because the reject path and the counters are keyed by them before the body is decoded;
  * build the record with [[RejectRecord.from]] so they can never disagree.
  *
  * `recordOrdinal` is the zero-based position of the rejected record within its input split, which
  * makes a reject reproducible without timestamps.
  */
final case class RejectRecord(
    reasonCode: String,
    sourceName: String,
    rawExcerpt: String,
    rawSha256: String,
    recordOrdinal: Long,
    transformVersion: String,
    snapshotId: String,
    schemaVersion: SchemaVersion,
    provenance: Provenance
)

object RejectRecord {

  /** Maximum number of input characters retained in `rawExcerpt` before escaping. */
  val MaxExcerptChars: Int = 512

  /** Build a reject record, deriving `snapshotId`, `transformVersion` and `rawSha256` from the
    * supplied provenance and raw text so the body cannot drift from the run manifest.
    */
  def from(
      reason: RejectReason,
      sourceName: String,
      rawText: String,
      recordOrdinal: Long,
      provenance: Provenance
  ): RejectRecord = {
    val safeRaw = if (rawText == null) "" else rawText
    RejectRecord(
      reasonCode = reason.code,
      sourceName = sourceName,
      rawExcerpt = boundAndEscape(safeRaw),
      rawSha256 = StableId.sha256Hex(safeRaw),
      recordOrdinal = recordOrdinal,
      transformVersion = provenance.transformVersion,
      snapshotId = provenance.snapshotId,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )
  }

  /** Bound the input to [[MaxExcerptChars]] characters, then escape every character that cannot
    * appear literally in one JSON line. Deterministic for a fixed input.
    */
  def boundAndEscape(raw: String): String = {
    val safe = if (raw == null) "" else raw
    val prefix = if (safe.length > MaxExcerptChars) safe.substring(0, MaxExcerptChars) else safe
    val escaped = new StringBuilder(prefix.length + 16)
    var index = 0
    while (index < prefix.length) {
      val character = prefix.charAt(index)
      character match {
        case '\\' => escaped.append("\\\\")
        case '"' => escaped.append("\\\"")
        case '\n' => escaped.append("\\n")
        case '\r' => escaped.append("\\r")
        case '\t' => escaped.append("\\t")
        case other =>
          if (other < ' ' || other == '\u007f') {
            escaped.append("\\u")
            escaped.append(f"${other.toInt}%04x")
          } else {
            escaped.append(other)
          }
      }
      index += 1
    }
    val suffix = if (safe.length > MaxExcerptChars) "...[truncated]" else ""
    escaped.toString + suffix
  }

  /** SHA-256 of a UTF-8 string, re-exported so callers do not need to import `core` directly. */
  def sha256Hex(text: String): String =
    StableId.sha256Hex(text.getBytes(StandardCharsets.UTF_8))

  implicit val rw: ReadWriter[RejectRecord] = macroRW
}
