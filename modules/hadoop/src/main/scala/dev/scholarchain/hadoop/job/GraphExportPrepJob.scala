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

import dev.scholarchain.core.domain.AuthorMention
import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Institution
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.domain.Topic
import dev.scholarchain.core.domain.Venue
import dev.scholarchain.core.domain.WorkRecord
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.AuthorPaperRecord
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.CoauthorPairObservation
import dev.scholarchain.hadoop.contract.HadoopPublicationTeam
import dev.scholarchain.hadoop.contract.IdentifierKey
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.MatchCandidate
import dev.scholarchain.hadoop.contract.SourceAuthorRecord
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.io.DeterministicTextPartitioner
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput

/** The graph-export preparation job: every curated Phase 4 output in, one partitioned export out.
  *
  * Contract:
  *
  *   - input: `scholarchain.input.paths`, a comma-separated list of DIRECTORIES produced by the
  *     earlier Phase 4 jobs. One `TextInputFormat` mapper reads every line of every listed
  *     directory, so the map task count never changes the result;
  *   - decoding: each line is tried as `WorkRecord`, `AuthorMention`, `SourceAuthorRecord`,
  *     `Venue`, `Institution`, `Topic`, `CanonicalResearcher`, `IdentifierKey`, `IdentityLink`,
  *     `BlockFeature`, `MatchCandidate`, `HadoopPublicationTeam`, `AuthorPaperRecord`, then
  *     `CoauthorPairObservation`, in exactly that fixed order, and the first type that decodes
  *     wins. The order is total and documented because a line that decoded as two types would
  *     otherwise make the export depend on the decoder implementation. The required fields of the
  *     fourteen contracts are pairwise different, so the order is a statement of intent as well as
  *     a tie-break rule. A line that decodes as none of them violates the upstream contract: it
  *     increments `SCHEMA_FAILURE_RECORDS` and fails the task with an `IOException` instead of
  *     being dropped, which is the same policy the other Phase 4 jobs apply;
  *   - entity types: each type maps to exactly one closed lower-case vocabulary entry — `work`,
  *     `author-mention`, `source-author`, `venue`, `institution`, `topic`, `researcher`,
  *     `identifier-key`, `identity-link`, `block-member`, `match-candidate`, `team`, `author-paper`
  *     and `pair-observation`;
  *   - map output: `(Text(entityType + "|" + stableId), Text(canonicalJsonLine))`. The value is the
  *     record re-encoded by [[dev.scholarchain.core.json.JsonCodecs]], never the raw input line, so
  *     field order and therefore byte equality are a property of the record rather than of the
  *     producer. [[dev.scholarchain.hadoop.io.DeterministicTextPartitioner]] hashes that key, so
  *     one entity always reaches the same reducer for a fixed key on every run;
  *   - stable ids: a record's OWN stable id field is used where the contract has one (`workId`,
  *     `authorMentionId`, `researcherId`, `teamId`, `pairObservationId`, `venueId`,
  *     `institutionId`, `topicId`). Six contracts have no single id field, so their documented
  *     natural key is used instead. `SourceAuthorRecord` is SOURCE-SCOPED: its identity is
  *     `workId U+001F position U+001F normalizedName U+001F source.code U+001F sourceRecordId`, so
  *     the same work position observed by two sources is two observations with two different source
  *     identifiers rather than one survivor. `IdentifierKey` uses `scheme + ":" + normalizedKey`;
  *     `IdentityLink` uses `entityKind`, `entityId` and the normalised identifier; and
  *     `AuthorPaperRecord` uses `authorMentionId` plus `workId`. No id is invented from a name or a
  *     position that the record did not already carry. A record whose id or id component is blank
  *     or missing increments `MISSING_KEY_RECORDS` and is NOT exported;
  *   - membership identities: a `BlockFeature` is emitted once per block bucket a member was
  *     assigned to, and a `MatchCandidate` once per block the pair was observed in, so the id of
  *     either record MUST carry the bucket or the export would collapse genuinely distinct
  *     memberships and destroy evidence. Their export identities are therefore
  *     `memberId + U+001F + blockKey` and
  *     `candidateAId + U+001F + candidateBId + U+001F + blockKey`. Collapsing two rows for one key
  *     is then only ever a real duplicate (the same membership delivered twice), never two
  *     memberships of one member;
  *   - source code: taken from the record's own `source` field where it has one, otherwise from the
  *     `sourceName` of its provenance resolved through [[dev.scholarchain.core.domain.SourceType]].
  *     A source is never guessed and never defaulted: an unresolvable source increments
  *     `SCHEMA_FAILURE_RECORDS` and fails the task;
  *   - reducers: `manifest.reducersFor(JobName, 1)`. A manifest that resolves to zero (or fewer)
  *     reducers is refused, because without a reduce phase the duplicate rule could not run and the
  *     export would silently contain repeated ids;
  *   - reducer, per key: every value line is sorted lexicographically (Java `String` order, i.e.
  *     UTF-16 code-unit order), the FIRST value is kept and exactly one record is written, and
  *     EVERY remaining value increments `DUPLICATE_RECORDS` — one increment per extra value,
  *     whether that value is identical to the survivor or merely shares its key. That is the stated
  *     rule: the counter measures rows collapsed per key, not distinct values. The survivor is a
  *     function of the value set, never of shuffle arrival order. The surviving line is decoded
  *     again to recover its type and source, and the reducer refuses to write if the key does not
  *     name the same type and id;
  *   - output: `<runBase>/export/entity=<entityType>/source=<SOURCE_CODE>/part-r-<taskid>`, one
  *     record per line, written through [[dev.scholarchain.hadoop.io.JsonMultipleOutputs.writeAt]]
  *     with [[dev.scholarchain.hadoop.config.JobPaths.exportRelative]]. Every written record
  *     increments `ACCEPTED_RECORDS`;
  *   - idempotency: the run's `export/` root is guarded before submission and cleared only when the
  *     manifest grants `overwrite`, exactly like the job directory of the other jobs.
  *
  * Counter contract, asserted exactly by `GraphExportPrepJobSpec`:
  *
  *   - `INPUT_RECORDS` counts input LINES;
  *   - `ACCEPTED_RECORDS` counts exported RECORDS, i.e. one per surviving key;
  *   - `DUPLICATE_RECORDS` counts extra values of a key that were collapsed;
  *   - `MISSING_KEY_RECORDS` counts records with a blank or missing stable id; they are not
  *     exported and produce no reject record;
  *   - `SCHEMA_FAILURE_RECORDS` counts input lines that decoded as none of the known types, or
  *     whose source could not be named; such a value also fails the task;
  *   - `REJECTED_RECORDS` stays zero: this job writes no reject tree, because the closed reason
  *     codes describe source parsing, not an export partition.
  *
  * Determinism: Hadoop sorts the keys, the reducer sorts its value lines, no `Map` or `Set` is
  * iterated into output, and neither a clock nor a random source is read at any point. No state
  * outlives a task.
  */
