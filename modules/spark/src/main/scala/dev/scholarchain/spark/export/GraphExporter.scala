package dev.scholarchain.spark.export

import org.apache.spark.sql.DataFrame
import org.apache.spark.sql.SparkSession
import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.bridge.BridgeDetection
import dev.scholarchain.spark.community.CommunityDetection
import dev.scholarchain.spark.components.ConnectedComponents
import dev.scholarchain.spark.core.KCoreBuilder
import dev.scholarchain.spark.graph.CanonicalTables
import dev.scholarchain.spark.graph.CoauthorshipGraph
import dev.scholarchain.spark.metrics.ResearcherMetrics
import dev.scholarchain.spark.io.ParquetSink
import dev.scholarchain.spark.model.GraphWindow
import dev.scholarchain.spark.semantic.SemanticBuilder

/** The export: every computed table of the phase, written as partitioned Parquet with a manifest.
  *
  * ## What the export is responsible for
  *
  * It writes the phase's results and describes them. It **does not** compute any graph quantity of
  * its own: every table it writes is a frame it was handed, so the export cannot disagree with the
  * layer that produced it. The one thing it adds is the evidence bounding described in
  * [[BoundedEvidence]], applied where a table carries a list.
  *
  * ## Scope separation survives the export
  *
  * Each scope is written to its own prefix, and every row carries `identityScope`. There is no
  * "combined" file, because a combined file is the one artefact from which a consumer can compute a
  * number that mixes the scopes without noticing (identity rule 1a).
  *
  * ## What a manifest row is
  *
  * A row states a table's name, its path, and the row count **measured** from the frame that was
  * written. It never states a count the export did not measure, and it never states `loadState` as
  * anything but [[LoadManifest.NotLoaded]], because no agent may load to AWS.
  */
object GraphExporter {

  /** The configuration of one export.
    *
    * The evidence bound and the giant-team cap are **not** parameters here. Review round S14 (B-1,
    * B-2) found that carrying them on the export made them read as applied while nothing on the
    * export path could apply them: both operate on the pair observations, which are built in
    * `CoauthorshipGraphBuilder` before any exporter code runs. They now live on
    * `CoauthorshipConfig` and are enforced in the join. A field here that the export cannot honour
    * is worse than no field, because a report can cite it.
    */
  final case class ExportConfig(
      window: GraphWindow,
      runId: String,
      exportRoot: String,
      partitionCount: Int
  ) {

    /** Configuration problems, empty when the configuration is usable. */
    def problems: Vector[String] = {
      val windowProblems = window.problems.toVector
      val runIdProblem =
        if (runId == null || runId.trim.isEmpty)
          Vector("export run id is blank; a manifest must name the run it describes")
        else Vector.empty
      val rootProblem =
        if (exportRoot == null || exportRoot.trim.isEmpty)
          Vector("export root is blank")
        else Vector.empty
      val partitions =
        if (partitionCount > 0) Vector.empty
        else Vector("export partition count must be positive, found " + partitionCount.toString)
      windowProblems ++ runIdProblem ++ rootProblem ++ partitions
    }

    /** True when [[problems]] is empty. */
    def isValid: Boolean = problems.isEmpty

    /** Fail loudly before any Spark job runs. */
    def requireValid(): Unit =
      if (problems.nonEmpty) {
        throw new IllegalArgumentException(
          "invalid export configuration: " + problems.mkString("; ")
        )
      }

    /** The directory of one table of one scope. */
    def tablePath(scope: String, table: String): String =
      exportRoot + "/" + scope + "/" + table
  }

  /** Every input the export writes. Each is optional so a partial phase can still export what it
    * has, and a `None` is **recorded as absent** in the manifest rather than silently omitted.
    */
  final case class ExportInputs(
      tables: Option[CanonicalTables],
      graph: Option[CoauthorshipGraph],
      metrics: Option[ResearcherMetrics],
      components: Option[ConnectedComponents],
      communities: Option[CommunityDetection],
      bridges: Option[BridgeDetection],
      cores: Option[KCoreBuilder.KCoreResult],
      semantics: Option[SemanticBuilder.SemanticResult]
  )

  /** The result of an export: what was written, per scope.
    *
    * `manifestPaths` names the on-disk location of each manifest. It is carried separately from
    * `manifests` because the frames are transient and the paths are the durable artifact a loader
    * or an external check consumes.
    */
  final case class ExportResult(
      config: ExportConfig,
      writtenTables: Vector[LoadManifest.ExportedTable],
      absentTables: Vector[String],
      manifests: Map[String, DataFrame],
      manifestPaths: Vector[(String, String)]
  )

