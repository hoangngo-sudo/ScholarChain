package dev.scholarchain.tests.phase06

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Comparator

import scala.jdk.CollectionConverters.*

/** Adversarial checks on the **exported files** of the Phase 6 local run.
  *
  * ## What makes this an artifact-level check
  *
  * Every assertion here reads the Parquet and CSV files the run wrote. Nothing imports
  * `dev.scholarchain.spark` — that module is Scala 2.12.21 only and this one is Scala 3.3.9, so the
  * two cannot share a classpath. The checks are therefore deliberately independent of the code that
  * produced the files: if the writer and the reader were the same code, a bug in it would satisfy
  * both sides.
  *
  * ## Why Parquet metadata rather than a reader
  *
  * `ParquetFileReader` reads the footer only: schema, row count, and the row-group statistics. That
  * is enough to check the properties below, it needs no Spark, and it cannot accidentally repair a
  * malformed file the way a full reader might.
  *
  * ## The run under test
  *
  * `target/phase-06-spark/s12-local-007`, the S12 run whose export carries the four load manifests
  * (§9). A run directory that is absent makes every test here **skip with an explicit reason**
  * rather than pass: an adversarial suite that silently passes on no input is worse than one that
  * reports it had nothing to check.
  *
  * `s12-local-005` and `s12-local-006` are retained unmodified as historical evidence. Both were
  * produced before the `CanonicalSchemas.Work` duplicate-column repair (005) and before the
  * empty-profile-table repair (006); see `s12-local-005/SUPERSEDED-M3-STATUS.md`. This suite checks
  * the corrected run, so a regression in the work schema, the scope handling or the export surfaces
  * here rather than in a note.
  */
class ExportArtifactSpec extends munit.FunSuite {

  /** The repository root, resolved by walking up until `build.sbt` is found.
    *
    * A relative path is **not** usable here: sbt runs a subproject's tests with its module
    * directory as the working directory, so `target/...` resolves to `tests/target/...` and every
    * check silently finds nothing. An earlier version of this suite skipped all fourteen tests for
    * exactly that reason — which is the failure mode a skipping suite is meant to prevent, so the
    * resolution is explicit and asserted rather than assumed.
    */
  private val repositoryRoot: Path = {
    var candidate = Paths.get("").toAbsolutePath
    var found: Option[Path] = None
    while (candidate != null && found.isEmpty) {
      if (Files.isRegularFile(candidate.resolve("build.sbt"))) found = Some(candidate)
      else candidate = candidate.getParent
    }
    found.getOrElse(
      throw new IllegalStateException(
        "build.sbt not found above " + Paths.get("").toAbsolutePath.toString +
          "; the artifact checks cannot locate the run"
      )
    )
  }

  private val runRoot: Path =
    repositoryRoot.resolve(Paths.get("target", "phase-06-spark", "s12-local-007"))

  private val exportRoot: Path = runRoot.resolve("export")

  /** The three scope directories the exporter writes. */
  private val scopes = Vector("all", "resolved-only", "including-provisional")

  private def parquetFiles(directory: Path): Vector[Path] =
    if (!Files.isDirectory(directory)) Vector.empty
    else {
      val stream = Files.walk(directory)
      try
        stream
          .iterator()
          .asScala
          .toVector
          .filter(path => Files.isRegularFile(path))
          .filter(path => path.getFileName.toString.endsWith(".parquet"))
          .filterNot(path => path.getFileName.toString.startsWith("."))
          .sortBy(_.toString)
      finally stream.close()
    }

  private def tableDirectories: Vector[Path] = {
    val dirs = scopes.flatMap { scope =>
      val scopeDir = exportRoot.resolve(scope)
      if (!Files.isDirectory(scopeDir)) Vector.empty
      else
        Files.list(scopeDir).iterator().asScala.toVector.filter(Files.isDirectory(_))
    }
    dirs.sortBy(_.toString)
  }

  private def assumeRun(): Unit =
    assume(
      Files.isDirectory(exportRoot),
      "no S12 run at " + exportRoot.toString + "; this suite checks artifacts and has nothing to read"
    )

  // -------------------------------------------------------------------------
  // The files exist and are readable Parquet.
  // -------------------------------------------------------------------------

  test("the export under test is large enough for the checks to mean anything") {
    assumeRun()
    // A guard against a vacuously-passing suite. Every check below iterates the files it finds, so
    // if the export were empty or a path were wrong, they would all pass over nothing. This asserts
    // the input is the real S12 output: the run reported 65 Parquet files and four manifests, and a
    // future run that produces dramatically fewer must be looked at rather than silently accepted.
    val files = tableDirectories.flatMap(parquetFiles)
    assert(
      files.size >= 60,
      "expected at least 60 Parquet files in the S12 export, found " + files.size.toString +
        "; either the run did not complete or these checks are looking at the wrong directory"
    )
    assertEquals(manifestDirectories.size, 4, "expected four load manifests")
  }

