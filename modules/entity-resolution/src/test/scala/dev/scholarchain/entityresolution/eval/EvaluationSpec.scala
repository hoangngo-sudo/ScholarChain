package dev.scholarchain.entityresolution.eval

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.MatchPolicy

/** Behavioural specification for [[Evaluation]].
  *
  * The labels here are synthetic test data written inside the suite. They exist to prove the
  * arithmetic and the refusal rules, never to stand in for the human-reviewed phase gold set.
  */
class EvaluationSpec extends munit.FunSuite {

  private val Policy: MatchPolicy = MatchPolicy.V1

  /** 208 pairs: even indices accepted, odd rejected; `i % 4 in {0,1}` labelled SAME. */
  private def population(count: Int): Vector[PairReport] =
    (0 until count).map { index =>
      val accepted = index % 2 == 0
      PairReportFixture.report(
        MatchEntityKind.Author,
        index,
        if (accepted) 0.90 else 0.20,
        if (accepted) MatchOutcome.Accepted else MatchOutcome.Rejected,
        Some(MatchPath.Probabilistic)
      )
    }.toVector

  private def labelSet(count: Int): GoldSet = {
    val rows = Vector.newBuilder[GoldRow]
    var index = 0
    while (index < count) {
      val left =
        PairReportFixture.report(MatchEntityKind.Author, index, 0.5, MatchOutcome.Unresolved, None)
      val label = if (index % 4 == 0 || index % 4 == 1) GoldLabel.Same else GoldLabel.Different
      val _ = rows += GoldRow(
        left.pairKey,
        left.memberA.memberId,
        left.memberB.memberId,
        label,
        "MN",
        "2026-10-27",
        "synthetic"
      )
      index = index + 1
    }
    val built = rows.result()
    GoldSet(
      if (built.length >= GoldSet.MinimumLabels) GoldSetStatus.Sufficient
      else GoldSetStatus.Insufficient,
      "synthetic",
      built
    )
  }

  private def weights(count: Int, value: Double): Map[String, Double] =
    (0 until count)
      .map(index =>
        (
          PairReportFixture
            .report(MatchEntityKind.Author, index, 0.5, MatchOutcome.Unresolved, None)
            .pairKey,
          value
        )
      )
      .toMap

  test("without a sufficient gold set no metric is reported") {
    val report =
      Evaluation.evaluate(population(208), GoldSet.Empty, Map.empty[String, Double], Policy)
    assertEquals(report.status, "INSUFFICIENT_GOLD_SET")
    assertEquals(report.researcherMetrics, None)
    assertEquals(report.workMetrics, None)
    assertEquals(report.researcher.pairs, 208)
    assertEquals(report.researcher.accepted, 104)
    assertEquals(report.researcher.rejected, 104)
    assertEquals(report.researcher.unresolved, 0)
    assertEquals(report.researcher.coverage, 1.0)
    assertEquals(report.researcher.unresolvedRate, 0.0)
    assert(Evaluation.toJson(report).contains("\"researcherMetrics\":null"))
  }

  test("precision, recall, F1 and the confusion matrix are computed from the labels") {
    val report = Evaluation.evaluate(
      population(208),
      labelSet(208),
      weights(208, 1.0),
      Policy
    )
    assertEquals(report.status, "OK")
    val metrics = report.researcherMetrics.getOrElse(fail("expected researcher metrics"))
    assertEquals(metrics.evaluated, 208)
    assertEquals(
      metrics.confusion,
      ConfusionMatrix(truePositive = 52, falsePositive = 52, trueNegative = 52, falseNegative = 52)
    )
    assertEquals(metrics.raw.precision, 0.5)
    assertEquals(metrics.raw.recall, 0.5)
    assertEquals(metrics.raw.f1, 0.5)
    assertEquals(metrics.weighted.precision, 0.5)
    assertEquals(metrics.unweightedLabels, 0)
  }

  test("weighted figures follow the inverse-probability weight, and a missing weight is counted") {
    val report = Evaluation.evaluate(population(208), labelSet(208), weights(208, 4.0), Policy)
    val metrics = report.researcherMetrics.getOrElse(fail("expected researcher metrics"))
    assertEquals(metrics.weighted.truePositive, 208.0)
    assertEquals(metrics.weighted.falsePositive, 208.0)
    assertEquals(metrics.weighted.precision, 0.5)
    val unweighted =
      Evaluation.evaluate(population(208), labelSet(208), Map.empty[String, Double], Policy)
    assertEquals(unweighted.researcherMetrics.map(_.unweightedLabels), Some(208))
    assertEquals(unweighted.researcherMetrics.map(_.raw.precision), Some(0.5))
  }

