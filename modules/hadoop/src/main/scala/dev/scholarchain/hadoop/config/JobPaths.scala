package dev.scholarchain.hadoop.config

import org.apache.hadoop.fs.FileSystem
import org.apache.hadoop.fs.Path

import dev.scholarchain.core.version.SchemaVersion

/** The deterministic on-disk layout of one run.
  *
  * Every path is derived from the manifest, never from a clock, a host name or a task id, so a
  * second run of the same manifest into a different base produces the same relative tree.
  *
  * {{{
  * <outputBase>/<runId>/<snapshotId>/                        <- run base
  * <outputBase>/<runId>/<snapshotId>/<jobName>/<output>/part-<taskid>
  * <outputBase>/<runId>/<snapshotId>/rejects/<jobName>/schema-version=<v>/reason=<CODE>/part-<taskid>
  * <outputBase>/<runId>/<snapshotId>/export/entity=<type>/source=<code>/part-<taskid>
  * }}}
  *
  * `MultipleOutputs.write(name, key, value, baseOutputPath)` treats `baseOutputPath` as a file
  * PREFIX and appends `-<taskid>` (for example `-m-00000`). Every relative accessor therefore ends
  * with the `part` segment, so the produced file is `part-<taskid>` INSIDE the intended directory
  * rather than a sibling file named after that directory.
  *
  * The `Path` accessors return those directories. For every relative form, `new Path(runBase,
  * <relative form>).getParent` is the matching directory accessor.
  */
final case class JobPaths(manifest: RunManifest) {

  import JobPaths.*

  /** The output base, validated once at construction. */
  private val checkedOutputBase: String = absoluteOutputBase(manifest)

  /** The run id, validated once at construction; it is a path component. */
  private val checkedRunId: String = checked("run id", manifest.runId, NamePart)

  /** The snapshot id, validated once at construction; it is a path component. */
  private val checkedSnapshotId: String = checked("snapshot id", manifest.snapshotId, NamePart)

  /** The run root: `outputBase/runId/snapshotId`. Every job of one run writes below it.
    *
    * Both components are validated by [[checked]] when this object is CONSTRUCTED, not when the
    * path is read. That ordering matters: [[JobPaths.clearForOverwrite]] deletes below `runBase`
    * when the manifest grants overwrite, so an id such as `../..` would turn a reproducible-run
    * guard into a destructive delete outside the output base. Constructing `JobPaths` from a
    * manifest whose identity cannot be a single path component therefore fails immediately, before
    * any file system call is made.
    */
  def runBase: Path = new Path(new Path(checkedOutputBase), checkedRunId + "/" + checkedSnapshotId)

  /** One job's own directory under the run base. */
  def jobDir(jobName: String): Path = new Path(runBase, checked("job name", jobName, NamePart))

  /** One named output of one job, for example the `work` output of `DblpExtractJob`. */
  def outputDir(jobName: String, outputName: String): Path =
    new Path(jobDir(jobName), checked("output name", outputName, NamePart))

  /** All rejects of one job, before the versioned reason directories. */
  def rejectRoot(jobName: String): Path =
    new Path(new Path(runBase, "rejects"), checked("job name", jobName, NamePart))

  /** The versioned reject directory for one reason code.
    *
    * The schema version and the reason code are path components because downstream tooling counts
    * rejects per reason without decoding a line, and because a future schema version must be able
    * to coexist with this one in the same run.
    */
  def rejectDir(
      jobName: String,
      reasonCode: String,
      schemaVersion: String = SchemaVersion.Current.toString
  ): Path = {
    val version = checked("schema version", schemaVersion, VersionPart)
    val reason = checked("reason code", reasonCode, ReasonPart)
    new Path(new Path(rejectRoot(jobName), "schema-version=" + version), "reason=" + reason)
  }

  /** The export root of one run: `export/`, the parent of every entity/source partition.
    *
    * This is the single directory `GraphExportPrepJob` writes, so it is also the directory its
    * idempotency guard protects. It is derived from the manifest exactly like every other path.
    */
  def exportRoot: Path = new Path(runBase, "export")

  /** The partitioned export tree, keyed by entity type and source. */
  def exportDir(entityType: String, sourceCode: String): Path =
    new Path(
      new Path(runBase, "export/entity=" + checked("entity type", entityType, NamePart)),
      "source=" + checked("source code", sourceCode, NamePart)
    )

  /** Job-relative file prefix handed to `MultipleOutputs` for a named output.
    *
    * The trailing `part` segment receives `MultipleOutputs`' `-<taskid>` suffix, so the produced
    * file is `<jobName>/<outputName>/part-<taskid>`.
    */
  def outputRelative(jobName: String, outputName: String): String =
    checked("job name", jobName, NamePart) + "/" +
      checked("output name", outputName, NamePart) + "/part"

  /** Job-relative file prefix handed to `MultipleOutputs` for one versioned reject reason.
    *
    * The produced file is `rejects/<jobName>/schema-version=<v>/reason=<CODE>/part-<taskid>`.
    */
  def rejectRelative(
      jobName: String,
      reasonCode: String,
      schemaVersion: String = SchemaVersion.Current.toString
  ): String = {
    val job = checked("job name", jobName, NamePart)
    val version = checked("schema version", schemaVersion, VersionPart)
    val reason = checked("reason code", reasonCode, ReasonPart)
    "rejects/" + job + "/schema-version=" + version + "/reason=" + reason + "/part"
  }

  /** Job-relative file prefix handed to `MultipleOutputs` for one export partition.
    *
    * The produced file is `export/entity=<type>/source=<code>/part-<taskid>`.
    */
  def exportRelative(entityType: String, sourceCode: String): String =
    "export/entity=" + checked("entity type", entityType, NamePart) + "/source=" +
      checked("source code", sourceCode, NamePart) + "/part"
}

