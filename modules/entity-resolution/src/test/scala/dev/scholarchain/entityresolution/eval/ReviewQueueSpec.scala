package dev.scholarchain.entityresolution.eval

import dev.scholarchain.core.domain.MatchOutcome
import dev.scholarchain.entityresolution.evidence.PairReport
import dev.scholarchain.entityresolution.policy.MatchEntityKind
import dev.scholarchain.entityresolution.policy.MatchPath
import dev.scholarchain.entityresolution.policy.MatchPolicy

/** Behavioural specification for [[ReviewQueue]].
  *
  * The queue is a sample, so the properties that matter are the ones a sample can get wrong: every
  * stratum is represented, the selection is reproducible without a random source, the
  * inverse-probability weight is exact, and the row carries enough evidence to be reviewed.
  */
class ReviewQueueSpec extends munit.FunSuite {

  private val Policy: MatchPolicy = MatchPolicy.V1

  private def report(index: Int, score: Double): PairReport =
    PairReportFixture.report(
      MatchEntityKind.Author,
      index,
      score,
      if (score >= Policy.acceptThreshold) MatchOutcome.Accepted else MatchOutcome.Unresolved,
      Some(MatchPath.Probabilistic)
    )

  private def population(): Vector[PairReport] = {
    val high = (0 until 20).map(index => report(index, 0.95))
    val mid = (20 until 60).map(index => report(index, 0.60))
    val low = (60 until 160).map(index => report(index, 0.10))
    (high ++ mid ++ low).toVector
  }

  test("every stratum is sampled and the weights are inverse-probability exact") {
    val queue = ReviewQueue.build(population(), Policy, 5)
    assertEquals(
      queue.stratumSizes,
      Vector(
        ("author/high", 20),
        ("author/mid", 40),
        ("author/low", 100),
        ("work/high", 0),
        ("work/mid", 0),
        ("work/low", 0)
      )
    )
    assertEquals(
      queue.stratumSelected,
      Vector(
        ("author/high", 5),
        ("author/mid", 5),
        ("author/low", 5),
        ("work/high", 0),
        ("work/mid", 0),
        ("work/low", 0)
      )
    )
    assertEquals(queue.size, 15)
    val byStratum = queue.rows.groupBy(row => row.stratum)
    assertEquals(byStratum("high").head.weight, 4.0)
    assertEquals(byStratum("mid").head.weight, 8.0)
    assertEquals(byStratum("low").head.weight, 20.0)
    assert(queue.rows.forall(row => row.stratum.nonEmpty && row.weight > 1.0))
  }

  test("the same input produces the same queue, whatever order it arrives in") {
    val forward = ReviewQueue.build(population(), Policy, 5)
    val reverse = ReviewQueue.build(population().reverse, Policy, 5)
    assertEquals(forward.rows.map(row => row.pairKey), reverse.rows.map(row => row.pairKey))
    assertEquals(forward.rows, reverse.rows)
  }

  test("a stratum smaller than the quota is taken whole and labelled weight 1") {
    val small = Vector(report(0, 0.95), report(1, 0.60), report(2, 0.10))
    val queue = ReviewQueue.build(small, Policy, 80)
    assertEquals(queue.size, 3)
    assert(queue.rows.forall(row => row.weight == 1.0))
  }

  test("a short stratum's deficit is redistributed so the queue still reaches its target") {
    val high = (0 until 5).map(index => report(index, 0.95))
    val mid = (10 until 110).map(index => report(index, 0.60))
    val low = (110 until 210).map(index => report(index, 0.10))
    val queue = ReviewQueue.build((high ++ mid ++ low).toVector, Policy, 10)
    assertEquals(
      queue.stratumSelected,
      Vector(
        ("author/high", 5),
        ("author/mid", 13),
        ("author/low", 12),
        ("work/high", 0),
        ("work/mid", 0),
        ("work/low", 0)
      )
    )
    assertEquals(queue.size, 30)
    val highWeight = queue.rows.filter(row => row.stratum == "high").head.weight
    assertEquals(highWeight, 1.0)
  }

  test("every stratum delivers exactly its quota when the population allows") {
    val high = (0 until 9).map(index => report(index, 0.95))
    val mid = (10 until 2754).map(index => report(index, 0.60))
    val low = (3000 until 11683).map(index => report(index, 0.10))
    val queue = ReviewQueue.build((high ++ mid ++ low).toVector, Policy, 80)
    assertEquals(
      queue.stratumSelected,
      Vector(
        ("author/high", 9),
        ("author/mid", 116),
        ("author/low", 115),
        ("work/high", 0),
        ("work/mid", 0),
        ("work/low", 0)
      )
    )
    assertEquals(queue.size, 240)
  }

