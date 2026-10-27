package dev.scholarchain.hadoop.cli

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintStream
import java.nio.charset.StandardCharsets

import scala.collection.mutable
import scala.util.control.NonFatal

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.FileSystem
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.hadoop.config.JobOutputs
import dev.scholarchain.hadoop.config.JobPaths
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.contract.BlockFeature
import dev.scholarchain.hadoop.contract.HadoopPublicationTeam
import dev.scholarchain.hadoop.counter.HadoopCounters
import dev.scholarchain.hadoop.job.BlockingJob
import dev.scholarchain.hadoop.job.DblpExtractJob
import dev.scholarchain.hadoop.job.ExternalNormalizeJob
import dev.scholarchain.hadoop.job.GraphExportPrepJob
import dev.scholarchain.hadoop.job.IdentifierJoinPrepJob
import dev.scholarchain.hadoop.job.MatchCandidateJob
import dev.scholarchain.hadoop.job.PublicationTeamJob
import dev.scholarchain.hadoop.job.SyntheticDblpCorpus
import dev.scholarchain.hadoop.pair.PairGenerator

/** The bounded local Phase 4 pipeline driver.
  *
  * Runs the seven Phase 4 MapReduce jobs in one process against `LocalJobRunner`, wiring each job's
  * input to the directories the previous jobs wrote. It is a driver only: every input, output,
  * counter and rejection decision belongs to the job, and nothing here re-implements one.
  *
  * Job order and input wiring, exactly as the run performs it:
  *
  * {{{
  * J1 DblpExtractJob         : --dblp directories plus the generated corpus file, when one exists
  * J2 ExternalNormalizeJob   : one run per --openalex/--orcid/--crossref/--opencitations directory
  * J3 IdentifierJoinPrepJob  : J1.work, J1.source-author, J2.work, J2.source-author,
  *                             J2.researcher, J2.identity-link
  * J4 BlockingJob            : J1.work, J1.source-author, J2.work, J2.source-author
  * J5 MatchCandidateJob      : J4.block-member
  * J6 PublicationTeamJob     : J1.work, J2.work
  * J7 GraphExportPrepJob     : J1/J2.work, J1/J2.author-mention, J1/J2.source-author,
  *                             J1.venue, J2.institution, J2.topic, J2.researcher,
  *                             J2.identity-link, J3.identifier-key, J3.identity-link,
  *                             J4.block-member, J5.match-candidate, J6.team, J6.author-paper,
  *                             J6.pair-observation
  * }}}
  *
  * A directory is wired only when it exists. A job registers every named output it may write, so a
  * source that produced no record of one kind leaves that directory absent; passing an absent path
  * would fail the next job's input check instead of meaning "nothing from this stage".
  *
  * One structural consequence is worth stating, because it is visible in the run tree.
  * [[ExternalNormalizeJob]] writes to the single fixed directory
  * `<outputBase>/<runId>/<snapshotId>/ExternalNormalizeJob`, and its idempotency guard refuses a
  * second submission into the same directory. One run per external source therefore needs one
  * output base per source. The driver gives each source the base
  * `<runBase>/external/<SOURCE_CODE>`, so that source's files land at
  * `<runBase>/external/<SOURCE_CODE>/<runId>/<snapshotId>/ExternalNormalizeJob/...`. Only the
  * physical base differs: `manifest.runId`, `snapshotId`, `snapshotDate`, `retrievedAtUtc` and
  * `transformVersion` are unchanged, so every emitted record keeps the provenance of the run.
  *
  * Output contract of one run, on standard output:
  *
  *   - after each successful job, exactly one line `JOB <name> status=OK input=<n> accepted=<n>
  *     rejected=<n> duplicate=<n> conflict=<n> oversizeBlock=<n> oversizeTeam=<n> emittedPair=<n>
  *     emittedMatchCandidate=<n> missingKey=<n> schemaFailure=<n> out=<jobDir>`. `emittedPair`
  *     counts observed coauthorship pairs and `emittedMatchCandidate` counts pre-resolution
  *     identity candidates; they are separate quantities and are never summed;
  *   - on a job failure, `JOB <name> FAILED ...` and a non-zero exit, with no later job started;
  *   - at the end, `PIPELINE status=OK maxTeamSize=<n> largestPairExpansion=<n>
  *     largestBlockingGroup=<n> exportRoot=<path> reducers=<n>`.
  *
  * The three statistics are derived by streaming the job outputs once each, never by loading them:
  * `maxTeamSize` and `largestPairExpansion` come from `PublicationTeamJob/team`, one line at a
  * time, and `largestPairExpansion` is `n*(n-1)/2` for the largest observed `teamSize`. The
  * `largestBlockingGroup` comes from `BlockingJob/block-member`: each part file is read once and
  * runs of consecutive equal `blockKey` are counted, keeping two counters in memory. That is exact
  * because a reducer writes its members grouped by `blockKey`, and a `blockKey` embeds its base
  * key, so one `blockKey` cannot occur in two non-adjacent runs. `reducers` is the largest
  * reduce-task count actually submitted in this run, never a default.
  *
  * Determinism and safety: the driver reads no clock, generates no randomness, keeps no static
  * mutable state and makes no AWS, EMR or Terraform call. It writes only below the run base and
  * deletes nothing unless the manifest grants `--overwrite`.
  */
