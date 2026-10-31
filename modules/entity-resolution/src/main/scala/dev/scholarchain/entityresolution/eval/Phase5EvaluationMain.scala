package dev.scholarchain.entityresolution.eval

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

import dev.scholarchain.entityresolution.evidence.DecidedPair
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.policy.MatchPolicy

/** The evaluation harness entry point.
  *
  * It is deliberately a second command. The run that decides a pair may not import this package,
  * and this package may not be reachable from a matcher, so the two meet on the `decided-pairs`
  * evidence file the run writes: a versioned JSON Lines record of every pair, its evidence and its
  * decision. That boundary is what makes "no data leakage from evaluation labels into matching
  * logic" a structural property rather than a promise.
  *
  * The harness builds the review queue, reads the human label file if one is supplied, and writes
  * `review-queue/` and `evaluation/metrics.json`. It never writes a label.
  */
object Phase5EvaluationMain {

  /** The parsed command line. */
  final case class Options(
      decidedPairs: String,
      outputBase: String,
      goldLabels: String,
      reviewPerStratum: Int
  )

  /** A one-line summary printed after a successful harness run. */
  final case class HarnessSummary(
      pairs: Int,
      reviewRows: Int,
      evaluationStatus: String,
      reason: String
  )

  /** Parse `args`; every problem is a message, never an exception. */
  def parse(args: Array[String]): Either[String, Options] = {
    var decidedPairs = ""
    var outputBase = ""
    var goldLabels = ""
    var reviewPerStratum = ReviewQueue.DefaultPerStratum
    val source = if (args == null) Vector.empty[String] else args.toVector
    var index = 0
    var failure: Option[String] = None
    while (index < source.length && failure.isEmpty) {
      val flag = source(index)
      val value = if (index + 1 < source.length) source(index + 1) else ""
      flag match {
        case "--decided-pairs" =>
          decidedPairs = value
          index = index + 2
        case "--output-base" =>
          outputBase = value
          index = index + 2
        case "--gold-labels" =>
          goldLabels = value
          index = index + 2
        case "--review-per-stratum" =>
          try {
            val parsed = Integer.parseInt(value.trim)
            if (parsed < 0) failure = Some("--review-per-stratum must be non-negative")
            else {
              reviewPerStratum = parsed
              index = index + 2
            }
          } catch {
            case _: NumberFormatException =>
              failure = Some("--review-per-stratum must be an integer, found '" + value + "'")
          }
        case other =>
          failure = Some("unknown argument '" + other + "'")
      }
    }
    failure match {
      case Some(error) => Left(error)
      case None =>
        if (decidedPairs.trim.isEmpty) Left("--decided-pairs is required")
        else if (outputBase.trim.isEmpty) Left("--output-base is required")
        else if (!Paths.get(outputBase).isAbsolute) {
          Left("--output-base must be an absolute path, found '" + outputBase + "'")
        } else {
          Right(Options(decidedPairs, outputBase, goldLabels, reviewPerStratum))
        }
    }
  }

  /** Run the harness. */
  def run(options: Options): Either[String, HarnessSummary] =
    if (options == null) Left("options must not be null")
    else {
      for {
        reports <- readPairs(options.decidedPairs)
        _ <- checkPolicy(reports)
        policy = MatchPolicy.V1
        gold = GoldSet.read(options.goldLabels)
        queue = ReviewQueue.build(reports, policy, options.reviewPerStratum)
        weights = queue.rows.map(row => (row.pairKey, row.weight)).toMap
        report = Evaluation.evaluate(reports, gold, weights, policy)
        output = Paths.get(options.outputBase)
        _ <- writeText(
          output.resolve("review-queue").resolve("review-queue.jsonl"),
          queue.rows.map(row => ReviewQueue.toJson(row) + "\n").mkString
        )
        _ <- writeText(
          output.resolve("review-queue").resolve("review-queue.csv"),
          (ReviewQueue.CsvHeader + "\n") + queue.rows
            .map(row => ReviewQueue.toCsv(row) + "\n")
            .mkString
        )
        _ <- writeText(
          output.resolve("evaluation").resolve("metrics.json"),
          Evaluation.toJson(report) + "\n"
        )
      } yield HarnessSummary(
        pairs = reports.length,
        reviewRows = queue.size,
        evaluationStatus = report.status,
        reason = report.reason
      )
    }