object GraphExportPrepJob {

  /** The job name; also the name used in reports and error messages. */
  val JobName: String = "GraphExportPrepJob"

  /** Comma-separated input directories, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  /** Fallback reducer count when the manifest has no entry for this job. */
  val DefaultReducers: Int = 1

  /** Entity type of a normalised work record. */
  val EntityWork: String = "work"

  /** Entity type of one author position. */
  val EntityAuthorMention: String = "author-mention"

  /** Entity type of one source-faithful author observation. */
  val EntitySourceAuthor: String = "source-author"

  /** Entity type of one venue. */
  val EntityVenue: String = "venue"

  /** Entity type of one affiliated institution. */
  val EntityInstitution: String = "institution"

  /** Entity type of one research topic. */
  val EntityTopic: String = "topic"

  /** Entity type of one resolved researcher. */
  val EntityResearcher: String = "researcher"

  /** Entity type of one normalised identifier claim. */
  val EntityIdentifierKey: String = "identifier-key"

  /** Entity type of one identity link claim. */
  val EntityIdentityLink: String = "identity-link"

  /** Entity type of one blocking member. */
  val EntityBlockMember: String = "block-member"

  /** Entity type of one match candidate. */
  val EntityMatchCandidate: String = "match-candidate"

  /** Entity type of one publication team. */
  val EntityTeam: String = "team"

