package dev.scholarchain.hadoop.blocking

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.contract.BlockKey
import dev.scholarchain.hadoop.contract.BlockKind
import dev.scholarchain.hadoop.contract.ReasonCodes

class BlockingKeysSpec extends munit.FunSuite {

  private def input(
      name: String = "alice smith",
      initials: String = "as",
      coauthors: Vector[String] = Vector("Bob Jones", "Carol White"),
      title: String = "Protein Measurement with the Folin Phenol Reagent",
      year: Option[Int] = Some(2021),
      venue: Option[String] = Some("Journal of Biological Chemistry"),
      affiliation: Option[String] = Some("Washington University in St. Louis"),
      source: SourceType = SourceType.Dblp
  ): BlockingInput =
    BlockingInput(
      source = source,
      normalizedName = name,
      initials = initials,
      coauthorContext = coauthors,
      title = title,
      year = year,
      venue = venue,
      affiliation = affiliation
    )

  private def keysOf(
      value: BlockingInput,
      config: BlockingConfig = BlockingConfig()
  ): Vector[BlockKey] =
    BlockingKeys.keys(value, config) match {
      case Right(keys) => keys
      case Left(reason) => fail("unexpected reject: " + reason.code)
    }

  private def keyFor(
      value: BlockingInput,
      kind: String,
      config: BlockingConfig = BlockingConfig()
  ): String =
    keysOf(value, config).find(_.kind == kind).map(_.key).getOrElse(fail("no key of " + kind))

  private def keysRejectCode(
      result: Either[dev.scholarchain.hadoop.contract.RejectReason, Vector[BlockKey]]
  ): String =
    result.left.toOption.map(_.code).getOrElse("ACCEPTED")

  private def bucketRejectCode(
      result: Either[dev.scholarchain.hadoop.contract.RejectReason, BlockBucketing]
  ): String =
    result.left.toOption.map(_.code).getOrElse("ACCEPTED")

  // --- Key shapes ---------------------------------------------------------

  test("every documented key kind is emitted, in BlockKind.All order") {
    val keys = keysOf(input())
    assertEquals(keys.map(_.kind), BlockKind.All)
    assertEquals(
      keys.map(_.key),
      Vector(
        "name:DBLP:alice smith",
        "name-year:DBLP:alice smith:2021",
        "initials:DBLP:as",
        "coauthor:DBLP:alice smith:b-c",
        "title:DBLP:protein measurement with",
        "venue:DBLP:journal of biological chemistry:2021",
        "affiliation:DBLP:washington university in st louis"
      )
    )
    keys.foreach(key => assertEquals(key.source, SourceType.Dblp))
  }

  test("each key carries the source by default") {
    assertEquals(keyFor(input(), BlockKind.Name), "name:DBLP:alice smith")
    assertEquals(
      keyFor(input(source = SourceType.OpenAlex), BlockKind.Name),
      "name:OPENALEX:alice smith"
    )
  }

  test("includeSource = false replaces the source segment with ALL") {
    val config = BlockingConfig(includeSource = false)
    assertEquals(keyFor(input(), BlockKind.Name, config), "name:ALL:alice smith")
    assertEquals(
      keysOf(input(source = SourceType.OpenAlex), config).map(_.key),
      keysOf(input(), config).map(_.key)
    )
  }

  test("optional parts are omitted when absent") {
    val bare = input(
      initials = " ",
      coauthors = Vector("", "  "),
      title = "   ",
      year = None,
      venue = None,
      affiliation = None
    )
    assertEquals(keysOf(bare).map(_.kind), Vector(BlockKind.Name))
  }

  test("key generation is deterministic across calls") {
    assertEquals(keysOf(input()), keysOf(input()))
    assertEquals(keysOf(input(), BlockingConfig()), keysOf(input()))
  }

  // --- Folding ------------------------------------------------------------

