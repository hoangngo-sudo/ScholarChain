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
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.TextInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.MatchCandidate
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.io.DeterministicTextPartitioner
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput

/** The match-candidate job: blocking members in, deterministic candidate pairs out.
  *
  * Contract:
  *
  *   - input: `scholarchain.input.paths`, a comma-separated list of DIRECTORIES holding
  *     [[BlockFeature]] JSON lines, normally `BlockingJob/block-member`. One `TextInputFormat`
  *     mapper reads every line of every listed directory, so the map task count never changes the
  *     result;
  *   - map output: `(Text, Text)`. The key is `Text(member.blockKey)` — one BLOCK BUCKET — and the
  *     value is the canonical JSON of the member.
  *     [[dev.scholarchain.hadoop.io.DeterministicTextPartitioner]] hashes that key explicitly, so
  *     one bucket always reaches one reducer for a fixed reducer count;
  *   - reducers: `manifest.reducersFor(JobName, 1)`. A manifest that resolves to zero (or fewer)
  *     reducers is refused: a pairing job without a reduce phase would compute no pair at all and
  *     still report success;
  *   - reducer, per bucket:
  *     - every member line is counted in `INPUT_RECORDS` by the mapper, once per line;
  *     - a member whose `memberId` is blank cannot be named in a pair, so it is dropped and counted
  *       in `MISSING_KEY_RECORDS`;
  *     - the remaining members are sorted by `(memberId, canonical JSON)`, and a repeated
  *       `memberId` keeps the first of that order and counts every dropped row in
  *       `DUPLICATE_RECORDS`. Both keys make the survivor a function of the record set, never of
  *       shuffle arrival order;
  *     - candidates are emitted only between two members whose `memberKind` is
  *       [[BlockFeature.MemberKindAuthor]]. A work member still forms and fills a block — it is a
  *       legitimate member of `name`, `title` and `venue` buckets — but it produces no candidate: a
  *       work is not a researcher identity, and pairing it with an author would manufacture an
  *       entity-resolution decision this job has no evidence for. Drawing author pairs through a
  *       bucket that also holds a work member is unaffected, because the author pairs are formed
  *       from the author members alone;
  *     - every unordered pair `i < j` of the author members of one bucket gets
  *       [[dev.scholarchain.hadoop.job.MatchFeatures.features]], a fixed-order feature vector, and
  *       one [[MatchCandidate]] built through `MatchCandidate.canonical`, which orders the id pair
  *       ascending and sorts the vector into
  *       [[dev.scholarchain.hadoop.contract.MatchFeature.FixedOrder]]. The candidate carries
  *       `policyVersion = phase-4-match-1`, the current schema version and the combined provenance
  *       described below;
  *     - the bucket's candidates are sorted by `(candidateAId, candidateBId)` before any write, so
  *       the part file of a bucket is deterministic even though the reducer's input order is not;
  *     - every written candidate increments `EMITTED_MATCH_CANDIDATE_RECORDS`;
  *   - output: `<runBase>/MatchCandidateJob/match-candidate/part-r-<taskid>`, one candidate per
  *     line.
  *
  * Counter contract, asserted exactly by `MatchCandidateJobSpec`:
  *
  *   - `INPUT_RECORDS` counts member LINES, not distinct members;
  *   - `EMITTED_MATCH_CANDIDATE_RECORDS` counts candidates written. `EMITTED_PAIR_RECORDS` stays
  *     zero here: it counts observed coauthorship pairs, which is a different quantity;
  *   - `DUPLICATE_RECORDS` counts member rows dropped for repeating a `memberId` inside one bucket;
  *   - `MISSING_KEY_RECORDS` counts member rows whose `memberId` was blank;
  *   - `ACCEPTED_RECORDS`, `REJECTED_RECORDS` and `SCHEMA_FAILURE_RECORDS` stay zero: this job's
  *     output is a candidate, not an accepted entity, and it writes no reject tree. A line that is
  *     not a [[BlockFeature]] violates the upstream contract and fails the task instead of being
  *     dropped, because the closed reject-code set has no code for it.
  *
  * Provenance rule: the pair has two sources and exactly one must be written, so the candidate
  * takes the provenance of the member whose `(sourceRecordId, sourceName, snapshotId,
  * pipelineRunId, transformVersion, snapshotDate, retrievedAtUtc)` tuple sorts first. The rule is
  * total, needs no new invented provenance, and picks the same member on every run. No field is
  * merged or synthesised, because a merged `sourceRecordId` would name a record that does not
  * exist.
  *
  * Determinism: members are sorted before pairing, candidates are sorted before writing, the key is
  * content-based, no `Map` or `Set` is iterated into output, and neither a clock nor a random
  * source is read at any point.
  */
