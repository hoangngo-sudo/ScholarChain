package dev.scholarchain.hadoop.pair

class PairGeneratorSpec extends munit.FunSuite {

  private def ids(n: Int): Vector[String] = Vector.tabulate(n)(index => f"m$index%03d")

  private val ordering: Ordering[(String, String)] =
    Ordering.Tuple2(Ordering.String, Ordering.String)

  test("pairCount is n * (n - 1) / 2 and zero below two") {
    val cases = Vector(0 -> 0L, 1 -> 0L, 2 -> 1L, 3 -> 3L, 5 -> 10L, 100 -> 4950L)
    cases.foreach { case (n, expected) =>
      assertEquals(PairGenerator.pairCount(n), expected, "n = " + n)
    }
    assertEquals(PairGenerator.pairCount(-1), 0L)
  }

  test("pairs and orderedPairs have exactly pairCount elements") {
    Vector(0, 1, 2, 3, 5, 100).foreach { n =>
      val mentionIds = ids(n)
      val expected = PairGenerator.pairCount(n)
      assertEquals(PairGenerator.pairs(mentionIds).size.toLong, expected, "n = " + n)
      assertEquals(PairGenerator.orderedPairs(mentionIds).size.toLong, expected, "n = " + n)
      assertEquals(
        PairGenerator.distinctPairs(mentionIds).size.toLong,
        expected,
        "n = " + n
      )
    }
  }

  test("every pair is canonical and the pair vector is sorted") {
    val mentionIds = Vector("m9", "m3", "m7", "m1", "m5", "m2", "m8", "m4", "m6", "m0")
    val pairs = PairGenerator.pairs(mentionIds)
    pairs.foreach { pair =>
      assert(pair._1.compareTo(pair._2) <= 0, "not canonical: " + pair)
    }
    assertEquals(pairs, pairs.sorted(ordering))
  }

  test("orderedPairs reports the input positions of each pair") {
    val ordered = PairGenerator.orderedPairs(Vector("c", "a", "b"))
    assertEquals(ordered.size, 3)

    assertEquals(ordered(0).firstIndex, 0)
    assertEquals(ordered(0).secondIndex, 1)
    assertEquals(ordered(0).firstId, "c")
    assertEquals(ordered(0).secondId, "a")
    assertEquals(ordered(0).mentionAId, "a")
    assertEquals(ordered(0).mentionBId, "c")
    assertEquals(ordered(0).positionA, 1)
    assertEquals(ordered(0).positionB, 0)

    assertEquals(ordered(1).firstIndex, 0)
    assertEquals(ordered(1).secondIndex, 2)
    assertEquals(ordered(1).mentionAId, "b")
    assertEquals(ordered(1).mentionBId, "c")
    assertEquals(ordered(1).positionA, 2)
    assertEquals(ordered(1).positionB, 0)

    assertEquals(ordered(2).firstIndex, 1)
    assertEquals(ordered(2).secondIndex, 2)
    assertEquals(ordered(2).mentionAId, "a")
    assertEquals(ordered(2).mentionBId, "b")
    assertEquals(ordered(2).positionA, 1)
    assertEquals(ordered(2).positionB, 2)
  }

  test("duplicate ids produce duplicate pairs and distinctPairs consolidates them") {
    val mentionIds = Vector("a", "a", "b")
    val pairs = PairGenerator.pairs(mentionIds)
    assertEquals(pairs.size, 3)
    assertEquals(pairs.count(_ == ("a", "a")), 1)
    assertEquals(pairs.count(_ == ("a", "b")), 2)
    assertEquals(PairGenerator.distinctPairs(mentionIds), Vector(("a", "a"), ("a", "b")))
    assertEquals(PairGenerator.orderedPairs(mentionIds).size, 3)
  }

  test("a repeated id pair is preserved, not silently dropped") {
    val mentionIds = Vector("x", "x")
    assertEquals(PairGenerator.pairs(mentionIds), Vector(("x", "x")))
    assertEquals(PairGenerator.distinctPairs(mentionIds), Vector(("x", "x")))
  }

  test("a 500-author team yields 124750 pairs in bounded time") {
    val mentionIds = Vector.tabulate(500)(index => f"mention-$index%03d")
    val startedAt = System.nanoTime()
    val pairs = PairGenerator.pairs(mentionIds)
    val elapsedMillis = (System.nanoTime() - startedAt) / 1000000L
    assertEquals(pairs.size, 124750)
    assertEquals(PairGenerator.pairCount(500), 124750L)
    assertEquals(PairGenerator.orderedPairs(mentionIds).size, 124750)
    assert(elapsedMillis < 5000L, "elapsed ms: " + elapsedMillis)
    assert(pairs.head._1.compareTo(pairs.head._2) <= 0, "not canonical: " + pairs.head)
    assert(
      pairs.last._1.compareTo(pairs.last._2) <= 0,
      "not canonical: " + pairs.last
    )
  }

  test("output is deterministic for a fixed input") {
    val mentionIds = ids(25)
    assertEquals(PairGenerator.pairs(mentionIds), PairGenerator.pairs(mentionIds))
    assertEquals(PairGenerator.orderedPairs(mentionIds), PairGenerator.orderedPairs(mentionIds))
  }

  test("pairCount(65537) is exact and never truncated to an Int") {
    // 65537 * 65536 / 2 = 2,147,516,416, which is one more than Int.MaxValue. The old code called
    // `pairCount(size).toInt` and wrapped to a negative length; the count itself must stay exact.
    assertEquals(PairGenerator.pairCount(65537), 2147516416L)
    assertEquals(PairGenerator.pairCount(65536), 2147450880L)
    assertEquals(PairGenerator.pairCount(500), 124750L)
    assertEquals(PairGenerator.pairCount(Int.MaxValue), 2305843005992468481L)
  }

  test("pairs and orderedPairs refuse a count larger than an Int can index") {
    // Only the ids are allocated: the guard fires before any pair array exists.
    val mentionIds = Vector.tabulate(65537)(index => "m" + index)
    val pairFailure = intercept[IllegalArgumentException](PairGenerator.pairs(mentionIds))
    assert(pairFailure.getMessage.contains("65537"), pairFailure.getMessage)
    assert(pairFailure.getMessage.contains("2147516416"), pairFailure.getMessage)
    assert(pairFailure.getMessage.contains("Int.MaxValue"), pairFailure.getMessage)

    val orderedFailure =
      intercept[IllegalArgumentException](PairGenerator.orderedPairs(mentionIds))
    assert(orderedFailure.getMessage.contains("2147516416"), orderedFailure.getMessage)
  }

  test("a team just under the index bound is still expandable") {
    // 65536 authors is the largest team whose pair count fits an Int.
    val largest = Vector.tabulate(65536)(index => "m" + index)
    assertEquals(PairGenerator.pairCount(largest.size), 2147450880L)
    assert(PairGenerator.pairCount(largest.size) <= Int.MaxValue.toLong)
  }
}