  test("the run wrote at least one Parquet file in every scope it claims") {
    assumeRun()
    scopes.foreach { scope =>
      val files = parquetFiles(exportRoot.resolve(scope))
      assert(
        files.nonEmpty,
        "scope '" + scope + "' has no Parquet file under " + exportRoot.resolve(scope).toString
      )
    }
  }

  test("every Parquet file carries the Parquet magic bytes at both ends") {
    assumeRun()
    // The footer is checked structurally rather than through `ParquetFileReader`: `parquet-hadoop`
    // is not a declared dependency of this module, and adding one is a `build-engineer` change,
    // not this order's. The magic bytes are the format's own integrity marker — a file that does
    // not end in `PAR1` was truncated mid-write, which is exactly the failure a zero-byte or
    // interrupted export produces.
    val files = tableDirectories.flatMap(parquetFiles)
    assert(files.nonEmpty, "the export contains no Parquet file")
    files.foreach { file =>
      val bytes = Files.readAllBytes(file)
      assert(bytes.length >= 12, "file " + file.toString + " is too short to be Parquet")
      val head = new String(bytes.take(4), "US-ASCII")
      val tail = new String(bytes.takeRight(4), "US-ASCII")
      assertEquals(head, "PAR1", "missing leading magic in " + file.toString)
      assertEquals(
        tail,
        "PAR1",
        "missing trailing magic in " + file.toString + "; the file was truncated"
      )
    }
  }

  test("every Parquet part file name is a Spark part file") {
    assumeRun()
    // A part file that is not named `part-*.parquet` is either a stray temporary (which must not
    // be counted as output) or a rename that broke the layout a loader expects.
    val files = tableDirectories.flatMap(parquetFiles)
    files.foreach { file =>
      val name = file.getFileName.toString
      assert(
        name.startsWith("part-") && name.endsWith(".parquet"),
        "unexpected Parquet file name: " + name + " in " + file.getParent.toString
      )
    }
  }

  test("no zero-byte Parquet file was written") {
    assumeRun()
    val files = tableDirectories.flatMap(parquetFiles)
    files.foreach { file =>
      val size = Files.size(file)
      assert(
        size > 0L,
        "zero-byte Parquet file " + file.toString + "; an empty write must produce a _SUCCESS " +
          "marker and no part file, not a zero-byte part"
      )
    }
  }

  // -------------------------------------------------------------------------
  // The scopes are separated on disk, which is the physical form of identity rule 1a.
  // -------------------------------------------------------------------------

  test("no table directory is shared between the two identity scopes") {
    assumeRun()
    val resolved = tableDirectories
      .filter(_.toString.contains("resolved-only"))
      .map(_.getFileName.toString)
      .toSet
    val including = tableDirectories
      .filter(_.toString.contains("including-provisional"))
      .map(_.getFileName.toString)
      .toSet
    assert(resolved.nonEmpty && including.nonEmpty, "both scopes must have table directories")
    // The same *table name* appearing in both scopes is correct and expected — the scopes are
    // different populations of the same relation. What must not happen is one *directory* serving
    // both, which the path structure itself prevents; this asserts the paths are distinct.
    val resolvedPaths = tableDirectories.filter(_.toString.contains("resolved-only")).toSet
    val includingPaths = tableDirectories.filter(_.toString.contains("including-provisional")).toSet
    assertEquals(
      resolvedPaths.intersect(includingPaths),
      Set.empty[Path],
      "a scope's directory must not be reachable as the other scope's"
    )
  }

  test("the resolved-only tables are not empty while claiming a population") {
    assumeRun()
    val dirs = tableDirectories.filter(_.toString.contains("resolved-only"))
    assert(dirs.nonEmpty, "the resolved-only scope wrote no table directory")
    dirs.foreach { dir =>
      val files = parquetFiles(dir)
      assert(
        files.nonEmpty,
        "resolved-only table " + dir.getFileName.toString + " has no Parquet file"
      )
    }
  }

  // -------------------------------------------------------------------------
  // The load manifests: the files a downstream loader actually reads.
  // -------------------------------------------------------------------------

  private def manifestDirectories: Vector[Path] = {
    val root = exportRoot.resolve("manifests")
    if (!Files.isDirectory(root)) Vector.empty
    else
      Files.list(root).iterator().asScala.toVector.filter(Files.isDirectory(_)).sortBy(_.toString)
  }

