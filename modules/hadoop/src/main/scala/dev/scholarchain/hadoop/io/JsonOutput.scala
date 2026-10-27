package dev.scholarchain.hadoop.io

import java.io.IOException

import upickle.default.Writer

import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.JobContext
import org.apache.hadoop.mapreduce.TaskInputOutputContext
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat
import org.apache.hadoop.mapreduce.lib.output.MultipleOutputs
import org.apache.hadoop.mapreduce.lib.output.TextOutputFormat

import dev.scholarchain.core.json.JsonCodecs

/** JSON-lines output for MapReduce tasks.
  *
  * The wire format is one record per line, encoded by [[dev.scholarchain.core.json.JsonCodecs]] and
  * therefore in case-class field order rather than hash order, so the bytes are stable for a fixed
  * record. A value that encoded a `Map` would not be stable; the Phase 4 records do not, and
  * `JsonCodecs.canonicalJson` remains the escape hatch for any future record that does.
  *
  * Writes always go through an output format, never a hand-rolled `OutputStream`: the committer of
  * [[RunOutputFormat]] performs the task commit, so a failed task never leaves a half-written part
  * file behind a `_SUCCESS` marker.
  */
object JsonOutput {

  /** The record separator. One newline, written by `TextOutputFormat` itself, never by this code.
    */
  val RecordSeparator: String = "\n"

  /** Encode one record as the text of one line (no trailing newline: `TextOutputFormat` adds it).
    */
  def line[A](value: A)(implicit writer: Writer[A]): Text =
    new Text(JsonCodecs.encode(value))

  /** Write one record to the context's default output. */
  def emit[A](
      context: TaskInputOutputContext[?, ?, NullWritable, Text],
      value: A
  )(implicit writer: Writer[A]): Unit =
    context.write(NullWritable.get(), line(value))

  /** Configure a job whose output is JSON lines.
    *
    * Map output and final output share the `(NullWritable, Text)` contract, because every Phase 4
    * job either is map-only or passes an already-serialised line through its reducer.
    */
  def configure(job: Job): Unit = {
    job.setOutputKeyClass(classOf[NullWritable])
    job.setOutputValueClass(classOf[Text])
    job.setOutputFormatClass(classOf[RunOutputFormat])
  }

  /** Declare compression policy explicitly instead of inheriting a cluster default.
    *
    * Map output is compressed with the default codec because a shuffle may carry large blocks;
    * final output is left uncompressed because downstream jobs consume it as JSON lines and a codec
    * guessed at write time would be a hidden contract. Both decisions are recorded here so a run
    * report can name them.
    */
  def configureCompression(job: Job): Unit = {
    val conf = job.getConfiguration
    conf.setBoolean("mapreduce.map.output.compress", true)
    conf.set("mapreduce.map.output.compress.codec", "org.apache.hadoop.io.compress.DefaultCodec")
    conf.setBoolean("mapreduce.output.fileoutputformat.compress", false)
    conf.set(
      "mapreduce.output.fileoutputformat.compress.codec",
      "org.apache.hadoop.io.compress.DefaultCodec"
    )
  }
}

/** `TextOutputFormat[NullWritable, Text]` with a run-scoped existence check.
  *
  * Every job of one run writes below ONE run base, because the run layout puts `rejects/` beside
  * the per-job directories. `FileOutputFormat.checkOutputSpecs` would refuse the second job of a
  * run merely because the run base already exists, even though that job's own directory does not.
  *
  * The check that actually matters is per job and stricter than the default: the drivers call
  * `JobPaths.idempotencyGuard` on their own `jobDir` and on their own `rejects/<jobName>` subtree
  * before submitting, and only delete them when the manifest grants `overwrite`. Nothing about
  * writing changes here: `TextOutputFormat`'s record writer and `FileOutputCommitter` still write
  * and commit every file.
  *
  * The one thing this class refuses is a job with NO output path at all, which would otherwise fail
  * late inside a map task.
  */
