package dev.scholarchain.hadoop.job

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path as NioPath

import scala.jdk.CollectionConverters.*

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path
import org.apache.hadoop.mapreduce.Counters

import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.hadoop.config.RunManifest
import dev.scholarchain.hadoop.counter.HadoopCounters

/** Hermetic helpers for the Phase 4 job suites.
  *
  * Every directory is created with `Files.createTempDirectory` and deleted in `afterAll`, so no
  * suite reads the committed dataset tree and none writes into the repository. No helper reads the
  * clock: the retrieval instant in every manifest is a fixed literal.
  */
object JobTestSupport {

  /** A fixed retrieval instant; never `Instant.now()`. */
  val RetrievedAt: String = "2026-10-24T00:00:00Z"

  /** Create a fresh temporary directory. */
  def tempDir(prefix: String): NioPath = Files.createTempDirectory("scholarchain-" + prefix + "-")

  /** Write a UTF-8 file into a directory, creating the directory if needed. */
  def writeFile(directory: NioPath, name: String, content: String): NioPath = {
    Files.createDirectories(directory)
    val file = directory.resolve(name)
    Files.write(file, content.getBytes(StandardCharsets.UTF_8))
    file
  }

  /** Delete a directory tree through Hadoop's file system, ignoring absence. */
  def deleteTree(conf: Configuration, path: NioPath): Unit = {
    val hadoopPath = new Path(path.toString)
    val fileSystem = hadoopPath.getFileSystem(conf)
    val _ = fileSystem.delete(hadoopPath, true)
  }

  /** A local-mode configuration with the manifest stamped into it, exactly as a driver would. */
  def localConf(manifest: RunManifest): Configuration = {
    val conf = new Configuration()
    conf.set("fs.defaultFS", "file:///")
    conf.set("mapreduce.framework.name", "local")
    conf.set("mapreduce.jobtracker.address", "local")
    conf.set("mapreduce.cluster.local.dir", manifest.outputBase + "/_mapred-local")
    conf.setBoolean("mapreduce.job.complete.cancel.delegation.tokens", false)
    RunManifest.toConfigurationEntries(manifest).foreach { case (key, value) =>
      conf.set(key, value)
    }
    conf
  }

  /** A manifest whose base is a temporary directory. */
  def manifest(
      outputBase: NioPath,
      overwrite: Boolean = false,
      maxAuthorTeamSize: Int = 100,
      maxBlockSize: Int = 1000,
      reducers: Map[String, Int] = Map(RunManifest.DefaultReducerKey -> 0),
      maxPairsPerWork: Int = RunManifest.DefaultMaxPairsPerWork
  ): RunManifest =
    RunManifest(
      runId = "run-b2a",
      snapshotId = "snapshot-b2a",
      snapshotDate = "2026-10-24",
      retrievedAtUtc = java.time.Instant.parse(RetrievedAt),
      transformVersion = "phase-4-b2a/test-1",
      outputBase = outputBase.toString,
      reducerCounts = reducers,
      maxBlockSize = maxBlockSize,
      maxAuthorTeamSize = maxAuthorTeamSize,
      maxPairsPerWork = maxPairsPerWork,
      blockSeed = 7L,
      overwrite = overwrite
    )

  /** Every output line below a directory, sorted by file path and then by position in the file.
    *
    * Hadoop writes part files that both count as output: the default part file of
    * `FileOutputFormat` (`part-m-00000`) and a `MultipleOutputs` file at an explicit base path,
    * which is `<directory>/part-<taskid>` when the base path ends in `part` (and `<name>-<taskid>`
    * when the base path is a bare name). Both are read here, so the helper does not depend on which
    * shape a job used. Only bookkeeping files are skipped: Hadoop's `_SUCCESS` marker and the
    * hidden `.crc` / `_logs` entries, which start with `_` or `.`.
    *
    * Reading is recursive because a named output resolves to a nested relative path (for example
    * `rejects/<job>/schema-version=<v>/reason=<CODE>/part`), and sorted by absolute path so the
    * line order is deterministic across file systems. Lines inside one file keep their written
    * order.
    */
  def readLines(directory: Path): Vector[String] =
    linesWhere(NioPath.of(directory.toString), _ => true)

  /** Every line of every file below `directory` whose file name starts with `fileNamePrefix`.
    *
    * `MultipleOutputs.write(name, key, value, baseOutputPath)` uses `baseOutputPath` as the output
    * file prefix, so a bare `probe/alpha` lands in `probe/alpha-m-00000`, while `probe/alpha/part`
    * lands in `probe/alpha/part-m-00000`. Selecting by file-name prefix keeps such a test
    * independent of the task attempt id.
    */
  def readLinesWithPrefix(directory: Path, fileNamePrefix: String): Vector[String] =
    linesWhere(
      NioPath.of(directory.toString),
      candidate => candidate.getFileName.toString.startsWith(fileNamePrefix)
    )

  private def linesWhere(root: NioPath, keep: NioPath => Boolean): Vector[String] =
    if (!Files.exists(root)) Vector.empty
    else {
      val stream = Files.walk(root)
      try {
        val files = stream
          .iterator()
          .asScala
          .filter(candidate => Files.isRegularFile(candidate))
          .filter { candidate =>
            val name = candidate.getFileName.toString
            !name.startsWith("_") && !name.startsWith(".")
          }
          .filter(keep)
          .toVector
          .sortBy(_.toString)
        files.flatMap(file => Files.readAllLines(file).asScala.toVector)
      } finally {
        stream.close()
      }
    }

  /** Decode every line of a directory as one JSON record type. */
  def readRecords[A](directory: Path)(implicit reader: upickle.default.Reader[A]): Vector[A] =
    readLines(directory).map { line =>
      JsonCodecs.decodeEither[A](line) match {
        case Right(value) => value
        case Left(error) =>
          throw new IllegalStateException("cannot decode '" + line + "': " + error)
      }
    }

  /** Read one Phase 4 counter from a finished job. */
  def counter(counters: Counters, name: String): Long = HadoopCounters.read(counters, name)
}
