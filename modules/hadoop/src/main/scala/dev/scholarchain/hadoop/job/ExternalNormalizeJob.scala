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
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.TextInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat

import dev.scholarchain.core.domain.CanonicalResearcher
import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.version.SchemaVersion
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.IdentifierKey
import dev.scholarchain.hadoop.contract.IdentifierScheme
import dev.scholarchain.hadoop.contract.IdentityLink
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.io.JsonMultipleOutputs
import dev.scholarchain.hadoop.io.JsonOutput
import dev.scholarchain.hadoop.io.WholeFileTextInputFormat
import dev.scholarchain.hadoop.normalize.CrossrefNormalizer
import dev.scholarchain.hadoop.normalize.NormalizedWork
import dev.scholarchain.hadoop.normalize.OpenAlexNormalizer
import dev.scholarchain.hadoop.normalize.OpenCitationsNormalizer
import dev.scholarchain.hadoop.normalize.OrcidNormalizer

/** The external-source normalisation job: one mapper per selected source.
  *
  * Contract:
  *
  *   - `scholarchain.source` selects the source; the mapper handles exactly that source and fails a
  *     task rather than guessing when it is unset or unknown;
  *   - input: ORCID and OpenCitations Meta are read as [[WholeFileTextInputFormat]] (one document
  *     per file: respectively one person XML document and one whole JSON document, either an array
  *     or a single object), while OpenAlex and Crossref are read as `TextInputFormat` (one JSON
  *     document per line, the JSON Lines shape those dumps publish);
  *   - output `(NullWritable, Text)` under `<runBase>/ExternalNormalizeJob/`:
  *     - `work`, `author-mention`, `source-author` — as in the DBLP job;
  *     - `institution` — one core `Institution` per institution the source record actually named,
  *       deduplicated by `institutionId` in document order; empty for a source that names none;
  *     - `topic` — one core `Topic` per topic the source record actually named, deduplicated by
  *       `topicId` in document order; empty for a source that names none;
  *     - `researcher` — one `CanonicalResearcher` per ORCID person record (ORCID only);
  *     - `identity-link` — one `IdentityLink` per identifier the record actually carried;
  *     - `rejects/<schema-version>/reason=<CODE>` — one `RejectRecord` per rejected document or
  *       rejected item.
  *   - reducers: none.
  *
  * Source ids are preserved, never re-derived: `WorkRecord.sourceRecordId` keeps the OpenAlex work
  * id, `Provenance.sourceRecordId` keeps the same value, and a DOI becomes an identifier claim
  * beside it rather than replacing it.
  *
  * Counter note: `INPUT_RECORDS` counts input DOCUMENTS, because that is what the mapper reads. A
  * Crossref or OpenCitations document may hold several works, each of which increments
  * `ACCEPTED_RECORDS` (or `REJECTED_RECORDS`) on its own, so `ACCEPTED + REJECTED == INPUT` is NOT
  * an invariant here. The suites assert the exact values instead.
  */
object ExternalNormalizeJob {

  val JobName: String = "ExternalNormalizeJob"

  /** The source selector. Its value is a `SourceType` code. */
  val SourceKey: String = "scholarchain.source"

  /** Comma-separated input paths, required. */
  val InputPathsKey: String = "scholarchain.input.paths"

  val OutputNames: Vector[String] = Vector(
    JobOutputs.Work,
    JobOutputs.AuthorMention,
    JobOutputs.SourceAuthor,
    JobOutputs.Institution,
    JobOutputs.Topic,
    JobOutputs.Researcher,
    JobOutputs.IdentityLink,
    JobOutputs.Reject
  )

  /** The sources this job accepts, in a fixed order. */
  val ExternalSources: Vector[SourceType] =
    Vector(SourceType.OpenAlex, SourceType.Orcid, SourceType.Crossref, SourceType.OpenCitations)

  /** The identity links of one work, plus the observations whose mention could not be named.
    *
    * `missingMentionPositions` lists the printed positions of source-author observations that
    * carried an author identifier but had no author mention, or a mention without an id, at that
    * position. Each such position is one dropped link and one
    * [[dev.scholarchain.hadoop.contract.ReasonCodes.IdentityLinkMissingMention]] reject; no entity
    * id is invented to fill the gap.
    */
  final case class WorkLinkResult(
      links: Vector[IdentityLink],
      missingMentionPositions: Vector[Int]
  )