  test("quotas never exceed the stratum size and the target is capped by the population") {
    val grouped = Vector(
      ("high", Vector(report(0, 0.95))),
      ("mid", Vector(report(1, 0.60), report(2, 0.60))),
      ("low", Vector(report(3, 0.10)))
    )
    assertEquals(ReviewQueue.allocate(grouped, 5), Vector(1, 2, 1))
    assertEquals(ReviewQueue.allocate(grouped, 0), Vector(0, 0, 0))
  }

  test("a zero quota samples nothing and a null input is empty") {
    assertEquals(ReviewQueue.build(population(), Policy, 0).size, 0)
    assertEquals(ReviewQueue.build(null, Policy, 5).size, 0)
  }

  test("a row carries the evidence a reviewer needs and no label") {
    val queue = ReviewQueue.build(Vector(report(0, 0.95)), Policy, 5)
    val row = queue.rows.head
    assertEquals(row.candidateAId, "sch1:0000a")
    assertEquals(row.candidateBId, "sch1:0000b")
    assertEquals(row.pairKey, "sch1:0000a|sch1:0000b")
    assertEquals(row.displayNameA, "Smith, Jane")
    assert(row.normalizedNameA.nonEmpty)
    assertEquals(row.yearA, Some(1950))
    assertEquals(row.venueA, Some("journal of tests"))
    assertEquals(row.coauthorContextA, Vector("doe john"))
    assert(row.blockKeys.nonEmpty)
    assert(row.features.nonEmpty)
    assertEquals(row.score, 0.95)
    assertEquals(row.proposedOutcome, "ACCEPTED")
    assertEquals(row.proposedPath, "probabilistic")
    assertEquals(row.snapshotId, "samples-2026-10-24")
    assertEquals(row.runId, PairReportFixture.Context.runId)
    assertEquals(row.transformVersion, "er-transform-1")
    assertEquals(row.sourceRecordIdA, "rec-sch1:0000a")
  }

  test("the JSON and CSV renderings are stable and carry the same pair key") {
    val queue = ReviewQueue.build(Vector(report(0, 0.95), report(1, 0.10)), Policy, 5)
    val json = ReviewQueue.toJson(queue.rows.head)
    assert(json.startsWith("{\"pairKey\":\"sch1:0000a|sch1:0000b\""))
    assert(json.contains("\"stratum\":\"high\""))
    assert(json.contains("\"features\":[{\"name\":\""))
    assertEquals(ReviewQueue.toJson(queue.rows.head), json)
    val csv = ReviewQueue.toCsv(queue.rows.head)
    assert(csv.startsWith("sch1:0000a|sch1:0000b,author,sch1:0000a,sch1:0000b"))
    assert(csv.contains(",0.950000,ACCEPTED,probabilistic,high,"))
    assertEquals(splitCsv(csv).length, splitCsv(ReviewQueue.CsvHeader).length)
  }

  /** Split one CSV line, honouring doubled quotes and quoted commas. */
  private def splitCsv(line: String): Vector[String] = {
    val out = Vector.newBuilder[String]
    val current = new StringBuilder
    var quoted = false
    var index = 0
    while (index < line.length) {
      val character = line.charAt(index)
      if (quoted) {
        if (character == '"' && index + 1 < line.length && line.charAt(index + 1) == '"') {
          current.append('"')
          index = index + 1
        } else if (character == '"') {
          quoted = false
        } else {
          current.append(character)
        }
      } else if (character == '"') {
        quoted = true
      } else if (character == ',') {
        val _ = out += current.toString
        current.setLength(0)
      } else {
        current.append(character)
      }
      index = index + 1
    }
    val _ = out += current.toString
    out.result()
  }

  test("a comma or a quote in a value is CSV-quoted, not corrupted") {
    val base = report(0, 0.95)
    val tricky = base.copy(
      memberA = base.memberA.copy(displayName = "Smith, \"Jane\"")
    )
    val csv = ReviewQueue.toCsv(ReviewQueue.build(Vector(tricky), Policy, 5).rows.head)
    assert(csv.contains("\"Smith, \"\"Jane\"\"\""))
  }

  test("stratum edges follow the policy, not a literal") {
    val tight = Policy.copy(acceptThreshold = 0.99, rejectThreshold = 0.90)
    assertEquals(ReviewQueue.stratumOf(report(0, 0.95), tight), ReviewQueue.MidStratum)
    assertEquals(ReviewQueue.stratumOf(report(0, 0.995), tight), ReviewQueue.HighStratum)
    assertEquals(ReviewQueue.stratumOf(report(0, 0.5), tight), ReviewQueue.LowStratum)
  }
}
