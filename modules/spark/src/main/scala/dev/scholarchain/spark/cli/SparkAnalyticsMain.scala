package dev.scholarchain.spark.cli

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.util.UUID

import org.apache.spark.sql.SparkSession

import dev.scholarchain.spark.bridge.BridgeConfig
import dev.scholarchain.spark.bridge.BridgeDetection
import dev.scholarchain.spark.bridge.BridgeScores
import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.community.LabelPropagationBuilder
import dev.scholarchain.spark.components.ConnectedComponents
import dev.scholarchain.spark.components.ConnectedComponentsBuilder
import dev.scholarchain.spark.components.ComponentsConfig
import dev.scholarchain.spark.core.KCoreBuilder
import dev.scholarchain.spark.core.KCoreConfig
import dev.scholarchain.spark.export.GraphExporter
import dev.scholarchain.spark.graph.CanonicalInputs
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CanonicalTablesBuilder
import dev.scholarchain.spark.graph.CoauthorshipConfig
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder
import dev.scholarchain.spark.metrics.IdentityCoverage
import dev.scholarchain.spark.metrics.MetricsConfig
import dev.scholarchain.spark.metrics.ResearcherMetrics
import dev.scholarchain.spark.metrics.ResearcherMetricsBuilder
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.semantic.SemanticBuilder
import dev.scholarchain.spark.semantic.SemanticConfig

/** The local end-to-end run driver.
  *
  * ## What it does
  *
  * Runs every stage of the phase in order over a real input export, writes the export tables, and
  * records a stage report. It is the only entry point that composes the layers, so the stages
  * cannot disagree about the window, the scopes or the partition count.
  *
  * ## What it deliberately does not do
  *
  * It does not load anything to AWS, it does not create infrastructure, and it does not claim a
  * scale. Every run is labelled `local` with its exact input path, and the report says so.
  *
  * ## Usage
  *
  * {{{
  * sbt "++2.12.21" "sparkAnalytics/Test/runMain \
  *   dev.scholarchain.spark.cli.SparkAnalyticsMain \
  *   --export <phase4-export-dir> --decisions <phase5-run-dir> \
  *   --out <output-root> --run-id <id> --start-year <y> --end-year <y>"
  * }}}
  *
  * `Test/runMain` rather than `Compile/runMain` follows the Hadoop precedent in this repository:
  * Spark is `Provided` in `Compile`, so the compile classpath alone cannot start a session.
  */
object SparkAnalyticsMain {

  /** The policy version stamped into the run report. */
  val PolicyVersion: String = "phase-06-s12-local-run-1"

  /** One stage's measured outcome. */
  final case class StageRecord(
      name: String,
      status: String,
      detail: String,
      elapsedMillis: Long
  )

  /** The parsed arguments. */
  final case class Args(
      exportDirectory: String,
      decisionsDirectory: String,
      outputRoot: String,
      runId: String,
      window: GraphWindow,
      temporalWindowSpec: String = dev.scholarchain.spark.temporal.TemporalWindows.Default,
      perWindowAnalytics: Boolean = false
  ) {

    /** The analysis windows `--temporal-windows` names, resolved against [[window]]. */
    def temporalWindows: Either[String, Vector[GraphWindow]] =
      dev.scholarchain.spark.temporal.TemporalWindows.resolve(temporalWindowSpec, window)
  }

  private val Usage: String =
    "usage: SparkAnalyticsMain --export <dir> --decisions <dir> --out <dir> " +
      "--run-id <id> --start-year <yyyy> --end-year <yyyy> " +
      "[--temporal-windows halves|yearly|every:N|Y1-Y2,Y3-Y4] [--per-window-analytics true|false]"

  /** The collector's output, assigned inside [[run]] before the caches are released.
    *
    * A `var` on the object rather than a return value because `run` already returns the stage
    * records and its signature is asserted by a test. It is written exactly once per run.
    */
  @volatile private var evidence: Option[RunEvidence] = None

  /** The evidence gathered by the last [[run]] in this JVM, or `None` before one has completed. */
  private[spark] def lastEvidence: Option[RunEvidence] = evidence

