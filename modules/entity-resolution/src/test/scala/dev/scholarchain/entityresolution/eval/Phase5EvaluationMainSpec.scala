package dev.scholarchain.entityresolution.eval

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.entityresolution.evidence.DecidedPair
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath

/** Behavioural specification for [[Phase5EvaluationMain]].
  *
  * The harness is a second command precisely so the run cannot import it. These tests prove the
  * boundary: the harness reads only the `decided-pairs` evidence file, refuses an unknown policy,
  * and reports `INSUFFICIENT_GOLD_SET` rather than a number when no human labels exist.
  */
class Phase5EvaluationMainSpec extends munit.FunSuite {

  private def decidedPairsFile(directory: Path, count: Int): Path = {
    val file = directory.resolve("decided-pairs.jsonl")
    val builder = new StringBuilder
    var index = 0
    while (index < count) {
      val accepted = index % 2 == 0
      val report = PairReportFixture.report(
        MatchEntityKind.Author,
        index,
        if (accepted) 0.9 else 0.2,
        if (accepted) MatchOutcome.Accepted else MatchOutcome.Rejected,
        Some(MatchPath.Probabilistic)
      )
      builder.append(DecidedPair.encode(report)).append("\n")
      index = index + 1
    }
    val _ = Files.write(file, builder.toString.getBytes(StandardCharsets.UTF_8))
    file
  }

  test("the harness writes the review queue and an insufficient-gold-set metrics file") {
    val directory = Files.createTempDirectory("scholarchain-er-harness-")
    try {
      val evidence = decidedPairsFile(directory, 40)
      val output = directory.resolve("harness")
      val summary = Phase5EvaluationMain.run(
        Phase5EvaluationMain.Options(evidence.toString, output.toString, "", 10)
      ) match {
        case Right(value) => value
        case Left(error) => fail("harness failed: " + error)
      }
      assertEquals(summary.pairs, 40)
      assertEquals(summary.evaluationStatus, "INSUFFICIENT_GOLD_SET")
      // Two strata of 20 with a quota of 10 each reach only 20 of the 30-pair target, so the
      // shortfall is redistributed back into the same two strata: 15 + 15.
      assertEquals(summary.reviewRows, 30)
      val jsonl = new String(
        Files.readAllBytes(output.resolve("review-queue").resolve("review-queue.jsonl")),
        StandardCharsets.UTF_8
      )
      assertEquals(jsonl.split("\n").count(line => line.trim.nonEmpty), 30)
      val metrics = new String(
        Files.readAllBytes(output.resolve("evaluation").resolve("metrics.json")),
        StandardCharsets.UTF_8
      )
      assert(metrics.contains("\"status\":\"INSUFFICIENT_GOLD_SET\""))
      assert(metrics.contains("\"researcherMetrics\":null"))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  test("the harness refuses a decision set produced by another policy") {
    val directory = Files.createTempDirectory("scholarchain-er-harness-policy-")
    try {
      val file = directory.resolve("decided-pairs.jsonl")
      val report = PairReportFixture.report(
        MatchEntityKind.Author,
        0,
        0.9,
        MatchOutcome.Accepted,
        Some(MatchPath.Probabilistic)
      )
      val rewritten = report.copy(
        decision = report.decision.copy(
          decision = report.decision.decision.copy(policyVersion = "er-policy-9")
        )
      )
      val _ = Files.write(
        file,
        (DecidedPair.encode(rewritten) + "\n").getBytes(StandardCharsets.UTF_8)
      )
      val result = Phase5EvaluationMain.run(
        Phase5EvaluationMain.Options(file.toString, directory.resolve("out").toString, "", 10)
      )
      assert(result.left.exists(message => message.contains("er-policy-9")))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  test("a missing evidence file and a malformed line are reported, not thrown") {
    val directory = Files.createTempDirectory("scholarchain-er-harness-missing-")
    try {
      assert(
        Phase5EvaluationMain
          .readPairs(directory.resolve("absent").toString)
          .left
          .exists(_.contains("no decided-pair file"))
      )
      val bad = directory.resolve("bad.jsonl")
      val _ = Files.write(bad, "{\"wireVersion\":\"1.0.0\"}\n".getBytes(StandardCharsets.UTF_8))
      val result = Phase5EvaluationMain.readPairs(bad.toString)
      assert(result.left.exists(message => message.contains("missing field")))
    } finally {
      val _ = deleteRecursively(directory.toFile)
    }
  }

  test("a round-tripped decided pair keeps every field the harness needs") {
    val original = PairReportFixture.report(
      MatchEntityKind.Work,
      3,
      0.7,
      MatchOutcome.Accepted,
      Some(MatchPath.ExactId)
    )
    val decoded = DecidedPair.decode(DecidedPair.encode(original)) match {
      case Right(value) => value
      case Left(error) => fail("round trip failed: " + error)
    }
    assertEquals(decoded.pairKey, original.pairKey)
    assertEquals(decoded.entityKind, original.entityKind)
    assertEquals(decoded.memberA, original.memberA)
    assertEquals(decoded.memberB, original.memberB)
    assertEquals(decoded.blockKeys, original.blockKeys)
    assertEquals(decoded.score, original.score)
    assertEquals(decoded.path, original.path)
    assertEquals(decoded.decision.decision, original.decision.decision)
    assertEquals(decoded.decision.decision.runId, original.decision.decision.runId)
    assertEquals(decoded.decision.decision.provenance, original.decision.decision.provenance)
    assertEquals(
      decoded.features.sameAs(original.features),
      original.features.sameAs(decoded.features)
    )
  }

  test("argument parsing enforces the required inputs") {
    assert(Phase5EvaluationMain.parse(Array.empty[String]).isLeft)
    val relative = Phase5EvaluationMain.parse(
      Array("--decided-pairs", "/tmp/x", "--output-base", "relative")
    )
    assert(relative.left.exists(_.contains("absolute")))
    val valid = Phase5EvaluationMain.parse(
      Array("--decided-pairs", "/tmp/x", "--output-base", "/tmp/out", "--review-per-stratum", "5")
    )
    assertEquals(valid.map(options => options.reviewPerStratum), Right(5))
  }

  private def deleteRecursively(file: java.io.File): Boolean = {
    val children = file.listFiles()
    var ok = true
    if (children != null) {
      var index = 0
      while (index < children.length) {
        ok = deleteRecursively(children(index)) && ok
        index = index + 1
      }
    }
    file.delete() && ok
  }
}
