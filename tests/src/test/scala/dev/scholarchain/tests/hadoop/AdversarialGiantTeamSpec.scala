package dev.scholarchain.tests.hadoop

import dev.scholarchain.hadoop.dblp.DblpRecordParser
import dev.scholarchain.hadoop.dblp.DblpRecordScanner
import dev.scholarchain.hadoop.job.SyntheticDblpCorpus
import dev.scholarchain.hadoop.pair.PairGenerator

// Adversarial giant teams.
//
// A paper with hundreds of authors is the quadratic blow-up case for pair
// generation: n = 500 is 124,750 pairs. The suite asserts the exact arithmetic
// and the canonical ordering, and deliberately makes no wall-clock assertion:
// timing is environment-dependent and would not be evidence on its own.
class AdversarialGiantTeamSpec extends munit.FunSuite {

  private def mentionIds(count: Int): Vector[String] =
    (0 until count).map(index => "mention-" + ("0000" + index).takeRight(4)).toVector

  private def countOccurrences(text: String, needle: String): Int = {
    var count = 0
    var index = text.indexOf(needle)
    while (index >= 0) {
      count += 1
      index = text.indexOf(needle, index + needle.length)
    }
    count
  }

  private val pairOrdering: Ordering[(String, String)] =
    Ordering.Tuple2(Ordering.String, Ordering.String)

  private def isLexicographicallySorted(pairs: Vector[(String, String)]): Boolean =
    pairs.sliding(2).forall(window => window.size < 2 || pairOrdering.lteq(window(0), window(1)))

  test("pairCount is exactly n choose 2 for the required team sizes") {
    assertEquals(PairGenerator.pairCount(1), 0L)
    assertEquals(PairGenerator.pairCount(2), 1L)
    assertEquals(PairGenerator.pairCount(3), 3L)
    assertEquals(PairGenerator.pairCount(5), 10L)
    assertEquals(PairGenerator.pairCount(100), 4950L)
    assertEquals(PairGenerator.pairCount(500), 124750L)
  }

  test("zero, one and two author teams hit the boundary without a negative count") {
    assertEquals(PairGenerator.pairCount(0), 0L)
    assertEquals(PairGenerator.pairCount(-1), 0L)
    assertEquals(PairGenerator.pairs(Vector.empty).size, 0)
    assertEquals(PairGenerator.pairs(Vector("only")).size, 0)
    assertEquals(PairGenerator.pairs(Vector("b", "a")), Vector(("a", "b")))
  }

  test("a five author team produces ten canonical, sorted pairs") {
    val pairs = PairGenerator.pairs(mentionIds(5))
    assertEquals(pairs.size, 10)
    assertEquals(pairs.map(pair => pair._1.compareTo(pair._2) <= 0).forall(identity), true)
    assert(isLexicographicallySorted(pairs), pairs.toString)
    assertEquals(pairs.distinct.size, 10)
  }

  test("a 500 author team produces 124,750 canonical, sorted, distinct pairs") {
    val mentions = mentionIds(500)
    val pairs = PairGenerator.pairs(mentions)
    // The case must complete at all; its size is the exact arithmetic, not an
    // estimate. No time bound is asserted.
    assertEquals(pairs.size, PairGenerator.pairCount(500).toInt)
    assertEquals(pairs.size, 124750)
    assertEquals(pairs.count(pair => pair._1.compareTo(pair._2) > 0), 0)
    assert(
      isLexicographicallySorted(pairs),
      "the pair vector must be in the reducer's lexicographic order"
    )
    assertEquals(pairs.distinct.size, pairs.size)
    // Canonical order means the pair set is invariant under author reordering.
    assertEquals(PairGenerator.pairs(mentions.reverse), pairs)
  }

  test("the generated corpus has exactly six article elements") {
    val document = SyntheticDblpCorpus.generate(5, 42L, includeGiantTeam = true)
    assertEquals(countOccurrences(document, "<article "), 6)
    assertEquals(countOccurrences(document, "</article>"), 6)
    assertEquals(SyntheticDblpCorpus.articleCount(5, includeGiantTeam = true), 6)
    assertEquals(SyntheticDblpCorpus.articleCount(5, includeGiantTeam = false), 5)
    assert(document.contains(SyntheticDblpCorpus.GiantTeamKey), "giant team key is absent")
    // The corpus is synthetic and must say so: a reserved prefix and a TLD that
    // can never resolve.
    assert(document.contains(SyntheticDblpCorpus.KeyPrefix), document.take(200))
    assert(document.contains("example.invalid"), document.take(200))
  }

  test("the same seed produces the identical document twice") {
    val first = SyntheticDblpCorpus.generate(5, 7L, includeGiantTeam = true)
    val second = SyntheticDblpCorpus.generate(5, 7L, includeGiantTeam = true)
    assertEquals(first, second)
    assertEquals(first.length, second.length)
  }

  test("the generated giant-team article parses to 150 authors and 11,175 pairs") {
    val document = SyntheticDblpCorpus.generate(5, 42L, includeGiantTeam = true)
    val records = AdversarialFixtures.recordXml(DblpRecordScanner.scan(document).toVector)
    assertEquals(records.size, 6)
    val giant = records.filter(_.contains("key=\"" + SyntheticDblpCorpus.GiantTeamKey + "\""))
    assertEquals(giant.size, 1)
    val parsed = DblpRecordParser.parse(giant.head)
    assertEquals(AdversarialFixtures.code(parsed), None)
    assertEquals(SyntheticDblpCorpus.GiantTeamSize, 150)
    assertEquals(parsed.toOption.map(_.authors.size), Some(150))
    assertEquals(PairGenerator.pairCount(parsed.toOption.map(_.authors.size).getOrElse(0)), 11175L)
  }
}
