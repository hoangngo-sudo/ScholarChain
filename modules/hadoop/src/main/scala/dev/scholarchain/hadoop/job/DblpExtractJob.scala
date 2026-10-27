package dev.scholarchain.hadoop.job

import java.io.IOException

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.Mapper
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Venue
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.ParsedDblpRecord
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.NameNormalizer
import dev.scholarchain.hadoop.io.DblpInputItem
import dev.scholarchain.hadoop.io.DblpXmlInputFormat
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput
import dev.scholarchain.hadoop.normalize.DblpNormalizer
import dev.scholarchain.hadoop.normalize.NormalizedWork

/** The DBLP extraction job: complete XML records in, curated records out.
  *
  * Contract:
  *
  *   - input `(LongWritable, Text)` from [[DblpXmlInputFormat]]: the key is the record ordinal in
  *     the file and the value is one [[DblpInputItem]] (a complete record element, or a boundary
  *     reject marker);
  *   - output `(NullWritable, Text)` under `<runBase>/DblpExtractJob/`:
  *     - `work` — one `WorkRecord` per accepted record;
  *     - `author-mention` — one `AuthorMention` per author position;
  *     - `source-author` — one `SourceAuthorRecord` per author position;
  *     - `venue` — one `Venue` per accepted record that names a venue (`journal`, `booktitle`,
  *       `school` or `publisher`, in that precedence);
  *     - `rejects/<schema-version>/reason=<CODE>` — one `RejectRecord` per rejected input.
  *   - reducers: none. This job is map-only, so `scholarchain.reducers` is not consulted; every
  *     output is written by the map task that read the record, and no shuffle occurs.
  *
  * Counter invariant: exactly one of `ACCEPTED_RECORDS` or `REJECTED_RECORDS` is incremented for
  * every `INPUT_RECORDS` increment, so `ACCEPTED + REJECTED == INPUT` holds for this job.
  * `OVERSIZE_AUTHOR_TEAM_RECORDS` is an additional observation on an ACCEPTED record, not a
  * rejection: the team cap is enforced when pairs are generated, because dropping the observation
  * here would lose the evidence that the team existed.
  *
  * The venue count is deliberately NOT a counter. The `venue` output is a normal projection of an
  * accepted record, so its count is derivable by counting the records in that directory, and no
  * accepted record is dropped or added by writing it. Deduplication of equal venues is also not
  * done here: two accepted works naming the same journal emit two `Venue` records with the same
  * `venueId`, and `GraphExportPrepJob` collapses them. A map-only job cannot see the whole dataset,
  * so deduplicating here would be a per-split, order-dependent decision.
  *
  * `DUPLICATE_RECORDS` and `CONFLICT_RECORDS` are not produced here: a map-only job cannot see the
  * whole dataset, so cross-record duplicate detection belongs to the identifier join.
  */
object DblpExtractJob {

  /** The job name; also the directory name under the run base. */
  val JobName: String = "DblpExtractJob"

  /** Comma-separated input paths, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  /** Source name recorded in provenance and in every reject body. */
  val SourceName: String = SourceType.Dblp.code

  /** Every named output this job writes. */
  val OutputNames: Vector[String] =
    Vector(
      JobOutputs.Work,
      JobOutputs.AuthorMention,
      JobOutputs.SourceAuthor,
      JobOutputs.Venue,
      JobOutputs.Reject
    )

  /** Build and submit the job; the caller calls `waitForCompletion`.
    *
    * The manifest comes from the caller (not from `conf` a second time) so a driver and the mappers
    * cannot disagree about it; the mappers re-parse the same keys out of the configuration the
    * driver stamps, which is the only channel a task has.
    */
  def run(conf: Configuration, manifest: RunManifest): Job = {
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.idempotencyGuard(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.setJarByClass(classOf[DblpExtractMapper])
    job.setMapperClass(classOf[DblpExtractMapper])
    job.setNumReduceTasks(0)
    job.setInputFormatClass(classOf[DblpXmlInputFormat])
    job.setMapOutputKeyClass(classOf[NullWritable])
    job.setMapOutputValueClass(classOf[Text])
    JsonOutput.configure(job)
    JsonOutput.configureCompression(job)
    JsonMultipleOutputs.register(job, OutputNames)
    FileOutputFormat.setOutputPath(job, paths.runBase)
    inputPaths(conf).foreach(path => FileInputFormat.addInputPath(job, path))
    job
  }

  /** Read and validate the input paths from configuration. */
  def inputPaths(conf: Configuration): Vector[Path] = {
    val raw = conf.get(InputPathsKey)
    val paths =
      if (raw == null) Vector.empty
      else raw.split(",", -1).iterator.map(_.trim).filter(_.nonEmpty).toVector
    if (paths.isEmpty) {
      throw new IllegalArgumentException(
        "no DBLP input: set " + InputPathsKey + " to a comma-separated list of input paths"
      )
    }
    paths.map(new Path(_))
  }

  def main(args: Array[String]): Unit = {
    val parsed = for {
      conf <- JobCli.parseArguments(new Configuration(), args)
      manifest <- RunManifest.fromConfiguration(conf)
    } yield (conf, manifest)
    parsed match {
      case Left(problem) =>
        System.err.println(JobName + ": " + problem)
        System.exit(2)
      case Right((conf, manifest)) =>
        val job = run(conf, manifest)
        val code = JobCli.runAndReport(job, JobName)
        System.exit(code)
    }
  }
}

/** Mapper for [[DblpExtractJob]].
  *
  * The mapper owns no state that survives a task except the wrapper it opens in `setup` and closes
  * in `cleanup`; there is no static counter and no cross-record cache, so the number of map tasks
  * cannot change the result.
  */
final class DblpExtractMapper extends Mapper[LongWritable, Text, NullWritable, Text] {

