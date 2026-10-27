package dev.scholarchain.hadoop.job

import java.io.IOException

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.Mapper
import org.apache.hadoop.mapreduce.Reducer
import org.apache.hadoop.mapreduce.TaskInputOutputContext
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.TextInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.blocking.BlockingConfig
import dev.scholarchain.hadoop.blocking.BlockingInput
import dev.scholarchain.hadoop.blocking.BlockingKeys
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.NameNormalizer
import dev.scholarchain.hadoop.io.DeterministicTextPartitioner
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput

/** The blocking job: author and work records in, capped block buckets of members out.
  *
  * Contract:
  *
  *   - input: `scholarchain.input.paths`, a comma-separated list of DIRECTORIES produced by the
  *     normalisation jobs (`source-author` and `work`). One `TextInputFormat` mapper reads every
  *     line of every listed directory, so map task count never changes the result;
  *   - decoding: each line is tried as `SourceAuthorRecord`, then `WorkRecord`, in that fixed
  *     order, and the first type that decodes wins. A `SourceAuthorRecord` line yields exactly one
  *     member. A `WorkRecord` line yields the work member AND one author member per entry of
  *     `work.authors`, because the work's author list is the only place where a co-author context,
  *     a title and a year are visible together. A line that decodes as neither violates the
  *     upstream contract: it fails the task with an `IOException` instead of being dropped, because
  *     the closed reject-code set has no code for "not one of the two known inputs" and inventing
  *     one would be a contract change owned outside this job;
  *   - map output: `(Text, Text)`. The key is `Text(baseKey)` from
  *     [[dev.scholarchain.hadoop.blocking.BlockingKeys.keys]]; the value is the JSON of one
  *     [[BlockFeature]] whose `blockKey` is that base key.
  *     [[dev.scholarchain.hadoop.io.DeterministicTextPartitioner]] is set explicitly, so a key
  *     always reaches the same reducer for a fixed reducer count on every run;
  *   - reducers: `manifest.reducersFor(JobName, 1)`. A manifest that resolves to zero (or fewer)
  *     reducers is refused: without a reduce phase no bucket is ever computed and the job would
  *     succeed while writing nothing;
  *   - reducer: author members are deduplicated by `memberId` BEFORE bucketing, because the same
  *     author is observed twice when its work and its own `source-author` line are both inputs. The
  *     survivor is the enriched observation, chosen by [[enrichmentRank]] and then, on a tie, by
  *     the lexicographically smaller canonical JSON, so the choice is a function of the records and
  *     never of arrival order. Every dropped record increments `DUPLICATE_RECORDS` (see the counter
  *     contract). The distinct members of one base block are then sorted by `memberId`, and
  *     [[dev.scholarchain.hadoop.blocking.BlockingKeys.bucketBlock]] is called with
  *     `maxMembersPerBlock = manifest.maxBlockSize` and `seed = manifest.blockSeed.toString`. Every
  *     member is emitted with `blockKey` replaced by the bucket key it was assigned, in
  *     `(bucketKey, memberId)` order, to `block-member/` through `MultipleOutputs`. Because the
  *     bucket rule is a pure function of `(baseKey, memberIds, seed, cap)`, the same input and
  *     manifest produce the same buckets on every run;
  *   - output layout: `<runBase>/BlockingJob/block-member/part-r-<taskid>` for the members and
  *     `<runBase>/rejects/BlockingJob/schema-version=<v>/reason=<CODE>/part-m-<taskid>` for the
  *     typed rejects.
  *
  * Counter contract, asserted exactly by `BlockingJobSpec`:
  *
  *   - `INPUT_RECORDS` counts input LINES;
  *   - `ACCEPTED_RECORDS` counts block-member records emitted by the reducer. It is therefore a
  *     count of MEMBERSHIPS, not of input lines: one record that produced three block keys
  *     contributes three, and one record whose keys were split into buckets still contributes one
  *     member per key (the bucket index changes the key, not the membership count);
  *   - `REJECTED_RECORDS` counts records written to the versioned reject tree;
  *   - `MISSING_KEY_RECORDS` counts a record that produced no blocking key because its normalised
  *     name was blank. Per [[RejectPolicy]] the code `BLOCKING_EMPTY_NAME` is neither a schema
  *     failure nor one of the missing-identifier codes, so this counter is incremented directly
  *     here, and such a record is counted by BOTH `REJECTED_RECORDS` and `MISSING_KEY_RECORDS`;
  *   - `OVERSIZE_BLOCK_RECORDS` counts BASE BLOCKS that held more members than
  *     `manifest.maxBlockSize`, one increment per block, before the block was split into buckets.
  *     The block is still written, under its bucket keys: the counter measures cap pressure, it
  *     does not name dropped data;
  *   - `SCHEMA_FAILURE_RECORDS` stays zero: both accepted input types decoded, and no input is
  *     rejected for a source-schema reason;
  *   - `DUPLICATE_RECORDS` counts MEMBER records dropped inside a base block because another record
  *     of the same block carried the same `memberId`. This is its one legitimate use in this job:
  *     when a work and its `source-author` lines are both inputs, one author is observed twice, and
  *     collapsing the two into the enriched member is a consolidation this job performs on purpose
  *     rather than an accidental repeated input. An identical line repeated twice in the same block
  *     is counted the same way, because it is the same membership either way.
  *
  * Determinism: members are sorted by `memberId` before bucketing, the dedupe survivor is chosen by
  * a content rank and a canonical-JSON tie-break (never by arrival order), the bucket assignments
  * come back sorted by `(blockKey, memberId)`, keys are ordered by Hadoop's `Text` sort, no `Map`
  * or `Set` is iterated into output, provenance comes from the input record, and neither a clock
  * nor a random source is read at any point.
  */
