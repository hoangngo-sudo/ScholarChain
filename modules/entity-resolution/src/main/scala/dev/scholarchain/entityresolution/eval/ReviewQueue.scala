package dev.scholarchain.entityresolution.eval

import dev.scholarchain.entityresolution.evidence.MemberView
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPolicy

/** The review queue: a deterministic, stratified sample of real candidate pairs.
  *
  * The sample is drawn from the accepted Phase 4 run, not from a synthetic fixture, because a label
  * set is only useful if the pairs in it are the pairs the matcher actually sees. Stratification
  * guarantees that the human sees confident accepts, the unresolved middle and confident rejects in
  * comparable numbers - a uniform sample of a 14,596-pair run would be almost entirely low-scoring
  * pairs and would say nothing about precision at the accept threshold.
  *
  * Selection is a fixed stride over the stratum's pairs sorted by pair key. There is no random
  * source, so the same run produces the same queue, and the inverse-probability weight
  * `stratumSize / selected` is exact rather than estimated.
  */
object ReviewQueue {

  /** The high-confidence stratum: score at or above the accept threshold. */
  val HighStratum: String = "high"

  /** The unresolved-middle stratum: score inside the band. */
  val MidStratum: String = "mid"

  /** The low-confidence stratum: score below the reject threshold. */
  val LowStratum: String = "low"

  /** The published stratum order. */
  val strata: Vector[String] = Vector(HighStratum, MidStratum, LowStratum)

  /** The entity kinds sampled, in the published order.
    *
    * Researcher and work identity are evaluated separately and each needs its own 200 labels, so a
    * single mixed sample would starve the smaller population: the accepted run has 11,103 author
    * pairs against 333 work pairs, so a mixed stride puts roughly two work pairs in every hundred
    * rows.
    */
  val kinds: Vector[MatchEntityKind] = Vector(MatchEntityKind.Author, MatchEntityKind.Work)

  /** The default number of pairs drawn from each stratum. */
  val DefaultPerStratum: Int = 80

  /** The sampling design stated in every report. */
  val Design: String =
    "stratified per entity kind and per score band (high >= acceptThreshold, mid in band, low < " +
      "rejectThreshold); each kind is asked for perStratum pairs per band and reaches a target of " +
      "perStratum * 3; a band smaller than its quota contributes all of its pairs and the " +
      "shortfall is redistributed in the published band order; weight = band size / sampled in band"

  /** One row of the queue, carrying the evidence and the sampling metadata. */
  final case class Row(
      pairKey: String,
      entityKind: String,
      candidateAId: String,
      candidateBId: String,
      displayNameA: String,
      displayNameB: String,
      normalizedNameA: String,
      normalizedNameB: String,
      initialsA: String,
      initialsB: String,
      orcidA: Option[String],
      orcidB: Option[String],
      openalexAuthorIdA: Option[String],
      openalexAuthorIdB: Option[String],
      dblpAuthorIdA: Option[String],
      dblpAuthorIdB: Option[String],
      workTitleA: String,
      workTitleB: String,
      yearA: Option[Int],
      yearB: Option[Int],
      venueA: Option[String],
      venueB: Option[String],
      coauthorContextA: Vector[String],
      coauthorContextB: Vector[String],
      affiliationA: Option[String],
      affiliationB: Option[String],
      blockKeys: Vector[String],
      features: Vector[(String, Double, Boolean)],
      score: Double,
      proposedOutcome: String,
      proposedPath: String,
      stratum: String,
      weight: Double,
      sourceRecordIdA: String,
      sourceRecordIdB: String,
      snapshotId: String,
      runId: String,
      transformVersion: String
  )

  /** One built queue plus the counts a report needs. */
  final case class Result(
      rows: Vector[Row],
      stratumSizes: Vector[(String, Int)],
      stratumSelected: Vector[(String, Int)]
  ) {

    /** The number of sampled pairs. */
    def size: Int = rows.length
  }

