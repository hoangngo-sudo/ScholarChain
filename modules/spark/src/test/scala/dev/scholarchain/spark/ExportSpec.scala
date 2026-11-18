package dev.scholarchain.spark

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

import dev.scholarchain.spark.export.BoundedEvidence
import dev.scholarchain.spark.export.ExportInvariants
import dev.scholarchain.spark.export.GraphExporter
import dev.scholarchain.spark.export.LoadManifest
import dev.scholarchain.spark.support.SparkSuite

/** Behavioural specification of the export, the load manifests and the two C2 obligations.
  *
  * The export's own failure mode is a manifest that misdescribes what was written, so most of these
  * tests are about the manifest. The two obligations this order carries (bounded evidence top-k and
  * the giant-team cap) are tested directly on their utility, because they are the parts a later
  * table could accidentally reintroduce a defect into.
  */
class ExportSpec extends SparkSuite {

  override def munitTimeout: scala.concurrent.duration.Duration =
    scala.concurrent.duration.Duration(300, scala.concurrent.duration.SECONDS)

  private def config(
      root: String = "/tmp/scholarchain-export-test"
  ): GraphExporter.ExportConfig =
    GraphExporter.ExportConfig(
      window = CoauthorshipFixture.CommunityWindow,
      runId = "export-spec",
      exportRoot = root,
      partitionCount = 2
    )

  // -------------------------------------------------------------------------
  // Configuration is validated before any write.
  // -------------------------------------------------------------------------

  test("a blank run id is rejected") {
    val invalid = config().copy(runId = "  ")
    assert(!invalid.isValid)
    intercept[IllegalArgumentException] { invalid.requireValid() }
  }

  test("the export config carries no evidence or giant-team bound") {
    // Review round S14 (B-1, B-2): both bounds operate on the pair observations, which are built
    // in `CoauthorshipGraphBuilder` before any exporter code runs. Carrying them here made them
    // read as applied while nothing on the export path could apply them. This test pins the
    // absence so they cannot quietly return: their enforcement tests live in
    // `CoauthorshipGraphBuilderSpec`.
    val fields = classOf[GraphExporter.ExportConfig].getDeclaredFields.map(_.getName).toSet
    assert(
      !fields.contains("evidenceTopK") && !fields.contains("giantTeamCap"),
      "ExportConfig must not carry evidenceTopK or giantTeamCap; found " + fields.toString
    )
  }

  test("a non-positive partition count is rejected") {
    val invalid = config().copy(partitionCount = 0)
    assert(!invalid.isValid)
  }

  test("the published rules state the bound and the giant-team suppression") {
    assert(BoundedEvidence.BoundRule.contains("at most k items"))
    assert(BoundedEvidence.BoundRule.contains("evidenceTruncated"))
    assert(BoundedEvidence.GiantTeamRule.contains("counted, never silent"))
    assert(BoundedEvidence.GiantTeamRule.contains("still exported"))
  }

  // -------------------------------------------------------------------------
  // C2 obligation 1 — bounded evidence top-k.
  //
  // A group with 10 items and k = 3 must yield 3 rows, report a true total of 10 and be marked
  // truncated; a group with 2 items must yield both and be marked complete.
  // -------------------------------------------------------------------------

  private def evidenceFixture() = {
    val rows = (1 to 10).map(i => ("pair-a", "work-" + ("%02d".format(i)), i)) ++
      (1 to 2).map(i => ("pair-b", "work-" + ("%02d".format(i)), i))
    session
      .createDataFrame(rows)
      .toDF("pairKey", "workId", "rankKey")
  }

  test("top-k keeps exactly k items per group and never more") {
    val frame = evidenceFixture()
    val bounded = BoundedEvidence.topK(frame, "pairKey", Vector("rankKey"), 3)

    val perGroup = bounded
      .groupBy(col("pairKey"))
      .agg(org.apache.spark.sql.functions.count(lit(1L)).as("kept"))
      .take(16)
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap

    assertEquals(perGroup("pair-a"), 3L, "a 10-item group must be cut to 3")
    assertEquals(perGroup("pair-b"), 2L, "a 2-item group must keep both")
  }

