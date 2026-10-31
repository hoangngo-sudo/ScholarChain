package dev.scholarchain.entityresolution.eval

/** Behavioural specification for the human-owned [[GoldSet]] file.
  *
  * The synthetic labels in this suite exist only to exercise the parser. The phase gold set is a
  * human artefact and is never produced, inferred or stored by a test.
  */
class GoldSetSpec extends munit.FunSuite {

  private def row(
      index: Int,
      label: String,
      reviewer: String = "MN",
      reviewedAt: String = "2026-10-27"
  ): String =
    Vector(
      "sch1:a" + index.toString + "|sch1:b" + index.toString,
      "sch1:a" + index.toString,
      "sch1:b" + index.toString,
      label,
      reviewer,
      reviewedAt,
      "synthetic"
    ).mkString("\t")

  private def fileOf(count: Int, label: String = "SAME"): Vector[String] = {
    val rows = Vector.newBuilder[String]
    val _ = rows += GoldSet.HeaderLine
    var index = 0
    while (index < count) {
      val _ = rows += row(index, label)
      index = index + 1
    }
    rows.result()
  }

  test("fewer than the required labels is INSUFFICIENT_GOLD_SET, not an error") {
    val set = GoldSet.fromLines(fileOf(12))
    assertEquals(set.status, GoldSetStatus.Insufficient)
    assert(set.reason.contains("at least 200"))
    assertEquals(set.rows.length, 12)
    assertEquals(set.isSufficient, false)
  }

  test("exactly the required number of labels is sufficient") {
    val set = GoldSet.fromLines(fileOf(GoldSet.MinimumLabels))
    assertEquals(set.status, GoldSetStatus.Sufficient)
    assertEquals(set.rows.length, GoldSet.MinimumLabels)
    assertEquals(set.isSufficient, true)
  }

  test("a missing or blank file is an insufficient set") {
    assertEquals(GoldSet.read(null: String), GoldSet.Empty)
    assertEquals(GoldSet.read(""), GoldSet.Empty)
    val missing = GoldSet.read("/definitely/not/a/file.tsv")
    assertEquals(missing.status, GoldSetStatus.Insufficient)
    assert(missing.reason.contains("does not exist"))
  }

  test("an empty file and an empty header-only file are insufficient, never sufficient") {
    assertEquals(GoldSet.fromText("").status, GoldSetStatus.Insufficient)
    assertEquals(GoldSet.fromText(GoldSet.HeaderLine).status, GoldSetStatus.Insufficient)
  }

  test("the header must match exactly") {
    val wrong = fileOf(GoldSet.MinimumLabels).updated(0, "pairKey\tlabel")
    val set = GoldSet.fromLines(wrong)
    assertEquals(set.status, GoldSetStatus.Invalid)
    assert(set.reason.contains("header"))
  }

  test("a label outside the closed set is refused") {
    val rows = fileOf(GoldSet.MinimumLabels).updated(5, row(4, "MAYBE"))
    val set = GoldSet.fromLines(rows)
    assertEquals(set.status, GoldSetStatus.Invalid)
    assert(set.reason.contains("SAME or DIFFERENT"))
  }

  test("a blank reviewer or review date is refused") {
    val noReviewer = fileOf(GoldSet.MinimumLabels).updated(3, row(2, "SAME", reviewer = " "))
    assertEquals(GoldSet.fromLines(noReviewer).status, GoldSetStatus.Invalid)
    assert(GoldSet.fromLines(noReviewer).reason.contains("reviewer"))
    val noDate = fileOf(GoldSet.MinimumLabels).updated(3, row(2, "SAME", reviewedAt = ""))
    assertEquals(GoldSet.fromLines(noDate).status, GoldSetStatus.Invalid)
    assert(GoldSet.fromLines(noDate).reason.contains("reviewedAt"))
  }

  test("a duplicate pair key or a short row is refused") {
    val duplicate = fileOf(GoldSet.MinimumLabels).updated(12, row(10, "DIFFERENT"))
    assertEquals(GoldSet.fromLines(duplicate).status, GoldSetStatus.Invalid)
    assert(GoldSet.fromLines(duplicate).reason.contains("duplicate"))
    val short = fileOf(GoldSet.MinimumLabels).updated(7, "sch1:a|sch1:b\tSAME")
    assert(GoldSet.fromLines(short).reason.contains("columns"))
  }

  test("blank lines are ignored and both labels are accepted") {
    val rows = fileOf(GoldSet.MinimumLabels, "DIFFERENT") :+ "   "
    val set = GoldSet.fromLines(rows)
    assertEquals(set.status, GoldSetStatus.Sufficient)
    assert(set.rows.forall(row => row.label == GoldLabel.Different))
  }
}