  /** Entity type of one author-paper join row. */
  val EntityAuthorPaper: String = "author-paper"

  /** Entity type of one coauthorship pair observation. */
  val EntityPairObservation: String = "pair-observation"

  /** The closed entity-type vocabulary, in the fixed order of the decode table. */
  val EntityTypes: Vector[String] = Vector(
    EntityWork,
    EntityAuthorMention,
    EntitySourceAuthor,
    EntityVenue,
    EntityInstitution,
    EntityTopic,
    EntityResearcher,
    EntityIdentifierKey,
    EntityIdentityLink,
    EntityBlockMember,
    EntityMatchCandidate,
    EntityTeam,
    EntityAuthorPaper,
    EntityPairObservation
  )

  /** The fixed decode order, by type name. Changing it is a contract change. */
  val DecoderOrder: Vector[String] = Vector(
    "WorkRecord",
    "AuthorMention",
    "SourceAuthorRecord",
    "Venue",
    "Institution",
    "Topic",
    "CanonicalResearcher",
    "IdentifierKey",
    "IdentityLink",
    "BlockFeature",
    "MatchCandidate",
    "HadoopPublicationTeam",
    "AuthorPaperRecord",
    "CoauthorPairObservation"
  )

  /** The separator between the composite components of a derived stable id.
    *
    * U+001F is the unit separator [[dev.scholarchain.core.ids.StableId]] also uses, and it cannot
    * occur in an id or a scheme, so a derived id never becomes ambiguous.
    */
  private val StableIdSeparator: String = "\u001f"

  /** The one named output this job writes. */
  val OutputNames: Vector[String] = Vector(JobOutputs.Export)

  /** One decoded input line, ready to be keyed, written and partition-routed.
    *
    * The four members are all derived from the record itself. `sourceCode` is an `Either` rather
    * than a `SourceType` because a provenance-only record can carry an unknown source name; that is
    * a schema failure and must be visible, not silently replaced by a default.
    */
  private[job] sealed abstract class ExportRecord {

    /** The closed lower-case entity type this record exports as. */
    def entityType: String

    /** The record's own stable id; empty when an id component is blank or missing. */
    def stableId: String

    /** The record's source code, taken from its source field or its provenance. */
    def sourceCode: Either[String, String]

    /** The canonical JSON line of the record. */
    def json: String

    /** Write the typed record through the registered named output. */
    def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit
  }