  test("top-k keeps the first k by the stated ordering, not an arbitrary k") {
    val frame = evidenceFixture()
    val bounded = BoundedEvidence.topK(frame, "pairKey", Vector("rankKey"), 3)
    val kept = bounded
      .filter(col("pairKey") === lit("pair-a"))
      .select(col("workId"))
      .take(16)
      .map(_.getString(0))
      .sorted
    assertEquals(kept.toVector, Vector("work-01", "work-02", "work-03"))
  }

  test("the true total is reported beside the prefix and truncation is flagged") {
    // The whole point of bounded top-k is that the *total* survives even when the list does not.
    val frame = evidenceFixture()
    val totals = BoundedEvidence
      .groupTotals(frame, "pairKey", 3)
      .take(16)
      .map(r => (r.getString(0), (r.getLong(1), r.getBoolean(2))))
      .toMap

    assertEquals(totals("pair-a"), (10L, true), "pair-a has 10 items and is truncated at 3")
    assertEquals(totals("pair-b"), (2L, false), "pair-b has 2 items and is complete")
  }

  test("top-k rejects a non-positive k and an empty ordering") {
    val frame = evidenceFixture()
    intercept[IllegalArgumentException] {
      BoundedEvidence.topK(frame, "pairKey", Vector("rankKey"), 0)
    }
    intercept[IllegalArgumentException] {
      BoundedEvidence.topK(frame, "pairKey", Vector.empty, 3)
    }
    intercept[IllegalArgumentException] {
      BoundedEvidence.topK(frame, "pairKey", Vector("no-such-column"), 3)
    }
  }

  // -------------------------------------------------------------------------
  // C2 obligation 2 — the giant-team cap, with a counter.
  //
  // A work with 6 authors and a cap of 5 must be suppressed and counted; the 15 pairs it would
  // have contributed must be reported so the suppression's size is visible.
  // -------------------------------------------------------------------------

  private def teamFixture() = {
    val rows = Vector(
      ("small", 3L),
      ("medium", 5L),
      ("giant", 6L),
      ("huge", 100L)
    )
    session.createDataFrame(rows).toDF("workId", "authorCount")
  }

  test("the giant-team cap classifies works at or below the cap as eligible") {
    val classified = teamFixture()
      .withColumn("teamClass", BoundedEvidence.teamClass("authorCount", 5))
      .take(16)
      .map(r => (r.getString(0), r.getString(2)))
      .toMap

    assertEquals(classified("small"), "pairwise-eligible")
    assertEquals(classified("medium"), "pairwise-eligible", "a work at exactly the cap is eligible")
    assertEquals(classified("giant"), "giant-suppressed")
    assertEquals(classified("huge"), "giant-suppressed")
  }

  test("the suppression is counted, and the pair count it avoided is reported") {
    // (6*5)/2 = 15 for `giant`, (100*99)/2 = 4950 for `huge`  ->  4965 pairs avoided, 2 works.
    val (giantWorks, suppressedPairs, eligibleWorks) =
      BoundedEvidence.suppressionCounters(teamFixture(), "authorCount", 5)

    assertEquals(giantWorks, 2L, "two works exceed the cap")
    assertEquals(
      suppressedPairs,
      4965L,
      "the pairs the cap avoided must be reported, not just counted"
    )
    assertEquals(eligibleWorks, 2L, "two works were expanded normally")
  }

  test("the candidate-pair formula is the quadratic expansion, checked by hand") {
    // a(a-1)/2 for a = 4 is 6. Asserted on a tiny frame so the arithmetic is checkable.
    val frame = session.createDataFrame(Vector(("w", 4L))).toDF("workId", "authorCount")
    val pairs = frame
      .select(BoundedEvidence.candidatePairs("authorCount").as("pairs"))
      .take(1)
      .head
      .getLong(0)
    assertEquals(pairs, 6L)
  }

  // -------------------------------------------------------------------------
  // The manifests.
  // -------------------------------------------------------------------------

