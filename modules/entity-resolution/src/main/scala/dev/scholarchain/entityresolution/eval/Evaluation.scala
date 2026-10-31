package dev.scholarchain.entityresolution.eval

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.MatchPolicy
import dev.scholarchain.entityresolution.policy.Scoring

/** A binary confusion matrix over labelled pairs; a positive prediction is an ACCEPTED decision. */
final case class ConfusionMatrix(
    truePositive: Int,
    falsePositive: Int,
    trueNegative: Int,
    falseNegative: Int
)

/** Raw and inverse-probability-weighted quality figures for one entity kind. */
final case class QualityFigures(
    precision: Double,
    recall: Double,
    f1: Double,
    truePositive: Double,
    falsePositive: Double,
    trueNegative: Double,
    falseNegative: Double
)

/** Quality figures for one match path. */
final case class PathFigures(
    path: String,
    predictedPositive: Int,
    truePositive: Int,
    falsePositive: Int,
    precision: Double,
    recallShare: Double
)

/** One point of the threshold sweep. `predicted positive` is `score >= acceptThreshold`. */
final case class ThresholdPoint(
    acceptThreshold: Double,
    rejectThreshold: Double,
    predictedPositive: Int,
    truePositive: Int,
    falsePositive: Int,
    precision: Double,
    recall: Double
)

/** One mis-decided pair, kept for error analysis. */
final case class ErrorCase(
    pairKey: String,
    score: Double,
    outcome: String,
    path: String,
    label: String,
    features: Vector[(String, Double)]
)

/** Everything the harness can say about one entity kind once real labels exist. */
final case class MetricSet(
    labelled: Int,
    evaluated: Int,
    raw: QualityFigures,
    weighted: QualityFigures,
    unweightedLabels: Int,
    confusion: ConfusionMatrix,
    byPath: Vector[PathFigures],
    thresholds: Vector[ThresholdPoint],
    falsePositives: Vector[ErrorCase],
    falseNegatives: Vector[ErrorCase]
)

/** The label-free facts about a run: how many pairs there were and what happened to them.
  *
  * These numbers are reported whether or not a gold set exists, because "2,986 pairs were accepted
  * and 5,101 stayed unresolved" is a fact about the run, while "precision is 0.93" is a claim about
  * the world that requires human labels.
  */
final case class PipelineSummary(
    entityKind: String,
    pairs: Int,
    accepted: Int,
    rejected: Int,
    unresolved: Int,
    conflict: Int,
    coverage: Double,
    unresolvedRate: Double,
    byPath: Vector[(String, Int)]
)

/** The evaluation report: status, design, label-free summaries and, only when earned, metrics. */
final case class EvaluationReport(
    status: String,
    reason: String,
    policyVersion: String,
    acceptThreshold: Double,
    rejectThreshold: Double,
    samplingDesign: String,
    scoringModel: String,
    goldLabels: Int,
    researcher: PipelineSummary,
    work: PipelineSummary,
    researcherStatus: String,
    workStatus: String,
    researcherMetrics: Option[MetricSet],
    workMetrics: Option[MetricSet]
)

/** The evaluation harness.
  *
  * Two rules shape this object. First, a metric is reported only when a real label set supports it:
  * with fewer than `GoldSet.MinimumLabels` reviewed pairs the report says `INSUFFICIENT_GOLD_SET`
  * and carries no precision, recall or F1 at all. Second, researcher identity and work identity are
  * evaluated separately and never averaged into one number, because a high author precision tells a
  * reader nothing about whether two records describe the same paper.
  *
  * Both raw and inverse-probability-weighted figures are reported. The raw figures describe the
  * labelled sample; the weighted figures estimate the run, and the difference between them is
  * itself information about how unrepresentative the sample is.
  */
object Evaluation {

  /** The maximum number of false positives or false negatives kept for error analysis. */
  val ErrorCaseLimit: Int = 25

  /** The accept thresholds swept by the sensitivity grid. */
  val SweptAcceptThresholds: Vector[Double] = Vector(0.60, 0.70, 0.80, 0.86, 0.90)

  /** The reject thresholds swept by the sensitivity grid. */
  val SweptRejectThresholds: Vector[Double] = Vector(0.30, 0.40, 0.45, 0.50)