  /** Write every available table and build the four manifests.
    *
    * The row counts in the returned [[ExportResult.writtenTables]] are measured by `count()` on the
    * frame that was written, immediately before the write. They are not copied from a counter, so a
    * table whose frame disagrees with its own counter shows up as a manifest difference.
    */
  def export(
      session: SparkSession,
      inputs: ExportInputs,
      config: ExportConfig
  ): ExportResult = {
    config.requireValid()

    val written = scala.collection.mutable.ArrayBuffer.empty[LoadManifest.ExportedTable]
    val absent = scala.collection.mutable.ArrayBuffer.empty[String]

    def writeOne(
        scope: String,
        table: String,
        frame: Option[DataFrame],
        orderBy: Vector[String]
    ): Unit =
      writeFrame(scope, table, frame, orderBy, filterByScope = true)

    /** Write a frame that already carries every scope as rows, without filtering by scope.
      *
      * `writeOne` filters on `identityScope === scope`, which is right for a frame that is
      * *per-scope*. The semantic researcher-profile frame is a **union** of both scopes with
      * `identityScope` as a column, so writing it under the literal label `all` matched nothing and
      * produced an empty table while the run reported 40 profiles (review round S14-3, N-1: the
      * table silently lost every row, in this run and in `s12-local-005`).
      *
      * The frame is written as it stands and the scope column is kept, so a consumer can still
      * separate the two populations without a second table.
      */
    def writeUnscoped(
        scope: String,
        table: String,
        frame: Option[DataFrame],
        orderBy: Vector[String]
    ): Unit =
      writeFrame(scope, table, frame, orderBy, filterByScope = false)

    def writeFrame(
        scope: String,
        table: String,
        frame: Option[DataFrame],
        orderBy: Vector[String],
        filterByScope: Boolean
    ): Unit =
      frame match {
        case Some(data) =>
          val path = config.tablePath(scope, table)
          val bounded =
            if (filterByScope && data.columns.contains("identityScope"))
              data.filter(col("identityScope") === lit(scope))
            else data
          val rows = bounded.count()
          // A frame that offers rows but yields none after the scope filter means the filter's
          // label does not match the frame's own scope values, and the whole table would be
          // written empty with nothing downstream noticing. Fail loudly rather than ship an empty
          // deliverable. An input that is genuinely empty stays legitimate: `offeredRows == 0`
          // takes the early exit below.
          if (rows == 0L && filterByScope && data.columns.contains("identityScope")) {
            val offeredRows = data.count()
            if (offeredRows > 0L) {
              // This is an error path, so the extra action is affordable and the observed values
              // are worth far more than the expected one: they say which label the writer should
              // have used.
              val observed = data
                .select("identityScope")
                .distinct()
                .collect()
                .toVector
                .map(_.getString(0))
                .sorted
                .mkString(", ")
              throw new IllegalStateException(
                "export table '" + table + "-" + scope + "' would be written empty: the frame " +
                  "offers " + offeredRows.toString + " row(s) but none carry identityScope='" +
                  scope + "'. Observed scope values: [" + observed + "]. Writing it here would " +
                  "silently discard every row; use `writeUnscoped` when the frame already spans " +
                  "both scopes"
              )
            }
          }
          ParquetSink.write(bounded, path, config.partitionCount, orderBy)
          // The file count is measured from the directory, not assumed from the requested partition
          // count. A sink that wrote a different number than asked would otherwise produce a
          // manifest that misdescribes its own output, which is the one failure this layer exists
          // to prevent.
          val files = ParquetSink.countDataFiles(path)
          written += LoadManifest.ExportedTable(table + "-" + scope, path, rows, files)
          ()
        case None =>
          absent += table + "-" + scope
          ()
      }

    // ---- Nodes and edges ------------------------------------------------------------------
    inputs.tables.foreach { tables =>
      // `researcher-nodes` is written from its canonical frame, so the Parquet schema is exactly
      // `CanonicalSchemas.Researcher`. The derived `displayName` column is therefore exported with
      // it, appended after `windowStartYear`/`windowEndYear`; every pre-existing column keeps its
      // position. It is nullable: `null` means the node's mentions carried no usable name and a
      // consumer must render an omission, not a placeholder.
      writeOne("all", "researcher-nodes", Some(tables.researcherNodes), Vector("identityId"))
      // `works` is exported. It was declared absent while `CanonicalSchemas.Work` projected
      // `sourceRecordId` twice (`COLUMN_ALREADY_EXISTS`); the schema now projects it once, keeping
      // the work's own top-level identifier and dropping the provenance copy. The uniqueness guard
      // is in `CanonicalTablesBuilderSpec` ("no canonical schema declares a duplicate field name"),
      // asserted over every canonical schema so the defect cannot return elsewhere.
      writeOne("all", "works", Some(tables.works), Vector("workId"))
      writeOne("all", "venues", Some(tables.venues), Vector("venueId"))
      writeOne("all", "authored-edges", Some(tables.authoredEdges), Vector("edgeId"))
    }
    if (inputs.tables.isEmpty) {
      absent += "researcher-nodes-all"
      absent += "works-all"
      absent += "venues-all"
      absent += "authored-edges-all"
    }

    inputs.graph.foreach(graph =>
      writeOne("all", "coauthored-with", Some(graph.edges), Vector("pairKey"))
    )
    if (inputs.graph.isEmpty) absent += "coauthored-with-all"

    // ---- Per-scope computed tables -------------------------------------------------------
    inputs.metrics.foreach { metrics =>
      // `ResearcherMetrics` is one table carrying both scopes as column pairs, not one table per
      // scope, so it is written once and the scope is carried by the column names.
      writeOne("all", "researcher-metrics", Some(metrics.rows), Vector("researcherId"))
    }
    inputs.components.foreach { components =>
      components.scopes.foreach { scope =>
        writeOne(scope.scope, "components", Some(scope.membership), Vector("researcherId"))
      }
    }
    inputs.communities.foreach { communities =>
      communities.scopes.foreach { scope =>
        writeOne(
          scope.scope,
          "community-membership",
          Some(scope.membership),
          Vector("researcherId")
        )
      }
    }
    inputs.bridges.foreach { bridges =>
      bridges.scopes.foreach { scope =>
        writeOne(scope.scope, "bridge-scores", Some(scope.bridge), Vector("researcherId"))
        writeOne(
          scope.scope,
          "bridge-participation",
          Some(scope.participation),
          Vector("communityId")
        )
      }
    }
    inputs.cores.foreach { cores =>
      cores.scopes.foreach { scope =>
        writeOne(scope.scope, "k-core-nodes", Some(scope.nodeShells), Vector("researcherId"))
      }
    }
    inputs.semantics.foreach { semantics =>
      // One table carrying both scopes as rows; `identityScope` stays a column. Written unscoped
      // because the frame's own scope values are `resolved-only`/`including-provisional`, never
      // `all` - see the `writeUnscoped` scaladoc.
      writeUnscoped(
        "all",
        "semantic-researcher-profile",
        Some(semantics.researcherProfiles),
        Vector("researcherId")
      )
      writeOne("all", "semantic-work-summary", Some(semantics.workSummaries), Vector("workId"))
    }

    // ---- Manifests ------------------------------------------------------------------------
    val exported = written.toVector
    val fileCounts = exported.map(table => table.name -> table.partitionCount).toMap

    val manifests = Map(
      "neptune" -> LoadManifest.neptune(session, exported, "researcherId", "identityStatus"),
      "dynamodb" -> LoadManifest.dynamodb(
        session,
        exported,
        exported.map(table => table.name -> (("pk", Option.empty[String]))).toMap
      ),
      "s3-vectors" -> LoadManifest.s3Vectors(session, exported, Map.empty),
      "s3" -> LoadManifest.s3(session, exported, fileCounts)
    )

    // Write the manifests to disk under `<exportRoot>/manifests/<target>/`.
    //
    // A manifest that exists only as an in-memory DataFrame is not a deliverable: it dies with the
    // JVM, so a downstream loader has nothing to read and S13's artifact-level checks have nothing
    // to inspect. This was found by S12 — the run wrote 65 Parquet files and **zero** manifests —
    // and it is fixed here rather than worked around in the report.
    //
    // Each manifest is written as a single-partition CSV with a header, because that is what a
    // loader (and an adversarial file check) can read without a Parquet reader, and because the
    // manifest is per-table metadata whose row count is the number of tables, not of records.
    //
    // The path recorded is the **directory**. Spark names its part file unpredictably, and a
    // guessed filename would be a path that does not exist; the directory is stable and a reader
    // globs `part-*.csv` inside it.
    val manifestPaths = manifests.toVector.sortBy(_._1).map { case (target, frame) =>
      val path = config.exportRoot + "/manifests/" + target
      frame
        .coalesce(1)
        .write
        .mode("overwrite")
        .option("header", "true")
        .csv(path)
      target -> path
    }

    ExportResult(config, exported, absent.toVector, manifests, manifestPaths)
  }
}