  test("every manifest row states not-loaded, because no agent may load to AWS") {
    val tables = Vector(
      LoadManifest.ExportedTable("researcher-nodes-all", "/tmp/x/researcher-nodes", 10L, 2),
      LoadManifest.ExportedTable("works-all", "/tmp/x/works", 4L, 2)
    )
    val frames = Vector(
      LoadManifest.neptune(session, tables, "researcherId", "identityStatus"),
      LoadManifest.dynamodb(session, tables, tables.map(t => t.name -> (("pk", None))).toMap),
      LoadManifest.s3Vectors(session, tables, Map.empty),
      LoadManifest.s3(session, tables, tables.map(t => t.name -> t.partitionCount).toMap)
    )
    frames.foreach { frame =>
      val states = frame
        .select(col("loadState"))
        .take(16)
        .map(_.getString(0))
        .toSet
      assertEquals(states, Set(LoadManifest.NotLoaded), "every manifest must say not-loaded")
    }
  }

  test("a dynamodb manifest without a key definition is rejected rather than guessed") {
    val tables = Vector(LoadManifest.ExportedTable("orphan-table", "/tmp/x/o", 1L, 1))
    intercept[IllegalArgumentException] {
      LoadManifest.dynamodb(session, tables, Map.empty)
    }
  }

  test("the s3-vectors manifest distinguishes no-index from an index of unknown dimension") {
    val tables = Vector(
      LoadManifest.ExportedTable("with-vectors", "/tmp/x/v", 3L, 1),
      LoadManifest.ExportedTable("without-vectors", "/tmp/x/n", 3L, 1)
    )
    val rows = LoadManifest
      .s3Vectors(session, tables, Map("with-vectors" -> (("embedding", 768))))
      .take(8)
      .map(r => r.getString(0) -> (r.getBoolean(5), r.getInt(4)))
      .toMap
    assertEquals(rows("with-vectors"), (true, 768))
    assertEquals(rows("without-vectors"), (false, 0))
  }

  test("the manifest targets are the four the assignment names") {
    assertEquals(LoadManifest.Targets, Vector("neptune", "dynamodb", "s3-vectors", "s3"))
  }

  // -------------------------------------------------------------------------
  // Export invariants, on a hand-built result.
  // -------------------------------------------------------------------------

  private def resultWith(
      tables: Vector[LoadManifest.ExportedTable],
      absent: Vector[String] = Vector.empty,
      root: String = "/tmp/x",
      loadState: String = LoadManifest.NotLoaded
  ): GraphExporter.ExportResult = {
    val cfg = config(root = root)
    // Manifests are built with a substituted load state so the "claims a load" check can be shown
    // to fire; the production builder always writes NotLoaded.
    def withState(frame: org.apache.spark.sql.DataFrame) =
      frame.withColumn("loadState", lit(loadState))
    val manifests = Map(
      "neptune" -> withState(
        LoadManifest.neptune(session, tables, "researcherId", "identityStatus")
      ),
      "dynamodb" -> withState(
        LoadManifest.dynamodb(session, tables, tables.map(t => t.name -> (("pk", None))).toMap)
      ),
      "s3-vectors" -> withState(LoadManifest.s3Vectors(session, tables, Map.empty)),
      "s3" -> withState(LoadManifest.s3(session, tables, tables.map(t => t.name -> 1).toMap))
    )
    GraphExporter.ExportResult(cfg, tables, absent, manifests, Vector.empty)
  }

  private val noInputs = GraphExporter.ExportInputs(
    tables = None,
    graph = None,
    metrics = None,
    components = None,
    communities = None,
    bridges = None,
    cores = None,
    semantics = None
  )

  test("a consistent export result passes every check") {
    // The row-count check reads the filesystem, so this fixture writes real part files under the
    // export root (the path check requires that too). A table that claims rows with no file behind
    // it is exactly the defect the check exists to catch, and a fixture of invented paths would
    // make the check unpassable rather than make it pass.
    val rootPath = java.nio.file.Files.createTempDirectory("export-spec-consistent")
    val exportRoot = rootPath.toString
    def table(dir: String, name: String, rows: Long): LoadManifest.ExportedTable = {
      val path = rootPath.resolve(dir)
      java.nio.file.Files.createDirectories(path)
      val part = path.resolve("part-00000-" + dir + ".parquet")
      val payload = if (rows > 0L) "PAR1payloadPAR1" else ""
      java.nio.file.Files.write(part, payload.getBytes("UTF-8"))
      LoadManifest.ExportedTable(name, path.toString, rows, 2)
    }
    val tables = Vector(
      table("researcher-nodes", "researcher-nodes-all", 10L),
      table("works", "works-all", 4L)
    )
    val report = ExportInvariants.check(resultWith(tables, root = exportRoot), noInputs)
    assert(report.ok, report.render)
    assertEquals(report.violations.map(_.name), ExportInvariants.CheckNames)
  }