  /** Evaluate `reports` against `gold` under `policy`.
    *
    * @param reports
    *   the decided pairs of one run
    * @param gold
    *   the human labels; [[GoldSet.Empty]] when none were supplied
    * @param weights
    *   inverse-probability weight per pair key, taken from the review queue
    */
  def evaluate(
      reports: Vector[PairReport],
      gold: GoldSet,
      weights: Map[String, Double],
      policy: MatchPolicy
  ): EvaluationReport = {
    val source = if (reports == null) Vector.empty[PairReport] else reports
    val labels = if (gold == null) GoldSet.Empty else gold
    val author = source.filter(report => report.entityKind == MatchEntityKind.Author)
    val work = source.filter(report => report.entityKind == MatchEntityKind.Work)
    val researcherSummary = summaryOf(MatchEntityKind.Author, author)
    val workSummary = summaryOf(MatchEntityKind.Work, work)
    val labelsSuffice = labels.isSufficient && labels.rows.length >= GoldSet.MinimumLabels
    if (!labelsSuffice) {
      EvaluationReport(
        status = if (labels.isSufficient) GoldSetStatus.Insufficient.code else labels.status.code,
        reason = if (labels.isSufficient) {
          "only " + labels.rows.length.toString + " labelled pairs; at least " +
            GoldSet.MinimumLabels.toString + " are required"
        } else labels.reason,
        policyVersion = if (policy == null) "" else policy.policyVersion,
        acceptThreshold = if (policy == null) 0.0 else policy.acceptThreshold,
        rejectThreshold = if (policy == null) 0.0 else policy.rejectThreshold,
        samplingDesign = ReviewQueue.Design,
        scoringModel = scoringModelText,
        goldLabels = labels.rows.length,
        researcher = researcherSummary,
        work = workSummary,
        researcherStatus = GoldSetStatus.Insufficient.code,
        workStatus = GoldSetStatus.Insufficient.code,
        researcherMetrics = None,
        workMetrics = None
      )
    } else {
      // A label set can be large overall while only a handful of its rows match a decided pair of a
      // given kind. Reporting a per-kind metric computed from twelve matched rows would be exactly
      // the failure the minimum exists to prevent, so each kind is gated on its own matched count.
      val researcherSet = metricsOf(author, labels, weights, policy, MatchEntityKind.Author)
      val workSet = metricsOf(work, labels, weights, policy, MatchEntityKind.Work)
      val researcherReported = researcherSet.evaluated >= GoldSet.MinimumLabels
      val workReported = workSet.evaluated >= GoldSet.MinimumLabels
      EvaluationReport(
        status =
          if (researcherReported || workReported) GoldSetStatus.Sufficient.code
          else GoldSetStatus.Insufficient.code,
        reason =
          if (researcherReported || workReported) labels.reason
          else {
            "no entity kind has " + GoldSet.MinimumLabels.toString +
              " labelled pairs that match a decided pair; researcher matched " +
              researcherSet.evaluated.toString + ", work matched " +
              workSet.evaluated.toString
          },
        policyVersion = if (policy == null) "" else policy.policyVersion,
        acceptThreshold = if (policy == null) 0.0 else policy.acceptThreshold,
        rejectThreshold = if (policy == null) 0.0 else policy.rejectThreshold,
        samplingDesign = ReviewQueue.Design,
        scoringModel = scoringModelText,
        goldLabels = labels.rows.length,
        researcher = researcherSummary,
        work = workSummary,
        researcherStatus = kindStatus(researcherReported, researcherSet),
        workStatus = kindStatus(workReported, workSet),
        researcherMetrics = if (researcherReported) Some(researcherSet) else None,
        workMetrics = if (workReported) Some(workSet) else None
      )
    }
  }

  private def kindStatus(reported: Boolean, metrics: MetricSet): String =
    if (reported) GoldSetStatus.Sufficient.code
    else
      GoldSetStatus.Insufficient.code + ": matched " + metrics.evaluated.toString + " of " +
        GoldSet.MinimumLabels.toString