  /** Build the queue from `reports` under `policy`.
    *
    * Each entity kind is sampled on its own: within a kind, each band is asked for `perStratum`
    * pairs, a band that holds fewer pairs contributes all of them, and the shortfall is
    * redistributed one pair at a time, in the published band order, until that kind's target
    * (`perStratum * 3`) is reached or no band has capacity left. Without the per-kind axis a run
    * with few work pairs would put almost none of them in the queue, and work identity could never
    * be evaluated at all.
    */
  def build(reports: Vector[PairReport], policy: MatchPolicy, perStratum: Int): Result = {
    val source = if (reports == null) Vector.empty[PairReport] else reports
    val limit = if (perStratum < 0) 0 else perStratum
    val sizes = Vector.newBuilder[(String, Int)]
    val selected = Vector.newBuilder[(String, Int)]
    val rows = Vector.newBuilder[Row]
    var kindIndex = 0
    while (kindIndex < kinds.length) {
      val kind = kinds(kindIndex)
      val ofKind = source.filter(report => report != null && report.entityKind == kind)
      val grouped = strata.map { stratum =>
        (stratum, ofKind.filter(report => stratumOf(report, policy) == stratum))
      }
      val quotas = allocate(grouped, limit)
      var stratumIndex = 0
      while (stratumIndex < grouped.length) {
        val stratum = grouped(stratumIndex)._1
        val key = kind.code + "/" + stratum
        val members = grouped(stratumIndex)._2
          .sortWith((left, right) => left.pairKey.compareTo(right.pairKey) < 0)
        val quota = quotas(stratumIndex)
        discard(sizes += ((key, members.length)))
        // Floor division, not ceiling: `ceil(n / quota)` can skip one index too many and return
        // `quota - 1` pairs, which would silently undershoot the minimum. Floor division plus the
        // `taken < quota` guard returns exactly `quota` pairs whenever the band holds that many.
        val stride = if (quota == 0) 1 else Math.max(1, members.length / quota)
        val chosen = Vector.newBuilder[PairReport]
        var taken = 0
        var index = 0
        while (index < members.length && taken < quota) {
          discard(chosen += members(index))
          taken = taken + 1
          index = index + stride
        }
        val picked = chosen.result()
        discard(selected += ((key, picked.length)))
        val weight =
          if (picked.isEmpty) 0.0
          else NormalizationNumbers.round6(members.length.toDouble / picked.length.toDouble)
        var rowIndex = 0
        while (rowIndex < picked.length) {
          discard(rows += row(picked(rowIndex), stratum, weight))
          rowIndex = rowIndex + 1
        }
        stratumIndex = stratumIndex + 1
      }
      kindIndex = kindIndex + 1
    }
    Result(rows.result(), sizes.result(), selected.result())
  }

  /** Per-stratum quotas after the shortfall redistribution, in the published stratum order. */
  def allocate(
      grouped: Vector[(String, Vector[PairReport])],
      perStratum: Int
  ): Vector[Int] = {
    val source = if (grouped == null) Vector.empty[(String, Vector[PairReport])] else grouped
    val limit = if (perStratum < 0) 0 else perStratum
    val target = limit * source.length
    var quotas = source.map(entry => Math.min(limit, entry._2.length))
    var remaining = target - quotas.sum
    var progress = true
    while (remaining > 0 && progress) {
      progress = false
      var index = 0
      while (index < quotas.length && remaining > 0) {
        if (quotas(index) < source(index)._2.length) {
          quotas = quotas.updated(index, quotas(index) + 1)
          remaining = remaining - 1
          progress = true
        }
        index = index + 1
      }
    }
    quotas
  }

  /** The score stratum of `report` under `policy`. */
  def stratumOf(report: PairReport, policy: MatchPolicy): String =
    if (report == null || policy == null) LowStratum
    else if (report.score >= policy.acceptThreshold) HighStratum
    else if (report.score < policy.rejectThreshold) LowStratum
    else MidStratum

