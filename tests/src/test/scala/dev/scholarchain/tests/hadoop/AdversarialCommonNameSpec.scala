package dev.scholarchain.tests.hadoop

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.hadoop.blocking.BlockingConfig
import dev.scholarchain.hadoop.blocking.BlockingInput
import dev.scholarchain.hadoop.blocking.BlockingKeys
import dev.scholarchain.hadoop.ids.NameNormalizer

// Adversarial common name.
//
// The pathological blocking input is not a rare name but the most common one:
// thousands of distinct researchers share one normalised name, so one block key
// carries thousands of members. The cap is the defence against a quadratic
// comparison blow-up, and it must be a hard, deterministic bound.
class AdversarialCommonNameSpec extends munit.FunSuite {

  private val sharedName = "J. Smith"
  private val normalisedName = NameNormalizer.normalizeName(sharedName)
  private val baseKey = "name:DBLP:" + normalisedName
  private val memberCount = 5000
  private val cap = 100

  private val config = BlockingConfig(maxMembersPerBlock = cap)

  // 5,000 distinct mentions that all share the one normalised name. The ids are
  // distinct because two different people with one name are two members; the
  // duplicated-id case is covered separately below. Ids are built by hand so no
  // locale-sensitive formatter is involved.
  private val members: Vector[String] =
    (0 until memberCount).map(index => "mention-" + ("0000" + index).takeRight(4)).toVector

  private def bucketing: dev.scholarchain.hadoop.blocking.BlockBucketing =
    BlockingKeys.bucketBlock(baseKey, members, config) match {
      case Right(value) => value
      case Left(reason) => fail("bucketBlock rejected the fixture: " + reason.code)
    }

  test("differently spelled display names collapse to the one block key") {
    val spellings =
      Vector("J. Smith", "J Smith", "j.  smith", "J.SMITH", "  J. SMITH  ")
    val normalised = spellings.map(NameNormalizer.normalizeName)
    assertEquals(normalised.distinct, Vector(normalisedName))
    assertEquals(normalisedName, "j smith")
    val input = BlockingInput(
      source = SourceType.Dblp,
      normalizedName = normalisedName,
      initials = NameNormalizer.initials(sharedName),
      coauthorContext = Vector.empty,
      title = "",
      year = None,
      venue = None,
      affiliation = None
    )
    val keys = BlockingKeys.keys(input, config).toOption.map(_.map(_.key))
    assertEquals(keys.flatMap(_.headOption), Some(baseKey))
    assertEquals(baseKey, "name:DBLP:j smith")
  }

  test("no bucket holds more than the configured 100 members") {
    val result = bucketing
    assertEquals(result.maxMembersPerBlock, cap)
    assertEquals(result.largestBucketSize <= cap, true, result.largestBucketSize.toString)
    val oversized = result.bucketSizes.filter(entry => entry._2 > cap)
    assertEquals(oversized, Vector.empty[(String, Int)])
  }

  test("the 5,000 members are spread over at least 50 buckets") {
    val result = bucketing
    // ceil(5000 / 100) = 50 is the floor; overflow handling may add more.
    assertEquals(result.bucketCount >= 50, true, result.bucketCount.toString)
    assertEquals(result.bucketSizes.size >= 50, true, result.bucketSizes.size.toString)
    assertEquals(result.bucketCount, result.bucketSizes.size)
  }

  test("the assignment is identical on a second call") {
    val first = bucketing
    val second = bucketing
    assertEquals(first.assignments, second.assignments)
    assertEquals(first.bucketCount, second.bucketCount)
    assertEquals(first.bucketSizes, second.bucketSizes)
  }

  test("every member is assigned exactly once and no bucket is unbounded") {
    val result = bucketing
    assertEquals(result.assignments.size, memberCount)
    assertEquals(result.assignments.map(_.memberId).distinct.size, memberCount)
    assertEquals(result.assignments.map(_.memberId).sorted, members)
    val foreign = result.assignments.filterNot(_.blockKey.startsWith(baseKey + "#"))
    assertEquals(foreign, Vector.empty)
    // The bound is structural, not statistical: the largest bucket is a small
    // fraction of the block and the total is exactly the member count.
    assertEquals(result.bucketSizes.map(_._2).sum, memberCount)
  }

  test("duplicate member ids are collapsed before the cap is applied") {
    // The same mention id 5,000 times is one member, not 5,000 members: the cap
    // counts distinct members, so the block does not fan out on repetition.
    val repeated = Vector.fill(memberCount)("mention-0000")
    val result = BlockingKeys.bucketBlock(baseKey, repeated, config) match {
      case Right(value) => value
      case Left(reason) => fail("bucketBlock rejected the fixture: " + reason.code)
    }
    assertEquals(result.assignments.size, 1)
    assertEquals(result.bucketCount, 1)
    assertEquals(result.largestBucketSize, 1)
  }
}