  /** Read every `part-*` file in `path`, or `path` itself when it is a file. */
  def readPairs(path: String): Either[String, Vector[PairReport]] = {
    val root = Paths.get(path)
    val files =
      if (Files.isDirectory(root)) {
        val stream = Files.list(root)
        try {
          val builder = Vector.newBuilder[Path]
          val iterator = stream.iterator()
          while (iterator.hasNext) {
            val candidate = iterator.next()
            val name = candidate.getFileName.toString
            if (Files.isRegularFile(candidate) && name.startsWith("part-")) {
              val _ = builder += candidate
            }
          }
          builder.result().sortWith((left, right) => left.toString < right.toString)
        } finally {
          stream.close()
        }
      } else if (Files.isRegularFile(root)) Vector(root)
      else Vector.empty[Path]
    if (files.isEmpty) {
      Left("no decided-pair file found at " + path)
    } else {
      val reports = Vector.newBuilder[PairReport]
      var failure: Option[String] = None
      var fileIndex = 0
      while (fileIndex < files.length && failure.isEmpty) {
        val file = files(fileIndex)
        val lines =
          try Right(Files.readAllLines(file, StandardCharsets.UTF_8))
          catch {
            case error: java.io.IOException =>
              Left("unreadable " + file.toString + ": " + error.getMessage)
          }
        lines match {
          case Left(message) => failure = Some(message)
          case Right(values) =>
            var lineIndex = 0
            while (lineIndex < values.size() && failure.isEmpty) {
              val line = values.get(lineIndex)
              val where = file.getFileName.toString + ":" + (lineIndex + 1).toString
              if (line != null && line.trim.nonEmpty) {
                DecidedPair.decode(line) match {
                  case Right(report) => val _ = reports += report
                  case Left(message) => failure = Some(where + ": " + message)
                }
              }
              lineIndex = lineIndex + 1
            }
        }
        fileIndex = fileIndex + 1
      }
      failure match {
        case Some(message) => Left(message)
        case None =>
          Right(reports.result().sortWith((left, right) => left.pairKey < right.pairKey))
      }
    }
  }

  /** Refuse a decision set that was produced by a policy this build does not publish. */
  private def checkPolicy(reports: Vector[PairReport]): Either[String, Unit] = {
    val versions = reports.map(report => report.decision.decision.policyVersion).distinct
    if (versions.isEmpty) Right(())
    else if (versions.length > 1) {
      Left("decided pairs carry more than one policy version: " + versions.mkString(", "))
    } else if (versions.head != MatchPolicy.V1.policyVersion) {
      Left(
        "decided pairs carry policy '" + versions.head + "', this build publishes '" +
          MatchPolicy.V1.policyVersion + "'"
      )
    } else Right(())
  }

  private def writeText(path: Path, content: String): Either[String, Unit] =
    try {
      val parent = path.getParent
      if (parent != null) {
        Files.createDirectories(parent)
      }
      val _ = Files.write(path, content.getBytes(StandardCharsets.UTF_8))
      Right(())
    } catch {
      case error: java.io.IOException =>
        Left("cannot write " + path.toString + ": " + error.getMessage)
    }

  /** Program entry point. */
  def main(args: Array[String]): Unit =
    parse(args) match {
      case Left(error) =>
        Console.err.println("ERROR " + error)
        System.exit(2)
      case Right(options) =>
        run(options) match {
          case Left(error) =>
            Console.err.println("ERROR " + error)
            System.exit(1)
          case Right(summary) =>
            println(
              "ER-EVAL status=OK pairs=" + summary.pairs.toString +
                " reviewRows=" + summary.reviewRows.toString +
                " evaluation=" + summary.evaluationStatus +
                " reason=\"" + summary.reason + "\""
            )
        }
    }
}
