package dev.scholarchain.hadoop.job

import java.io.IOException
import java.util.Locale

import scala.collection.mutable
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

import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.IdentifierKey
import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.contract.RejectRecord
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.ids.HadoopStableIds
import dev.scholarchain.hadoop.ids.IdentifierNormalizer
import dev.scholarchain.hadoop.io.DeterministicTextPartitioner
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput

/** The identifier-join preparation job: identifier claims in, canonical key map out.
  *
  * Contract:
  *
  *   - input: `scholarchain.input.paths`, a comma-separated list of DIRECTORIES produced by the
  *     normalisation jobs (`work`, `source-author`, `researcher`, `identity-link`). One
  *     `TextInputFormat` mapper reads every line of every listed directory, so map task count never
  *     changes the result;
  *   - decoding: each line is tried as `WorkRecord`, `SourceAuthorRecord`, `CanonicalResearcher`,
  *     then `IdentityLink`, in that fixed order, and the first type that decodes wins. A line that
  *     decodes as none of them violates the upstream contract: it fails the task with an
  *     `IOException` instead of being dropped, because the closed [[ReasonCodes]] set has no code
  *     for it and inventing one is a contract change owned outside this job;
  *   - map output: `(Text, Text)`. The key is `Text(scheme + ":" + normalisedKey)`; the value is
  *     the JSON of one [[IdentityLink]] claim. `entityKind` is `work` for work identifiers and
  *     `author` for author identifiers, `entityId` is the work id, the author-mention id
  *     (reconstructed with the project's own formula, [[HadoopStableIds.authorMentionId]]) or the
  *     researcher id, and the provenance is the provenance of the record being read. Nothing reads
  *     a clock;
  *   - reducers: `manifest.reducersFor(JobName, 1)`. A join without a reduce phase would silently
  *     emit nothing, so a manifest that configures zero (or fewer) reducers for this job is refused
  *     rather than obeyed;
  *   - output `(NullWritable, Text)` under `<runBase>/IdentifierJoinPrepJob/`:
  *     - `identifier-key` — exactly one BARE [[IdentifierKey]] per key, never an [[IdentityLink]]:
  *       the identifier key of the canonical claim, i.e. of the claim with the lowest
  *       `(source.code, sourceRecordId, entityId, entityKind)` after the deterministic claim order.
  *       The record is the key itself, so it carries no entity, no conflict flag and no provenance;
  *       the surviving claim that names an entity is in `identity-link` and, when the key
  *       conflicts, in `conflict` as well;
  *     - `identity-link` — one record per distinct claim, with the key's conflict flag;
  *     - `conflict` — one record per distinct claim of a key whose claims disagree, in the same
  *       deterministic order;
  *     - `rejects/<schema-version>/reason=<CODE>` — one `RejectRecord` per identifier that the
  *       normalizer refused.
  *
  * Counter contract, asserted exactly by `IdentifierJoinPrepJobSpec`:
  *
  *   - `INPUT_RECORDS` counts input LINES;
  *   - `ACCEPTED_RECORDS` counts identity links emitted by the reducer, so it is not comparable
  *     one-to-one with `INPUT_RECORDS`: one record may carry several identifiers;
  *   - `REJECTED_RECORDS` counts identifier rejects written to the versioned reject tree;
  *   - `MISSING_KEY_RECORDS` counts a well-formed record that carried no identifier at all. Per
  *     this job's contract such a record writes NO reject record, so here `MISSING_KEY_RECORDS` is
  *     not a subset of `REJECTED_RECORDS`; the counter is incremented directly instead of through
  *     [[RejectPolicy]];
  *   - `DUPLICATE_RECORDS` counts claims dropped because an identical
  *     `(entityKind, entityId, source, sourceRecordId)` claim was already seen for the key;
  *   - `CONFLICT_RECORDS` counts KEYS whose surviving claims name more than one entity;
  *   - `SCHEMA_FAILURE_RECORDS` stays zero: no identifier reason code is a schema failure, because
  *     the record itself decoded.
  *
  * Determinism: claims are sorted by `(source.code, sourceRecordId, entityId, entityKind)` and then
  * by the FULL provenance tuple `(snapshotId, pipelineRunId, transformVersion, retrievedAtUtc,
  * checksum)`, so the order is total over every field a claim can differ in and the surviving
  * canonical claim is never decided by shuffle arrival order; keys are sorted by Hadoop's `Text`
  * sort, no `Map` or `Set` is iterated into output, no clock and no random source is read, and no
  * state outlives a task.
  */