  test("a manifest that claims rows with no part file behind it fails the disk check") {
    // The negative case: the same fixture with the data file removed must be caught. Without this,
    // the check above would also pass if the check were a no-op.
    val rootPath = java.nio.file.Files.createTempDirectory("export-spec-empty")
    val path = rootPath.resolve("ghost")
    java.nio.file.Files.createDirectories(path)
    val tables = Vector(
      LoadManifest.ExportedTable("ghost-all", path.toString, 99L, 2)
    )
    val report = ExportInvariants.check(
      resultWith(tables, root = rootPath.toString),
      noInputs
    )
    assert(!report.ok, "a claimed row count with no data file must be a violation")
    assert(
      report.violation("export-row-count-presence-matches-files").exists(_ > 0L),
      "export-row-count-presence-matches-files must be non-zero, got " +
        report.violation("export-row-count-presence-matches-files").toString
    )
  }

  test("a manifest that claims a load is detected") {
    val tables = Vector(LoadManifest.ExportedTable("works-all", "/tmp/x/works", 4L, 2))
    val report = ExportInvariants.check(resultWith(tables, loadState = "loaded"), noInputs)
    assert(
      report.violation("export-manifest-load-state-is-not-loaded").exists(_ > 0L),
      "a claimed load must be detected"
    )
  }

  test("a table written outside the export root is detected") {
    val tables = Vector(LoadManifest.ExportedTable("works-all", "/somewhere/else/works", 4L, 2))
    val report = ExportInvariants.check(resultWith(tables), noInputs)
    assert(
      report.violation("export-manifest-paths-are-under-the-export-root").exists(_ > 0L),
      "a path outside the export root must be detected"
    )
  }

  test("a written table missing from the manifest is detected") {
    val tables = Vector(
      LoadManifest.ExportedTable("a", "/tmp/x/a", 1L, 1),
      LoadManifest.ExportedTable("b", "/tmp/x/b", 1L, 1)
    )
    val result = resultWith(tables)
    // Drop one table from the s3 manifest only, leaving the written list intact.
    val trimmed = result.copy(
      manifests = result.manifests.updated(
        "s3",
        result.manifests("s3").filter(col("tableName") === lit("a"))
      )
    )
    val report = ExportInvariants.check(trimmed, noInputs)
    assert(
      report.violation("export-manifest-names-every-written-table").exists(_ > 0L),
      "a written table absent from the manifest must be detected"
    )
  }

  // -------------------------------------------------------------------------
  // End to end: the export writes real Parquet files from the fixture.
  //
  // This is the only test that exercises `ParquetSink`, and the only one that can show the
  // manifest's row counts match files on disk rather than a frame the test still holds.
  // -------------------------------------------------------------------------

  test("the export writes parquet files and a manifest that describes them") {
    import dev.scholarchain.spark.community.LabelPropagationBuilder
    import dev.scholarchain.spark.graph.CanonicalInputs
    import dev.scholarchain.spark.graph.CanonicalTablesBuilder
    import dev.scholarchain.spark.graph.CoauthorshipConfig
    import dev.scholarchain.spark.graph.CoauthorshipGraphBuilder

    val suffix = java.util.UUID.randomUUID().toString.take(8)
    val root = "target/phase-06-spark/s11-export-spec-" + suffix
    new java.io.File(root).mkdirs()

    val roots = CoauthorshipFixture.createCommunities("s11-export")
    val tables = CanonicalTablesBuilder.build(
      session,
      CanonicalInputs.fromExport(session, roots.phase4Export, roots.phase5Run),
      CoauthorshipFixture.CommunityWindow
    )
    val graph = CoauthorshipGraphBuilder.build(
      session,
      tables,
      CoauthorshipConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = CoauthorshipFixture.CommunityPartitionCount,
        evidenceWorkIdLimit = 4
      )
    )
    val communities =
      LabelPropagationBuilder.build(session, tables, graph, CoauthorshipFixture.CommunityJobConfig)