object MatchCandidateJob {

  /** The job name; also the directory name under the run base. */
  val JobName: String = "MatchCandidateJob"

  /** Comma-separated input directories, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  /** Fallback reducer count when the manifest has no entry for this job. */
  val DefaultReducers: Int = 1

  /** The comparison policy this job's candidate rows name. */
  val PolicyVersion: String = "phase-4-match-1"

  /** Every named output this job writes. */
  val OutputNames: Vector[String] = Vector(JobOutputs.MatchCandidateOutput)

  /** Build and submit the job; the caller calls `waitForCompletion`. */
  def run(conf: Configuration, manifest: RunManifest): Job = {
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.jobDir(JobName), manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.setJarByClass(classOf[MatchCandidateMapper])
    job.setMapperClass(classOf[MatchCandidateMapper])
    job.setReducerClass(classOf[MatchCandidateReducer])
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
          configured + " for this job, and a pairing job without a reduce phase would emit no " +
          "match candidate at all"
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
        "no match input: set " + InputPathsKey +
          " to a comma-separated list of block-member directories"
      )
    }
    paths.map(new Path(_))
  }

  /** Decode one input line as a blocking member. */
  private[job] def decodeMember(raw: String): Either[String, BlockFeature] =
    JsonCodecs.decodeEither[BlockFeature](raw) match {
      case Right(member) => Right(member)
      case Left(problem) => Left("line is not a BlockFeature: " + problem)
    }

  /** True when a member can be named in a candidate pair. */
  private[job] def isPairable(member: BlockFeature): Boolean =
    member.memberKind == BlockFeature.MemberKindAuthor

  /** The deterministic order of one bucket's member rows, before duplicate collapsing. */
  private[job] def memberOrder(member: BlockFeature): (String, String) =
    (member.memberId, JsonCodecs.encode(member))

  /** The comparable provenance key of the "first member wins" rule. */
  private[job] def provenanceKey(
      provenance: Provenance
  ): (String, String, String, String, String, String, String) =
    (
      nullToEmpty(provenance.sourceRecordId),
      nullToEmpty(provenance.sourceName),
      nullToEmpty(provenance.snapshotId),
      nullToEmpty(provenance.pipelineRunId),
      nullToEmpty(provenance.transformVersion),
      nullToEmpty(provenance.snapshotDate),
      if (provenance.retrievedAtUtc == null) "" else provenance.retrievedAtUtc.toString
    )

  /** The provenance of the member whose [[provenanceKey]] sorts first. */
  private[job] def combinedProvenance(first: BlockFeature, second: BlockFeature): Provenance = {
    val left = provenanceKey(first.provenance)
    val right = provenanceKey(second.provenance)
    val ordering = Ordering.Tuple7(
      Ordering.String,
      Ordering.String,
      Ordering.String,
      Ordering.String,
      Ordering.String,
      Ordering.String,
      Ordering.String
    )
    if (ordering.lteq(left, right)) first.provenance else second.provenance
  }

  /** One candidate for an ordered member pair, in canonical id and feature order. */
  private[job] def candidate(
      blockKey: String,
      first: BlockFeature,
      second: BlockFeature
  ): MatchCandidate =
    MatchCandidate.canonical(
      candidateAId = first.memberId,
      candidateBId = second.memberId,
      blockKey = blockKey,
      features = MatchFeatures.features(first, second),
      policyVersion = PolicyVersion,
      schemaVersion = SchemaVersion.Current,
      provenance = combinedProvenance(first, second)
    )

  private[job] def nullToEmpty(value: String): String = if (value == null) "" else value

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