  /** Read the selected source, or explain exactly what to set. */
  def sourceFrom(conf: Configuration): Either[String, SourceType] = {
    val raw = conf.get(SourceKey)
    if (raw == null || raw.trim.isEmpty) {
      Left(
        "no source selected: set " + SourceKey + " to one of " +
          ExternalSources.map(_.code).mkString(", ")
      )
    } else {
      SourceType.fromCode(raw.trim.toUpperCase(java.util.Locale.ROOT)) match {
        case Right(value) if value == SourceType.Dblp =>
          Left(
            "DBLP is ingested by " + DblpExtractJob.JobName + ", not by this job: DBLP records are " +
              "whole XML elements, so they need DblpXmlInputFormat rather than a line reader"
          )
        case Right(value) if ExternalSources.contains(value) => Right(value)
        case _ =>
          Left(
            "unsupported source '" + raw.trim + "': set " + SourceKey + " to one of " +
              ExternalSources.map(_.code).mkString(", ") + " (DBLP belongs to " +
              DblpExtractJob.JobName + ")"
          )
      }
    }
  }

  /** Every identifier the record actually carried, and nothing inferred.
    *
    * An author identifier belongs to an AUTHOR MENTION, so the link needs the mention id at the
    * observation's printed position. When that mention is absent, or carries no id, there is no
    * entity id the claim can truthfully name: the link is NOT written and the position is reported
    * in [[WorkLinkResult.missingMentionPositions]] so the caller can write a typed reject. An id is
    * never synthesised from the work id and a position -- that would create an entity that no other
    * record ever names, and the link would join nothing.
    */
  private[job] def workIdentityLinks(
      normalized: NormalizedWork
  ): ExternalNormalizeJob.WorkLinkResult = {
    val work = normalized.work
    val provenance = work.provenance
    val workLinks = Vector(
      work.doi.map(value =>
        identityLink(
          IdentifierScheme.Doi,
          value,
          "work",
          work.workId,
          work.source,
          work.sourceRecordId,
          provenance
        )
      ),
      work.arxivId.map(value =>
        identityLink(
          IdentifierScheme.Arxiv,
          value,
          "work",
          work.workId,
          work.source,
          work.sourceRecordId,
          provenance
        )
      )
    ).flatten

    val authorLinks = Vector.newBuilder[IdentityLink]
    val missingMentions = Vector.newBuilder[Int]
    normalized.sourceAuthors.foreach { sourceAuthor =>
      val carried = Vector(
        sourceAuthor.orcid.map(value => IdentifierScheme.Orcid -> value),
        sourceAuthor.openalexAuthorId.map(value => IdentifierScheme.OpenAlex -> value),
        sourceAuthor.dblpAuthorId.map(value => IdentifierScheme.Dblp -> value)
      ).flatten
      val mentionId = normalized.authorMentions
        .lift(sourceAuthor.position)
        .map(mention => mention.authorMentionId)
        .filter(value => value != null && value.trim.nonEmpty)
      mentionId match {
        case Some(entityId) =>
          carried.foreach { case (scheme, value) =>
            authorLinks += identityLink(
              scheme,
              value,
              "author-mention",
              entityId,
              sourceAuthor.source,
              sourceAuthor.sourceRecordId,
              sourceAuthor.provenance
            )
          }
        case None =>
          // Nothing to link is not a problem; an unnameable claim is.
          if (carried.nonEmpty) missingMentions += sourceAuthor.position
      }
    }
    WorkLinkResult(workLinks ++ authorLinks.result(), missingMentions.result())
  }

  private[job] def identityLink(
      scheme: String,
      key: String,
      entityKind: String,
      entityId: String,
      source: SourceType,
      sourceRecordId: String,
      provenance: Provenance
  ): IdentityLink =
    IdentityLink(
      identifierKey = IdentifierKey(
        normalizedKey = key,
        scheme = scheme,
        source = source,
        sourceRecordId = sourceRecordId
      ),
      entityKind = entityKind,
      entityId = entityId,
      source = source,
      sourceRecordId = sourceRecordId,
      conflict = false,
      schemaVersion = SchemaVersion.Current,
      provenance = provenance
    )

  /** Collapse records sharing an id, keeping the first occurrence so order stays document order. */
  private[job] def dedupeById[A](values: Vector[A])(id: A => String): Vector[A] =
    values.foldLeft(Vector.empty[A]) { (accumulated, value) =>
      if (accumulated.exists(existing => id(existing) == id(value))) accumulated
      else accumulated :+ value
    }