  private var manifest: RunManifest = null
  private var paths: JobPaths = null
  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit = {
    manifest = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    paths = JobPaths(manifest)
    outputs = JsonMultipleOutputs.open(context)
  }

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context
  ): Unit = {
    val raw = if (value == null) "" else value.toString
    val ordinal = if (key == null) 0L else key.get()
    DblpInputItem.decode(raw) match {
      case Left(problem) =>
        HadoopCounters.increment(context, HadoopCounters.InputRecords)
        writeReject(context, ordinal, ReasonCodes.DblpMalformedXml, problem, raw)
      case Right(item) =>
        HadoopCounters.increment(context, HadoopCounters.InputRecords)
        if (item.isReject) {
          writeReject(
            context,
            item.ordinal,
            item.reasonCode,
            item.reasonDetail,
            item.payload
          )
        } else {
          extract(context, item)
        }
    }
  }

  override def cleanup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  private def extract(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      item: DblpInputItem
  ): Unit =
    DblpRecordParser.parse(item.payload) match {
      case Left(reason) =>
        writeReject(context, item.ordinal, reason.code, reason.detail, item.payload)
      case Right(parsed) =>
        if (parsed.authors.size > manifest.maxAuthorTeamSize) {
          HadoopCounters.increment(context, HadoopCounters.OversizeAuthorTeamRecords)
        }
        DblpNormalizer.normalize(
          parsed,
          manifest.provenance(DblpExtractJob.SourceName, parsed.key.trim)
        ) match {
          case Left(reason) =>
            writeReject(context, item.ordinal, reason.code, reason.detail, item.payload)
          case Right(normalized) =>
            writeAccepted(normalized)
            writeVenue(parsed, normalized)
            HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
        }
    }

  /** Write the venue of one accepted record, if the record names one.
    *
    * The id is the Phase 4 venue formula over the DBLP source code and the normalised name, so the
    * same journal always produces the same id; `venueType` is the record element name (`article`,
    * `inproceedings`, ...) and `publisher` is the source's `publisher` element, kept only when it
    * is non-blank. `issn` stays `None` because a DBLP record carries no ISSN.
    *
    * The provenance is the accepted work's provenance, whose `sourceRecordId` is the DBLP key, so a
    * venue record can always be traced back to the exact record that named it.
    */
  private def writeVenue(parsed: ParsedDblpRecord, normalized: NormalizedWork): Unit =
    parsed.venue.foreach { name =>
      val normalizedName = NameNormalizer.normalizeTitle(name)
      val venue = Venue(
        venueId = HadoopStableIds.venueId(SourceType.Dblp, normalizedName),
        name = name,
        normalizedName = normalizedName,
        issn = None,
        venueType = Some(parsed.recordType),
        publisher = parsed.publisher,
        schemaVersion = SchemaVersion.Current,
        provenance = normalized.work.provenance
      )
      outputs.writeAt(
        JobOutputs.Venue,
        paths.outputRelative(DblpExtractJob.JobName, JobOutputs.Venue),
        venue
      )
    }

  private def writeAccepted(normalized: NormalizedWork): Unit = {
    val workPath = paths.outputRelative(DblpExtractJob.JobName, JobOutputs.Work)
    val mentionPath = paths.outputRelative(DblpExtractJob.JobName, JobOutputs.AuthorMention)
    val sourceAuthorPath = paths.outputRelative(DblpExtractJob.JobName, JobOutputs.SourceAuthor)
    outputs.writeAt(JobOutputs.Work, workPath, normalized.work)
    normalized.authorMentions.foreach(mention =>
      outputs.writeAt(JobOutputs.AuthorMention, mentionPath, mention)
    )
    normalized.sourceAuthors.foreach(sourceAuthor =>
      outputs.writeAt(JobOutputs.SourceAuthor, sourceAuthorPath, sourceAuthor)
    )
  }

  private def writeReject(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      ordinal: Long,
      code: String,
      detail: String,
      rawText: String
  ): Unit =
    val _ = RejectPolicy.write(
      context = context,
      outputs = outputs,
      paths = paths,
      manifest = manifest,
      jobName = DblpExtractJob.JobName,
      sourceName = DblpExtractJob.SourceName,
      ordinal = ordinal,
      reason = RejectReason.of(code, detail),
      rawText = rawText
    )
}