    val exportConfig = config(root = root)
    val result = GraphExporter.export(
      session,
      GraphExporter.ExportInputs(
        tables = Some(tables),
        graph = Some(graph),
        metrics = None,
        components = None,
        communities = Some(communities),
        bridges = None,
        cores = None,
        semantics = None
      ),
      exportConfig
    )

    // Files exist on disk for every table the export claims to have written.
    result.writtenTables.foreach { table =>
      val dir = new java.io.File(table.path)
      assert(dir.isDirectory, "table " + table.name + " must have a directory at " + table.path)
      val parts = dir
        .listFiles()
        .toVector
        .filter(f => dev.scholarchain.spark.io.ParquetSink.isDataFile(f.getName))
      assert(parts.nonEmpty, "table " + table.name + " must contain at least one parquet part file")
      assert(
        parts.length == table.partitionCount,
        "table " + table.name + " must have " + table.partitionCount.toString + " part files, got " +
          parts.length.toString
      )
    }

    // The row count in the manifest is the row count of the file that was written, read back.
    //
    // The read globs `*.parquet` rather than the directory: the additive NDJSON sibling
    // (`NdjsonSink`) lives beside the Parquet part, and a directory-level Parquet read would try to
    // parse it as Parquet. The Parquet part files themselves are unchanged.
    result.writtenTables.foreach { table =>
      val readBack = session.read.parquet(table.path + "/*.parquet").count()
      assertEquals(
        readBack,
        table.rowCount,
        "table " + table.name + ": the manifest count must equal the file's count"
      )
    }

    // Every exported relation also carries the row-level NDJSON sibling, one per Parquet part,
    // written by the same shared sink. Parquet stays authoritative; the sibling is additive.
    result.writtenTables.foreach { table =>
      val siblings = new java.io.File(table.path)
        .listFiles()
        .toVector
        .filter(f => f.isFile && f.getName.endsWith(dev.scholarchain.spark.io.NdjsonSink.Extension))
      assert(
        siblings.length == table.partitionCount,
        "table " + table.name + " must carry " + table.partitionCount.toString +
          " NDJSON sibling(s), got " + siblings.length.toString
      )
    }