  def run(conf: Configuration, manifest: RunManifest): Job = {
    val source = sourceFrom(conf) match {
      case Right(value) => value
      case Left(problem) => throw new IllegalArgumentException(problem)
    }
    val paths = JobPaths(manifest)
    val fileSystem = paths.runBase.getFileSystem(conf)
    JobPaths.idempotencyGuard(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.idempotencyGuard(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.jobDir(JobName), manifest.overwrite)
    JobPaths.clearForOverwrite(fileSystem, paths.rejectRoot(JobName), manifest.overwrite)

    val job = Job.getInstance(conf, JobName)
    job.getConfiguration.set(SourceKey, source.code)
    job.setJarByClass(classOf[ExternalNormalizeMapper])
    job.setMapperClass(classOf[ExternalNormalizeMapper])
    job.setNumReduceTasks(0)
    job.setInputFormatClass(inputFormatFor(source))
    job.setMapOutputKeyClass(classOf[NullWritable])
    job.setMapOutputValueClass(classOf[Text])
    JsonOutput.configure(job)
    JsonOutput.configureCompression(job)
    JsonMultipleOutputs.register(job, OutputNames)
    FileOutputFormat.setOutputPath(job, paths.runBase)
    inputPaths(conf).foreach(path => FileInputFormat.addInputPath(job, path))
    job
  }

  /** The per-file document shape decides the reader.
    *
    * ORCID publishes one multi-line person XML document per file, and OpenCitations Meta publishes
    * one pretty-printed JSON document per file (a JSON array or a single object). Both are
    * therefore whole-file records. OpenAlex and Crossref dumps are JSON Lines, so one JSON document
    * per line is the correct record.
    */
  def inputFormatFor(
      source: SourceType
  ): Class[? <: org.apache.hadoop.mapreduce.InputFormat[?, ?]] =
    source match {
      case SourceType.Orcid => classOf[WholeFileTextInputFormat]
      case SourceType.OpenCitations => classOf[WholeFileTextInputFormat]
      case _ => classOf[TextInputFormat]
    }

  def inputPaths(conf: Configuration): Vector[Path] = {
    val raw = conf.get(InputPathsKey)
    val paths =
      if (raw == null) Vector.empty
      else raw.split(",", -1).iterator.map(_.trim).filter(_.nonEmpty).toVector
    if (paths.isEmpty) {
      throw new IllegalArgumentException(
        "no input: set " + InputPathsKey + " to a comma-separated list of input paths"
      )
    }
    paths.map(new Path(_))
  }

  def main(args: Array[String]): Unit = {
    val parsed = for {
      conf <- JobCli.parseArguments(new Configuration(), args)
      manifest <- RunManifest.fromConfiguration(conf)
      _ <- sourceFrom(conf)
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

/** Mapper for [[ExternalNormalizeJob]].
  *
  * One mapper class for every external source, because the differences are three small decisions
  * (input format, normalizer, whether a researcher record exists) and duplicating the reject and
  * identity-link handling four times would let one copy drift.
  */
final class ExternalNormalizeMapper extends Mapper[LongWritable, Text, NullWritable, Text] {

  private var manifest: RunManifest = null
  private var paths: JobPaths = null
  private var outputs: JsonMultipleOutputs = null
  private var source: SourceType = null

  override def setup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit = {
    manifest = RunManifest.fromConfiguration(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException("invalid run manifest: " + problem)
    }
    source = ExternalNormalizeJob.sourceFrom(context.getConfiguration) match {
      case Right(value) => value
      case Left(problem) => throw new IOException(problem)
    }
    paths = JobPaths(manifest)
    outputs = JsonMultipleOutputs.open(context)
  }

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    val raw = if (value == null) "" else value.toString
    val ordinal = if (key == null) 0L else key.get()
    source match {
      case SourceType.OpenAlex => openAlex(context, raw, ordinal)
      case SourceType.Orcid => orcid(context, raw, ordinal)
      case SourceType.Crossref => crossref(context, raw, ordinal)
      case SourceType.OpenCitations => openCitations(context, raw, ordinal)
      case other =>
        throw new IOException("ExternalNormalizeJob does not handle source " + other.code)
    }
  }

  override def cleanup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }

  private def openAlex(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      raw: String,
      ordinal: Long
  ): Unit =
    OpenAlexNormalizer.normalize(raw, manifest.provenance(source.code, "")) match {
      case Left(reason) =>
        writeReject(context, ordinal, reason, raw)
      case Right(normalized) =>
        accept(context, normalized, ordinal, raw)
        HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
    }

  private def orcid(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      raw: String,
      ordinal: Long
  ): Unit =
    OrcidNormalizer.normalize(raw, manifest.provenance(source.code, "")) match {
      case Left(reason) =>
        writeReject(context, ordinal, reason, raw)
      case Right(researcher) =>
        writeResearcher(context, researcher)
        HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
    }

  private def crossref(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      raw: String,
      ordinal: Long
  ): Unit =
    CrossrefNormalizer.items(raw) match {
      case Left(reason) =>
        writeReject(context, ordinal, reason, raw)
      case Right(items) =>
        if (items.isEmpty) {
          writeReject(
            context,
            ordinal,
            RejectReason.of(ReasonCodes.CrossrefEmptyDocument, "no work items"),
            raw
          )
        } else {
          items.foreach { item =>
            CrossrefNormalizer.normalizeValue(item, manifest.provenance(source.code, "")) match {
              case Left(reason) => writeReject(context, ordinal, reason, raw)
              case Right(normalized) =>
                accept(context, normalized, ordinal, raw)
                HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
            }
          }
        }
    }

  private def openCitations(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      raw: String,
      ordinal: Long
  ): Unit =
    OpenCitationsNormalizer.records(raw) match {
      case Left(reason) =>
        writeReject(context, ordinal, reason, raw)
      case Right(items) =>
        if (items.isEmpty) {
          writeReject(
            context,
            ordinal,
            RejectReason.of(ReasonCodes.OpenCitationsEmptyDocument, "no records"),
            raw
          )
        } else {
          items.foreach { item =>
            OpenCitationsNormalizer.normalizeValue(
              item,
              manifest.provenance(source.code, "")
            ) match {
              case Left(reason) => writeReject(context, ordinal, reason, raw)
              case Right(normalized) =>
                accept(context, normalized, ordinal, raw)
                HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
            }
          }
        }
    }

  private def accept(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      normalized: NormalizedWork,
      ordinal: Long,
      rawText: String
  ): Unit = {
    if (normalized.authorMentions.size > manifest.maxAuthorTeamSize) {
      HadoopCounters.increment(context, HadoopCounters.OversizeAuthorTeamRecords)
    }
    val workPath = paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.Work)
    val mentionPath = paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.AuthorMention)
    val sourceAuthorPath =
      paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.SourceAuthor)
    val linkPath = paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.IdentityLink)
    outputs.writeAt(JobOutputs.Work, workPath, normalized.work)
    normalized.authorMentions.foreach(mention =>
      outputs.writeAt(JobOutputs.AuthorMention, mentionPath, mention)
    )
    normalized.sourceAuthors.foreach(sourceAuthor =>
      outputs.writeAt(JobOutputs.SourceAuthor, sourceAuthorPath, sourceAuthor)
    )
    // One record per institution and per topic of this document. The normalizers already dedupe by
    // id; the dedupe here is the job's own statement of the rule, so a future normalizer cannot
    // reintroduce a repeated id into the export. Order is document order, never set order.
    val institutionPath =
      paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.Institution)
    ExternalNormalizeJob
      .dedupeById(normalized.institutions)(_.institutionId)
      .foreach(institution => outputs.writeAt(JobOutputs.Institution, institutionPath, institution))
    val topicPath = paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.Topic)
    ExternalNormalizeJob
      .dedupeById(normalized.topics)(_.topicId)
      .foreach(topic => outputs.writeAt(JobOutputs.Topic, topicPath, topic))
    val links = ExternalNormalizeJob.workIdentityLinks(normalized)
    links.links.foreach(link => outputs.writeAt(JobOutputs.IdentityLink, linkPath, link))
    links.missingMentionPositions.foreach { position =>
      writeReject(
        context,
        ordinal,
        RejectReason.of(
          ReasonCodes.IdentityLinkMissingMention,
          "no author mention at position " + position + " on work " + normalized.work.workId +
            ", so the identifier claim has no entity id and the link is not written"
        ),
        rawText
      )
    }
  }

  private def writeResearcher(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      researcher: CanonicalResearcher
  ): Unit = {
    val source = this.source
    val provenance = manifest.provenance(source.code, researcher.orcid.getOrElse(""))
    outputs.writeAt(
      JobOutputs.Researcher,
      paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.Researcher),
      researcher
    )
    researcher.orcid.foreach { orcid =>
      val link = ExternalNormalizeJob.identityLink(
        scheme = IdentifierScheme.Orcid,
        key = orcid,
        entityKind = "researcher",
        entityId = researcher.researcherId,
        source = source,
        sourceRecordId = researcher.orcid.getOrElse(""),
        provenance = provenance
      )
      outputs.writeAt(
        JobOutputs.IdentityLink,
        paths.outputRelative(ExternalNormalizeJob.JobName, JobOutputs.IdentityLink),
        link
      )
    }
  }

  private def writeReject(
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context,
      ordinal: Long,
      reason: RejectReason,
      rawText: String
  ): Unit =
    val _ = RejectPolicy.write(
      context = context,
      outputs = outputs,
      paths = paths,
      manifest = manifest,
      jobName = ExternalNormalizeJob.JobName,
      sourceName = source.code,
      ordinal = ordinal,
      reason = reason,
      rawText = rawText
    )
}