  test("title, venue and affiliation are folded before they become payload") {
    val folded = input(
      title = "  PROTEIN, Measurement: with... the Folin  ",
      venue = Some("JOURNAL OF BIOLOGICAL CHEMISTRY"),
      affiliation = Some("Universit\u00e9 de Montr\u00e9al")
    )
    val alreadyFolded = input(
      title = "protein measurement with the folin",
      venue = Some("journal of biological chemistry"),
      affiliation = Some("universite de montreal")
    )
    assertEquals(keyFor(folded, BlockKind.Title), "title:DBLP:protein measurement with")
    assertEquals(
      keyFor(folded, BlockKind.Venue),
      "venue:DBLP:journal of biological chemistry:2021"
    )
    assertEquals(keyFor(folded, BlockKind.Affiliation), "affiliation:DBLP:universite de montreal")
    assertEquals(keysOf(folded), keysOf(alreadyFolded))
  }

  test("the venue key includes the year only when a year is present") {
    assertEquals(
      keyFor(input(year = None), BlockKind.Venue),
      "venue:DBLP:journal of biological chemistry"
    )
  }

  test("the co-author context uses the two smallest distinct initials, sorted") {
    val reversed = input(coauthors = Vector("Carol White", "Bob Jones", "Bob Brown"))
    assertEquals(keyFor(reversed, BlockKind.Coauthor), "coauthor:DBLP:alice smith:b-c")
  }

  // --- Truncation ---------------------------------------------------------

  test("an over-long payload is truncated with a stable, collision-resistant suffix") {
    val config = BlockingConfig(maxKeyChars = 10)
    val first = "alexandra smith"
    val second = "alexandra smyth"
    val firstKey = keyFor(input(name = first), BlockKind.Name, config)
    val secondKey = keyFor(input(name = second), BlockKind.Name, config)
    val firstPayload = first.substring(0, 10) + "#" + StableId.sha256Hex(first).substring(0, 8)

    assertEquals(firstKey, "name:DBLP:" + firstPayload)
    assertNotEquals(firstKey, secondKey)
    assertEquals(keyFor(input(name = first), BlockKind.Name, config), firstKey)
  }

  test("a payload at or below the limit is not truncated") {
    val config = BlockingConfig(maxKeyChars = 12)
    assertEquals(
      keyFor(input(name = "alice smith"), BlockKind.Name, config),
      "name:DBLP:alice smith"
    )
    assertEquals(
      keyFor(input(name = "alice smithx"), BlockKind.Name, config),
      "name:DBLP:alice smithx"
    )
  }

  // --- Rejections ---------------------------------------------------------

  test("a blank or null normalised name is rejected with BLOCKING_EMPTY_NAME") {
    assertEquals(keysRejectCode(BlockingKeys.keys(input(name = ""))), ReasonCodes.BlockingEmptyName)
    assertEquals(
      keysRejectCode(BlockingKeys.keys(input(name = "   "))),
      ReasonCodes.BlockingEmptyName
    )
    assertEquals(
      keysRejectCode(BlockingKeys.keys(input(name = null.asInstanceOf[String]))),
      ReasonCodes.BlockingEmptyName
    )
  }

  // --- Bucketing cap ------------------------------------------------------

  test("bucketBlock enforces the cap for 1, 500, 501 and 5000 members") {
    val cap = 500
    val sizes = Vector(1, 500, 501, 5000)
    sizes.foreach { n =>
      val members = Vector.tabulate(n)(index => f"member-$index%05d")
      val result = BlockingKeys.bucketBlock("name:DBLP:alice smith", members)
      assert(result.isRight, result.toString)
      val bucketing = result.toOption.get
      val clue = "n = " + n
      assertEquals(bucketing.assignments.size, n, clue)
      assertEquals(bucketing.maxMembersPerBlock, cap, clue)
      assertEquals(bucketing.assignments.map(_.memberId).distinct.size, n, clue)
      assertEquals(bucketing.bucketSizes.map(_._2).sum, n, clue)
      assert(
        bucketing.largestBucketSize <= cap,
        clue + " largest " + bucketing.largestBucketSize
      )
      assert(bucketing.bucketCount >= 1, clue)
      assert(bucketing.bucketCount <= n, clue)
      bucketing.assignments.foreach { assignment =>
        assert(
          assignment.blockKey.startsWith(bucketing.baseKey + "#"),
          assignment.blockKey
        )
      }
    }
  }

