package dev.scholarchain.tests.entityresolution

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

import dev.scholarchain.entityresolution.eval.Evaluation
import dev.scholarchain.entityresolution.eval.GoldSet
import dev.scholarchain.entityresolution.eval.ReviewQueue
import dev.scholarchain.entityresolution.policy.MatchPolicy

// Adversarial evaluation leakage.
//
// Two independent defences are asserted here. The static one: the packages that decide a match may
// not name the evaluation package or a gold-label word, so no code path inside matching can read a
// label. The dynamic one: the harness refuses to report a metric without a sufficient human label
// set, so even a caller that supplies labels early cannot turn an unlabelled run into a number.
class AdversarialGoldLeakageSpec extends munit.FunSuite {

  /** The module packages that must stay label-free, in the work order's wording. */
  private val MatchingPackages: Vector[String] =
    Vector(
      "identifiers",
      "normalize",
      "features",
      "policy",
      "cluster",
      "adjudication",
      "input",
      "cli"
    )

  /** Words that may only appear in the evaluation package. */
  private val ForbiddenWords: Vector[String] =
    Vector("GoldSet", "GoldLabel", "goldLabel", "gold-labels", "gold-labels.tsv", "reviewer")

  private def moduleRoot: Path = {
    val start = Paths.get(System.getProperty("user.dir")).toAbsolutePath
    var candidate: Path = start
    var hops = 0
    var found: Path = null
    while (candidate != null && found == null && hops < 8) {
      val direct = candidate.resolve("modules/entity-resolution/src/main/scala")
      if (Files.isDirectory(direct)) {
        found = direct
      } else {
        candidate = candidate.getParent
        hops = hops + 1
      }
    }
    assert(found != null, "cannot locate modules/entity-resolution/src/main/scala from " + start)
    found
  }

  private def scalaFiles(directory: Path): Vector[Path] = {
    val stream = Files.walk(directory)
    try {
      val builder = Vector.newBuilder[Path]
      val iterator = stream.iterator()
      while (iterator.hasNext) {
        val candidate = iterator.next()
        if (Files.isRegularFile(candidate) && candidate.getFileName.toString.endsWith(".scala")) {
          val _ = builder += candidate
        }
      }
      builder.result().sortWith((left, right) => left.toString < right.toString)
    } finally {
      stream.close()
    }
  }

  test("only the eval package may mention a gold label") {
    val root = moduleRoot
    val files = scalaFiles(root)
    assert(files.nonEmpty, "no sources found under " + root.toString)
    val offences = Vector.newBuilder[String]
    var index = 0
    while (index < files.length) {
      val file = files(index)
      val relative = root.relativize(file).toString.replace('\\', '/')
      val isEval = relative.startsWith("dev/scholarchain/entityresolution/eval/")
      if (!isEval) {
        val text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
        var wordIndex = 0
        while (wordIndex < ForbiddenWords.length) {
          val word = ForbiddenWords(wordIndex)
          if (text.contains(word)) {
            val _ = offences += (relative + " mentions '" + word + "'")
          }
          wordIndex = wordIndex + 1
        }
      }
      index = index + 1
    }
    val found = offences.result()
    assertEquals(found, Vector.empty[String], found.mkString("; "))
  }

  test("the matching packages do not import the evaluation package") {
    val root = moduleRoot
    val files = scalaFiles(root)
    val offenders = files
      .filter { file =>
        val relative = root.relativize(file).toString.replace('\\', '/')
        val isEval = relative.startsWith("dev/scholarchain/entityresolution/eval/")
        val text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8)
        !isEval && text.contains("entityresolution.eval")
      }
      .map(file => root.relativize(file).toString)
    assertEquals(offenders, Vector.empty[String], offenders.mkString("; "))
  }

  test("the harness refuses to report a metric without a sufficient label set") {
    val report = Evaluation.evaluate(
      Vector.empty,
      GoldSet.Empty,
      Map.empty[String, Double],
      MatchPolicy.V1
    )
    assertEquals(report.status, "INSUFFICIENT_GOLD_SET")
    assertEquals(report.researcherMetrics, None)
    assertEquals(report.workMetrics, None)
    val json = Evaluation.toJson(report)
    assert(json.contains("\"researcherMetrics\":null"))
    assert(!json.contains("\"precision\""))
  }

  test("a malformed label file is refused rather than partially scored") {
    val invalid = GoldSet.fromLines(
      Vector(GoldSet.HeaderLine, "sch1:a|sch1:b\tsch1:a\tsch1:b\tMAYBE\tMN\t2026-10-27\t")
    )
    assertEquals(invalid.status.code, "INVALID_GOLD_SET")
    assertEquals(invalid.rows, Vector.empty[dev.scholarchain.entityresolution.eval.GoldRow])
  }

  test("the review queue carries no label column and no label value") {
    val row = ReviewQueue.Row(
      pairKey = "sch1:a|sch1:b",
      entityKind = "author",
      candidateAId = "sch1:a",
      candidateBId = "sch1:b",
      displayNameA = "A",
      displayNameB = "B",
      normalizedNameA = "a",
      normalizedNameB = "b",
      initialsA = "a",
      initialsB = "b",
      orcidA = None,
      orcidB = None,
      openalexAuthorIdA = None,
      openalexAuthorIdB = None,
      dblpAuthorIdA = None,
      dblpAuthorIdB = None,
      workTitleA = "",
      workTitleB = "",
      yearA = None,
      yearB = None,
      venueA = None,
      venueB = None,
      coauthorContextA = Vector.empty[String],
      coauthorContextB = Vector.empty[String],
      affiliationA = None,
      affiliationB = None,
      blockKeys = Vector("name:x"),
      features = Vector(("name-similarity", 0.5, true)),
      score = 0.5,
      proposedOutcome = "UNRESOLVED",
      proposedPath = "probabilistic",
      stratum = "mid",
      weight = 1.0,
      sourceRecordIdA = "rec-a",
      sourceRecordIdB = "rec-b",
      snapshotId = "samples-2026-10-24",
      runId = "sch1:0000000000000000000000000000000000000000000000000000000000000000",
      transformVersion = "er/1"
    )
    val json = ReviewQueue.toJson(row)
    val csv = ReviewQueue.toCsv(row)
    assertEquals(json.contains("gold"), false)
    assertEquals(json.contains("label"), false)
    assertEquals(csv.toLowerCase.contains("same"), false)
    assertEquals(csv.toLowerCase.contains("different"), false)
    assertEquals(ReviewQueue.CsvHeader.contains("label"), false)
  }
}