object BlockingJob {

  /** The job name; also the directory name under the run base. */
  val JobName: String = "BlockingJob"

  /** Comma-separated input directories, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  /** Fallback reducer count when the manifest has no entry for this job. */
  val DefaultReducers: Int = 1

  /** Every named output this job writes. */
  val OutputNames: Vector[String] = Vector(JobOutputs.BlockMemberOutput, JobOutputs.Reject)

  /** Build and submit the job; the caller calls `waitForCompletion`. */
  def run(conf: Configuration, manifest: RunManifest): Job = {
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.idempotencyGuard(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.setJarByClass(classOf[BlockingMapper])
    job.setMapperClass(classOf[BlockingMapper])
    job.setReducerClass(classOf[BlockingReducer])
    job.setNumReduceTasks(reducersFor(manifest))
    job.setPartitionerClass(classOf[DeterministicTextPartitioner])
    job.setInputFormatClass(classOf[TextInputFormat])
    job.setMapOutputKeyClass(classOf[Text])
    job.setMapOutputValueClass(classOf[Text])
    JsonOutput.configure(job)
    JsonOutput.configureCompression(job)
    JsonMultipleOutputs.register(job, OutputNames)
    FileOutputFormat.setOutputPath(job, paths.runBase)
    inputPaths(conf).foreach(path => FileInputFormat.addInputPath(job, path))
    job
  }

  /** The manifest's reducer count for this job, refused when it is not positive. */
  def reducersFor(manifest: RunManifest): Int = {
    val configured = manifest.reducersFor(JobName, DefaultReducers)
    if (configured > 0) {
      configured
    } else {
      throw new IllegalArgumentException(
        JobName + " needs at least one reducer: " + RunManifest.ReducersKey + " resolved to " +
          configured + " for this job, and a blocking job without a reduce phase would emit no " +
          "block bucket at all"
      )
    }
  }

  /** Read and validate the input directories from configuration. */
  def inputPaths(conf: Configuration): Vector[Path] = {
    val raw = conf.get(InputPathsKey)
    val paths =
      if (raw == null) Vector.empty
      else raw.split(",", -1).iterator.map(_.trim).filter(_.nonEmpty).toVector
    if (paths.isEmpty) {
      throw new IllegalArgumentException(
        "no blocking input: set " + InputPathsKey +
          " to a comma-separated list of source-author and work directories"
      )
    }
    paths.map(new Path(_))
  }

  /** The blocking configuration of one run, derived only from the manifest.
    *
    * The cap and the seed are manifest fields, so a run is reproducible from the manifest alone; no
    * caller can inject a different cap through the configuration without changing the manifest.
    */
  def blockingConfig(manifest: RunManifest): BlockingConfig =
    BlockingConfig(
      maxMembersPerBlock = manifest.maxBlockSize,
      seed = manifest.blockSeed.toString
    )

  /** Open the named-output writer for a mapper whose SHUFFLE output is `(Text, Text)`.
    *
    * The named writers are registered as `(NullWritable, Text)`, the default output is never
    * written, and Java generics are erased, so presenting the same context with the named-output
    * parameters is sound rather than a reinterpretation of any data.
    */
  private[job] def namedOutputs(
      context: TaskInputOutputContext[?, ?, Text, Text]
  ): JsonMultipleOutputs =
    JsonMultipleOutputs.open(
      context.asInstanceOf[TaskInputOutputContext[?, ?, NullWritable, Text]]
    )

  /** Decode one input line into the members it observes, trying the two accepted types in order.
    *
    * A `SourceAuthorRecord` line observes one member. A `WorkRecord` line observes the work member
    * plus one author member per entry of `work.authors`, in author-position order, because that
    * line is the only input that carries a name, its co-authors, the title, the year, the venue and
    * the work's identifiers at the same time.
    */
  private[job] def decodeMember(raw: String): Either[String, Vector[BlockFeature]] =
    JsonCodecs.decodeEither[SourceAuthorRecord](raw).toOption match {
      case Some(author) => Right(Vector(authorMember(author)))
      case None =>
        JsonCodecs.decodeEither[WorkRecord](raw).toOption match {
          case Some(work) => Right(workMember(work) +: workAuthorMembers(work))
          case None =>
            Left("line is neither a SourceAuthorRecord nor a WorkRecord")
        }
    }

  /** One author observation as a blocking member.
    *
    * `SourceAuthorRecord` carries no title, year or venue, so those fields are the empty value
    * rather than a value guessed from another record. It also carries no sibling author, so a
    * single line cannot observe the other authors of the work and `coauthorContext` is empty: a
    * co-author context would need a join against the work's author list, and re-reading another
    * job's output here is exactly the coupling this record exists to avoid. The enriched
    * observation of the same author therefore comes from [[workAuthorMembers]], and the two share
    * one `memberId` so the reducer collapses them into one member.
    */
  private[job] def authorMember(author: SourceAuthorRecord): BlockFeature = {
    val normalized = NameNormalizer.normalizeName(author.normalizedName)
    BlockFeature(
      blockKey = "",
      memberId = HadoopStableIds.authorMentionId(author.workId, author.position, normalized),
      memberKind = BlockFeature.MemberKindAuthor,
      source = author.source,
      displayName = nullToEmpty(author.displayName),
      normalizedName = normalized,
      initials = NameNormalizer.initials(normalized),
      coauthorContext = Vector.empty,
      title = "",
      year = None,
      venue = None,
      affiliation = None,
      workId = author.workId,
      position = Some(author.position),
      schemaVersion = SchemaVersion.Current,
      provenance = author.provenance,
      orcid = author.orcid,
      openalexAuthorId = author.openalexAuthorId,
      dblpAuthorId = author.dblpAuthorId
    )
  }

  /** The author members a work record observes, one per author position, in position order.
    *
    * Each member carries what only this line can supply:
    *
    *   - `coauthorContext` is every OTHER author of the work, in author-position order, normalised
    *     and distinct. The member's own name is excluded by position, not by name, so two authors
    *     who share a name do not erase each other from the context;
    *   - `title` is `work.normalizedTitle` and `year` is `work.year`, copied from the work and
    *     never guessed;
    *   - `venue` is `work.venueId`. That field is an ID, not a name, and no name is reachable from
    *     this record; the id is the only venue evidence the record holds, so it is used verbatim
    *     and the blocking/venue comparison treats it as an opaque token. A later job that has a
    *     venue record can resolve it; inventing a name here would be a fabricated value;
    *   - `affiliation` is the mention's institution ids joined by one space, `None` when the
    *     mention carried none;
    *   - `orcid`, `openalexAuthorId` and `dblpAuthorId` come from the mention, and `doi` /
    *     `arxivId` from the work, so identifier agreement is computable without another file.
    *
    * `memberId` uses [[dev.scholarchain.hadoop.ids.NameNormalizer.normalizeName]] of
    * `mention.normalizedName`, the same projection [[authorMember]] uses. The id therefore matches
    * the id of the `source-author` observation of the same position, which is what lets the reducer
    * collapse the two observations instead of double-counting the author.
    */
  private[job] def workAuthorMembers(work: WorkRecord): Vector[BlockFeature] = {
    val authors = work.authors.sortBy(author => author.position)
    authors.map { mention =>
      val selfPosition = mention.position
      val normalized = NameNormalizer.normalizeName(mention.normalizedName)
      val coauthors = authors
        .filter(other => other.position != selfPosition)
        .map(other => NameNormalizer.normalizeName(other.normalizedName))
        .filter(_.nonEmpty)
        .distinct
      BlockFeature(
        blockKey = "",
        memberId = HadoopStableIds.authorMentionId(work.workId, selfPosition, normalized),
        memberKind = BlockFeature.MemberKindAuthor,
        source = work.source,
        displayName = nullToEmpty(mention.displayName),
        normalizedName = normalized,
        initials = NameNormalizer.initials(normalized),
        coauthorContext = coauthors,
        title = nullToEmpty(work.normalizedTitle),
        year = work.year,
        venue = work.venueId,
        affiliation = affiliationOf(mention),
        workId = work.workId,
        position = Some(selfPosition),
        schemaVersion = SchemaVersion.Current,
        provenance = work.provenance,
        orcid = mention.orcid,
        openalexAuthorId = mention.openalexAuthorId,
        dblpAuthorId = mention.dblpAuthorId,
        doi = work.doi,
        arxivId = work.arxivId
      )
    }
  }

  /** The affiliation of one mention as one space-joined string, `None` when it carried none. */
  private[job] def affiliationOf(mention: AuthorMention): Option[String] = {
    val ids = mention.affiliationInstitutionIds.filter(id => id != null && id.trim.nonEmpty)
    if (ids.isEmpty) None else Some(ids.mkString(" "))
  }

  /** How much match-relevant evidence one member carries.
    *
    * Used only to choose the survivor of two observations of the same author. The rank is a count
    * of present facts, so a work-derived member (co-authors, title, year, venue, affiliation, work
    * identifiers) outranks a bare `source-author` member without any special-casing of which input
    * a record came from.
    */
  private[job] def enrichmentRank(member: BlockFeature): Int =
    Vector(
      member.coauthorContext.nonEmpty,
      member.title.nonEmpty,
      member.year.isDefined,
      member.venue.isDefined,
      member.affiliation.isDefined,
      member.orcid.isDefined,
      member.openalexAuthorId.isDefined,
      member.dblpAuthorId.isDefined,
      member.doi.isDefined,
      member.arxivId.isDefined
    ).count(identity => identity)

  /** Collapse repeated `memberId`s of one block into one member, newest evidence winning.
    *
    * The input is sorted by `(memberId, blockKey, canonical JSON)` first, so the whole function is
    * a pure function of the record set and never of arrival order. Inside one `memberId` run the
    * survivor is the member with the highest [[enrichmentRank]]; on a rank tie the member with the
    * lexicographically smaller canonical JSON survives, which is deterministic because
    * [[dev.scholarchain.core.json.JsonCodecs.encode]] writes case-class fields in declaration
    * order. Every other record of the run is dropped and counted in `DUPLICATE_RECORDS`.
    *
    * The returned vector is sorted by `memberId`, which is the order the bucketing step needs.
    */
  private[job] def dedupeMembers(
      members: Vector[BlockFeature],
      context: TaskInputOutputContext[?, ?, ?, ?]
  ): Vector[BlockFeature] = {
    val sorted =
      members.sortBy(member => (member.memberId, member.blockKey, JsonCodecs.encode(member)))
    val kept = Vector.newBuilder[BlockFeature]
    var index = 0
    while (index < sorted.size) {
      val head = sorted(index)
      var survivor = head
      var survivorJson = JsonCodecs.encode(head)
      var next = index + 1
      while (next < sorted.size && sorted(next).memberId == head.memberId) {
        val candidate = sorted(next)
        val candidateJson = JsonCodecs.encode(candidate)
        val candidateRank = enrichmentRank(candidate)
        val survivorRank = enrichmentRank(survivor)
        if (
          candidateRank > survivorRank ||
          (candidateRank == survivorRank && candidateJson.compareTo(survivorJson) < 0)
        ) {
          survivor = candidate
          survivorJson = candidateJson
        }
        HadoopCounters.increment(context, HadoopCounters.DuplicateRecords)
        next += 1
      }
      kept += survivor
      index = next
    }
    kept.result()
  }

  /** One bibliographic work as a blocking member.
    *
    * A work has no personal name, so its blocking name projection is its normalised title; the
    * title is also carried in `title`, and `memberKind` keeps the two entity classes apart even
    * when a work title and a person name would collide on the same key.
    *
    * The work's author list IS visible on this line, so `coauthorContext` is populated from it in
    * author-position order, distinct and non-blank.
    */
  private[job] def workMember(work: WorkRecord): BlockFeature = {
    val title = nullToEmpty(work.title)
    val sourceOfTitle =
      if (work.normalizedTitle == null) "" else work.normalizedTitle
    val normalizedTitle =
      NameNormalizer.normalizeTitle(if (sourceOfTitle.nonEmpty) sourceOfTitle else title)
    BlockFeature(
      blockKey = "",
      memberId = work.workId,
      memberKind = BlockFeature.MemberKindWork,
      source = work.source,
      displayName = title,
      normalizedName = normalizedTitle,
      initials = NameNormalizer.initials(normalizedTitle),
      coauthorContext = work.authors
        .sortBy(author => author.position)
        .map(author => NameNormalizer.normalizeName(author.normalizedName))
        .filter(_.nonEmpty)
        .distinct,
      title = title,
      year = work.year,
      venue = work.venueId,
      affiliation = None,
      workId = work.workId,
      position = None,
      schemaVersion = SchemaVersion.Current,
      provenance = work.provenance,
      doi = work.doi,
      arxivId = work.arxivId
    )
  }

  /** The blocking inputs of one member. Every string is already normalised. */
  private[job] def blockingInput(member: BlockFeature): BlockingInput =
    BlockingInput(
      source = member.source,
      normalizedName = member.normalizedName,
      initials = member.initials,
      coauthorContext = member.coauthorContext,
      title = member.title,
      year = member.year,
      venue = member.venue,
      affiliation = member.affiliation
    )

  private def nullToEmpty(value: String): String = if (value == null) "" else value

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
        System.exit(JobCli.runAndReport(job, JobName))
    }
  }
}

