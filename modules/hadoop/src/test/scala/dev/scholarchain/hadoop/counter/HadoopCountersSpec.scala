package dev.scholarchain.hadoop.counter

import org.apache.hadoop.io.LongWritable
import org.apache.hadoop.io.NullWritable
import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Job
import org.apache.hadoop.mapreduce.Mapper
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.lib.input.TextInputFormat
import org.apache.hadoop.mapreduce.lib.output.FileOutputFormat
import org.apache.hadoop.mapreduce.lib.output.TextOutputFormat

import dev.scholarchain.hadoop.job.JobTestSupport

class HadoopCountersSpec extends munit.FunSuite {

  private val root = JobTestSupport.tempDir("counters")
  private val manifest = JobTestSupport.manifest(root)
  private val conf = JobTestSupport.localConf(manifest)

  override def afterAll(): Unit = JobTestSupport.deleteTree(conf, root)

  test("summary is ordered by the counter vocabulary, not by the counter map") {
    val counters = new org.apache.hadoop.mapreduce.Counters
    counters
      .getGroup(HadoopCounters.Group)
      .findCounter(HadoopCounters.EmittedPairRecords)
      .increment(5L)
    counters
      .getGroup(HadoopCounters.Group)
      .findCounter(HadoopCounters.AcceptedRecords)
      .increment(3L)
    assertEquals(HadoopCounters.summary(counters).map(_._1), HadoopCounters.all)
    assertEquals(HadoopCounters.read(counters, HadoopCounters.EmittedPairRecords), 5L)
    assertEquals(HadoopCounters.read(counters, HadoopCounters.AcceptedRecords), 3L)
    assertEquals(HadoopCounters.read(counters, HadoopCounters.DuplicateRecords), 0L)
  }

  test("the group and the counter names are the documented wire values") {
    assertEquals(HadoopCounters.Group, "scholarchain.hadoop")
    assertEquals(
      HadoopCounters.all,
      Vector(
        "INPUT_RECORDS",
        "ACCEPTED_RECORDS",
        "REJECTED_RECORDS",
        "DUPLICATE_RECORDS",
        "CONFLICT_RECORDS",
        "OVERSIZE_BLOCK_RECORDS",
        "OVERSIZE_AUTHOR_TEAM_RECORDS",
        "EMITTED_PAIR_RECORDS",
        "EMITTED_MATCH_CANDIDATE_RECORDS",
        "MISSING_KEY_RECORDS",
        "SCHEMA_FAILURE_RECORDS"
      )
    )
  }

  test("counters incremented inside a real task are readable from Job.getCounters") {
    val input = JobTestSupport.writeFile(root, "input.txt", "ok\nok\nbad\n")
    val output = root.resolve("out")
    val job = Job.getInstance(conf, "counter-probe")
    job.setJarByClass(classOf[CountingProbeMapper])
    job.setMapperClass(classOf[CountingProbeMapper])
    job.setNumReduceTasks(0)
    job.setInputFormatClass(classOf[TextInputFormat])
    job.setMapOutputKeyClass(classOf[NullWritable])
    job.setMapOutputValueClass(classOf[Text])
    job.setOutputKeyClass(classOf[NullWritable])
    job.setOutputValueClass(classOf[Text])
    job.setOutputFormatClass(classOf[TextOutputFormat[NullWritable, Text]])
    FileInputFormat.addInputPath(job, new org.apache.hadoop.fs.Path(input.toString))
    FileOutputFormat.setOutputPath(job, new org.apache.hadoop.fs.Path(output.toString))

    assert(job.waitForCompletion(true), "the counter probe job must succeed")
    val counters = job.getCounters
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.InputRecords), 3L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.AcceptedRecords), 2L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.RejectedRecords), 1L)
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.SchemaFailureRecords), 1L)
    // Three input lines each add five emitted pairs, so the counter is 15, not 5.
    assertEquals(JobTestSupport.counter(counters, HadoopCounters.EmittedPairRecords), 15L)
    // 3 input + 2 accepted + 1 rejected + 15 emitted pairs + 1 schema failure = 22.
    assertEquals(HadoopCounters.summary(counters).map(_._2).sum, 22L)
    assert(HadoopCounters.render(counters).startsWith("INPUT_RECORDS=3\n"))
  }
}

/** Increments the Phase 4 counters from inside a real map task, with no side effects. */
final class CountingProbeMapper extends Mapper[LongWritable, Text, NullWritable, Text] {

  override def map(
      key: LongWritable,
      value: Text,
      context: Mapper[LongWritable, Text, NullWritable, Text]#Context
  ): Unit = {
    HadoopCounters.increment(context, HadoopCounters.InputRecords)
    if (value.toString.trim == "bad") {
      HadoopCounters.increment(context, HadoopCounters.RejectedRecords)
      HadoopCounters.increment(context, HadoopCounters.SchemaFailureRecords)
    } else {
      HadoopCounters.increment(context, HadoopCounters.AcceptedRecords)
    }
    HadoopCounters.increment(context, HadoopCounters.EmittedPairRecords, 5L)
  }
}