final class RunOutputFormat extends TextOutputFormat[NullWritable, Text] {

  override def checkOutputSpecs(context: JobContext): Unit = {
    val outputPath = FileOutputFormat.getOutputPath(context)
    if (outputPath == null) {
      throw new IOException(
        "RunOutputFormat requires an output path: call FileOutputFormat.setOutputPath(job, runBase)"
      )
    }
  }
}

/** A `MultipleOutputs` wrapper that only accepts JSON-encodable values.
  *
  * Named outputs are registered once per job ([[JsonMultipleOutputs.register]]) and then written
  * with a per-record relative path, which is how the versioned reject tree and the per-job output
  * directories are produced by a single job.
  *
  * Every mapper or reducer that opens one MUST close it in a `finally`: `MultipleOutputs` holds one
  * record writer per named output, and an unclosed writer loses its buffered records without
  * failing the task.
  */
final class JsonMultipleOutputs(context: TaskInputOutputContext[?, ?, NullWritable, Text]) {

  private val delegate = new MultipleOutputs[NullWritable, Text](context)

  /** Write one record to a named output, using the registered default path. */
  def write[A](name: String, value: A)(implicit writer: Writer[A]): Unit =
    delegate.write(
      JsonMultipleOutputs.safeName(name),
      NullWritable.get(),
      JsonOutput.line(value)
    )

  /** Write one record to a named output at an explicit relative path, for example one versioned
    * reject reason directory.
    */
  def writeAt[A](name: String, relativePath: String, value: A)(implicit writer: Writer[A]): Unit =
    delegate.write(
      JsonMultipleOutputs.safeName(name),
      NullWritable.get(),
      JsonOutput.line(value),
      relativePath
    )

  /** Flush and close every named writer. Idempotent. */
  def close(): Unit = delegate.close()
}

object JsonMultipleOutputs {

  /** The output format every named output uses. */
  val NamedOutputFormat: Class[TextOutputFormat[NullWritable, Text]] =
    classOf[TextOutputFormat[NullWritable, Text]]

  /** Open a wrapper for the current task. Prefer `try { ... } finally { outputs.close() }`. */
  def open(context: TaskInputOutputContext[?, ?, NullWritable, Text]): JsonMultipleOutputs =
    new JsonMultipleOutputs(context)

  /** The registered name for one public output name.
    *
    * Hadoop's `MultipleOutputs.addNamedOutput` validates the registered name with `checkTokenName`,
    * which accepts ONLY `[A-Za-z0-9]`: it rejects `-` and, in Hadoop 3.4.2, also `_`. A public name
    * such as `author-mention` therefore cannot be registered verbatim. The mapping is total and
    * deterministic: every non-alphanumeric character is dropped. Only the REGISTERED name is
    * reduced; the relative path handed to `writeAt` keeps its hyphens, so every on-disk file and
    * directory name is unchanged. The Phase 4 output names reduce to distinct tokens, and Hadoop
    * itself rejects a duplicate registration.
    */
  private[io] def safeName(name: String): String = {
    val candidate = if (name == null) "" else name
    val builder = new StringBuilder(candidate.length)
    var index = 0
    while (index < candidate.length) {
      val character = candidate.charAt(index)
      val alphanumeric =
        (character >= 'A' && character <= 'Z') ||
          (character >= 'a' && character <= 'z') ||
          (character >= '0' && character <= '9')
      if (alphanumeric) builder.append(character)
      index += 1
    }
    builder.toString
  }

  /** Register every named output of one job. Registering the same name twice is a job-definition
    * error, so the caller passes a fixed vector of names.
    */
  def register(job: Job, names: Vector[String]): Unit =
    names.foreach { name =>
      MultipleOutputs.addNamedOutput(
        job,
        safeName(name),
        NamedOutputFormat,
        classOf[NullWritable],
        classOf[Text]
      )
    }
}