  /** Render one row as JSON Lines. */
  def toJson(row: Row): String = {
    val fields = Vector[(String, JsonValue)](
      ("pairKey", JsonValue.JString(row.pairKey)),
      ("entityKind", JsonValue.JString(row.entityKind)),
      ("candidateAId", JsonValue.JString(row.candidateAId)),
      ("candidateBId", JsonValue.JString(row.candidateBId)),
      ("displayNameA", JsonValue.JString(row.displayNameA)),
      ("displayNameB", JsonValue.JString(row.displayNameB)),
      ("normalizedNameA", JsonValue.JString(row.normalizedNameA)),
      ("normalizedNameB", JsonValue.JString(row.normalizedNameB)),
      ("initialsA", JsonValue.JString(row.initialsA)),
      ("initialsB", JsonValue.JString(row.initialsB)),
      ("orcidA", optional(row.orcidA)),
      ("orcidB", optional(row.orcidB)),
      ("openalexAuthorIdA", optional(row.openalexAuthorIdA)),
      ("openalexAuthorIdB", optional(row.openalexAuthorIdB)),
      ("dblpAuthorIdA", optional(row.dblpAuthorIdA)),
      ("dblpAuthorIdB", optional(row.dblpAuthorIdB)),
      ("workTitleA", JsonValue.JString(row.workTitleA)),
      ("workTitleB", JsonValue.JString(row.workTitleB)),
      ("yearA", optionalNumber(row.yearA)),
      ("yearB", optionalNumber(row.yearB)),
      ("venueA", optional(row.venueA)),
      ("venueB", optional(row.venueB)),
      ("coauthorContextA", strings(row.coauthorContextA)),
      ("coauthorContextB", strings(row.coauthorContextB)),
      ("affiliationA", optional(row.affiliationA)),
      ("affiliationB", optional(row.affiliationB)),
      ("blockKeys", strings(row.blockKeys)),
      (
        "features",
        JsonValue.JArray(
          row.features.map(feature => featureObject(feature._1, feature._2, feature._3))
        )
      ),
      ("score", number(row.score)),
      ("proposedOutcome", JsonValue.JString(row.proposedOutcome)),
      ("proposedPath", JsonValue.JString(row.proposedPath)),
      ("stratum", JsonValue.JString(row.stratum)),
      ("weight", number(row.weight)),
      ("sourceRecordIdA", JsonValue.JString(row.sourceRecordIdA)),
      ("sourceRecordIdB", JsonValue.JString(row.sourceRecordIdB)),
      ("snapshotId", JsonValue.JString(row.snapshotId)),
      ("runId", JsonValue.JString(row.runId)),
      ("transformVersion", JsonValue.JString(row.transformVersion))
    )
    StrictJson.Render.render(JsonValue.JObject(fields))
  }

  /** The CSV header, in the same column order as [[toCsv]]. */
  val CsvHeader: String =
    "pairKey,entityKind,candidateAId,candidateBId,displayNameA,displayNameB," +
      "normalizedNameA,normalizedNameB,orcidA,orcidB,openalexAuthorIdA,openalexAuthorIdB," +
      "dblpAuthorIdA,dblpAuthorIdB,workTitleA,workTitleB,yearA,yearB,venueA,venueB," +
      "score,proposedOutcome,proposedPath,stratum,weight,blockKeys," +
      "affiliationA,affiliationB,coauthorContextA,coauthorContextB"

  /** Render one row as one CSV line. */
  def toCsv(row: Row): String = {
    val cells = Vector[String](
      row.pairKey,
      row.entityKind,
      row.candidateAId,
      row.candidateBId,
      row.displayNameA,
      row.displayNameB,
      row.normalizedNameA,
      row.normalizedNameB,
      row.orcidA.getOrElse(""),
      row.orcidB.getOrElse(""),
      row.openalexAuthorIdA.getOrElse(""),
      row.openalexAuthorIdB.getOrElse(""),
      row.dblpAuthorIdA.getOrElse(""),
      row.dblpAuthorIdB.getOrElse(""),
      row.workTitleA,
      row.workTitleB,
      row.yearA.map(value => value.toString).getOrElse(""),
      row.yearB.map(value => value.toString).getOrElse(""),
      row.venueA.getOrElse(""),
      row.venueB.getOrElse(""),
      NormalizationNumbers.decimal6(row.score),
      row.proposedOutcome,
      row.proposedPath,
      row.stratum,
      NormalizationNumbers.decimal6(row.weight),
      row.blockKeys.mkString(" "),
      row.affiliationA.getOrElse(""),
      row.affiliationB.getOrElse(""),
      row.coauthorContextA.mkString(" "),
      row.coauthorContextB.mkString(" ")
    )
    cells.map(quoteCsv).mkString(",")
  }