  /** The label-free summary of one entity kind. */
  def summaryOf(kind: MatchEntityKind, reports: Vector[PairReport]): PipelineSummary = {
    val source = if (reports == null) Vector.empty[PairReport] else reports
    var accepted = 0
    var rejected = 0
    var unresolved = 0
    var conflict = 0
    val paths = scala.collection.mutable.LinkedHashMap.empty[String, Int]
    paths.update(MatchPath.ExactId.code, 0)
    paths.update(MatchPath.DeterministicBibliographic.code, 0)
    paths.update(MatchPath.Probabilistic.code, 0)
    paths.update(MatchPath.LlmAdjudicated.code, 0)
    var index = 0
    while (index < source.length) {
      val report = source(index)
      if (report != null) {
        val outcome = report.outcome
        if (outcome == MatchOutcome.Accepted) {
          accepted = accepted + 1
        } else if (outcome == MatchOutcome.Rejected) {
          rejected = rejected + 1
        } else if (outcome == MatchOutcome.Conflict) {
          conflict = conflict + 1
        } else {
          unresolved = unresolved + 1
        }
        report.path match {
          case Some(path) =>
            val _ = paths.update(path.code, paths.getOrElse(path.code, 0) + 1)
          case None => ()
        }
      }
      index = index + 1
    }
    val total = source.length
    PipelineSummary(
      entityKind = kind.code,
      pairs = total,
      accepted = accepted,
      rejected = rejected,
      unresolved = unresolved,
      conflict = conflict,
      coverage = ratio(accepted + rejected + conflict, total),
      unresolvedRate = ratio(unresolved, total),
      byPath = paths.toVector
    )
  }

  /** The labelled metrics of one entity kind. */
  def metricsOf(
      reports: Vector[PairReport],
      gold: GoldSet,
      weights: Map[String, Double],
      policy: MatchPolicy,
      kind: MatchEntityKind
  ): MetricSet = {
    val source = if (reports == null) Vector.empty[PairReport] else reports
    val byKey = scala.collection.mutable.HashMap.empty[String, PairReport]
    var index = 0
    while (index < source.length) {
      val report = source(index)
      if (report != null && report.entityKind == kind) {
        byKey.update(report.pairKey, report)
      }
      index = index + 1
    }
    val evaluated = Vector.newBuilder[(PairReport, GoldRow)]
    val labelRows = if (gold == null) Vector.empty[GoldRow] else gold.rows
    var rowIndex = 0
    while (rowIndex < labelRows.length) {
      val row = labelRows(rowIndex)
      if (row != null) {
        byKey.get(row.pairKey) match {
          case Some(report) => val _ = evaluated += ((report, row))
          case None => ()
        }
      }
      rowIndex = rowIndex + 1
    }
    val pairs = evaluated.result().sortWith((left, right) => left._1.pairKey < right._1.pairKey)
    var truePositive = 0
    var falsePositive = 0
    var trueNegative = 0
    var falseNegative = 0
    var weightedTruePositive = 0.0
    var weightedFalsePositive = 0.0
    var weightedTrueNegative = 0.0
    var weightedFalseNegative = 0.0
    var unweightedLabels = 0
    val positives = Vector.newBuilder[ErrorCase]
    val negatives = Vector.newBuilder[ErrorCase]
    var fpCount = 0
    var fnCount = 0
    var pairIndex = 0
    while (pairIndex < pairs.length) {
      val report = pairs(pairIndex)._1
      val row = pairs(pairIndex)._2
      val weight = weights.get(report.pairKey) match {
        case Some(value) => value
        case None =>
          unweightedLabels = unweightedLabels + 1
          1.0
      }
      val predictedPositive = report.outcome == MatchOutcome.Accepted
      val actualPositive = row.label == GoldLabel.Same
      if (predictedPositive && actualPositive) {
        truePositive = truePositive + 1
        weightedTruePositive = weightedTruePositive + weight
      } else if (predictedPositive) {
        falsePositive = falsePositive + 1
        weightedFalsePositive = weightedFalsePositive + weight
        if (fpCount < ErrorCaseLimit) {
          fpCount = fpCount + 1
          val _ = positives += errorCase(report, row)
        }
      } else if (actualPositive) {
        falseNegative = falseNegative + 1
        weightedFalseNegative = weightedFalseNegative + weight
        if (fnCount < ErrorCaseLimit) {
          fnCount = fnCount + 1
          val _ = negatives += errorCase(report, row)
        }
      } else {
        trueNegative = trueNegative + 1
        weightedTrueNegative = weightedTrueNegative + weight
      }
      pairIndex = pairIndex + 1
    }
    val confusion = ConfusionMatrix(truePositive, falsePositive, trueNegative, falseNegative)
    val raw = figures(
      truePositive.toDouble,
      falsePositive.toDouble,
      trueNegative.toDouble,
      falseNegative.toDouble
    )
    val weighted = figures(
      weightedTruePositive,
      weightedFalsePositive,
      weightedTrueNegative,
      weightedFalseNegative
    )
    val totalPositives = truePositive + falseNegative
    MetricSet(
      labelled = labelRows.length,
      evaluated = pairs.length,
      raw = raw,
      weighted = weighted,
      unweightedLabels = unweightedLabels,
      confusion = confusion,
      byPath = pathFigures(pairs, totalPositives),
      thresholds = thresholdPoints(pairs, policy),
      falsePositives = positives.result(),
      falseNegatives = negatives.result()
    )
  }