object LocalPipelineMain {

  /** The usage line printed with every argument error. */
  val usage: String =
    "usage: LocalPipelineMain --output-base <dir> --run-id <id> --snapshot-id <id> " +
      "--snapshot-date <yyyy-mm-dd> --retrieved-at <iso-instant> --transform-version <version> " +
      "--reducers <n> --max-block-size <n> --max-author-team-size <n> " +
      "[--max-pairs-per-work <n>] " +
      "[--dblp <dir>[,<dir>...]] [--synthetic-dblp <n>] [--openalex <dir>] [--orcid <dir>] " +
      "[--crossref <dir>] [--opencitations <dir>] [--seed <n>] [--max-records <n>] [--overwrite]"

  /** Exit code for a usage error. */
  val UsageExitCode: Int = 2

  /** Exit code for a job or run failure. */
  val FailureExitCode: Int = 1

  /** The synthetic corpus directory below the run base. */
  val SyntheticInputDir: String = "_synthetic-input"

  /** The synthetic corpus file name. */
  val SyntheticInputFile: String = "dblp.xml"

  /** The per-source external output base directory below the run base. */
  val ExternalRoot: String = "external"

  /** The optional oversized-team article is not generated by this driver, because this order's flag
    * list is fixed and has no switch for it. [[SyntheticDblpCorpus.generate]] supports it and
    * `LocalPipelineMainSpec` exercises it directly.
    */
  val IncludeGiantTeam: Boolean = false

  private val LocalFramework: String = "local"

  private val OutputBaseFlag: String = "output-base"

  private val RunIdFlag: String = "run-id"

  private val SnapshotIdFlag: String = "snapshot-id"

  private val SnapshotDateFlag: String = "snapshot-date"

  private val RetrievedAtFlag: String = "retrieved-at"

  private val TransformVersionFlag: String = "transform-version"

  private val ReducersFlag: String = "reducers"

  private val MaxBlockSizeFlag: String = "max-block-size"

  private val MaxAuthorTeamSizeFlag: String = "max-author-team-size"

  private val MaxPairsPerWorkFlag: String = "max-pairs-per-work"

  private val SeedFlag: String = "seed"

  private val MaxRecordsFlag: String = "max-records"

  private val DblpFlag: String = "dblp"

  private val SyntheticDblpFlag: String = "synthetic-dblp"

  private val OverwriteFlag: String = "overwrite"

  private val ExternalFlags: Vector[(String, SourceType)] = Vector(
    "openalex" -> SourceType.OpenAlex,
    "orcid" -> SourceType.Orcid,
    "crossref" -> SourceType.Crossref,
    "opencitations" -> SourceType.OpenCitations
  )

  private val ValueFlags: Vector[String] =
    Vector(
      OutputBaseFlag,
      RunIdFlag,
      SnapshotIdFlag,
      SnapshotDateFlag,
      RetrievedAtFlag,
      TransformVersionFlag,
      ReducersFlag,
      MaxBlockSizeFlag,
      MaxAuthorTeamSizeFlag,
      MaxPairsPerWorkFlag,
      SeedFlag,
      MaxRecordsFlag,
      DblpFlag,
      SyntheticDblpFlag
    ) ++ ExternalFlags.map { case (flag, _) => flag }