  /** A normalised work. */
  private[job] final case class WorkExport(value: WorkRecord) extends ExportRecord {
    override def entityType: String = EntityWork
    override def stableId: String = if (isBlank(value.workId)) "" else value.workId
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One author position. Its source comes from its provenance. */
  private[job] final case class AuthorMentionExport(value: AuthorMention) extends ExportRecord {
    override def entityType: String = EntityAuthorMention
    override def stableId: String =
      if (isBlank(value.authorMentionId)) "" else value.authorMentionId
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One source-faithful author observation.
    *
    * The export identity includes `source.code` and `sourceRecordId` because the record is
    * source-scoped: three sources describing the same work position are three observations, each
    * with its own source record, ORCID, OpenAlex author id and DBLP author id. Keying only by the
    * core mention id `(workId, position, normalizedName)` would collapse them into one survivor and
    * silently discard the others' source-specific identifiers. `author-mention` keeps the core
    * mention id because that record is not source-scoped.
    */
  private[job] final case class SourceAuthorExport(value: SourceAuthorRecord) extends ExportRecord {
    override def entityType: String = EntitySourceAuthor
    override def stableId: String = {
      val source = value.source
      if (
        isBlank(value.workId) || isBlank(value.normalizedName) || source == null ||
        isBlank(source.code) || isBlank(value.sourceRecordId)
      ) {
        ""
      } else {
        value.workId + StableIdSeparator + value.position.toString + StableIdSeparator +
          value.normalizedName + StableIdSeparator + source.code + StableIdSeparator +
          value.sourceRecordId
      }
    }
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One resolved researcher. Its source comes from its provenance. */
  private[job] final case class ResearcherExport(value: CanonicalResearcher) extends ExportRecord {
    override def entityType: String = EntityResearcher
    override def stableId: String = if (isBlank(value.researcherId)) "" else value.researcherId
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One venue.
    *
    * `Venue` has no `source` field, so the source is the `sourceName` of its provenance, resolved
    * and never defaulted. The export identity is the venue's own `venueId`, which is what makes
    * `GraphExportPrepJob` collapse the repeated venue rows a map-only extraction job emits for two
    * works naming the same journal: the survivors are one record per venue id, not one per work.
    */
  private[job] final case class VenueExport(value: Venue) extends ExportRecord {
    override def entityType: String = EntityVenue
    override def stableId: String = if (isBlank(value.venueId)) "" else value.venueId
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One affiliated institution, identified by its own `institutionId` and sourced from provenance.
    */
  private[job] final case class InstitutionExport(value: Institution) extends ExportRecord {
    override def entityType: String = EntityInstitution
    override def stableId: String = if (isBlank(value.institutionId)) "" else value.institutionId
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One research topic, identified by its own `topicId` and sourced from provenance. */
  private[job] final case class TopicExport(value: Topic) extends ExportRecord {
    override def entityType: String = EntityTopic
    override def stableId: String = if (isBlank(value.topicId)) "" else value.topicId
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One normalised identifier key. Its natural key is the scheme plus the normalised value. */
  private[job] final case class IdentifierKeyExport(value: IdentifierKey) extends ExportRecord {
    override def entityType: String = EntityIdentifierKey
    override def stableId: String =
      if (isBlank(value.scheme) || isBlank(value.normalizedKey)) ""
      else value.scheme + ":" + value.normalizedKey
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One identity link claim. Its natural key is the claim itself. */
  private[job] final case class IdentityLinkExport(value: IdentityLink) extends ExportRecord {
    override def entityType: String = EntityIdentityLink
    override def stableId: String = {
      val key = value.identifierKey
      if (
        isBlank(value.entityKind) || isBlank(value.entityId) || key == null ||
        isBlank(key.scheme) || isBlank(key.normalizedKey)
      ) {
        ""
      } else {
        value.entityKind + StableIdSeparator + value.entityId + StableIdSeparator +
          key.scheme + ":" + key.normalizedKey
      }
    }
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One blocking member of ONE bucket.
    *
    * The identity is the membership, not the member: `BlockingJob` emits one record per bucket a
    * member was assigned to, so keying only by `memberId` would keep one bucket and silently drop
    * the others. The block key is therefore part of the export id.
    */
  private[job] final case class BlockMemberExport(value: BlockFeature) extends ExportRecord {
    override def entityType: String = EntityBlockMember
    override def stableId: String =
      if (isBlank(value.memberId) || isBlank(value.blockKey)) ""
      else value.memberId + StableIdSeparator + value.blockKey
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One match candidate observed in ONE block.
    *
    * The same id pair can be observed through more than one block bucket, and each observation is
    * separate evidence. The block key is therefore part of the export id as well as the canonical
    * id pair.
    */
  private[job] final case class MatchCandidateExport(value: MatchCandidate) extends ExportRecord {
    override def entityType: String = EntityMatchCandidate
    override def stableId: String =
      if (isBlank(value.candidateAId) || isBlank(value.candidateBId) || isBlank(value.blockKey)) {
        ""
      } else {
        value.candidateAId + StableIdSeparator + value.candidateBId + StableIdSeparator +
          value.blockKey
      }
    override def sourceCode: Either[String, String] = provenanceSource(value.provenance)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One publication team. Its id is the team id the job computed. */
  private[job] final case class TeamExport(value: HadoopPublicationTeam) extends ExportRecord {
    override def entityType: String = EntityTeam
    override def stableId: String = if (isBlank(value.teamId)) "" else value.teamId
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One author-paper join row. Its identity is the mention on its work. */
  private[job] final case class AuthorPaperExport(value: AuthorPaperRecord) extends ExportRecord {
    override def entityType: String = EntityAuthorPaper
    override def stableId: String =
      if (isBlank(value.authorMentionId) || isBlank(value.workId)) ""
      else value.authorMentionId + StableIdSeparator + value.workId
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** One coauthorship pair observation. Its id is the observation id the job computed. */
  private[job] final case class PairObservationExport(value: CoauthorPairObservation)
      extends ExportRecord {
    override def entityType: String = EntityPairObservation
    override def stableId: String =
      if (isBlank(value.pairObservationId)) "" else value.pairObservationId
    override def sourceCode: Either[String, String] = Right(value.source.code)
    override def json: String = JsonCodecs.encode(value)
    override def writeTo(outputs: JsonMultipleOutputs, relativePath: String): Unit =
      outputs.writeAt(JobOutputs.Export, relativePath, value)
  }

  /** The decode table. Its order is [[DecoderOrder]] and must never be reordered casually. */
  private val Decoders: Vector[String => Option[ExportRecord]] = Vector(
    raw => JsonCodecs.decodeEither[WorkRecord](raw).toOption.map(WorkExport(_)),
    raw => JsonCodecs.decodeEither[AuthorMention](raw).toOption.map(AuthorMentionExport(_)),
    raw => JsonCodecs.decodeEither[SourceAuthorRecord](raw).toOption.map(SourceAuthorExport(_)),
    raw => JsonCodecs.decodeEither[Venue](raw).toOption.map(VenueExport(_)),
    raw => JsonCodecs.decodeEither[Institution](raw).toOption.map(InstitutionExport(_)),
    raw => JsonCodecs.decodeEither[Topic](raw).toOption.map(TopicExport(_)),
    raw => JsonCodecs.decodeEither[CanonicalResearcher](raw).toOption.map(ResearcherExport(_)),
    raw => JsonCodecs.decodeEither[IdentifierKey](raw).toOption.map(IdentifierKeyExport(_)),
    raw => JsonCodecs.decodeEither[IdentityLink](raw).toOption.map(IdentityLinkExport(_)),
    raw => JsonCodecs.decodeEither[BlockFeature](raw).toOption.map(BlockMemberExport(_)),
    raw => JsonCodecs.decodeEither[MatchCandidate](raw).toOption.map(MatchCandidateExport(_)),
    raw => JsonCodecs.decodeEither[HadoopPublicationTeam](raw).toOption.map(TeamExport(_)),
    raw => JsonCodecs.decodeEither[AuthorPaperRecord](raw).toOption.map(AuthorPaperExport(_)),
    raw =>
      JsonCodecs.decodeEither[CoauthorPairObservation](raw).toOption.map(PairObservationExport(_))
  )

  /** Build and submit the job; the caller calls `waitForCompletion`. */
  def run(conf: Configuration, manifest: RunManifest): Job = {
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.exportRoot, manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.exportRoot, manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.setJarByClass(classOf[GraphExportPrepMapper])
    job.setMapperClass(classOf[GraphExportPrepMapper])
    job.setReducerClass(classOf[GraphExportPrepReducer])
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
          configured + " for this job, and without a reduce phase the duplicate rule could not " +
          "run and repeated ids would be exported"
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
        "no export input: set " + InputPathsKey +
          " to a comma-separated list of curated Phase 4 output directories"
      )
    }
    paths.map(new Path(_))
  }

  /** Decode one line by trying the known types in [[DecoderOrder]]. */
  private[job] def decode(raw: String): Either[String, ExportRecord] = {
    var index = 0
    var found: Option[ExportRecord] = None
    while (found.isEmpty && index < Decoders.size) {
      found = Decoders(index)(raw)
      index += 1
    }
    found match {
      case Some(record) => Right(record)
      case None =>
        Left(
          "line is not one of " + DecoderOrder.mkString(", ") +
            " in the fixed decode order"
        )
    }
  }

  /** The shuffle key of one record. */
  private[job] def keyFor(entityType: String, stableId: String): String =
    entityType + "|" + stableId

  /** True when a value is null or blank. */
  private[job] def isBlank(value: String): Boolean = value == null || value.trim.isEmpty

  /** The source a provenance-only record names, resolved and never guessed.
    *
    * An unknown `sourceName` is an error rather than a default: a wrong partition directory is
    * worse than a failed task, because it silently answers a later query from the wrong source.
    */
  private[job] def provenanceSource(provenance: Provenance): Either[String, String] =
    if (provenance == null) {
      Left("a record carries no provenance, so its source cannot be named")
    } else {
      SourceType.fromCode(provenance.sourceName) match {
        case Right(source) => Right(source.code)
        case Left(_) =>
          Left(
            "a record names source '" + provenance.sourceName +
              "' in its provenance, which is not one of " +
              SourceType.values.map(source => source.code).mkString(", ")
          )
      }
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

/** Mapper for [[GraphExportPrepJob]]: one curated line in, one keyed canonical line out.
  *
  * The mapper owns the whole input-side decision: the decode, the schema-failure policy, the
  * missing-key policy and the key construction. It holds no state that survives a task, so the map
  * task count cannot change the result.
  */
final class GraphExportPrepMapper extends Mapper[LongWritable, Text, Text, Text] {

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, Text, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    val raw = if (value == null) "" else value.toString
    GraphExportPrepJob.decode(raw) match {
      case Left(problem) =>
        HadoopCounters.increment(context, HadoopCounters.SchemaFailureRecords)
        throw new IOException(GraphExportPrepJob.JobName + ": " + problem)
      case Right(record) =>
        record.sourceCode match {
          case Left(problem) =>
            HadoopCounters.increment(context, HadoopCounters.SchemaFailureRecords)
            throw new IOException(GraphExportPrepJob.JobName + ": " + problem)
          case Right(_) =>
            if (GraphExportPrepJob.isBlank(record.stableId)) {
              HadoopCounters.increment(context, HadoopCounters.MissingKeyRecords)
            } else {
              context.write(
                new Text(GraphExportPrepJob.keyFor(record.entityType, record.stableId)),
                new Text(record.json)
              )
            }
        }
    }
  }
}

/** Reducer for [[GraphExportPrepJob]]: one key group in, exactly one exported record out.
  *
  * The duplicate rule is local to one key group and is stated in one place: the values are sorted,
  * the first is kept, and every other value increments `DUPLICATE_RECORDS`. The survivor's own type
  * and source decide the partition, and the reducer refuses to write a record whose key does not
  * match it.
  */
final class GraphExportPrepReducer extends Reducer[Text, Text, NullWritable, Text] {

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
      .map(value => if (value == null) "" else value.toString)
      .toVector
      .sorted
    if (ordered.nonEmpty) {
      val extras = ordered.size - 1
      if (extras > 0) {
        HadoopCounters.increment(context, HadoopCounters.DuplicateRecords, extras.toLong)
      }
      GraphExportPrepJob.decode(ordered.head) match {
        case Left(problem) =>
          throw new IOException("map output is not an exportable record: " + problem)
        case Right(record) =>
          record.sourceCode match {
            case Left(problem) =>
              throw new IOException("map output has no usable source: " + problem)
            case Right(sourceCode) =>
              val expected = GraphExportPrepJob.keyFor(record.entityType, record.stableId)
              val actual = if (key == null) "" else key.toString
              if (actual != expected) {
                throw new IOException(
                  "key '" + actual + "' does not match the surviving record '" + expected + "'"
                )
              }
              record.writeTo(outputs, paths.exportRelative(record.entityType, sourceCode))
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
}
