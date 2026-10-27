package dev.scholarchain.hadoop.job

import java.io.PrintStream

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.Job

import dev.scholarchain.hadoop.counter.HadoopCounters

/** The small shared shell around a job driver: argument parsing and the run report.
  *
  * `main` exists so a job can be submitted from a machine with only the Hadoop client, and so the
  * Phase 4 sample run can be reproduced by one recorded command. It is deliberately thin: every
  * decision about input, output and counters lives in the job, never in the CLI.
  */
object JobCli {

  /** Copy `key=value` arguments (with or without a leading `--`) into the configuration.
    *
    * A bare argument, or an argument whose key is empty, is a usage error rather than a silent
    * no-op: a mistyped flag must not let a job run with a default manifest.
    */
  def parseArguments(conf: Configuration, args: Array[String]): Either[String, Configuration] = {
    if (args == null) {
      Left("arguments are null")
    } else {
      var problem: Option[String] = None
      var index = 0
      while (problem.isEmpty && index < args.length) {
        val argument = if (args(index) == null) "" else args(index).trim
        val stripped = if (argument.startsWith("--")) argument.substring(2) else argument
        val separator = stripped.indexOf('=')
        if (separator <= 0) {
          problem = Some(
            "argument '" + argument + "' is not key=value; pass " +
              "scholarchain.run.id=<id> etc."
          )
        } else {
          conf.set(stripped.substring(0, separator), stripped.substring(separator + 1))
        }
        index += 1
      }
      problem match {
        case Some(message) => Left(message)
        case None => Right(conf)
      }
    }
  }

  /** Wait for the job and print a machine-readable summary of it. Returns the process exit code. */
  def runAndReport(job: Job, label: String, out: PrintStream = System.out): Int = {
    val succeeded = job.waitForCompletion(true)
    val counters = job.getCounters
    out.println("job=" + label)
    out.println("succeeded=" + succeeded)
    out.println("job_id=" + job.getJobID)
    out.println("framework=" + job.getConfiguration.get("mapreduce.framework.name", "local"))
    out.println(
      "output=" + org.apache.hadoop.mapreduce.lib.output.FileOutputFormat.getOutputPath(job)
    )
    HadoopCounters.summary(counters).foreach { case (name, value) =>
      out.println("counter=" + HadoopCounters.Group + "/" + name + "=" + value)
    }
    out.flush()
    if (succeeded) 0 else 1
  }
}