  /** The parsed and validated command line.
    *
    * Package-visible rather than private so `LocalPipelineMainSpec`, which lives in this package,
    * can assert the manifest the parser builds from a flag set without re-running the pipeline.
    */
  private[cli] final case class Options(
      manifest: RunManifest,
      dblpDirs: Vector[Path],
      externalDirs: Vector[(SourceType, Vector[Path])],
      syntheticDblp: Option[Int],
      maxRecords: Option[Int]
  )

  /** Signals that a `JOB ... FAILED` line was already printed and the run must stop. */
  private final class Aborted extends RuntimeException

  /** Process entry point. Exits with [[execute]]'s code. */
  def main(args: Array[String]): Unit = {
    val code = execute(args, new Configuration(), System.out, System.err)
    System.exit(code)
  }

  /** Run the pipeline and return the process exit code.
    *
    * `base` is copied, never mutated, so a caller can hand in a configuration with cluster
    * settings. `out` and `err` are flushed but never closed.
    */
  def execute(args: Array[String], base: Configuration, out: PrintStream, err: PrintStream): Int = {
    val sinkOut = if (out == null) System.out else out
    val sinkErr = if (err == null) System.err else err
    val baseConf = if (base == null) new Configuration() else base
    parse(args) match {
      case Left(problem) =>
        sinkErr.println(usage)
        sinkErr.println("error: " + problem)
        UsageExitCode
      case Right(options) =>
        try {
          runPipeline(options, baseConf, sinkOut, sinkErr)
          sinkOut.flush()
          sinkErr.flush()
          0
        } catch {
          case _: Aborted =>
            sinkErr.flush()
            FailureExitCode
          case NonFatal(error) =>
            sinkErr.println("PIPELINE status=FAILED error=" + describe(error))
            sinkErr.flush()
            FailureExitCode
        }
    }
  }

  /** Parse the command line strictly: an unknown flag, a missing value or a repeated flag is an
    * error, and nothing is defaulted except `--seed`, which falls back to the manifest's documented
    * fixed seed, and `--max-pairs-per-work`, which falls back to
    * [[RunManifest.DefaultMaxPairsPerWork]].
    */
  private[cli] def parse(args: Array[String]): Either[String, Options] =
    if (args == null) {
      Left("arguments are null")
    } else {
      val values = mutable.LinkedHashMap.empty[String, String]
      var problem: Option[String] = None
      var index = 0
      while (problem.isEmpty && index < args.length) {
        val argument = if (args(index) == null) "" else args(index).trim
        if (!argument.startsWith("--")) {
          problem = Some("argument '" + argument + "' is not a --flag")
        } else {
          val body = argument.substring(2)
          val separator = body.indexOf('=')
          val flag = if (separator < 0) body else body.substring(0, separator)
          val inline = if (separator < 0) None else Some(body.substring(separator + 1))
          if (flag == OverwriteFlag) {
            if (inline.isDefined) {
              problem = Some("--" + OverwriteFlag + " takes no value")
            } else if (values.contains(flag)) {
              problem = Some("--" + OverwriteFlag + " is given more than once")
            } else {
              values.update(flag, "true")
              index += 1
            }
          } else if (!ValueFlags.contains(flag)) {
            problem = Some("unknown flag '--" + flag + "'")
          } else if (values.contains(flag)) {
            problem = Some("--" + flag + " is given more than once")
          } else {
            val following =
              if (
                index + 1 < args.length && args(index + 1) != null &&
                !args(index + 1).trim.startsWith("--")
              ) {
                Some(args(index + 1))
              } else {
                None
              }
            inline.orElse(following) match {
              case Some(value) =>
                values.update(flag, value.trim)
                index += (if (inline.isDefined) 1 else 2)
              case None =>
                problem = Some("--" + flag + " needs a value")
            }
          }
        }
      }
      problem match {
        case Some(message) => Left(message)
        case None => buildOptions(values.toMap)
      }
    }