object IdentifierJoinPrepJob {

  /** The job name; also the directory name under the run base. */
  val JobName: String = "IdentifierJoinPrepJob"

  /** Comma-separated input directories, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  /** Fallback reducer count when the manifest has no entry for this job. */
  val DefaultReducers: Int = 1

  /** The entity kind of a work identifier claim. */
  val EntityKindWork: String = "work"

  /** The entity kind of an author identifier claim. */
  val EntityKindAuthor: String = "author"

  /** Every named output this job writes. */
  val OutputNames: Vector[String] = Vector(
    JobOutputs.IdentifierKeyOutput,
    JobOutputs.IdentityLink,
    JobOutputs.Conflict,
    JobOutputs.Reject
  )

  /** One raw identifier exactly as a record carried it, before normalisation. */
  private[job] final case class RawClaim(
      scheme: String,
      raw: String,
      entityKind: String,
      entityId: String,
      source: SourceType,
      sourceRecordId: String,
      provenance: Provenance
  )

  /** One decoded input line: its source and every identifier claim it carries. */
  private[job] final case class DecodedInput(source: SourceType, claims: Vector[RawClaim])

  /** Build and submit the job; the caller calls `waitForCompletion`. */
  def run(conf: Configuration, manifest: RunManifest): Job = {
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.idempotencyGuard(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.setJarByClass(classOf[IdentifierJoinPrepMapper])
    job.setMapperClass(classOf[IdentifierJoinPrepMapper])
    job.setReducerClass(classOf[IdentifierJoinPrepReducer])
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

  /** The manifest's reducer count for this job, refused when it is not positive.
    *
    * The partitioner is set explicitly to
    * [[dev.scholarchain.hadoop.io.DeterministicTextPartitioner]], not inherited: it hashes the
    * key's UTF-8 content with a specified FNV-1a-64 rule, so the reducer a key reaches is a
    * property of the key text and the reducer count alone and cannot change with a Hadoop library
    * upgrade. The reducer count is the only execution knob.
    */
  def reducersFor(manifest: RunManifest): Int = {
    val configured = manifest.reducersFor(JobName, DefaultReducers)
    if (configured > 0) {
      configured
    } else {
      throw new IllegalArgumentException(
        JobName + " needs at least one reducer: " + RunManifest.ReducersKey + " resolved to " +
          configured + " for this job, and a join without a reduce phase would emit no output"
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
        "no join input: set " + InputPathsKey +
          " to a comma-separated list of work, source-author, researcher and identity-link " +
          "directories"
      )
    }
    paths.map(new Path(_))
  }

  /** Try the four known record types in one fixed order and keep the first that decodes. */
  private[job] def decode(raw: String): Either[String, DecodedInput] =
    JsonCodecs.decodeEither[WorkRecord](raw).toOption match {
      case Some(work) =>
        Right(DecodedInput(work.source, workClaims(work)))
      case None =>
        JsonCodecs.decodeEither[SourceAuthorRecord](raw).toOption match {
          case Some(author) =>
            Right(DecodedInput(author.source, authorClaims(author)))
          case None =>
            JsonCodecs.decodeEither[CanonicalResearcher](raw).toOption match {
              case Some(researcher) =>
                sourceOf(researcher.provenance)
                  .map(source => DecodedInput(source, researcherClaims(researcher, source)))
              case None =>
                JsonCodecs.decodeEither[IdentityLink](raw).toOption match {
                  case Some(link) =>
                    joinEntityKind(link.entityKind)
                      .map(kind => DecodedInput(link.source, Vector(linkClaim(link, kind))))
                  case None =>
                    Left(
                      "line is not a WorkRecord, SourceAuthorRecord, CanonicalResearcher or " +
                        "IdentityLink"
                    )
                }
            }
        }
    }

  /** Every identifier a normalised work actually carried. No scheme is inferred. */
  private[job] def workClaims(work: WorkRecord): Vector[RawClaim] =
    Vector(
      work.doi.map(value =>
        claim(
          IdentifierScheme.Doi,
          value,
          EntityKindWork,
          work.workId,
          work.source,
          work.sourceRecordId,
          work.provenance
        )
      ),
      work.arxivId.map(value =>
        claim(
          IdentifierScheme.Arxiv,
          value,
          EntityKindWork,
          work.workId,
          work.source,
          work.sourceRecordId,
          work.provenance
        )
      )
    ).flatten

  /** Every identifier a source author observation actually carried. */
  private[job] def authorClaims(author: SourceAuthorRecord): Vector[RawClaim] = {
    val entityId =
      HadoopStableIds.authorMentionId(author.workId, author.position, author.normalizedName)
    Vector(
      author.orcid.map(value =>
        claim(
          IdentifierScheme.Orcid,
          value,
          EntityKindAuthor,
          entityId,
          author.source,
          author.sourceRecordId,
          author.provenance
        )
      ),
      author.openalexAuthorId.map(value =>
        claim(
          IdentifierScheme.OpenAlex,
          value,
          EntityKindAuthor,
          entityId,
          author.source,
          author.sourceRecordId,
          author.provenance
        )
      ),
      author.dblpAuthorId.map(value =>
        claim(
          IdentifierScheme.Dblp,
          value,
          EntityKindAuthor,
          entityId,
          author.source,
          author.sourceRecordId,
          author.provenance
        )
      )
    ).flatten
  }

  /** Every identifier a resolved researcher actually carried. */
  private[job] def researcherClaims(
      researcher: CanonicalResearcher,
      source: SourceType
  ): Vector[RawClaim] = {
    val entityId = researcher.researcherId
    val provenance = researcher.provenance
    val recordId = provenance.sourceRecordId
    Vector(
      researcher.orcid.map(value =>
        claim(
          IdentifierScheme.Orcid,
          value,
          EntityKindAuthor,
          entityId,
          source,
          recordId,
          provenance
        )
      ),
      researcher.openalexAuthorId.map(value =>
        claim(
          IdentifierScheme.OpenAlex,
          value,
          EntityKindAuthor,
          entityId,
          source,
          recordId,
          provenance
        )
      ),
      researcher.dblpAuthorId.map(value =>
        claim(
          IdentifierScheme.Dblp,
          value,
          EntityKindAuthor,
          entityId,
          source,
          recordId,
          provenance
        )
      )
    ).flatten
  }

  /** The single claim an existing identity link contributes, rewritten into this job's vocabulary.
    */
  private[job] def linkClaim(link: IdentityLink, entityKind: String): RawClaim =
    claim(
      link.identifierKey.scheme,
      link.identifierKey.normalizedKey,
      entityKind,
      link.entityId,
      link.source,
      link.sourceRecordId,
      link.provenance
    )

  /** The closed entity-kind vocabulary of this job, normalised from any accepted input spelling.
    *
    * The normalisation jobs write `author-mention` for an author observation; that is the same kind
    * of entity as this job's `author`, so it is folded in. Leaving both spellings side by side
    * would make one person's two observations look like two entities.
    */
  private[job] def joinEntityKind(raw: String): Either[String, String] = {
    val candidate = if (raw == null) "" else raw.trim.toLowerCase(Locale.ROOT)
    candidate match {
      case EntityKindWork => Right(EntityKindWork)
      case EntityKindAuthor => Right(EntityKindAuthor)
      case "author-mention" => Right(EntityKindAuthor)
      case "researcher" => Right(EntityKindAuthor)
      case other =>
        Left(
          "unsupported IdentityLink entityKind '" + other + "': this job emits only '" +
            EntityKindWork + "' and '" + EntityKindAuthor + "'"
        )
    }
  }

  /** Normalise one raw identifier under the scheme its field declares.
    *
    * [[IdentifierNormalizer]] publishes a rule for every scheme Phase 4 detects except DBLP: a DBLP
    * author id is an opaque publisher-local key (`pid/1`, `homepages/t/1`) with no published
    * canonical form, and [[IdentifierNormalizer.any]] would misclassify it. It is therefore trimmed
    * and required to be non-blank with no inner whitespace; the scheme is never inferred from the
    * value.
    */
  private[job] def normalize(scheme: String, raw: String): Either[RejectReason, String] = {
    val normalized: Either[RejectReason, IdentifierNormalizer.NormalizedIdentifier] =
      scheme match {
        case IdentifierScheme.Doi => IdentifierNormalizer.doi(raw)
        case IdentifierScheme.Arxiv => IdentifierNormalizer.arxiv(raw)
        case IdentifierScheme.Orcid => IdentifierNormalizer.orcid(raw)
        case IdentifierScheme.OpenAlex => IdentifierNormalizer.openAlex(raw)
        case IdentifierScheme.Dblp => normalizeDblp(raw)
        case other =>
          Left(RejectReason.of(ReasonCodes.IdentifierUnknownScheme, bounded(other)))
      }
    normalized.map(value => value.value)
  }

  private def normalizeDblp(
      raw: String
  ): Either[RejectReason, IdentifierNormalizer.NormalizedIdentifier] = {
    val trimmed = if (raw == null) "" else raw.trim
    if (trimmed.isEmpty) {
      Left(RejectReason.of(ReasonCodes.IdentifierEmpty, ""))
    } else if (trimmed.exists(character => character.isWhitespace)) {
      Left(RejectReason.of(ReasonCodes.IdentifierUnknownScheme, bounded(trimmed)))
    } else {
      Right(IdentifierNormalizer.NormalizedIdentifier(IdentifierScheme.Dblp, trimmed))
    }
  }

  /** The claim record, built once per record so the mapper and the reducer agree on its shape. */
  private[job] def identityLink(claim: RawClaim, normalizedKey: String): IdentityLink =
    IdentityLink(
      identifierKey = IdentifierKey(
        normalizedKey = normalizedKey,
        scheme = claim.scheme,
        source = claim.source,
        sourceRecordId = claim.sourceRecordId
      ),
      entityKind = claim.entityKind,
      entityId = claim.entityId,
      source = claim.source,
      sourceRecordId = claim.sourceRecordId,
      conflict = false,
      schemaVersion = SchemaVersion.Current,
      provenance = claim.provenance
    )

  private def claim(
      scheme: String,
      raw: String,
      entityKind: String,
      entityId: String,
      source: SourceType,
      sourceRecordId: String,
      provenance: Provenance
  ): RawClaim =
    RawClaim(scheme, raw, entityKind, entityId, source, sourceRecordId, provenance)

  /** The source of a researcher record, recovered from its provenance instead of being guessed. */
  private def sourceOf(provenance: Provenance): Either[String, SourceType] =
    if (provenance == null) {
      Left("a researcher record carries no provenance, so its source cannot be named")
    } else {
      SourceType.fromCode(provenance.sourceName) match {
        case Right(value) => Right(value)
        case Left(_) =>
          Left(
            "a researcher record names source '" + provenance.sourceName +
              "' in its provenance, which is not one of " +
              SourceType.values.map(_.code).mkString(", ")
          )
      }
    }

  private def bounded(value: String): String =
    if (value.length <= 120) value else value.substring(0, 120) + "..."

  /** The TOTAL order of one key's claims, from strongest to weakest tie-break.
    *
    * The first four components are the claim itself: two records that agree on all of them are the
    * same claim as far as the dedupe rule is concerned and are counted in `DUPLICATE_RECORDS`. Two
    * claims can, however, carry the same `(source.code, sourceRecordId, entityId, entityKind)` and
    * still differ in PROVENANCE -- the same source record id replayed in another snapshot or run,
    * which is exactly what a re-ingest produces. Sorting only on the claim tuple would then leave
    * two rows that compare equal, so `sortBy`'s stability would decide the survivor from the
    * SHUFFLE order, and the canonical `identifier-key` record would differ between two runs over
    * the same records.
    *
    * The full provenance tuple is therefore appended as the final tie-break:
    * `(snapshotId, pipelineRunId, transformVersion, retrievedAtUtc, checksum)`. Every field a claim
    * can differ in is now in the key, so the order is total up to records that are equal in every
    * field -- and those are indistinguishable, so any survivor produces the same output.
    *
    * Null components are normalised to `""` so a hand-built or older record cannot make the
    * comparison throw.
    */
  private[job] def claimOrder(
      link: IdentityLink
  ): (String, String, String, String, String, String, String, String, String) = {
    val provenance = link.provenance
    def field(value: String): String = if (value == null) "" else value
    (
      if (link.source == null) "" else field(link.source.code),
      field(link.sourceRecordId),
      field(link.entityId),
      field(link.entityKind),
      if (provenance == null) "" else field(provenance.snapshotId),
      if (provenance == null) "" else field(provenance.pipelineRunId),
      if (provenance == null) "" else field(provenance.transformVersion),
      if (provenance == null || provenance.retrievedAtUtc == null) ""
      else provenance.retrievedAtUtc.toString,
      if (provenance == null) "" else provenance.checksum.getOrElse("")
    )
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
        System.exit(JobCli.runAndReport(job, JobName))
    }
  }
}

/** Mapper for [[IdentifierJoinPrepJob]].
  *
  * The mapper owns no state that survives a task except the wrapper it opens in `setup` and closes
  * in `cleanup`, so the number of map tasks cannot change the result.
  */
object IdentifierJoinPrepMapper {

