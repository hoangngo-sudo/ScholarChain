package dev.scholarchain.spark.export

import org.apache.spark.sql.functions.col
import org.apache.spark.sql.functions.lit

/** The named integrity checks of an export.
  *
  * An export's failure mode is different from a computation's: the numbers are already computed, so
  * what can go wrong is that **the manifest misdescribes what was written**. The checks here are
  * therefore about the manifest and the files, not about the graph.
  */
object ExportInvariants {

  /** The names of every check, in report order. */
  val CheckNames: Vector[String] = Vector(
    "export-manifest-names-every-written-table",
    "export-manifest-has-no-unwritten-table",
    "export-manifest-row-counts-positive",
    "export-manifest-load-state-is-not-loaded",
    "export-manifest-paths-are-under-the-export-root",
    "export-table-names-unique",
    "export-absent-tables-are-declared",
    "export-row-count-presence-matches-files"
  )

  /** The class of every check, so the label a report quotes cannot drift from the code.
    *
    * `independent` — a different measurement from the one the builder made, so a builder defect can
    * make it fail. `a` — compares a derivation with itself or with a summary of itself; it cannot
    * fail unless the projection is edited to break. `b` — follows from a published definition; it
    * is a consistency assertion, not corroboration. **No check in this object is class (c).**
    *
    * Review round S14 (MJ-2) added this table because two checks were reported as independent in
    * prose while comparing a computed frame with itself. A label written in a report can be
    * anything; a label in the code is checkable, and [[classesAreComplete]] checks it.
    */
  val CheckClasses: Vector[(String, String)] = Vector(
    "export-manifest-names-every-written-table" -> "a",
    "export-manifest-has-no-unwritten-table" -> "a",
    "export-manifest-row-counts-positive" -> "b",
    "export-manifest-load-state-is-not-loaded" -> "independent",
    "export-manifest-paths-are-under-the-export-root" -> "independent",
    "export-table-names-unique" -> "b",
    "export-absent-tables-are-declared" -> "a",
    "export-row-count-presence-matches-files" -> "independent"
  )

  /** One check's outcome. */
  final case class Violation(name: String, count: Long) {
    def ok: Boolean = count == 0L
  }

  /** The result of a full pass. */
  final case class Result(violations: Vector[Violation]) {
    def ok: Boolean = violations.forall(_.ok)
    def violation(name: String): Option[Long] =
      violations.find(_.name == name).map(_.count)
    def render: String = {
      val bad = violations.filterNot(_.ok)
      val shown = if (bad.isEmpty) violations else bad
      shown.map(entry => entry.name + "=" + entry.count.toString).mkString(" ")
    }
  }