  test("metrics are reported per path and by threshold, and errors are listed") {
    val reports = population(208)
    val metrics = Evaluation
      .evaluate(reports, labelSet(208), weights(208, 1.0), Policy)
      .researcherMetrics
      .getOrElse(fail("expected researcher metrics"))
    assertEquals(metrics.byPath.length, 4)
    assertEquals(
      metrics.byPath.map(entry => entry.path),
      Vector("exact-id", "deterministic-bibliographic", "probabilistic", "llm-adjudicated")
    )
    val probabilistic = metrics.byPath(2)
    assertEquals(probabilistic.predictedPositive, 104)
    assertEquals(probabilistic.truePositive, 52)
    assertEquals(probabilistic.precision, 0.5)
    assertEquals(probabilistic.recallShare, 0.5)
    assertEquals(metrics.byPath.head.predictedPositive, 0)
    assert(metrics.thresholds.nonEmpty)
    val atAccept = metrics.thresholds.find(point =>
      point.acceptThreshold == 0.86 && point.rejectThreshold == 0.45
    )
    assert(atAccept.isDefined)
    assertEquals(atAccept.map(_.precision), Some(0.5))
    assertEquals(atAccept.map(_.recall), Some(0.5))
    assertEquals(metrics.falsePositives.length, Evaluation.ErrorCaseLimit)
    assertEquals(metrics.falseNegatives.length, Evaluation.ErrorCaseLimit)
    assert(metrics.falsePositives.head.features.nonEmpty)
  }

  test("researcher and work identity are evaluated separately") {
    val authorReports = population(208)
    val workReports = (0 until 4)
      .map(index =>
        PairReportFixture
          .report(MatchEntityKind.Work, index, 0.95, MatchOutcome.Accepted, Some(MatchPath.ExactId))
      )
      .toVector
    val report = Evaluation.evaluate(
      authorReports ++ workReports,
      labelSet(208),
      weights(208, 1.0),
      Policy
    )
    assertEquals(report.researcher.pairs, 208)
    assertEquals(report.work.pairs, 4)
    assertEquals(report.work.accepted, 4)
    assertEquals(report.work.byPath.head._1, "exact-id")
    assertEquals(report.work.byPath.head._2, 4)
    // No work pair is labelled, so the work kind has zero matched labels and reports no metric at
    // all rather than a precision computed from nothing.
    assertEquals(report.workMetrics, None)
    assert(report.workStatus.startsWith("INSUFFICIENT_GOLD_SET"))
    assertEquals(report.researcherStatus, "OK")
  }

  test("a label file whose rows match no decision cannot produce a metric") {
    val reports = population(208)
    val foreign = Vector.newBuilder[GoldRow]
    var index = 0
    while (index < 208) {
      val _ = foreign += GoldRow(
        "sch1:foreign" + index.toString + "|sch1:other" + index.toString,
        "sch1:foreign" + index.toString,
        "sch1:other" + index.toString,
        GoldLabel.Same,
        "MN",
        "2026-10-27",
        "synthetic"
      )
      index = index + 1
    }
    val gold = GoldSet(GoldSetStatus.Sufficient, "synthetic", foreign.result())
    val report = Evaluation.evaluate(reports, gold, Map.empty[String, Double], Policy)
    assertEquals(report.status, "INSUFFICIENT_GOLD_SET")
    assertEquals(report.researcherMetrics, None)
    assert(report.reason.contains("no entity kind"))
  }

  test("the report is canonical JSON with both sections and the sampling design") {
    val report = Evaluation.evaluate(population(8), labelSet(8), weights(8, 1.0), Policy)
    val json = Evaluation.toJson(report)
    assert(json.startsWith("{\"status\":\"INSUFFICIENT_GOLD_SET\""))
    assert(json.contains("\"samplingDesign\":\"" + ReviewQueue.Design + "\""))
    assert(json.contains("\"scoringModel\":\"score-only sweep"))
    assertEquals(json, Evaluation.toJson(report))
    assertEquals(Evaluation.toJson(null), "null")
  }
}