  /** Open the named-output writer for a mapper whose SHUFFLE output is `(Text, Text)`.
    *
    * `MultipleOutputs` is typed by the task's default output types and asks the context for them,
    * while this job's named outputs are `(NullWritable, Text)` and its map output is
    * `(Text, Text)`. The named writers are built from the registered `(NullWritable, Text)` output
    * format, the default output is never written, and Java generics are erased, so presenting the
    * same context with the named-output parameters is sound rather than a reinterpretation of any
    * data.
    */
  private[job] def namedOutputs(
      context: TaskInputOutputContext[?, ?, Text, Text]
  ): JsonMultipleOutputs =
    JsonMultipleOutputs.open(
      context.asInstanceOf[TaskInputOutputContext[?, ?, NullWritable, Text]]
    )
}

final class IdentifierJoinPrepMapper extends Mapper[LongWritable, Text, Text, Text] {

  private var manifest: RunManifest = null
  private var paths: JobPaths = null
  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Mapper[LongWritable, Text, Text, Text]#Context): Unit = {
    manifest = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    paths = JobPaths(manifest)
    outputs = IdentifierJoinPrepMapper.namedOutputs(context)
  }

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    val raw = if (value == null) "" else value.toString
    val ordinal = if (key == null) 0L else key.get()
    IdentifierJoinPrepJob.decode(raw) match {
      case Left(problem) =>
        throw new IOException(IdentifierJoinPrepJob.JobName + ": " + problem)
      case Right(decoded) =>
        emit(context, ordinal, decoded, raw)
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
      decoded: IdentifierJoinPrepJob.DecodedInput,
      rawText: String
  ): Unit =
    if (decoded.claims.isEmpty) {
      HadoopCounters.increment(context, HadoopCounters.MissingKeyRecords)
    } else {
      decoded.claims.foreach { claim =>
        IdentifierJoinPrepJob.normalize(claim.scheme, claim.raw) match {
          case Left(reason) =>
            writeReject(context, ordinal, claim.source.code, reason, rawText)
          case Right(normalizedKey) =>
            val link = IdentifierJoinPrepJob.identityLink(claim, normalizedKey)
            context.write(new Text(claim.scheme + ":" + normalizedKey), JsonOutput.line(link))
        }
      }
    }