  /** Turn the flag values into a validated [[Options]]. */
  private def buildOptions(values: Map[String, String]): Either[String, Options] = {
    val problems = mutable.ArrayBuffer.empty[String]

    def required(flag: String): String =
      values.get(flag) match {
        case Some(value) if value.nonEmpty => value
        case _ =>
          problems += ("--" + flag + " is required")
          ""
      }

    def positiveInt(flag: String): Option[Int] =
      values.get(flag) match {
        case None => None
        case Some(raw) =>
          parseInt(raw) match {
            case Some(number) if number > 0 => Some(number)
            case _ =>
              problems += ("--" + flag + " must be a positive integer, got '" + raw + "'")
              None
          }
      }

    def requiredPositiveInt(flag: String): Int =
      positiveInt(flag) match {
        case Some(value) => value
        case None =>
          if (!values.contains(flag)) {
            problems += ("--" + flag + " is required")
          }
          0
      }

    def dirs(flag: String): Vector[Path] =
      values
        .get(flag)
        .toVector
        .flatMap(value => value.split(",", -1).iterator.map(_.trim).filter(_.nonEmpty))
        .map(value => new Path(value))

    val outputBase = required(OutputBaseFlag)
    val runId = required(RunIdFlag)
    val snapshotId = required(SnapshotIdFlag)
    val snapshotDate = required(SnapshotDateFlag)
    val retrievedAt = required(RetrievedAtFlag)
    val transformVersion = required(TransformVersionFlag)
    val reducers = requiredPositiveInt(ReducersFlag)
    val maxBlockSize = requiredPositiveInt(MaxBlockSizeFlag)
    val maxAuthorTeamSize = requiredPositiveInt(MaxAuthorTeamSizeFlag)
    val maxPairsPerWork = positiveInt(MaxPairsPerWorkFlag)
    val dblpDirs = dirs(DblpFlag)
    val syntheticDblp = positiveInt(SyntheticDblpFlag)
    val maxRecords = positiveInt(MaxRecordsFlag)
    val externalDirs = ExternalFlags.flatMap { case (flag, source) =>
      val directories = dirs(flag)
      if (directories.isEmpty) None else Some((source, directories))
    }

    val seed = values.get(SeedFlag) match {
      case None => RunManifest.DefaultBlockSeed
      case Some(raw) =>
        parseLong(raw) match {
          case Some(number) => number
          case None =>
            problems += ("--" + SeedFlag + " must be a 64-bit integer, got '" + raw + "'")
            RunManifest.DefaultBlockSeed
        }
    }

    if (maxRecords.isDefined && syntheticDblp.isEmpty) {
      problems += (
        "--" + MaxRecordsFlag + " only bounds --" + SyntheticDblpFlag +
          "; supply --" + SyntheticDblpFlag + " as well. A real input directory is read whole " +
          "because DblpXmlInputFormat does not split a document."
      )
    }
    if (outputBase.nonEmpty && !new Path(outputBase).isAbsolute) {
      problems += (
        "--" + OutputBaseFlag + " must be an absolute path, got '" + outputBase + "'. A relative " +
          "base is resolved against the driver's working directory, so the run tree, its " +
          "idempotency guard and its overwrite delete would move with the process instead of " +
          "staying a property of the run"
      )
    }
    if (dblpDirs.isEmpty && syntheticDblp.isEmpty && externalDirs.isEmpty) {
      problems += (
        "no input: supply --" + DblpFlag + ", --" + SyntheticDblpFlag + ", or at least one of " +
          ExternalFlags.map { case (flag, _) => "--" + flag }.mkString(", ")
      )
    }
    if (problems.nonEmpty) {
      Left(problems.mkString("; "))
    } else {
      val entries = new java.util.LinkedHashMap[String, String]()
      entries.put(RunManifest.OutputBaseKey, outputBase)
      entries.put(RunManifest.RunIdKey, runId)
      entries.put(RunManifest.SnapshotIdKey, snapshotId)
      entries.put(RunManifest.SnapshotDateKey, snapshotDate)
      entries.put(RunManifest.RetrievedAtKey, retrievedAt)
      entries.put(RunManifest.TransformVersionKey, transformVersion)
      entries.put(RunManifest.ReducersKey, RunManifest.DefaultReducerKey + "=" + reducers)
      entries.put(RunManifest.MaxBlockSizeKey, maxBlockSize.toString)
      entries.put(RunManifest.MaxAuthorTeamSizeKey, maxAuthorTeamSize.toString)
      entries.put(
        RunManifest.MaxPairsPerWorkKey,
        maxPairsPerWork.getOrElse(RunManifest.DefaultMaxPairsPerWork).toString
      )
      entries.put(RunManifest.BlockSeedKey, seed.toString)
      entries.put(
        RunManifest.OverwriteKey,
        if (values.contains(OverwriteFlag)) "true" else "false"
      )
      RunManifest.fromMap(entries) match {
        case Left(problem) => Left(problem)
        case Right(manifest) =>
          try {
            // Not a dead statement: JobPaths validates the run id, the snapshot id and the output
            // base while it is CONSTRUCTED, so a manifest whose identity cannot be one path
            // component is refused here as a usage error instead of failing inside a later job --
            // or, worse, deleting below a run base that escaped the output base.
            val _ = JobPaths(manifest)
            Right(Options(manifest, dblpDirs, externalDirs, syntheticDblp, maxRecords))
          } catch {
            case error: IllegalArgumentException =>
              Left("invalid run layout: " + describe(error))
          }
      }
    }
  }

