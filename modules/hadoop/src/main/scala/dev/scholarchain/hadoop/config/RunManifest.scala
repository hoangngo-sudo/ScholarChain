package dev.scholarchain.hadoop.config

import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration

import dev.scholarchain.core.domain.Provenance

/** The immutable description of one ingestion run.
  *
  * The manifest is the ONLY source of provenance. No job, mapper or reducer calls `Instant.now()`
  * or `LocalDate.now()`; a record's retrieval instant, snapshot id and transform version all come
  * from here, so re-running the same manifest reproduces byte-identical output.
  *
  * `reducerCounts` is configuration and never appears in an emitted record: a reducer count is an
  * execution detail of one cluster run, not a property of the data. Only [[provenance]] is written
  * into output, which is why the record contracts have no field that could carry a reducer count.
  *
  * Validation is total and actionable: [[fromMap]] returns `Left` with every problem it found,
  * joined by `"; "`, instead of throwing on the first one. A driver can therefore print one
  * complete list of what to fix.
  */
final case class RunManifest(
    runId: String,
    snapshotId: String,
    snapshotDate: String,
    retrievedAtUtc: Instant,
    transformVersion: String,
    outputBase: String,
    reducerCounts: Map[String, Int],
    maxBlockSize: Int,
    maxAuthorTeamSize: Int,
    maxPairsPerWork: Int,
    blockSeed: Long,
    overwrite: Boolean
) {

  /** Reducer count for one job: the job's own entry, else the `default` entry, else `fallback`. */
  def reducersFor(jobName: String, fallback: Int = 0): Int =
    reducerCounts
      .get(jobName)
      .orElse(reducerCounts.get(RunManifest.DefaultReducerKey))
      .getOrElse(fallback)

  /** The provenance template for one source record.
    *
    * Callers pass the source's own record id when it is already known (a parsed record) and an
    * empty string when it is not (an input that failed before its id could be read). Nothing here
    * reads a clock, so two runs of the same manifest agree exactly.
    */
  def provenance(sourceName: String, sourceRecordId: String): Provenance =
    Provenance(
      sourceName = sourceName,
      sourceRecordId = sourceRecordId,
      snapshotId = snapshotId,
      snapshotDate = snapshotDate,
      pipelineRunId = runId,
      retrievedAtUtc = retrievedAtUtc,
      transformVersion = transformVersion,
      checksum = None
    )
}

object RunManifest {

  val RunIdKey: String = "scholarchain.run.id"
  val SnapshotIdKey: String = "scholarchain.snapshot.id"
  val SnapshotDateKey: String = "scholarchain.snapshot.date"
  val RetrievedAtKey: String = "scholarchain.retrieved.at"
  val TransformVersionKey: String = "scholarchain.transform.version"
  val OutputBaseKey: String = "scholarchain.output.base"
  val ReducersKey: String = "scholarchain.reducers"
  val MaxBlockSizeKey: String = "scholarchain.max.block.size"
  val MaxAuthorTeamSizeKey: String = "scholarchain.max.author.team.size"
  val MaxPairsPerWorkKey: String = "scholarchain.max.pairs.per.work"
  val BlockSeedKey: String = "scholarchain.block.seed"
  val OverwriteKey: String = "scholarchain.overwrite"

  /** The key inside [[ReducersKey]] that supplies a count for jobs without their own entry. */
  val DefaultReducerKey: String = "default"

  /** Keys that must be present and non-blank. */
  val requiredKeys: Vector[String] = Vector(
    RunIdKey,
    SnapshotIdKey,
    SnapshotDateKey,
    RetrievedAtKey,
    TransformVersionKey,
    OutputBaseKey,
    ReducersKey,
    MaxBlockSizeKey,
    MaxAuthorTeamSizeKey
  )

  /** Every key a complete manifest uses, in the same order as [[toConfigurationEntries]]. */
  val allKeys: Vector[String] =
    requiredKeys ++ Vector(MaxPairsPerWorkKey, BlockSeedKey, OverwriteKey)

  /** Fallback seed when `scholarchain.block.seed` is absent. A fixed literal is required here: a
    * clock- or random-derived default would make a blocking run irreproducible.
    */
  val DefaultBlockSeed: Long = 0L

  /** Fallback for `scholarchain.overwrite`. Writing is opt-in, so the safe default is "refuse". */
  val DefaultOverwrite: Boolean = false

  /** Fallback for `scholarchain.max.pairs.per.work`.
    *
    * A work whose author team would expand past this many unordered pairs is not expanded: the team
    * and its author-paper rows are still written, and one `TEAM_PAIR_EXPANSION_EXCEEDED` reject
    * names the work. Five million pairs covers a 3,000-author team (`3,000 * 2,999 / 2 =
    * 4,498,500`) and refuses a 10,000-author one (`49,995,000`), so a pathological or corrupted
    * author list costs one reject instead of a quadratic blow-up.
    */
  val DefaultMaxPairsPerWork: Int = 5000000