  /** Run every check.
    *
    * @param result
    *   the export under test
    * @param inputs
    *   the frames that were offered to the export. A table present here and absent from the
    *   manifest is a defect; a table absent here and present in the manifest is an invention
    */
  def check(
      result: GraphExporter.ExportResult,
      inputs: GraphExporter.ExportInputs
  ): Result = {
    val s3 = result.manifests.get("s3")
    val neptune = result.manifests.get("neptune")

    val s3Rows = s3.map(_.collect().toVector).getOrElse(Vector.empty)
    val manifestNames = s3Rows.map(r => r.getAs[String]("tableName")).toSet

    val writtenNames = result.writtenTables.map(_.name).toSet

    // Every table the export reports writing must appear in the manifest, and nothing else.
    val namedButNotWritten = manifestNames.diff(writtenNames).size.toLong
    val writtenButNotNamed = writtenNames.diff(manifestNames).size.toLong

    val nonPositiveRows = s3Rows.count { row =>
      val count = row.getAs[java.lang.Long]("rowCount")
      count == null || count.longValue() < 0L
    }.toLong

    // A manifest row that claims a load is a fiction: no agent may load to AWS.
    val claimedLoads = result.manifests.values.toVector
      .flatMap { frame =>
        val rows = frame.collect().toVector
        if (rows.isEmpty || !rows.head.schema.fieldNames.contains("loadState")) Vector.empty
        else rows.filter(r => r.getAs[String]("loadState") != LoadManifest.NotLoaded)
      }
      .size
      .toLong

    val badPaths = result.writtenTables.count { table =>
      !table.path.startsWith(result.config.exportRoot + "/")
    }.toLong

    val duplicateNames = writtenNames.size.toLong - result.writtenTables.size.toLong

    // An input that was offered but produced no table must be **declared absent**. The two halves
    // of this rule are different failures and must not be summed twice:
    //
    //   * a table neither written nor declared is a silent omission  -> a violation;
    //   * a table declared absent and also written is a contradiction -> a violation;
    //   * a table declared absent and not written is correct          -> no violation.
    //
    // The previous form counted "offered but missing" unconditionally and then added the
    // undeclared count, so a correctly declared absence was reported as a failure. That is the
    // defect this comment replaces.
    val declaredAbsent = result.absentTables.toSet
    val offered = Vector(
      inputs.tables.map(_ => "researcher-nodes-all"),
      inputs.tables.map(_ => "works-all"),
      inputs.graph.map(_ => "coauthored-with-all")
    ).flatten

    val silentlyMissing =
      offered.count(name => !writtenNames.contains(name) && !declaredAbsent.contains(name)).toLong

    val declaredButWritten = declaredAbsent.intersect(writtenNames).size.toLong

    val undeclaredMissing = silentlyMissing + declaredButWritten

    // The manifest's row count must be backed by data files actually on disk.
    //
    // Review round S14 (MJ-1) found the previous form compared the `neptune` manifest with the `s3`
    // manifest. Both are constructed by `GraphExporter` from the same `exported` vector, so the
    // check was an assertion that two projections of one value agree - class (a), a self-comparison
    // that can only fail if one projection is edited to break. It is replaced by a measurement that
    // reads disk: the part files under each table's path.
    //
    // Review round S14-2 (MN-3) tightened two things. The name is now `-presence-` because the
    // check compares *emptiness*, not row counts: a table claiming 100 rows backed by a 1-row part
    // file passes, and calling that a row-count check overstated it. The zero-row clause was also
    // wrong and is gone: Spark writes a non-empty footer even for an empty DataFrame, so
    // `rowCount == 0 && some file is non-empty` fired on a legitimately empty table.
    val rowCountDisagreement = result.writtenTables.count { table =>
      val directory = new java.io.File(table.path)
      val parts = if (directory.isDirectory) directory.listFiles() else null
      val dataFiles =
        if (parts == null) Vector.empty
        else
          parts.toVector.filter { file =>
            file.isFile && file.getName.endsWith(".parquet") && file.getName.startsWith("part-")
          }
      // A manifest that claims at least one row must be backed by at least one part file. A zero
      // row count is not checked against file size: an empty partition still writes a footer.
      table.rowCount > 0L && (dataFiles.isEmpty || dataFiles.forall(_.length() == 0L))
    }.toLong

    Result(
      Vector(
        Violation("export-manifest-names-every-written-table", writtenButNotNamed),
        Violation("export-manifest-has-no-unwritten-table", namedButNotWritten),
        Violation("export-manifest-row-counts-positive", nonPositiveRows),
        Violation("export-manifest-load-state-is-not-loaded", claimedLoads),
        Violation("export-manifest-paths-are-under-the-export-root", badPaths),
        Violation("export-table-names-unique", duplicateNames),
        Violation("export-absent-tables-are-declared", undeclaredMissing),
        Violation("export-row-count-presence-matches-files", rowCountDisagreement)
      )
    )
  }

  /** True when [[CheckClasses]] labels every entry of [[CheckNames]] exactly once.
    *
    * A check added without a label used to be invisible: the label simply did not exist, so a
    * report could describe it as independent. Now an unlabelled or duplicated check fails here.
    */
  def classesAreComplete: Boolean =
    CheckClasses.map(_._1).sorted == CheckNames.sorted &&
      CheckClasses.size == CheckClasses.map(_._1).distinct.size &&
      CheckClasses.forall(entry => Vector("independent", "a", "b").contains(entry._2))

}