  /** Execute every stage of one run, in order. */
  private def runPipeline(
      options: Options,
      base: Configuration,
      out: PrintStream,
      err: PrintStream
  ): Unit = {
    val manifest = options.manifest
    val paths = JobPaths(manifest)
    val conf = driverConfiguration(base, paths)
    val fileSystem = new Path(manifest.outputBase).getFileSystem(conf)
    var reducersUsed = 0

    val syntheticFile: Option[Path] = options.syntheticDblp.map { requested =>
      val effective =
        options.maxRecords.map(limit => math.min(requested, limit)).getOrElse(requested)
      val directory = new Path(paths.runBase, SyntheticInputDir)
      JobPaths.idempotencyGuard(fileSystem, directory, manifest.overwrite)
      JobPaths.clearForOverwrite(fileSystem, directory, manifest.overwrite)
      val file = new Path(directory, SyntheticInputFile)
      val stream = fileSystem.create(file, true)
      try {
        val corpus = SyntheticDblpCorpus.generate(effective, manifest.blockSeed, IncludeGiantTeam)
        stream.write(corpus.getBytes(StandardCharsets.UTF_8))
      } finally {
        stream.close()
      }
      out.println(
        "SYNTHETIC records=" + effective + " articles=" +
          SyntheticDblpCorpus.articleCount(effective, IncludeGiantTeam) +
          " seed=" + manifest.blockSeed + " path=" + file
      )
      file
    }

    val dblpInputs = options.dblpDirs ++ syntheticFile.toVector
    val dblpPaths = if (dblpInputs.nonEmpty) Vector(paths) else Vector.empty
    if (dblpInputs.nonEmpty) {
      val dblpConf = withInputs(conf, dblpInputs)
      val job = build(DblpExtractJob.JobName, err)(DblpExtractJob.run(dblpConf, manifest))
      submit(
        fileSystem,
        DblpExtractJob.JobName,
        job,
        paths.jobDir(DblpExtractJob.JobName),
        out,
        err
      )
      reducersUsed = math.max(reducersUsed, job.getNumReduceTasks)
    }

    val externalPaths = options.externalDirs.map { case (source, inputs) =>
      val sourceBase = new Path(paths.runBase, ExternalRoot + "/" + source.code)
      val sourceManifest = manifest.copy(outputBase = sourceBase.toString)
      val sourceConf = withInputs(conf, inputs)
      RunManifest.toConfigurationEntries(sourceManifest).foreach { case (key, value) =>
        sourceConf.set(key, value)
      }
      sourceConf.set(ExternalNormalizeJob.SourceKey, source.code)
      val step = ExternalNormalizeJob.JobName + "(" + source.code + ")"
      val job = build(step, err)(ExternalNormalizeJob.run(sourceConf, sourceManifest))
      val sourcePaths = JobPaths(sourceManifest)
      submit(
        fileSystem,
        step,
        job,
        sourcePaths.jobDir(ExternalNormalizeJob.JobName),
        out,
        err
      )
      reducersUsed = math.max(reducersUsed, job.getNumReduceTasks)
      sourcePaths
    }

    def outputs(stage: Vector[JobPaths], jobName: String, outputName: String): Vector[Path] =
      stage.map(jobPaths => jobPaths.outputDir(jobName, outputName))

    def present(candidates: Vector[Path]): Vector[Path] =
      candidates.distinct.filter(candidate => fileSystem.exists(candidate))

    val workOutputs = present(
      outputs(dblpPaths, DblpExtractJob.JobName, JobOutputs.Work) ++
        outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.Work)
    )
    val sourceAuthorOutputs = present(
      outputs(dblpPaths, DblpExtractJob.JobName, JobOutputs.SourceAuthor) ++
        outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.SourceAuthor)
    )
    val authorMentionOutputs = present(
      outputs(dblpPaths, DblpExtractJob.JobName, JobOutputs.AuthorMention) ++
        outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.AuthorMention)
    )
    val venueOutputs = present(
      outputs(dblpPaths, DblpExtractJob.JobName, JobOutputs.Venue)
    )
    val institutionOutputs = present(
      outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.Institution)
    )
    val topicOutputs = present(
      outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.Topic)
    )
    val researcherOutputs = present(
      outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.Researcher)
    )
    val externalIdentityLinks = present(
      outputs(externalPaths, ExternalNormalizeJob.JobName, JobOutputs.IdentityLink)
    )

    def runStage(
        step: String,
        outputDirectory: Path,
        inputs: Vector[Path],
        submitJob: Configuration => Job
    ): Unit = {
      val stageConf = withInputs(conf, inputs)
      val job = build(step, err)(submitJob(stageConf))
      submit(fileSystem, step, job, outputDirectory, out, err)
      reducersUsed = math.max(reducersUsed, job.getNumReduceTasks)
    }

    runStage(
      IdentifierJoinPrepJob.JobName,
      paths.jobDir(IdentifierJoinPrepJob.JobName),
      workOutputs ++ sourceAuthorOutputs ++ researcherOutputs ++ externalIdentityLinks,
      stageConf => IdentifierJoinPrepJob.run(stageConf, manifest)
    )

    runStage(
      BlockingJob.JobName,
      paths.jobDir(BlockingJob.JobName),
      workOutputs ++ sourceAuthorOutputs,
      stageConf => BlockingJob.run(stageConf, manifest)
    )

    val blockMembers = present(
      Vector(paths.outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput))
    )
    runStage(
      MatchCandidateJob.JobName,
      paths.jobDir(MatchCandidateJob.JobName),
      blockMembers,
      stageConf => MatchCandidateJob.run(stageConf, manifest)
    )

    runStage(
      PublicationTeamJob.JobName,
      paths.jobDir(PublicationTeamJob.JobName),
      workOutputs,
      stageConf => PublicationTeamJob.run(stageConf, manifest)
    )

    val joinIdentityLinks = present(
      Vector(paths.outputDir(IdentifierJoinPrepJob.JobName, JobOutputs.IdentityLink))
    )
    val exportInputs = present(
      workOutputs ++ authorMentionOutputs ++ sourceAuthorOutputs ++ venueOutputs ++
        institutionOutputs ++ topicOutputs ++ researcherOutputs ++
        externalIdentityLinks ++ joinIdentityLinks ++
        Vector(
          paths.outputDir(IdentifierJoinPrepJob.JobName, JobOutputs.IdentifierKeyOutput),
          paths.outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput),
          paths.outputDir(MatchCandidateJob.JobName, JobOutputs.MatchCandidateOutput),
          paths.outputDir(PublicationTeamJob.JobName, JobOutputs.TeamOutput),
          paths.outputDir(PublicationTeamJob.JobName, JobOutputs.AuthorPaperOutput),
          paths.outputDir(PublicationTeamJob.JobName, JobOutputs.PairObservationOutput)
        )
    )
    runStage(
      GraphExportPrepJob.JobName,
      paths.exportRoot,
      exportInputs,
      stageConf => GraphExportPrepJob.run(stageConf, manifest)
    )

    val teamStatistics = teamStats(
      fileSystem,
      paths.outputDir(PublicationTeamJob.JobName, JobOutputs.TeamOutput)
    )
    val largestBlockingGroup = largestBlockingRun(
      fileSystem,
      paths.outputDir(BlockingJob.JobName, JobOutputs.BlockMemberOutput)
    )
    out.println(
      "PIPELINE status=OK maxTeamSize=" + teamStatistics._1 +
        " largestPairExpansion=" + teamStatistics._2 +
        " largestBlockingGroup=" + largestBlockingGroup +
        " exportRoot=" + paths.exportRoot +
        " reducers=" + reducersUsed
    )
  }

  /** The configuration every job of this run inherits.
    *
    * `fs.defaultFS` and the job framework are set explicitly so the driver never depends on a
    * machine-wide `core-site.xml`. The framework can be switched with the JVM system property
    * `-Dmapreduce.framework.name=yarn` without touching the source, which is the one seam a later
    * cluster run needs. The manifest keys are stamped so every task re-reads exactly the manifest
    * the driver used, and the local scratch directories are placed inside the run base so the
    * driver writes nowhere else.
    */
  private def driverConfiguration(base: Configuration, paths: JobPaths): Configuration = {
    val conf = new Configuration(base)
    conf.set("fs.defaultFS", "file:///")
    val configured = Option(System.getProperty("mapreduce.framework.name"))
      .map(_.trim)
      .filter(_.nonEmpty)
      .getOrElse(LocalFramework)
    conf.set("mapreduce.framework.name", configured)
    if (configured == LocalFramework) {
      conf.set("mapreduce.jobtracker.address", "local")
    }
    conf.setBoolean("mapreduce.job.complete.cancel.delegation.tokens", false)
    val runBase = paths.runBase.toString
    conf.set("mapreduce.cluster.local.dir", runBase + "/_mapred-local")
    conf.set("hadoop.tmp.dir", runBase + "/_hadoop-tmp")
    RunManifest.toConfigurationEntries(paths.manifest).foreach { case (key, value) =>
      conf.set(key, value)
    }
    conf
  }

  /** A copy of `conf` whose input paths are exactly `inputs`. */
  private def withInputs(conf: Configuration, inputs: Vector[Path]): Configuration = {
    val copy = new Configuration(conf)
    copy.set(DblpExtractJob.InputPathsKey, inputs.map(path => path.toString).mkString(","))
    copy
  }

  /** Build one job, reporting a construction failure as that job's failure. */
  private def build(step: String, err: PrintStream)(thunk: => Job): Job =
    try {
      thunk
    } catch {
      case NonFatal(error) =>
        err.println("JOB " + step + " FAILED error=" + describe(error))
        throw new Aborted
    }

  /** Wait for one job, print its report line, and abort the run when it did not succeed.
    *
    * A job that accepted no record writes no part file, and Hadoop then creates no job directory at
    * all. The driver materialises the declared output directory after such a success so the `out=`
    * field of the report names a real path; it never creates it before a job, so the per-job
    * idempotency guard still sees exactly what earlier runs left behind.
    */
  private def submit(
      fileSystem: FileSystem,
      step: String,
      job: Job,
      outputDirectory: Path,
      out: PrintStream,
      err: PrintStream
  ): Unit = {
    val succeeded =
      try {
        job.waitForCompletion(true)
      } catch {
        case NonFatal(error) =>
          err.println("JOB " + step + " FAILED error=" + describe(error))
          throw new Aborted
      }
    if (succeeded) {
      if (!fileSystem.exists(outputDirectory)) {
        fileSystem.mkdirs(outputDirectory): Unit
      }
      out.println(jobLine(step, job, outputDirectory))
    } else {
      err.println("JOB " + step + " FAILED status=FAILED out=" + outputDirectory)
      throw new Aborted
    }
  }

  /** The one machine-readable line printed after a successful job. */
  private def jobLine(step: String, job: Job, outputDirectory: Path): String = {
    val counters = job.getCounters
    val builder = new StringBuilder(256)
    builder.append("JOB ").append(step).append(" status=OK"): Unit
    val reported = Vector(
      "input" -> HadoopCounters.InputRecords,
      "accepted" -> HadoopCounters.AcceptedRecords,
      "rejected" -> HadoopCounters.RejectedRecords,
      "duplicate" -> HadoopCounters.DuplicateRecords,
      "conflict" -> HadoopCounters.ConflictRecords,
      "oversizeBlock" -> HadoopCounters.OversizeBlockRecords,
      "oversizeTeam" -> HadoopCounters.OversizeAuthorTeamRecords,
      "emittedPair" -> HadoopCounters.EmittedPairRecords,
      "emittedMatchCandidate" -> HadoopCounters.EmittedMatchCandidateRecords,
      "missingKey" -> HadoopCounters.MissingKeyRecords,
      "schemaFailure" -> HadoopCounters.SchemaFailureRecords
    )
    reported.foreach { case (label, counterName) =>
      builder.append(' ').append(label).append('='): Unit
      builder.append(HadoopCounters.read(counters, counterName)): Unit
    }
    builder.append(" out=").append(outputDirectory): Unit
    builder.toString
  }

  /** Largest team size and largest pair expansion, streamed from the team output.
    *
    * One line is decoded at a time and two running maxima are kept, so memory does not grow with
    * the number of teams.
    */
  private def teamStats(fileSystem: FileSystem, directory: Path): (Long, Long) = {
    var maxTeamSize = 0L
    var largestPairExpansion = 0L
    foreachLineIn(fileSystem, directory) { line =>
      val team = decodeTeam(line)
      val size = math.max(0, team.teamSize).toLong
      if (size > maxTeamSize) {
        maxTeamSize = size
      }
      val pairs = PairGenerator.pairCount(team.teamSize)
      if (pairs > largestPairExpansion) {
        largestPairExpansion = pairs
      }
    }
    (maxTeamSize, largestPairExpansion)
  }

  /** Largest number of members sharing one bucket `blockKey`, counted by run length.
    *
    * Each part file is read once, in its written order, and only the current key, the current run
    * length and the best run are held. The count is exact because `BlockingJob` writes one
    * reducer's members grouped by `blockKey`, and a `blockKey` embeds its base key, so a key cannot
    * reappear after another key in the same file.
    */
  private def largestBlockingRun(fileSystem: FileSystem, directory: Path): Long = {
    var largest = 0L
    partFiles(fileSystem, directory).foreach { file =>
      var currentKey: String = null
      var currentCount = 0L
      foreachLine(fileSystem, file) { line =>
        val key = decodeBlockMember(line).blockKey
        val safeKey = if (key == null) "" else key
        if (safeKey != currentKey) {
          if (currentCount > largest) {
            largest = currentCount
          }
          currentKey = safeKey
          currentCount = 0L
        }
        currentCount += 1L
      }
      if (currentCount > largest) {
        largest = currentCount
      }
    }
    largest
  }

  /** The committed part files of one output directory, in a fixed order. */
  private def partFiles(fileSystem: FileSystem, directory: Path): Vector[Path] =
    if (!fileSystem.exists(directory)) {
      Vector.empty
    } else {
      fileSystem
        .listStatus(directory)
        .iterator
        .map(status => status.getPath)
        .filter(path => path.getName.startsWith("part-"))
        .toVector
        .sortBy(path => path.toString)
    }

  /** Every non-blank line of every part file of one output directory. */
  private def foreachLineIn(fileSystem: FileSystem, directory: Path)(
      consume: String => Unit
  ): Unit =
    partFiles(fileSystem, directory).foreach(file => foreachLine(fileSystem, file)(consume))

  /** Every non-blank line of one file, read once and never materialised. */
  private def foreachLine(fileSystem: FileSystem, file: Path)(consume: String => Unit): Unit = {
    val stream = fileSystem.open(file)
    try {
      val reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
      var line = reader.readLine()
      while (line != null) {
        val trimmed = line.trim
        if (trimmed.nonEmpty) {
          consume(trimmed)
        }
        line = reader.readLine()
      }
    } finally {
      stream.close()
    }
  }

  private def decodeTeam(line: String): HadoopPublicationTeam =
    JsonCodecs.decodeEither[HadoopPublicationTeam](line) match {
      case Right(team) => team
      case Left(problem) =>
        throw new IllegalStateException("team line does not decode: " + problem)
    }

  private def decodeBlockMember(line: String): BlockFeature =
    JsonCodecs.decodeEither[BlockFeature](line) match {
      case Right(member) => member
      case Left(problem) =>
        throw new IllegalStateException("block-member line does not decode: " + problem)
    }

  private def parseInt(raw: String): Option[Int] =
    if (raw.matches("^-?[0-9]{1,10}$")) {
      try Some(raw.toInt)
      catch { case _: NumberFormatException => None }
    } else {
      None
    }

  private def parseLong(raw: String): Option[Long] =
    if (raw.matches("^-?[0-9]{1,19}$")) {
      try Some(raw.toLong)
      catch { case _: NumberFormatException => None }
    } else {
      None
    }

  private def describe(error: Throwable): String = {
    if (error == null) {
      "unknown failure"
    } else {
      val message = error.getMessage
      val text = if (message == null) error.getClass.getName else message
      text.replace('\n', ' ').replace('\r', ' ')
    }
  }
}