    val report = ExportInvariants.check(
      result,
      GraphExporter.ExportInputs(
        tables = Some(tables),
        graph = Some(graph),
        metrics = None,
        components = None,
        communities = Some(communities),
        bridges = None,
        cores = None,
        semantics = None
      )
    )
    assert(report.ok, report.render)
  }

  // -------------------------------------------------------------------------
  // Review round S14-3 (N-1): a scope-filtered table must never be written empty.
  //
  // `semantic-researcher-profile` carries `identityScope` values `resolved-only` and
  // `including-provisional` but was written under the label `all`, so the exporter's
  // `identityScope === scope` filter matched nothing and the table was written with zero
  // rows while the run reported 40 profiles. Every check downstream accepted it: the
  // manifest row count is allowed to be 0. These tests pin both halves - the export is
  // refused, and the legitimately empty input still passes.
  // -------------------------------------------------------------------------

  /** A two-row profile frame in the two real scopes - never in `all`. */
  private def profileFrame(): org.apache.spark.sql.DataFrame =
    session
      .createDataFrame(
        Seq(
          ("r1", "resolved-only"),
          ("r2", "including-provisional")
        )
      )
      .toDF("researcherId", "identityScope")

  private def semanticsWith(
      profiles: org.apache.spark.sql.DataFrame,
      summaries: org.apache.spark.sql.DataFrame
  ): dev.scholarchain.spark.semantic.SemanticBuilder.SemanticResult =
    dev.scholarchain.spark.semantic.SemanticBuilder.SemanticResult(
      config = dev.scholarchain.spark.semantic.SemanticConfig(
        window = CoauthorshipFixture.CommunityWindow,
        partitionCount = 1,
        coverage = dev.scholarchain.spark.metrics.IdentityCoverage.PhaseFiveWidened
      ),
      researcherProfiles = profiles,
      workSummaries = summaries,
      communitySummaries = session.emptyDataFrame,
      coverage = session.emptyDataFrame
    )

  private def emptyInputs(
      semantics: Option[dev.scholarchain.spark.semantic.SemanticBuilder.SemanticResult]
  ): GraphExporter.ExportInputs =
    GraphExporter.ExportInputs(
      tables = None,
      graph = None,
      metrics = None,
      components = None,
      communities = None,
      bridges = None,
      cores = None,
      semantics = semantics
    )

  test("the semantic researcher profile is exported with its rows, not written empty") {
    // N-1: the profile frame carries both scopes as rows, so writing it under the label `all` with
    // the per-scope filter discarded all 40 rows. This asserts the repair at the artifact level.
    val root = "target/phase-06-spark/s11-profile-rows-spec-" +
      java.util.UUID.randomUUID().toString.take(8)
    new java.io.File(root).mkdirs()
    val summaries = session.createDataFrame(Seq(("w1", 1))).toDF("workId", "position")
    val result = GraphExporter.export(
      session,
      emptyInputs(Some(semanticsWith(profileFrame(), summaries))),
      config(root = root)
    )
    val profileTables = result.writtenTables.filter(_.name == "semantic-researcher-profile-all")
    assertEquals(profileTables.size, 1, "the profile table must be written")
    assertEquals(
      profileTables.head.rowCount,
      2L,
      "both scope rows must survive the export; a zero here is the N-1 defect"
    )
    assert(
      !result.absentTables.contains("semantic-researcher-profile-all"),
      "the profile table must not be declared absent"
    )
  }

  test("a table whose scope label matches no row is refused rather than written empty") {
    // The guard: a frame that offers rows but yields none after the scope filter means the label
    // and the data disagree, and the table would be written empty with nothing downstream noticing.
    val root = "target/phase-06-spark/s11-empty-scope-spec-" +
      java.util.UUID.randomUUID().toString.take(8)
    new java.io.File(root).mkdirs()
    val summaries = session
      .createDataFrame(Seq(("w1", "including-provisional")))
      .toDF("workId", "identityScope")
    val error = intercept[IllegalStateException] {
      GraphExporter.export(
        session,
        emptyInputs(Some(semanticsWith(profileFrame(), summaries))),
        config(root = root)
      )
    }
    assert(
      error.getMessage.contains("would be written empty"),
      "the exporter must refuse an empty scope-filtered table, got: " + error.getMessage
    )
    assert(
      error.getMessage.contains("including-provisional"),
      "the message must name the scope values it found, got: " + error.getMessage
    )
  }

  test("an absent input is declared, not silently omitted") {
    val root = "target/phase-06-spark/s11-absent-spec-" +
      java.util.UUID.randomUUID().toString.take(8)
    new java.io.File(root).mkdirs()
    val result = GraphExporter.export(
      session,
      GraphExporter.ExportInputs(
        tables = None,
        graph = None,
        metrics = None,
        components = None,
        communities = None,
        bridges = None,
        cores = None,
        semantics = None
      ),
      config(root = root)
    )
    assert(
      result.absentTables.contains("researcher-nodes-all"),
      "a missing table must be declared absent: " + result.absentTables.mkString(",")
    )
    assert(result.writtenTables.isEmpty, "nothing was offered, so nothing may be claimed written")
  }

  // -------------------------------------------------------------------------
  // Review round S14 (MJ-2): every check carries a class, and the classes agree
  // with the code. A check added without a label used to be invisible, which is
  // how a self-comparison could be reported as an independent measurement.
  // -------------------------------------------------------------------------

  test("export: every check carries exactly one class label") {
    assert(
      ExportInvariants.classesAreComplete,
      "ExportInvariants.CheckClasses must label every entry of CheckNames exactly once with " +
        "'independent', 'a' or 'b'; got " + ExportInvariants.CheckClasses.toString
    )
  }

}