/** Mapper for [[BlockingJob]]: one input line in, one member per blocking key out. */
final class BlockingMapper extends Mapper[LongWritable, Text, Text, Text] {

  private var manifest: RunManifest = null
  private var paths: JobPaths = null
  private var config: BlockingConfig = null
  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    manifest = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    paths = JobPaths(manifest)
    config = BlockingJob.blockingConfig(manifest)
    outputs = BlockingJob.namedOutputs(context)
  }

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    val raw = if (value == null) "" else value.toString
    val ordinal = if (key == null) 0L else key.get()
    BlockingJob.decodeMember(raw) match {
      case Left(problem) =>
        throw new IOException(BlockingJob.JobName + ": " + problem)
      case Right(members) =>
        members.foreach(member => emit(context, ordinal, member, raw))
    }
  }

  override def cleanup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  private def emit(
      context: Mapper[LongWritable, Text, Text, Text]#Context,
      ordinal: Long,
      member: BlockFeature,
      rawText: String
  ): Unit =
    BlockingKeys.keys(BlockingJob.blockingInput(member), config) match {
      case Left(reason) =>
        writeReject(context, ordinal, member.source.code, reason, rawText)
      case Right(keys) =>
        keys.foreach { blockKey =>
          val keyed = member.copy(blockKey = blockKey.key)
          context.write(new Text(blockKey.key), JsonOutput.line(keyed))
        }
    }

  /** Write one typed reject with the record, path and counters the other Phase 4 jobs use.
    *
    * [[RejectPolicy.write]] is typed to a `(NullWritable, Text)` output context, which this job
    * does not have: its map output is `(Text, Text)` because the block key is the shuffle key. The
    * reject record is therefore built exactly as `RejectPolicy.write` builds it and the
    * classification is delegated to [[RejectPolicy.count]], so the on-disk contract is identical.
    *
    * A blank normalised name is also counted by `MISSING_KEY_RECORDS`: the record was well-formed
    * but carried no usable blocking key, and `BLOCKING_EMPTY_NAME` is not one of the codes
    * [[RejectPolicy]] classifies as a missing key, so the counter is incremented here.
    */
  private def writeReject(
      context: Mapper[LongWritable, Text, Text, Text]#Context,
      ordinal: Long,
      sourceName: String,
      reason: RejectReason,
      rawText: String
  ): Unit = {
    val record = RejectRecord.from(
      reason = reason,
      sourceName = sourceName,
      rawText = rawText,
      recordOrdinal = ordinal,
      provenance = manifest.provenance(sourceName, "")
    )
    outputs.writeAt(
      JobOutputs.Reject,
      paths.rejectRelative(BlockingJob.JobName, reason.code),
      record
    )
    RejectPolicy.count(context, reason.code)
    if (reason.code == ReasonCodes.BlockingEmptyName) {
      HadoopCounters.increment(context, HadoopCounters.MissingKeyRecords)
    }
  }
}