  /** Parse arguments, failing with the usage line rather than a stack trace. */
  def parse(argv: Array[String]): Args = {
    val pairs = argv
      .sliding(2, 2)
      .collect {
        case Array(key, value) if key.startsWith("--") => key.drop(2) -> value
      }
      .toMap

    def required(name: String): String =
      pairs.getOrElse(name, sys.error("missing --" + name + "\n" + Usage))

    val start = required("start-year").toInt
    val end = required("end-year").toInt
    val window = GraphWindow.validated(start, end) match {
      case Right(valid) => valid
      case Left(problem) => sys.error(problem + "\n" + Usage)
    }
    val perWindow = pairs.getOrElse("per-window-analytics", "false") match {
      case "true" => true
      case "false" => false
      case other =>
        sys.error("--per-window-analytics must be true or false, found '" + other + "'\n" + Usage)
    }
    val args = Args(
      exportDirectory = required("export"),
      decisionsDirectory = required("decisions"),
      outputRoot = required("out"),
      runId = required("run-id"),
      window = window,
      temporalWindowSpec = pairs
        .getOrElse("temporal-windows", dev.scholarchain.spark.temporal.TemporalWindows.Default),
      perWindowAnalytics = perWindow
    )
    // Refuse a bad window spec before any Spark work starts.
    args.temporalWindows.left.foreach(problem => sys.error(problem + "\n" + Usage))
    args
  }

  /** The arguments of the full analytics rerun for one temporal window: the same inputs, the window
    * as the run window, and an output root and run id qualified by the window label so no window
    * overwrites another or the whole-range run.
    */
  def windowArgs(args: Args, window: GraphWindow): Args =
    args.copy(
      outputRoot = args.outputRoot + "/windows/" + window.label,
      runId = args.runId + "-" + window.label,
      window = window,
      temporalWindowSpec = dev.scholarchain.spark.temporal.TemporalWindows.Default,
      perWindowAnalytics = false
    )