/** Mapper for [[MatchCandidateJob]]: one member line in, one `(blockKey, member)` pair out. */
final class MatchCandidateMapper extends Mapper[LongWritable, Text, Text, Text] {

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    val raw = if (value == null) "" else value.toString
    MatchCandidateJob.decodeMember(raw) match {
      case Left(problem) =>
        throw new IOException(MatchCandidateJob.JobName + ": " + problem)
      case Right(member) =>
        context.write(new Text(member.blockKey), JsonOutput.line(member))
    }
  }
}

/** Reducer for [[MatchCandidateJob]]: one block bucket in, sorted candidates out. */
final class MatchCandidateReducer extends Reducer[Text, Text, NullWritable, Text] {

  private var paths: JobPaths = null
  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Reducer[Text, Text, NullWritable, Text]#Context): Unit = {
    paths = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(manifest) => JobPaths(manifest)
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    outputs = JsonMultipleOutputs.open(context)
  }

  override def reduce(
      key: Text,
      values: java.lang.Iterable[Text],
      context: Reducer[Text, Text, NullWritable, Text]#Context
  ): Unit = {
    val blockKey = if (key == null) "" else key.toString
    val members = values.asScala.iterator.map(value => decode(value)).toVector
    val named = members.filter { member =>
      val usable = member.memberId != null && member.memberId.trim.nonEmpty
      if (!usable) HadoopCounters.increment(context, HadoopCounters.MissingKeyRecords)
      usable
    }
    val authors = distinctById(named, context).filter(MatchCandidateJob.isPairable)

    val outputPath =
      paths.outputRelative(MatchCandidateJob.JobName, JobOutputs.MatchCandidateOutput)
    candidates(blockKey, authors).foreach { candidate =>
      outputs.writeAt(JobOutputs.MatchCandidateOutput, outputPath, candidate)
      HadoopCounters.increment(context, HadoopCounters.EmittedMatchCandidateRecords)
    }
  }

  override def cleanup(context: Reducer[Text, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  /** Every member once, in `(memberId, canonical JSON)` order, counting the dropped repeats.
    *
    * The vector is already sorted by `memberId` first, so a repeated id is adjacent to the row that
    * kept it and no set of ids has to be materialised.
    */
  private def distinctById(
      members: Vector[BlockFeature],
      context: Reducer[Text, Text, NullWritable, Text]#Context
  ): Vector[BlockFeature] = {
    val ordered = members.sortBy(MatchCandidateJob.memberOrder)
    val kept = Vector.newBuilder[BlockFeature]
    var lastId: String = ""
    var first = true
    ordered.foreach { member =>
      if (!first && member.memberId == lastId) {
        HadoopCounters.increment(context, HadoopCounters.DuplicateRecords)
      } else {
        kept += member
        lastId = member.memberId
        first = false
      }
    }
    kept.result()
  }

  /** Every unordered pair of the given members, in canonical and sorted pair order. */
  private def candidates(
      blockKey: String,
      members: Vector[BlockFeature]
  ): Vector[MatchCandidate] = {
    val built = Vector.newBuilder[MatchCandidate]
    var index = 0
    while (index < members.size) {
      var other = index + 1
      while (other < members.size) {
        built += MatchCandidateJob.candidate(blockKey, members(index), members(other))
        other += 1
      }
      index += 1
    }
    built
      .result()
      .sortBy(candidate => (candidate.candidateAId, candidate.candidateBId))
  }

  private def decode(value: Text): BlockFeature =
    MatchCandidateJob.decodeMember(value.toString) match {
      case Right(member) => member
      case Left(problem) =>
        throw new IOException("map output is not a BlockFeature: " + problem)
    }
}