  private val DatePattern = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$".r

  /** Parse a manifest from a Hadoop `Configuration`.
    *
    * Only keys in [[allKeys]] are read, so an unrelated configuration entry can never be
    * misinterpreted as manifest input.
    */
  def fromConfiguration(conf: Configuration): Either[String, RunManifest] = {
    if (conf == null) {
      Left("configuration is null; a run manifest cannot be read")
    } else {
      val values = new java.util.LinkedHashMap[String, String]()
      allKeys.foreach { key =>
        val value = conf.get(key)
        if (value != null) {
          values.put(key, value)
          ()
        }
      }
      fromMap(values)
    }
  }

  /** Parse a manifest from string key/value pairs. */
  def fromMap(values: java.util.Map[String, String]): Either[String, RunManifest] = {
    if (values == null) {
      Left("run manifest map is null; supply the " + allKeys.size + " scholarchain.* keys")
    } else {
      val entries: Map[String, String] = values.asScala.iterator
        .filter { case (key, value) => key != null && value != null && value.trim.nonEmpty }
        .map { case (key, value) => (key, value.trim) }
        .toMap
      parse(entries)
    }
  }

  /** The manifest as Hadoop configuration entries, in [[allKeys]] order. Round-trips through
    * [[fromMap]] for a valid manifest; reducer entries are sorted by job name.
    */
  def toConfigurationEntries(manifest: RunManifest): Vector[(String, String)] =
    Vector(
      RunIdKey -> manifest.runId,
      SnapshotIdKey -> manifest.snapshotId,
      SnapshotDateKey -> manifest.snapshotDate,
      RetrievedAtKey -> manifest.retrievedAtUtc.toString,
      TransformVersionKey -> manifest.transformVersion,
      OutputBaseKey -> manifest.outputBase,
      ReducersKey -> encodeReducers(manifest.reducerCounts),
      MaxBlockSizeKey -> manifest.maxBlockSize.toString,
      MaxAuthorTeamSizeKey -> manifest.maxAuthorTeamSize.toString,
      MaxPairsPerWorkKey -> manifest.maxPairsPerWork.toString,
      BlockSeedKey -> manifest.blockSeed.toString,
      OverwriteKey -> manifest.overwrite.toString
    )

  private def parse(entries: Map[String, String]): Either[String, RunManifest] = {
    val problems = scala.collection.mutable.ArrayBuffer.empty[String]

    def required(key: String): String =
      entries.get(key) match {
        case Some(value) => value
        case None =>
          problems += ("missing required key '" + key + "'")
          ""
      }

    def positive(key: String): Int =
      entries.get(key) match {
        case None => 0
        case Some(value) =>
          parseInt(value) match {
            case Some(number) if number > 0 => number
            case Some(_) =>
              problems += ("key '" + key + "' must be a positive integer, got '" + value + "'")
              0
            case None =>
              problems += ("key '" + key + "' is not an integer: '" + value + "'")
              0
          }
      }

    def nonNegative(key: String): Int =
      entries.get(key) match {
        case None => 0
        case Some(value) =>
          parseInt(value) match {
            case Some(number) if number >= 0 => number
            case Some(_) =>
              problems += ("key '" + key + "' must not be negative, got '" + value + "'")
              0
            case None =>
              problems += ("key '" + key + "' is not an integer: '" + value + "'")
              0
          }
      }

    val runId = required(RunIdKey)
    val snapshotId = required(SnapshotIdKey)
    val snapshotDate = required(SnapshotDateKey)
    val retrievedAtRaw = required(RetrievedAtKey)
    val transformVersion = required(TransformVersionKey)
    val outputBase = required(OutputBaseKey)
    val reducers = parseReducers(entries.get(ReducersKey), problems)
    val maxBlockSize = positive(MaxBlockSizeKey)
    val maxAuthorTeamSize = positive(MaxAuthorTeamSizeKey)
    val maxPairsPerWork = entries.get(MaxPairsPerWorkKey) match {
      case None => DefaultMaxPairsPerWork
      case Some(_) => positive(MaxPairsPerWorkKey)
    }
    val blockSeed = parseSeed(entries.get(BlockSeedKey), problems)
    val overwrite = parseOverwrite(entries.get(OverwriteKey), problems)

    val retrievedAtUtc = parseInstant(retrievedAtRaw, problems)
    validateDate(snapshotDate, problems)

    if (problems.isEmpty) {
      Right(
        RunManifest(
          runId = runId,
          snapshotId = snapshotId,
          snapshotDate = snapshotDate,
          retrievedAtUtc = retrievedAtUtc.getOrElse(Instant.EPOCH),
          transformVersion = transformVersion,
          outputBase = outputBase,
          reducerCounts = reducers,
          maxBlockSize = maxBlockSize,
          maxAuthorTeamSize = maxAuthorTeamSize,
          maxPairsPerWork = maxPairsPerWork,
          blockSeed = blockSeed,
          overwrite = overwrite
        )
      )
    } else {
      Left(problems.mkString("; "))
    }
  }