  test("bucketBlock keeps the smallest documented bucket count for the corner cases") {
    val one = BlockingKeys.bucketBlock("k", Vector("m1")).toOption.get
    assertEquals(one.bucketCount, 1)
    assertEquals(one.largestBucketSize, 1)
    assertEquals(one.assignments, Vector(BlockAssignment("m1", "k#0")))

    val exactlyFull = BlockingKeys
      .bucketBlock(
        "k",
        Vector.tabulate(500)(index => f"m$index%05d")
      )
      .toOption
      .get
    assertEquals(exactlyFull.bucketCount, 1)
    assertEquals(exactlyFull.largestBucketSize, 500)

    val oneOver = BlockingKeys
      .bucketBlock(
        "k",
        Vector.tabulate(501)(index => f"m$index%05d")
      )
      .toOption
      .get
    assertEquals(oneOver.bucketCount, 2)
    assert(oneOver.largestBucketSize <= 500, oneOver.largestBucketSize.toString)
  }

  test("a stricter configured cap is still enforced exactly") {
    val config = BlockingConfig(maxMembersPerBlock = 10)
    val members = Vector.tabulate(501)(index => f"m$index%05d")
    val bucketing = BlockingKeys.bucketBlock("k", members, config).toOption.get
    assertEquals(bucketing.assignments.size, 501)
    assert(bucketing.largestBucketSize <= 10, bucketing.largestBucketSize.toString)
    assert(bucketing.bucketCount >= 51, bucketing.bucketCount.toString)
  }

  test("bucket assignment is deterministic across calls") {
    val members = Vector.tabulate(777)(index => f"m$index%05d")
    val first = BlockingKeys.bucketBlock("k", members).toOption.get
    val second = BlockingKeys.bucketBlock("k", members).toOption.get
    assertEquals(first, second)
    assertEquals(first.assignments, second.assignments)
  }

  test("bucketIndex and bucketKey are deterministic") {
    val seed = BlockingConfig().seed
    assertEquals(BlockingKeys.bucketIndex("m1", 7, seed), BlockingKeys.bucketIndex("m1", 7, seed))
    assert(BlockingKeys.bucketIndex("m1", 7, seed) >= 0)
    assert(BlockingKeys.bucketIndex("m1", 7, seed) < 7)
    assertEquals(BlockingKeys.bucketIndex("m1", 1, seed), 0)
    assertEquals(BlockingKeys.bucketKey("base", 3), "base#3")
  }

  test("duplicate, blank and null members are collapsed and ignored") {
    val members = Vector("m1", "m1", "", "   ", null.asInstanceOf[String], "m2")
    val bucketing = BlockingKeys.bucketBlock("k", members).toOption.get
    assertEquals(bucketing.assignments.size, 2)
    assertEquals(bucketing.assignments.map(_.memberId).sorted, Vector("m1", "m2"))
    assertEquals(bucketing.largestBucketSize, 2)
  }

  test("an empty member set yields an empty bucketing") {
    val bucketing = BlockingKeys.bucketBlock("k", Vector.empty).toOption.get
    assertEquals(bucketing.baseKey, "k")
    assertEquals(bucketing.bucketCount, 0)
    assertEquals(bucketing.assignments, Vector.empty[BlockAssignment])
    assertEquals(bucketing.largestBucketSize, 0)
    assertEquals(bucketing.bucketSizes, Vector.empty[(String, Int)])
  }

  test("a non-positive cap is rejected with BLOCKING_INVALID_CAP") {
    val zero = BlockingKeys.bucketBlock("k", Vector("m1"), BlockingConfig(maxMembersPerBlock = 0))
    assertEquals(bucketRejectCode(zero), ReasonCodes.BlockingInvalidCap)
    val negative =
      BlockingKeys.bucketBlock("k", Vector("m1"), BlockingConfig(maxMembersPerBlock = -5))
    assertEquals(bucketRejectCode(negative), ReasonCodes.BlockingInvalidCap)
  }
}