  /** Run every stage, returning the stage records in execution order. */
  def run(session: SparkSession, args: Args): Vector[StageRecord] = {
    val records = scala.collection.mutable.ArrayBuffer.empty[StageRecord]
    val total = System.nanoTime()

    // Each stage prints a start and an end line as it happens. The run report is written only on
    // success, so without these a failed run's log could not say which stage it died in.
    def timed(name: String)(body: => String): Unit = {
      val start = System.nanoTime()
      println("STAGE " + name + " START utc=" + java.time.Instant.now().toString)
      val detail =
        try body
        catch {
          case error: Throwable =>
            val elapsed = (System.nanoTime() - start) / 1000000L
            println(
              "STAGE " + name + " FAILED elapsed_ms=" + elapsed.toString + " utc=" +
                java.time.Instant.now().toString
            )
            records += StageRecord(
              name,
              "FAILED",
              Option(error.getMessage).getOrElse(error.getClass.getName),
              elapsed
            )
            throw error
        }
      val elapsed = (System.nanoTime() - start) / 1000000L
      println(
        "STAGE " + name + " OK elapsed_ms=" + elapsed.toString + " utc=" +
          java.time.Instant.now().toString + " " + detail
      )
      records += StageRecord(name, "OK", detail, elapsed)
      ()
    }

    // ---- Stage 1: canonical tables ------------------------------------------------------
    var tables: CanonicalTables = null
    timed("canonical-tables") {
      val inputs =
        CanonicalInputs.fromExport(session, args.exportDirectory, args.decisionsDirectory)
      tables = CanonicalTablesBuilder.build(session, inputs, args.window)
      "researcherNodes=" + tables.researcherNodes.count().toString +
        " works=" + tables.works.count().toString +
        " venues=" + tables.venues.count().toString +
        " authoredEdges=" + tables.authoredEdges.count().toString
    }

    // ---- Stage 2: the coauthorship graph ------------------------------------------------
    var graph: CoauthorshipGraph = null
    timed("coauthorship-graph") {
      graph = CoauthorshipGraphBuilder.build(
        session,
        tables,
        CoauthorshipConfig(
          window = args.window,
          partitionCount = 4,
          evidenceWorkIdLimit = 8,
          giantTeamAuthorCap = 50
        )
      )
      "edges=" + graph.edges.count().toString +
        " pairsEmitted=" + graph.counters.pairsEmitted.toString
    }

    // ---- Stage 3: metrics ---------------------------------------------------------------
    var metrics: ResearcherMetrics = null
    timed("metrics") {
      metrics = ResearcherMetricsBuilder.build(
        session,
        tables,
        graph,
        MetricsConfig(
          window = args.window,
          partitionCount = 4,
          maxWorkIdLimit = 8,
          coverage = IdentityCoverage.PhaseFiveWidened
        )
      )
      "metricRows=" + metrics.rows.count().toString
    }

    // ---- Stage 4: connected components -------------------------------------------------
    var components: ConnectedComponents = null
    timed("components") {
      components = ConnectedComponentsBuilder.build(
        session,
        tables,
        graph,
        ComponentsConfig(
          window = args.window,
          partitionCount = 4,
          maxIterations = 64,
          checkpointDirectory = args.outputRoot + "/checkpoints/components",
          coverage = IdentityCoverage.PhaseFiveWidened
        )
      )
      "resolvedOnlyComponents=" + components.resolvedOnly.counters.componentCount.toString +
        " includingProvisionalComponents=" + components.includingProvisional.counters.componentCount.toString
    }

    // ---- Stage 5: communities -----------------------------------------------------------
    var communities: CommunityDetection = null
    timed("communities") {
      communities = LabelPropagationBuilder.build(
        session,
        tables,
        graph,
        CoauthorshipFixtureCommunityJobs(args)
      )
      "resolvedOnlyCommunities=" + communities.resolvedOnly.counters.communityCount.toString +
        " includingProvisionalCommunities=" +
        communities.includingProvisional.counters.communityCount.toString
    }

    // ---- Stage 6: bridge detection ------------------------------------------------------
    var bridges: BridgeDetection = null
    timed("bridges") {
      bridges = BridgeScores.build(
        session,
        communities,
        graph,
        BridgeConfig(
          window = args.window,
          partitionCount = 4,
          highBridgeThreshold = 0.5,
          coverage = IdentityCoverage.PhaseFiveWidened
        )
      )
      "resolvedOnlyDefined=" + bridges.resolvedOnly.counters.definedScoreNodes.toString +
        " includingProvisionalDefined=" + bridges.includingProvisional.counters.definedScoreNodes.toString
    }

    // ---- Stage 7: k-core -----------------------------------------------------------------
    var cores: KCoreBuilder.KCoreResult = null
    timed("k-core") {
      cores = KCoreBuilder.build(
        session,
        tables,
        graph,
        KCoreConfig(
          window = args.window,
          partitionCount = 4,
          maxIterations = 64,
          checkpointDirectory = args.outputRoot + "/checkpoints/k-core",
          coverage = IdentityCoverage.PhaseFiveWidened
        )
      )
      "resolvedOnlyMaxCore=" + cores.resolvedOnly.maxCoreNumber.toString +
        " includingProvisionalMaxCore=" + cores.includingProvisional.maxCoreNumber.toString
    }

    // ---- Stage 8: semantic summaries ------------------------------------------------------
    var semantics: SemanticBuilder.SemanticResult = null
    timed("semantic") {
      semantics = SemanticBuilder.build(
        session,
        tables,
        communities,
        SemanticConfig(
          window = args.window,
          partitionCount = 4,
          coverage = IdentityCoverage.PhaseFiveWidened
        )
      )
      "profiles=" + semantics.researcherProfiles.count().toString +
        " workSummaries=" + semantics.workSummaries.count().toString
    }

    // ---- Stage 9: export -----------------------------------------------------------------
    timed("export") {
      val result = GraphExporter.export(
        session,
        GraphExporter.ExportInputs(
          tables = Some(tables),
          graph = Some(graph),
          metrics = Some(metrics),
          components = Some(components),
          communities = Some(communities),
          bridges = Some(bridges),
          cores = Some(cores),
          semantics = Some(semantics)
        ),
        GraphExporter.ExportConfig(
          window = args.window,
          runId = args.runId,
          exportRoot = args.outputRoot + "/export",
          partitionCount = 4
        )
      )
      "tables=" + result.writtenTables.size.toString +
        " absent=" + result.absentTables.size.toString +
        " totalRows=" + result.writtenTables.map(_.rowCount).sum.toString
    }

    // Release the cached frames the stages hold, in reverse order, so the run does not end with
    // every table of the phase pinned on the executors.
    //
    // `ResearcherMetrics` (S3) and `ConnectedComponents` (S4) expose no `release()`, so their
    // cached frames stay pinned until the session stops. That is the carried E7 obligation, and it
    // is recorded here rather than hidden: this driver cannot close it without an edit to two
    // layers this order does not own. Sessions are stopped at the end of `main`, which releases
    // them at process exit, so the leak is bounded by the run's lifetime rather than permanent.

    // ---- Evidence the report must carry --------------------------------------------------
    //
    // Collected BEFORE the release calls, because several of these reads touch cached frames.
    // Every value below is measured here; none is copied from a stage's own summary string.
    evidence = Some(
      RunEvidence.collect(
        session = session,
        args = args,
        tables = tables,
        graph = graph,
        metrics = metrics,
        components = components,
        communities = communities,
        bridges = bridges,
        cores = cores,
        semantics = semantics,
        records = records.toVector
      )
    )

    semantics.release()
    cores.release()
    bridges.release()

    val elapsed = (System.nanoTime() - total) / 1000000L
    records += StageRecord("total", "OK", "elapsedMillis=" + elapsed.toString, elapsed)
    records.toVector
  }