  private def parseInt(value: String): Option[Int] =
    if (value.matches("^-?[0-9]{1,10}$")) {
      try Some(value.toInt)
      catch { case _: NumberFormatException => None }
    } else {
      None
    }

  private def parseSeed(
      raw: Option[String],
      problems: scala.collection.mutable.ArrayBuffer[String]
  ): Long =
    raw match {
      case None => DefaultBlockSeed
      case Some(value) =>
        if (value.matches("^-?[0-9]{1,19}$")) {
          try value.toLong
          catch {
            case _: NumberFormatException =>
              problems += ("key '" + BlockSeedKey + "' is not a 64-bit integer: '" + value + "'")
              DefaultBlockSeed
          }
        } else {
          problems += ("key '" + BlockSeedKey + "' is not a 64-bit integer: '" + value + "'")
          DefaultBlockSeed
        }
    }

  private def parseOverwrite(
      raw: Option[String],
      problems: scala.collection.mutable.ArrayBuffer[String]
  ): Boolean =
    raw match {
      case None => DefaultOverwrite
      case Some(value) =>
        value.toLowerCase(java.util.Locale.ROOT) match {
          case "true" => true
          case "false" => false
          case other =>
            problems += ("key '" + OverwriteKey + "' must be 'true' or 'false', got '" + other + "'")
            DefaultOverwrite
        }
    }

  private def parseInstant(
      raw: String,
      problems: scala.collection.mutable.ArrayBuffer[String]
  ): Option[Instant] =
    if (raw.isEmpty) {
      None
    } else {
      try Some(Instant.parse(raw))
      catch {
        case _: DateTimeParseException =>
          problems += (
            "key '" + RetrievedAtKey + "' must be an ISO-8601 instant such as " +
              "2026-10-24T00:00:00Z, got '" + raw + "'"
          )
          None
      }
    }

  private def validateDate(
      raw: String,
      problems: scala.collection.mutable.ArrayBuffer[String]
  ): Unit =
    if (raw.nonEmpty) {
      val shapeOk = DatePattern.pattern.matcher(raw).matches()
      val parseOk = shapeOk && (try {
        LocalDate.parse(raw)
        true
      } catch { case _: DateTimeParseException => false })
      if (!parseOk) {
        problems += (
          "key '" + SnapshotDateKey + "' must be a calendar date in YYYY-MM-DD form, got '" + raw + "'"
        )
      }
    }

  private def parseReducers(
      raw: Option[String],
      problems: scala.collection.mutable.ArrayBuffer[String]
  ): Map[String, Int] =
    raw match {
      case None => Map.empty
      case Some(value) =>
        val parts = value.split(",", -1).map(_.trim).filter(_.nonEmpty).toVector
        if (parts.isEmpty) {
          problems += ("key '" + ReducersKey + "' is empty; supply a count or job=count entries")
          Map.empty
        } else {
          parts.foldLeft(Map.empty[String, Int]) { (accumulated, part) =>
            val separator = part.indexOf('=')
            val (jobName, countText) =
              if (separator < 0) (DefaultReducerKey, part)
              else (part.substring(0, separator).trim, part.substring(separator + 1).trim)
            if (jobName.isEmpty) {
              problems += ("key '" + ReducersKey + "' has an entry with an empty job name: '" + part + "'")
              accumulated
            } else if (accumulated.contains(jobName)) {
              problems += ("key '" + ReducersKey + "' lists '" + jobName + "' more than once")
              accumulated
            } else {
              parseInt(countText) match {
                case Some(number) if number >= 0 => accumulated + (jobName -> number)
                case Some(_) =>
                  problems += (
                    "key '" + ReducersKey + "' must not be negative for '" + jobName + "', got '" +
                      countText + "'"
                  )
                  accumulated
                case None =>
                  problems += (
                    "key '" + ReducersKey + "' has a non-integer count for '" + jobName + "': '" +
                      countText + "'"
                  )
                  accumulated
              }
            }
          }
        }
    }

  /** Render reducer counts deterministically: job names sorted, `job=count` entries joined by `,`.
    */
  def encodeReducers(reducerCounts: Map[String, Int]): String =
    if (reducerCounts.isEmpty) ""
    else
      reducerCounts.toVector
        .sortBy(_._1)
        .map { case (jobName, count) => jobName + "=" + count }
        .mkString(",")
}