/** Reducer for [[BlockingJob]]: one base block in, capped bucket members out. */
final class BlockingReducer extends Reducer[Text, Text, NullWritable, Text] {

  private var paths: JobPaths = null
  private var config: BlockingConfig = null
  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    val manifest = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    paths = JobPaths(manifest)
    config = BlockingJob.blockingConfig(manifest)
    outputs = JsonMultipleOutputs.open(context)
  }

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val baseKey = if (key == null) "" else key.toString
    val decoded = values.asScala.iterator.map(value => decode(value)).toVector
    val ordered = BlockingJob.dedupeMembers(decoded, context)

    if (ordered.size > config.maxMembersPerBlock) {
      HadoopCounters.increment(context, HadoopCounters.OversizeBlockRecords)
    }

    BlockingKeys.bucketBlock(baseKey, ordered.map(_.memberId), config) match {
      case Left(reason) =>
        throw new IOException(
          BlockingJob.JobName + ": cannot bucket block '" + baseKey + "': " + reason.code
        )
      case Right(bucketing) =>
        val members = ordered.map(member => (member.memberId, member)).toMap
        val outputPath = paths.outputRelative(BlockingJob.JobName, JobOutputs.BlockMemberOutput)
        bucketing.assignments
          .sortBy(assignment => (assignment.blockKey, assignment.memberId))
          .foreach { assignment =>
            members.get(assignment.memberId).foreach { member =>
              outputs.writeAt(
                JobOutputs.BlockMemberOutput,
                outputPath,
                member.copy(blockKey = assignment.blockKey)
              )
              HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
            }
          }
    }
  }

  override def cleanup(context: Reducer[Text, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  private def decode(value: Text): BlockFeature =
    JsonCodecs.decodeEither[BlockFeature](value.toString) match {
      case Right(member) => member
      case Left(problem) =>
        throw new IOException("map output is not a BlockFeature: " + problem)
    }
}