  /** The community job configuration, built from the run's own window and output root. */
  private def CoauthorshipFixtureCommunityJobs(args: Args) =
    dev.scholarchain.spark.community.CommunityConfig(
      window = args.window,
      partitionCount = 4,
      maxIterations = 64,
      seed = 20261102L,
      checkpointDirectory = args.outputRoot + "/checkpoints/community",
      coverage = IdentityCoverage.PhaseFiveWidened
    )

  /** Render the stage records and the measured evidence as a deterministic report body. */
  def renderReport(args: Args, records: Vector[StageRecord]): String = {
    val header =
      Vector(
        "# Phase 6 local run — " + args.runId,
        "",
        "policy version: " + PolicyVersion,
        "environment: **local / standalone** (NOT EMR, NOT a cluster)",
        "window: " + args.window.label,
        "export input: `" + args.exportDirectory + "`",
        "decisions input: `" + args.decisionsDirectory + "`",
        "output root: `" + args.outputRoot + "`",
        "generated at (UTC): " + java.time.Instant.now().toString,
        "",
        "| Stage | Status | Elapsed ms | Detail |",
        "|---|---|---|---|"
      )
    val rows = records.map { record =>
      "| " + record.name + " | " + record.status + " | " +
        record.elapsedMillis.toString + " | " + record.detail + " |"
    }
    val stageTable = (header ++ rows).mkString("\n")

    val evidenceSections = evidence
      .map(RunEvidenceRenderer.render)
      .getOrElse(
        "\n\n> **Evidence not collected.** The run finished without producing the measured-fact " +
          "block, so the sections S12 requires (DAG, partitions, shuffle, distributions, temporal, " +
          "integrity, M3) are absent. This report is therefore incomplete and must not be cited as " +
          "S12 evidence.\n"
      )

    stageTable + "\n" + evidenceSections
  }

  /** Write the report to the output root. */
  def writeReport(args: Args, report: String): String = {
    val directory = Files.createDirectories(Paths.get(args.outputRoot))
    val path = directory.resolve("run-report.md")
    Files.write(path, report.getBytes(StandardCharsets.UTF_8))
    path.toString
  }

  def main(argv: Array[String]): Unit = {
    val args = parse(argv)
    val session = SparkSession
      .builder()
      .appName("scholarchain-phase-06-" + args.runId)
      .master("local[2]")
      .config("spark.ui.enabled", "false")
      .config("spark.sql.shuffle.partitions", "8")
      .config("spark.checkpoint.dir", args.outputRoot + "/checkpoints/spark")
      .getOrCreate()

    // The process exit code is the only thing a shell or a wrapper can read. Without this the JVM
    // would exit 0 after any failure, and an S12 run log would claim success for a stage that threw.
    // The failure is therefore printed AND propagated. `System.exit` is deliberately not called from
    // inside the `try`, so `session.stop()` still runs on the failure path.
    var failure: Option[Throwable] = None
    try {
      val records = run(session, args)
      val report = renderReport(args, records)
      val path = writeReport(args, report)
      println("RUN STATUS=OK runId=" + args.runId + " report=" + path)
      // Every metric per period: rerun all stages once per temporal window (SPARK-09). Each window
      // is its own graph, built from that window's edges, not a slice of the whole-range metrics.
      if (args.perWindowAnalytics) {
        val windows = args.temporalWindows.fold(problem => sys.error(problem), identity)
        windows.foreach { window =>
          val perWindow = windowArgs(args, window)
          val windowRecords = run(session, perWindow)
          val windowPath = writeReport(perWindow, renderReport(perWindow, windowRecords))
          println(
            "WINDOW " + window.label + " STATUS=OK runId=" + perWindow.runId + " report=" + windowPath
          )
        }
      }
    } catch {
      case error: Throwable =>
        failure = Some(error)
        println(
          "RUN STATUS=FAILED runId=" + args.runId + " error=" + error.getClass.getName +
            ": " + error.getMessage
        )
    } finally {
      session.stop()
    }
    failure.foreach { error =>
      error.printStackTrace()
      System.exit(1)
    }
  }
}