  /** Write one typed reject with the same record, path and counters the other Phase 4 jobs use.
    *
    * `RejectPolicy.write` itself is typed to a `(NullWritable, Text)` output context, which is what
    * the map-only jobs have. This job's map output is `(Text, Text)`, because the normalised key is
    * the shuffle key, so the reject record is built exactly as [[RejectPolicy.write]] builds it and
    * the classification is delegated to [[RejectPolicy.count]]. The on-disk contract (`reject`
    * output, `rejects/<job>/schema-version=<v>/reason=<CODE>/part-*`, `REJECTED_RECORDS` plus the
    * narrower classification) is therefore identical.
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
      paths.rejectRelative(IdentifierJoinPrepJob.JobName, reason.code),
      record
    )
    RejectPolicy.count(context, reason.code)
  }
}

/** Reducer for [[IdentifierJoinPrepJob]]: one key group in, canonical claims out.
  *
  * Duplicate detection is adjacency-free (a membership set of claim ids), so the sorted claim order
  * alone determines which claim survives. The conflict decision is made once per key, from the
  * number of distinct entity ids among the surviving claims.
  */
final class IdentifierJoinPrepReducer extends Reducer[Text, Text, NullWritable, Text] {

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
    val ordered = values.asScala.iterator
      .map(value => decode(value))
      .toVector
      .sortBy(link => IdentifierJoinPrepJob.claimOrder(link))

