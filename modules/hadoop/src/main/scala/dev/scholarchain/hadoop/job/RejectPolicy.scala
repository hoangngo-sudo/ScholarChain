package dev.scholarchain.hadoop.job

import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.TaskInputOutputContext

import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.io.JsonMultipleOutputs

/** The one place a mapper decides what a reject means for the counters.
  *
  * Two classifications are needed, and both are derived from the reason code rather than passed in
  * by the caller, so a job cannot forget one:
  *
  *   - a SCHEMA FAILURE is a record the source's own schema did not admit: malformed XML/JSON, an
  *     undeclared entity, a truncated or mismatched element boundary, an oversized record, an
  *     unsupported record or work type, or a document with no items at all;
  *   - a MISSING KEY is a record that was well-formed but carried no usable identifier, which is
  *     what makes it unlinkable downstream.
  *
  * Both are subsets of `REJECTED_RECORDS`, never alternatives to it: a record rejected for a
  * missing key increments both `REJECTED_RECORDS` and `MISSING_KEY_RECORDS`. That is why the
  * counters are read by name and asserted individually instead of being summed.
  *
  * The classification lives here rather than in `contract/ReasonCodes` because it is a Phase 4 job
  * policy, not a property of the code itself: a later job may reject the same code for a different
  * reason.
  */
object RejectPolicy {

  private val SchemaFailures: Set[String] = Set(
    ReasonCodes.DblpDecodeUnknownEncoding,
    ReasonCodes.DblpDecodeInvalidBytes,
    ReasonCodes.DblpDecodeEmptyInput,
    ReasonCodes.DblpMalformedXml,
    ReasonCodes.DblpUndeclaredEntity,
    ReasonCodes.DblpUnsupportedRecordType,
    ReasonCodes.DblpTruncatedRecord,
    ReasonCodes.DblpMismatchedTags,
    ReasonCodes.DblpRecordOversize,
    ReasonCodes.OpenAlexMalformedJson,
    ReasonCodes.OpenAlexUnsupportedType,
    ReasonCodes.OrcidMalformedXml,
    ReasonCodes.OrcidUnsupportedDocument,
    ReasonCodes.CrossrefMalformedJson,
    ReasonCodes.CrossrefUnsupportedType,
    ReasonCodes.CrossrefEmptyDocument,
    ReasonCodes.OpenCitationsMalformedJson,
    ReasonCodes.OpenCitationsUnsupportedCitationEdge,
    ReasonCodes.OpenCitationsEmptyDocument
  )

  private val MissingKeys: Set[String] = Set(
    ReasonCodes.DblpMissingKey,
    ReasonCodes.DblpNormalizeMissingKey,
    ReasonCodes.OpenAlexMissingId,
    ReasonCodes.OrcidMissingId,
    ReasonCodes.CrossrefMissingDoi,
    ReasonCodes.OpenCitationsMissingId,
    ReasonCodes.IdentityLinkMissingMention
  )

  def isSchemaFailure(code: String): Boolean = SchemaFailures.contains(code)

  def isMissingKey(code: String): Boolean = MissingKeys.contains(code)

  /** Build the reject body, write it to the versioned reason path, and count it.
    *
    * `rawText` is bounded and escaped by [[RejectRecord.from]] and hashed in full, so a caller may
    * pass the whole rejected input without risking an unbounded record or a broken JSON line.
    */
  def write(
      context: TaskInputOutputContext[?, ?, NullWritable, Text],
      outputs: JsonMultipleOutputs,
      paths: JobPaths,
      manifest: RunManifest,
      jobName: String,
      sourceName: String,
      ordinal: Long,
      reason: RejectReason,
      rawText: String
  ): RejectRecord = {
    val record = RejectRecord.from(
      reason = reason,
      sourceName = sourceName,
      rawText = rawText,
      recordOrdinal = ordinal,
      provenance = manifest.provenance(sourceName, "")
    )
    outputs.writeAt(
      JobOutputs.Reject,
      paths.rejectRelative(jobName, reason.code),
      record
    )
    count(context, reason.code)
    record
  }

  /** Count a reject: `REJECTED_RECORDS` always, plus the narrower classification when it applies.
    */
  def count(context: TaskInputOutputContext[?, ?, ?, ?], code: String): Unit = {
    HadoopCounters.increment(context, HadoopCounters.RejectedRecords)
    if (isSchemaFailure(code))
      HadoopCounters.increment(context, HadoopCounters.SchemaFailureRecords)
    if (isMissingKey(code)) HadoopCounters.increment(context, HadoopCounters.MissingKeyRecords)
  }
}