  private def pathFigures(
      pairs: Vector[(PairReport, GoldRow)],
      totalPositives: Int
  ): Vector[PathFigures] = {
    val order = Vector(
      MatchPath.ExactId.code,
      MatchPath.DeterministicBibliographic.code,
      MatchPath.Probabilistic.code,
      MatchPath.LlmAdjudicated.code
    )
    order.map { code =>
      var predicted = 0
      var truePositive = 0
      var falsePositive = 0
      var index = 0
      while (index < pairs.length) {
        val report = pairs(index)._1
        val row = pairs(index)._2
        val isPath = report.path.exists(path => path.code == code)
        if (isPath && report.outcome == MatchOutcome.Accepted) {
          predicted = predicted + 1
          if (row.label == GoldLabel.Same) truePositive = truePositive + 1
          else falsePositive = falsePositive + 1
        }
        index = index + 1
      }
      PathFigures(
        path = code,
        predictedPositive = predicted,
        truePositive = truePositive,
        falsePositive = falsePositive,
        precision = ratio(truePositive, predicted),
        recallShare = ratio(truePositive, totalPositives)
      )
    }
  }

  private def thresholdPoints(
      pairs: Vector[(PairReport, GoldRow)],
      policy: MatchPolicy
  ): Vector[ThresholdPoint] = {
    var totalPositives = 0
    var countIndex = 0
    while (countIndex < pairs.length) {
      if (pairs(countIndex)._2.label == GoldLabel.Same) {
        totalPositives = totalPositives + 1
      }
      countIndex = countIndex + 1
    }
    Scoring
      .sensitivityGrid(policy, SweptAcceptThresholds, SweptRejectThresholds)
      .map { pair =>
        val accept = pair._1
        val reject = pair._2
        var predicted = 0
        var truePositive = 0
        var falsePositive = 0
        var index = 0
        while (index < pairs.length) {
          val report = pairs(index)._1
          val row = pairs(index)._2
          if (report.score >= accept) {
            predicted = predicted + 1
            if (row.label == GoldLabel.Same) truePositive = truePositive + 1
            else falsePositive = falsePositive + 1
          }
          index = index + 1
        }
        ThresholdPoint(
          acceptThreshold = accept,
          rejectThreshold = reject,
          predictedPositive = predicted,
          truePositive = truePositive,
          falsePositive = falsePositive,
          precision = ratio(truePositive, predicted),
          recall = ratio(truePositive, totalPositives)
        )
      }
  }

  private def errorCase(report: PairReport, row: GoldRow): ErrorCase =
    ErrorCase(
      pairKey = report.pairKey,
      score = report.score,
      outcome = if (report.outcome == null) "" else report.outcome.code,
      path = report.path.map(path => path.code).getOrElse(""),
      label = row.label.code,
      features = report.features.values
        .filter(value => value != null)
        .map(value => (value.name, value.value))
    )