    val seen = mutable.HashSet.empty[(String, String, String, String)]
    val distinct = Vector.newBuilder[IdentityLink]
    ordered.foreach { link =>
      val claimId =
        (link.entityKind, link.entityId, link.source.code, link.sourceRecordId)
      if (seen.contains(claimId)) {
        HadoopCounters.increment(context, HadoopCounters.DuplicateRecords)
      } else {
        seen += claimId
        distinct += link
      }
    }
    val surviving = distinct.result()
    val conflict = surviving.iterator.map(_.entityId).toSet.size > 1
    if (conflict) HadoopCounters.increment(context, HadoopCounters.ConflictRecords)

    val linkPath = paths.outputRelative(IdentifierJoinPrepJob.JobName, JobOutputs.IdentityLink)
    val conflictPath = paths.outputRelative(IdentifierJoinPrepJob.JobName, JobOutputs.Conflict)
    val keyPath =
      paths.outputRelative(IdentifierJoinPrepJob.JobName, JobOutputs.IdentifierKeyOutput)

    surviving.foreach { link =>
      val flagged = link.copy(conflict = conflict)
      outputs.writeAt(JobOutputs.IdentityLink, linkPath, flagged)
      HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
      if (conflict) outputs.writeAt(JobOutputs.Conflict, conflictPath, flagged)
    }
    surviving.headOption.foreach { canonical =>
      // The `identifier-key` output holds the KEY, not the claim: writing the surviving
      // IdentityLink here would make the directory decode as `identity-link` and leave
      // `GraphExportPrepJob.IdentifierKeyExport` dead, so no `entity=identifier-key` partition
      // could ever be exported. One bare IdentifierKey per key, and the claim itself (with its
      // entity and conflict flag) stays in `identity-link` and `conflict`.
      outputs.writeAt(JobOutputs.IdentifierKeyOutput, keyPath, canonical.identifierKey)
    }
  }

  override def cleanup(context: Reducer[Text, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  private def decode(value: Text): IdentityLink =
    JsonCodecs.decodeEither[IdentityLink](value.toString) match {
      case Right(link) => link
      case Left(problem) =>
        throw new IOException("map output is not an IdentityLink: " + problem)
    }
}