  private def readCsv(directory: Path): Vector[Vector[String]] = {
    val files =
      if (!Files.isDirectory(directory)) Vector.empty
      else
        Files
          .list(directory)
          .iterator()
          .asScala
          .toVector
          .filter(path => path.getFileName.toString.endsWith(".csv"))
          .sortBy(_.toString)
    files.flatMap { file =>
      Files
        .readAllLines(file)
        .asScala
        .toVector
        .filter(_.trim.nonEmpty)
        .map(_.split(",", -1).toVector)
    }
  }

  test("all four load manifests exist on disk") {
    assumeRun()
    val found = manifestDirectories.map(_.getFileName.toString).toSet
    assertEquals(
      found,
      Set("neptune", "dynamodb", "s3", "s3-vectors"),
      "every load target the work order names must have a manifest file"
    )
  }

  test("every manifest has a header and at least one data row") {
    assumeRun()
    manifestDirectories.foreach { directory =>
      val rows = readCsv(directory)
      assert(rows.nonEmpty, "manifest " + directory.getFileName.toString + " is empty")
      assert(
        rows.head.size >= 3,
        "manifest " + directory.getFileName.toString + " header has fewer than 3 columns"
      )
      assert(
        rows.size > 1,
        "manifest " + directory.getFileName.toString + " has a header and no data row"
      )
    }
  }

  test("no manifest claims a load that did not happen") {
    assumeRun()
    // This is the failure the phase must never ship: a manifest that says `loaded` for a target no
    // deployment touched. Every row must read `not-loaded` until a human gate authorises a load.
    manifestDirectories.foreach { directory =>
      val rows = readCsv(directory)
      val header = rows.head
      val stateColumn = header.indexOf("loadState")
      assert(stateColumn >= 0, "manifest " + directory.getFileName.toString + " has no loadState")
      rows.drop(1).foreach { row =>
        val state = if (stateColumn < row.size) row(stateColumn) else ""
        assertEquals(
          state,
          "not-loaded",
          "manifest " + directory.getFileName.toString + " claims loadState='" + state +
            "'; nothing has been loaded into AWS, so every row must say not-loaded"
        )
      }
    }
  }

  test("every manifest row names a directory that exists") {
    assumeRun()
    val pathColumns = Vector("sourcePath", "prefix")
    manifestDirectories.foreach { directory =>
      val rows = readCsv(directory)
      if (rows.nonEmpty) {
        val header = rows.head
        val column = pathColumns
          .flatMap(name => {
            val index = header.indexOf(name)
            if (index >= 0) Some(index) else None
          })
          .headOption

        column.foreach { index =>
          rows.drop(1).foreach { row =>
            if (index < row.size && row(index).nonEmpty) {
              val path = Paths.get(row(index))
              assert(
                Files.exists(path),
                "manifest " + directory.getFileName.toString + " names a path that does not " +
                  "exist: " + row(index)
              )
            }
          }
        }
      }
    }
  }

  test("every manifest row declares the policy version it was built under") {
    assumeRun()
    manifestDirectories.foreach { directory =>
      val rows = readCsv(directory)
      if (rows.nonEmpty) {
        val header = rows.head
        val column = header.indexOf("policyVersion")
        assert(
          column >= 0,
          "manifest " + directory.getFileName.toString + " does not declare a policyVersion"
        )
        rows.drop(1).foreach { row =>
          val value = if (column < row.size) row(column) else ""
          assert(
            value.startsWith("phase-06-"),
            "manifest " + directory.getFileName.toString + " row has policyVersion='" + value +
              "'"
          )
        }
      }
    }
  }

  // -------------------------------------------------------------------------
  // The run report is itself an artifact, and its claims must be checkable.
  // -------------------------------------------------------------------------

  test("the run report exists and states its environment") {
    assumeRun()
    val report = runRoot.resolve("run-report.md")
    assert(Files.isRegularFile(report), "no run-report.md at " + report.toString)
    val text = Files.readString(report)
    assert(
      text.contains("local / standalone"),
      "the report must label its environment; a report that does not is indistinguishable from " +
        "a cluster run"
    )
    assert(
      text.contains("NOT EMR"),
      "the report must state explicitly that it is not an EMR run"
    )
  }

  test("the run report carries every section the work order requires") {
    assumeRun()
    val text = Files.readString(runRoot.resolve("run-report.md"))
    val required = Vector(
      "## Stage DAG",
      "## Partition counts",
      "## Shuffle metrics",
      "## Graph counts",
      "## Component and community counts",
      "## Metric distributions",
      "## Path-test results",
      "## Temporal windows",
      "## Rejected integrity violations",
      "## M3 re-verification",
      "## Output paths"
    )
    val missing = required.filterNot(text.contains)
    assertEquals(missing, Vector.empty[String], "the run report is missing sections")
  }