  private def figures(
      truePositive: Double,
      falsePositive: Double,
      trueNegative: Double,
      falseNegative: Double
  ): QualityFigures = {
    val precision = ratioOf(truePositive, truePositive + falsePositive)
    val recall = ratioOf(truePositive, truePositive + falseNegative)
    val f1 =
      if (precision + recall == 0.0) 0.0
      else NormalizationNumbers.round6(2.0 * precision * recall / (precision + recall))
    QualityFigures(
      precision = precision,
      recall = recall,
      f1 = f1,
      truePositive = NormalizationNumbers.round6(truePositive),
      falsePositive = NormalizationNumbers.round6(falsePositive),
      trueNegative = NormalizationNumbers.round6(trueNegative),
      falseNegative = NormalizationNumbers.round6(falseNegative)
    )
  }

  private def ratio(numerator: Int, denominator: Int): Double =
    ratioOf(numerator.toDouble, denominator.toDouble)

  private def ratioOf(numerator: Double, denominator: Double): Double =
    if (denominator == 0.0) 0.0 else NormalizationNumbers.round6(numerator / denominator)

  /** The stated scoring model of the sweep, so a reader cannot mistake it for the rule engine. */
  private val scoringModelText: String =
    "score-only sweep: a pair is predicted positive when its score is at or above the swept accept " +
      "threshold; hard rules and adjudication are not re-applied"

  /** Render the report as canonical JSON. */
  def toJson(report: EvaluationReport): String = {
    if (report == null) "null"
    else {
      val fields = Vector[(String, JsonValue)](
        ("status", JsonValue.JString(report.status)),
        ("reason", JsonValue.JString(report.reason)),
        ("policyVersion", JsonValue.JString(report.policyVersion)),
        ("acceptThreshold", number(report.acceptThreshold)),
        ("rejectThreshold", number(report.rejectThreshold)),
        ("samplingDesign", JsonValue.JString(report.samplingDesign)),
        ("scoringModel", JsonValue.JString(report.scoringModel)),
        ("goldLabels", JsonValue.JNumber(report.goldLabels.toString, report.goldLabels.toDouble)),
        ("researcher", summaryJson(report.researcher)),
        ("work", summaryJson(report.work)),
        ("researcherStatus", JsonValue.JString(report.researcherStatus)),
        ("workStatus", JsonValue.JString(report.workStatus)),
        ("researcherMetrics", metricsJson(report.researcherMetrics)),
        ("workMetrics", metricsJson(report.workMetrics))
      )
      StrictJson.Render.render(JsonValue.JObject(fields))
    }
  }

  private def summaryJson(summary: PipelineSummary): JsonValue =
    JsonValue.JObject(
      Vector[(String, JsonValue)](
        ("entityKind", JsonValue.JString(summary.entityKind)),
        ("pairs", JsonValue.JNumber(summary.pairs.toString, summary.pairs.toDouble)),
        ("accepted", JsonValue.JNumber(summary.accepted.toString, summary.accepted.toDouble)),
        ("rejected", JsonValue.JNumber(summary.rejected.toString, summary.rejected.toDouble)),
        ("unresolved", JsonValue.JNumber(summary.unresolved.toString, summary.unresolved.toDouble)),
        ("conflict", JsonValue.JNumber(summary.conflict.toString, summary.conflict.toDouble)),
        ("coverage", number(summary.coverage)),
        ("unresolvedRate", number(summary.unresolvedRate)),
        (
          "byPath",
          JsonValue.JObject(
            summary.byPath.map(entry =>
              (entry._1, JsonValue.JNumber(entry._2.toString, entry._2.toDouble))
            )
          )
        )
      )
    )