  private def row(report: PairReport, stratum: String, weight: Double): Row = {
    val a = report.memberA
    val b = report.memberB
    val provenance = report.decision.decision.provenance
    Row(
      pairKey = report.pairKey,
      entityKind = report.entityKind.code,
      candidateAId = a.memberId,
      candidateBId = b.memberId,
      displayNameA = a.displayName,
      displayNameB = b.displayName,
      normalizedNameA = a.normalizedName,
      normalizedNameB = b.normalizedName,
      initialsA = a.initials,
      initialsB = b.initials,
      orcidA = a.orcid,
      orcidB = b.orcid,
      openalexAuthorIdA = a.openalexAuthorId,
      openalexAuthorIdB = b.openalexAuthorId,
      dblpAuthorIdA = a.dblpAuthorId,
      dblpAuthorIdB = b.dblpAuthorId,
      workTitleA = a.workTitle,
      workTitleB = b.workTitle,
      yearA = a.year,
      yearB = b.year,
      venueA = a.venue,
      venueB = b.venue,
      coauthorContextA = a.coauthorContext,
      coauthorContextB = b.coauthorContext,
      affiliationA = a.affiliation,
      affiliationB = b.affiliation,
      blockKeys = report.blockKeys,
      features = report.decision.vector.values
        .filter(value => value != null)
        .map(value => (value.name, value.value, value.available)),
      score = report.score,
      proposedOutcome = if (report.outcome == null) "" else report.outcome.code,
      proposedPath = report.path.map(path => path.code).getOrElse(""),
      stratum = stratum,
      weight = weight,
      sourceRecordIdA = a.sourceRecordId,
      sourceRecordIdB = b.sourceRecordId,
      snapshotId = if (provenance == null) "" else provenance.snapshotId,
      runId = report.decision.decision.runId,
      transformVersion = if (provenance == null) "" else provenance.transformVersion
    )
  }

  /** Evaluate `value` for its side effect and drop the result.
    *
    * Scala 2.12 rejects a second `val _ = ...` in one block, and this module is cross-built.
    */
  private def discard(value: Any): Unit = ()

  private def optional(value: Option[String]): JsonValue =
    if (value == null) JsonValue.JNull
    else
      value match {
        case Some(text) => JsonValue.JString(text)
        case None => JsonValue.JNull
      }

  private def optionalNumber(value: Option[Int]): JsonValue =
    if (value == null) JsonValue.JNull
    else
      value match {
        case Some(number) => JsonValue.JNumber(number.toString, number.toDouble)
        case None => JsonValue.JNull
      }

  private def strings(values: Vector[String]): JsonValue =
    if (values == null) JsonValue.JArray(Vector.empty[JsonValue])
    else JsonValue.JArray(values.map(value => JsonValue.JString(value)))

  private def number(value: Double): JsonValue =
    JsonValue.JNumber(NormalizationNumbers.decimal6(value), value)

  private def featureObject(name: String, value: Double, available: Boolean): JsonValue =
    JsonValue.JObject(
      Vector[(String, JsonValue)](
        ("name", JsonValue.JString(name)),
        ("value", number(value)),
        ("available", JsonValue.JBool(available))
      )
    )

  private def quoteCsv(value: String): String = {
    val text = if (value == null) "" else value
    val needsQuoting =
      text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")
    if (needsQuoting) "\"" + text.replace("\"", "\"\"") + "\"" else text
  }
}