object JobPaths {

  /** Job names and output names: no separator, no `..`, no leading dot-dot segment. */
  private val NamePart = "^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$".r

  /** Reason codes are SCREAMING_SNAKE_CASE; nothing else may become a directory name. */
  private val ReasonPart = "^[A-Z0-9][A-Z0-9_]{0,63}$".r

  /** A schema version is dot-separated decimal identifiers. */
  private val VersionPart = "^[0-9]+(\\.[0-9]+){1,3}$".r

  private def checked(kind: String, value: String, pattern: scala.util.matching.Regex): String = {
    val candidate = if (value == null) "" else value.trim
    if (!pattern.pattern.matcher(candidate).matches()) {
      throw new IllegalArgumentException(
        "invalid " + kind + " '" + candidate + "': it becomes a path component and must match " +
          pattern.regex
      )
    }
    candidate
  }

  /** The output base of a manifest, refused unless it is a non-blank absolute path.
    *
    * A relative base would be resolved against the driver's working directory, which is a property
    * of the process rather than of the run: two runs of one manifest would write into different
    * trees, and the idempotency guard could not name a path that stays constant. The failure is
    * raised here, at construction, instead of surfacing as a missing-file error several jobs later.
    */
  def absoluteOutputBase(manifest: RunManifest): String = {
    if (manifest == null) {
      throw new IllegalArgumentException(
        "no run manifest: JobPaths needs the manifest that names the output base and run identity"
      )
    }
    val candidate = if (manifest.outputBase == null) "" else manifest.outputBase.trim
    if (candidate.isEmpty) {
      throw new IllegalArgumentException(
        "invalid output base '': set " + RunManifest.OutputBaseKey +
          " (--output-base) to an absolute directory such as /data/scholarchain"
      )
    }
    if (!new Path(candidate).isAbsolute) {
      throw new IllegalArgumentException(
        "invalid output base '" + candidate + "': it must be an absolute path such as " +
          "/data/scholarchain, because a relative base is resolved against the driver's working " +
          "directory and the run tree, its idempotency guard and its overwrite delete would all " +
          "move with the process"
      )
    }
    candidate
  }

  /** Refuse to write into an output path that already exists unless the caller asked to overwrite.
    *
    * This is the guard the work order requires: a run is reproducible only when a second run is an
    * explicit decision, so an existing directory is a hard failure with a message that names the
    * path and the flag. It does not delete anything; [[clearForOverwrite]] is the separate,
    * explicit deletion step.
    */
  def idempotencyGuard(fs: FileSystem, path: Path, overwrite: Boolean): Unit = {
    if (fs == null || path == null) {
      throw new IllegalArgumentException("idempotencyGuard needs a file system and a path")
    }
    if (!overwrite && fs.exists(path)) {
      throw new IllegalStateException(
        "refusing to write to '" + path + "': the path already exists and overwrite is false. " +
          "Re-run with " + RunManifest.OverwriteKey + "=true (--overwrite) to replace it."
      )
    }
  }

  /** Delete an existing path when overwrite was granted, and do nothing otherwise.
    *
    * Kept separate from the guard so a job can prove it never removes a directory it did not first
    * refuse to overwrite.
    */
  def clearForOverwrite(fs: FileSystem, path: Path, overwrite: Boolean): Unit = {
    if (fs == null || path == null) {
      throw new IllegalArgumentException("clearForOverwrite needs a file system and a path")
    }
    if (overwrite && fs.exists(path)) {
      if (!fs.delete(path, true)) {
        throw new IllegalStateException(
          "overwrite was requested but '" + path + "' could not be deleted; refusing to continue"
        )
      }
    }
  }
}

/** The named outputs of the Phase 4 jobs.
  *
  * The names are path components and must be registered with `MultipleOutputs` before a job runs,
  * so they live beside the layout that turns them into directories rather than in each job.
  */
object JobOutputs {

  /** One normalised work record per line. */
  val Work: String = "work"

  /** One author position per line. */
  val AuthorMention: String = "author-mention"

  /** One source-faithful author observation per line. */
  val SourceAuthor: String = "source-author"

  /** One venue per line; the DBLP extraction job is the Phase 4 producer. */
  val Venue: String = "venue"

  /** One affiliated institution per line; the external normalisation job is the producer. */
  val Institution: String = "institution"

  /** One research topic per line; the external normalisation job is the producer. */
  val Topic: String = "topic"

  /** One resolved researcher per line; ORCID is the only Phase 4 source that supplies one. */
  val Researcher: String = "researcher"

  /** One identifier claim per line. */
  val IdentityLink: String = "identity-link"

  /** One typed reject per line, under a versioned reason directory. */
  val Reject: String = "reject"

  /** One canonical claim per normalised identifier key, in the identifier join. */
  val IdentifierKeyOutput: String = "identifier-key"

  /** One claim per line for a key whose claims disagree about the entity. */
  val Conflict: String = "conflict"

  /** One blocking member per assigned block bucket, with its blocking and matching features. */
  val BlockMemberOutput: String = "block-member"

  /** One deterministic match candidate per unordered author pair inside one block bucket. */
  val MatchCandidateOutput: String = "match-candidate"

  /** One publication team per work, with its author mentions in printed order. */
  val TeamOutput: String = "team"

  /** One author-mention/work join row per author position. */
  val AuthorPaperOutput: String = "author-paper"

  /** One coauthorship observation per unordered author pair of one work. */
  val PairObservationOutput: String = "pair-observation"

  /** One exported record per line, under `export/entity=<type>/source=<code>`. */
  val Export: String = "export"
}