  private def metricsJson(metrics: Option[MetricSet]): JsonValue =
    metrics match {
      case None => JsonValue.JNull
      case Some(value) =>
        JsonValue.JObject(
          Vector[(String, JsonValue)](
            ("labelled", JsonValue.JNumber(value.labelled.toString, value.labelled.toDouble)),
            ("evaluated", JsonValue.JNumber(value.evaluated.toString, value.evaluated.toDouble)),
            (
              "unweightedLabels",
              JsonValue.JNumber(value.unweightedLabels.toString, value.unweightedLabels.toDouble)
            ),
            ("raw", figuresJson(value.raw)),
            ("weighted", figuresJson(value.weighted)),
            (
              "confusion",
              JsonValue.JObject(
                Vector[(String, JsonValue)](
                  (
                    "truePositive",
                    JsonValue.JNumber(
                      value.confusion.truePositive.toString,
                      value.confusion.truePositive.toDouble
                    )
                  ),
                  (
                    "falsePositive",
                    JsonValue.JNumber(
                      value.confusion.falsePositive.toString,
                      value.confusion.falsePositive.toDouble
                    )
                  ),
                  (
                    "trueNegative",
                    JsonValue.JNumber(
                      value.confusion.trueNegative.toString,
                      value.confusion.trueNegative.toDouble
                    )
                  ),
                  (
                    "falseNegative",
                    JsonValue.JNumber(
                      value.confusion.falseNegative.toString,
                      value.confusion.falseNegative.toDouble
                    )
                  )
                )
              )
            ),
            (
              "byPath",
              JsonValue.JArray(
                value.byPath.map(path =>
                  JsonValue.JObject(
                    Vector[(String, JsonValue)](
                      ("path", JsonValue.JString(path.path)),
                      (
                        "predictedPositive",
                        JsonValue.JNumber(
                          path.predictedPositive.toString,
                          path.predictedPositive.toDouble
                        )
                      ),
                      (
                        "truePositive",
                        JsonValue.JNumber(path.truePositive.toString, path.truePositive.toDouble)
                      ),
                      (
                        "falsePositive",
                        JsonValue.JNumber(path.falsePositive.toString, path.falsePositive.toDouble)
                      ),
                      ("precision", number(path.precision)),
                      ("recallShare", number(path.recallShare))
                    )
                  )
                )
              )
            ),
            (
              "thresholdSensitivity",
              JsonValue.JArray(
                value.thresholds.map(point =>
                  JsonValue.JObject(
                    Vector[(String, JsonValue)](
                      ("acceptThreshold", number(point.acceptThreshold)),
                      ("rejectThreshold", number(point.rejectThreshold)),
                      (
                        "predictedPositive",
                        JsonValue.JNumber(
                          point.predictedPositive.toString,
                          point.predictedPositive.toDouble
                        )
                      ),
                      (
                        "truePositive",
                        JsonValue.JNumber(point.truePositive.toString, point.truePositive.toDouble)
                      ),
                      (
                        "falsePositive",
                        JsonValue
                          .JNumber(point.falsePositive.toString, point.falsePositive.toDouble)
                      ),
                      ("precision", number(point.precision)),
                      ("recall", number(point.recall))
                    )
                  )
                )
              )
            ),
            (
              "errorAnalysis",
              JsonValue.JObject(
                Vector(
                  ("falsePositive", JsonValue.JArray(value.falsePositives.map(errorJson))),
                  ("falseNegative", JsonValue.JArray(value.falseNegatives.map(errorJson)))
                )
              )
            )
          )
        )
    }

  private def figuresJson(figures: QualityFigures): JsonValue =
    JsonValue.JObject(
      Vector[(String, JsonValue)](
        ("precision", number(figures.precision)),
        ("recall", number(figures.recall)),
        ("f1", number(figures.f1)),
        ("truePositive", number(figures.truePositive)),
        ("falsePositive", number(figures.falsePositive)),
        ("trueNegative", number(figures.trueNegative)),
        ("falseNegative", number(figures.falseNegative))
      )
    )

  private def errorJson(error: ErrorCase): JsonValue =
    JsonValue.JObject(
      Vector[(String, JsonValue)](
        ("pairKey", JsonValue.JString(error.pairKey)),
        ("score", number(error.score)),
        ("outcome", JsonValue.JString(error.outcome)),
        ("path", JsonValue.JString(error.path)),
        ("label", JsonValue.JString(error.label)),
        (
          "features",
          JsonValue.JArray(
            error.features.map(feature =>
              JsonValue.JObject(
                Vector[(String, JsonValue)](
                  ("name", JsonValue.JString(feature._1)),
                  ("value", number(feature._2))
                )
              )
            )
          )
        )
      )
    )

  private def number(value: Double): JsonValue =
    JsonValue.JNumber(NormalizationNumbers.decimal6(value), value)
}
