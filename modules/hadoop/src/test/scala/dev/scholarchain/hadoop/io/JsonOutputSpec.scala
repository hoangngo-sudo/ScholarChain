package dev.scholarchain.hadoop.io

import org.apache.hadoop.fs.Path
import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.Mapper
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.TextInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat

import dev.scholarchain.core.domain.Provenance
import dev.scholarchain.core.json.JsonCodecs
import dev.scholarchain.hadoop.job.JobTestSupport

class JsonOutputSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("json-output")
  private val manifest = JobTestSupport.manifest(root)
  private val conf = JobTestSupport.localConf(manifest)

  override def afterAll(): Unit = JobTestSupport.deleteTree(conf, root)

  private val record: Provenance = manifest.provenance("DBLP", "journals/x/1")

  test("one record encodes to exactly one line with no record separator inside it") {
    val line = JsonOutput.line(record).toString
    assert(!line.contains("\n"), "the encoded record must not contain a newline")
    assertEquals(line, JsonCodecs.encode(record))
    assert(line.startsWith("{\"sourceName\":\"DBLP\""), line)
    assert(line.endsWith("}"), line)
  }

  test("encoding is deterministic for a fixed record") {
    assertEquals(JsonOutput.line(record).toString, JsonOutput.line(record).toString)
    assertEquals(JsonCodecs.encode(record), JsonCodecs.encode(record))
  }

  test("a record round-trips through the core codec unchanged") {
    val encoded = JsonOutput.line(record).toString
    assertEquals(JsonCodecs.decodeEither[Provenance](encoded), Right(record))
  }

  test("MultipleOutputs writes each named output to its computed sub-path and closes cleanly") {
    val input = JobTestSupport.writeFile(root, "mv-input.txt", "a\nb\nc\n")
    val output = new Path(root.resolve("mv-out").toString)
    val job = Job.getInstance(conf, "multiple-outputs-probe")
    job.setJarByClass(classOf[MultipleOutputsProbeMapper])
    job.setMapperClass(classOf[MultipleOutputsProbeMapper])
    job.setNumReduceTasks(0)
    job.setInputFormatClass(classOf[TextInputFormat])
    job.setMapOutputKeyClass(classOf[NullWritable])
    job.setMapOutputValueClass(classOf[Text])
    JsonOutput.configure(job)
    JsonMultipleOutputs.register(job, Vector("alpha", "beta", "reject"))
    FileInputFormat.addInputPath(job, new Path(input.toString))
    FileOutputFormat.setOutputPath(job, output)

    assert(job.waitForCompletion(true), "the multiple-outputs probe job must succeed")

    val alpha =
      JobTestSupport.readLinesWithPrefix(new Path(output, "probe"), "alpha")
    val beta = JobTestSupport.readLinesWithPrefix(new Path(output, "probe"), "beta")
    // `baseOutputPath` is an output BASENAME, so the last path component also gains the
    // `-m-00000` suffix: the reject file is `reason=CODE_A-m-00000`, not a file inside a
    // directory called `reason=CODE_A`.
    val rejects = JobTestSupport.readLinesWithPrefix(
      new Path(output, "rejects/probe/schema-version=1.0.0"),
      "reason=CODE_A"
    )
    assertEquals(alpha.size, 3)
    assertEquals(beta.size, 3)
    assertEquals(rejects.size, 1)
    assertEquals(
      alpha.sorted,
      Vector("{\"value\":\"a\"}", "{\"value\":\"b\"}", "{\"value\":\"c\"}")
    )
    assertEquals(rejects.head, "{\"reason\":\"CODE_A\"}")
  }

  test("a hyphenated public name registers and writes under the unchanged hyphenated path") {
    val input = JobTestSupport.writeFile(root, "hyphen-input.txt", "x\n")
    val output = new Path(root.resolve("hyphen-out").toString)
    val job = Job.getInstance(conf, "hyphenated-name-probe")
    job.setJarByClass(classOf[HyphenatedNameProbeMapper])
    job.setMapperClass(classOf[HyphenatedNameProbeMapper])
    job.setNumReduceTasks(0)
    job.setInputFormatClass(classOf[TextInputFormat])
    job.setMapOutputKeyClass(classOf[NullWritable])
    job.setMapOutputValueClass(classOf[Text])
    JsonOutput.configure(job)
    // Hadoop rejects a registered name containing '-', so this call would throw on the old code.
    JsonMultipleOutputs.register(job, Vector("author-mention"))
    FileInputFormat.addInputPath(job, new Path(input.toString))
    FileOutputFormat.setOutputPath(job, output)

    assert(job.waitForCompletion(true), "the hyphenated-name probe job must succeed")

    assertEquals(JsonMultipleOutputs.safeName("author-mention"), "authormention")
    // The relative path is passed through unchanged, so the hyphen survives; the trailing `part`
    // segment takes the task suffix and the file lands inside the hyphenated directory.
    val produced = new Path(output, "probe/author-mention/part-m-00000")
    assert(
      produced.getFileSystem(conf).exists(produced),
      "expected the produced file " + produced
    )
    assertEquals(JobTestSupport.readLines(produced), Vector("{\"value\":\"x\"}"))
    assertEquals(
      JobTestSupport.readLinesWithPrefix(new Path(output, "probe"), "authormention"),
      Vector.empty
    )
  }
}

/** One record type that proves the wrapper's per-record path selection. */
final case class ProbeValue(value: String)

object ProbeValue {
  implicit val rw: upickle.default.ReadWriter[ProbeValue] = upickle.default.macroRW
}

/** One record type that proves the reject body shape. */
final case class ProbeReject(reason: String)

object ProbeReject {
  implicit val rw: upickle.default.ReadWriter[ProbeReject] = upickle.default.macroRW
}

/** Writes every input line to two named outputs, and one reject to a versioned sub-path. */
final class MultipleOutputsProbeMapper extends Mapper[LongWritable, Text, NullWritable, Text] {

  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    outputs = JsonMultipleOutputs.open(context)

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context
  ): Unit = {
    val record = ProbeValue(value.toString)
    outputs.writeAt("alpha", "probe/alpha", record)
    outputs.writeAt("beta", "probe/beta", record)
    if (value.toString == "a") {
      outputs.writeAt(
        "reject",
        "rejects/probe/schema-version=1.0.0/reason=CODE_A",
        ProbeReject("CODE_A")
      )
    }
  }

  override def cleanup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }
}

/** Writes one record to a hyphenated named output. The registered name is reduced by the wrapper,
  * while the relative path keeps its hyphen.
  */
final class HyphenatedNameProbeMapper extends Mapper[LongWritable, Text, NullWritable, Text] {

  private var outputs: JsonMultipleOutputs = null

  override def setup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    outputs = JsonMultipleOutputs.open(context)

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context
  ): Unit =
    outputs.writeAt("author-mention", "probe/author-mention/part", ProbeValue(value.toString))

  override def cleanup(context: Mapper[LongWritable, Text, NullWritable, Text]#Context): Unit =
    try {
      if (outputs != null) outputs.close()
    } finally {
      outputs = null
      super.cleanup(context)
    }
}