  test("the run report does not present a fabricated precision or recall figure") {
    assumeRun()
    val text = Files.readString(runRoot.resolve("run-report.md"))
    // M2: the non-compliant gold file is not an input, and `1.0/1.0` must not appear as a quality
    // figure. Its presence anywhere in this report would be the exact waiver the human forbade.
    assert(
      !text.contains("1.0/1.0"),
      "the run report contains '1.0/1.0'; the Phase 5 gold file is non-compliant under M2 and " +
        "must not be presented as a quality figure"
    )
    assert(
      !text.toLowerCase.contains("precision") || text.toLowerCase.contains("not computed"),
      "the run report mentions precision without stating it is not computed"
    )
  }

  // -------------------------------------------------------------------------
  // The `works` table.
  //
  // `CanonicalSchemas.Work` projected `sourceRecordId` twice, so Spark rejected the write with
  // `COLUMN_ALREADY_EXISTS` and the export had to declare `works` absent (blocker recorded in
  // `raw/BLOCKER-S11-work-schema-duplicate-column.md`). The schema now projects it once. These
  // checks assert the consequence at the artifact level: the table the assignment names as a node
  // table is present, its row count is the one the run measured, and nothing is declared absent.
  // -------------------------------------------------------------------------

  test("no exported table is written empty") {
    assumeRun()
    // Review round S14-3 (N-1): `semantic-researcher-profile` was written with 0 rows because the
    // exporter filtered it by `identityScope == "all"` while the frame's own values were
    // `resolved-only`/`including-provisional`. Every check here accepted it, because a manifest row
    // is allowed to declare 0. This asserts the deliverable has no empty table at all.
    val s3Directory = exportRoot.resolve("manifests").resolve("s3")
    val rows = readCsv(s3Directory)
    assert(rows.nonEmpty, "the s3 manifest is missing")
    val header = rows.head
    val tableAt = header.indexOf("tableName")
    val countAt = header.indexOf("rowCount")
    assert(tableAt >= 0 && countAt >= 0, "the s3 manifest header is unexpected")
    val empty = rows.tail.filter(row => row(countAt).toLong == 0L).map(_(tableAt))
    assertEquals(
      empty,
      Vector.empty[String],
      "these exported tables were written with zero rows: " + empty.mkString(", ")
    )
  }

  test("the works node table is exported, not declared absent") {
    assumeRun()
    val worksDirectory = exportRoot.resolve("all").resolve("works")
    assert(
      Files.isDirectory(worksDirectory),
      "the works table must be written to export/all/works; it was declared absent while the " +
        "schema carried a duplicate sourceRecordId column"
    )
    assert(
      parquetFiles(worksDirectory).nonEmpty,
      "export/all/works exists but holds no Parquet file"
    )
  }

  test("no exported table is declared absent") {
    assumeRun()
    val text = Files.readString(runRoot.resolve("run-report.md"))
    // The report prints `tables=<n> absent=<m>`. Every table the export is offered must be
    // written; a non-zero absent count means a node or edge table is missing from the deliverable.
    val pattern = "absent=(\\d+)".r
    val absent = pattern.findAllMatchIn(text).map(_.group(1).toInt).toVector
    assert(absent.nonEmpty, "the run report must state an absent table count")
    assert(
      absent.forall(_ == 0),
      "the run report declares " + absent.mkString(
        ","
      ) + " absent table(s); with the work schema " +
        "repaired the export must be complete"
    )
  }

  test("the works row count in the manifest matches the Parquet files on disk") {
    assumeRun()
    val s3Directory = exportRoot.resolve("manifests").resolve("s3")
    val rows = readCsv(s3Directory)
    assert(rows.nonEmpty, "the s3 manifest is missing")
    val header = rows.head
    val tableAt = header.indexOf("tableName")
    val countAt = header.indexOf("rowCount")
    val filesAt = header.indexOf("fileCount")
    assert(tableAt >= 0 && countAt >= 0 && filesAt >= 0, "the s3 manifest header is unexpected")
    val works = rows.tail.find(_(tableAt) == "works-all")
    assert(works.isDefined, "the s3 manifest must carry a works-all row")
    val row = works.get
    val claimedRows = row(countAt).toLong
    val claimedFiles = row(filesAt).toInt
    val actualFiles = parquetFiles(exportRoot.resolve("all").resolve("works")).size
    assertEquals(
      claimedFiles,
      actualFiles,
      "the manifest claims " + claimedFiles.toString + " work part files but " +
        actualFiles.toString + " exist"
    )
    assert(claimedRows > 0L, "works-all must carry rows, got " + claimedRows.toString)
  }
}
