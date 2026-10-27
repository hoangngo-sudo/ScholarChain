package dev.scholarchain.hadoop.blocking

import dev.scholarchain.core.domain.SourceType
import dev.scholarchain.core.ids.StableId
import dev.scholarchain.hadoop.contract.BlockKey
import dev.scholarchain.hadoop.contract.BlockKind
import dev.scholarchain.hadoop.contract.ReasonCodes
import dev.scholarchain.hadoop.contract.RejectReason
import dev.scholarchain.hadoop.ids.NameNormalizer

/** Configuration for Phase 4 blocking.
  *
  * `maxMembersPerBlock` is a hard cap enforced by [[BlockingKeys.bucketBlock]], not a soft target.
  * `seed` is an explicit parameter of the overflow rule; there is no randomness and no clock, so a
  * seeded run is reproducible from the seed alone. `includeSource` defaults to `true`, so two
  * sources never share a key by accident; cross-source blocking is an entity-resolution decision
  * and must be requested explicitly.
  */
final case class BlockingConfig(
    maxMembersPerBlock: Int = 500,
    seed: String = "scholarchain-phase-4-b1",
    includeSource: Boolean = true,
    maxKeyChars: Int = 200
)

/** The inputs of one member's blocking keys. Every string is expected to be already normalised; the
  * only normalisation applied here is title/venue/affiliation folding, so a caller cannot
  * accidentally block on case or diacritics.
  */
final case class BlockingInput(
    source: SourceType,
    normalizedName: String,
    initials: String,
    coauthorContext: Vector[String],
    title: String,
    year: Option[Int],
    venue: Option[String],
    affiliation: Option[String]
)

/** One member assigned to one overflow bucket. */
final case class BlockAssignment(memberId: String, blockKey: String)

/** The deterministic bucketing of one block key.
  *
  * `bucketCount` is the smallest count that keeps every bucket at or below
  * `config.maxMembersPerBlock` for this exact member set and seed. `assignments` is sorted by
  * `(blockKey, memberId)`, so the wire output and the counter totals are stable.
  */
final case class BlockBucketing(
    baseKey: String,
    bucketCount: Int,
    maxMembersPerBlock: Int,
    assignments: Vector[BlockAssignment]
) {

  /** Members per bucket, ordered by bucket key. */
  def bucketSizes: Vector[(String, Int)] = {
    val grouped = scala.collection.mutable.LinkedHashMap.empty[String, Int]
    assignments.foreach { assignment =>
      grouped.update(assignment.blockKey, grouped.getOrElse(assignment.blockKey, 0) + 1)
    }
    grouped.toVector.sortBy(_._1)
  }

  /** The largest bucket, `0` when there are no members. */
  def largestBucketSize: Int =
    if (assignments.isEmpty) 0 else bucketSizes.map(_._2).max
}

/** Deterministic, bounded blocking keys.
  *
  * ## Key shapes
  *
  * Every key is `"<kind>:<sourceCode>:<payload>"`, with further `:`-separated payload segments:
  *
  * | Kind          | Shape                                 |
  * |:--------------|:--------------------------------------|
  * | `name`        | `name:DBLP:alice smith`               |
  * | `name-year`   | `name-year:DBLP:alice smith:2021`     |
  * | `initials`    | `initials:DBLP:as`                    |
  * | `coauthor`    | `coauthor:DBLP:alice smith:bc`        |
  * | `title`       | `title:DBLP:protein measurement with` |
  * | `venue`       | `venue:DBLP:journal of biology:2021`  |
  * | `affiliation` | `affiliation:DBLP:university of x`    |
  *
  * A payload component longer than `config.maxKeyChars` is truncated and suffixed with `#` and the
  * first eight hex characters of the component's SHA-256, so truncation never merges two distinct
  * components. The suffix is deterministic.
  *
  * ## Overflow rule
  *
  * [[bucketBlock]] is the cap enforcement point. For `n` distinct member ids and a cap `c`:
  *
  *   1. start with `k = ceil(n / c)` buckets (at least 1);
  *   2. assign member `m` to bucket `floorMod(first 32 bits of SHA-256(seed + U+001F + m), k)`;
  *   3. if any bucket holds more than `c` members, increment `k` and repeat, up to `k = n`.
  *
  * The loop terminates because `k = n` puts exactly one member in each bucket, so the cap is
  * guaranteed rather than hoped for. The rule uses no randomness: the seed is an explicit
  * parameter. `bucketKey = baseKey + "#" + bucketIndex`.
  */
object BlockingKeys {

  /** Generate every blocking key for one member, in [[BlockKind.All]] order. */
  def keys(
      input: BlockingInput,
      config: BlockingConfig = BlockingConfig()
  ): Either[RejectReason, Vector[BlockKey]] = {
    val name = if (input.normalizedName == null) "" else input.normalizedName.trim
    if (name.isEmpty) {
      Left(RejectReason.of(ReasonCodes.BlockingEmptyName, "normalised name is blank"))
    } else {
      val sourceCode = if (config.includeSource) input.source.code else "ALL"
      val boundedName = bound(name, config.maxKeyChars)
      val keys = Vector.newBuilder[BlockKey]

      keys += BlockKey("name:" + sourceCode + ":" + boundedName, BlockKind.Name, input.source)

      input.year.foreach { year =>
        keys += BlockKey(
          "name-year:" + sourceCode + ":" + boundedName + ":" + year,
          BlockKind.NameYear,
          input.source
        )
      }

      val initials = if (input.initials == null) "" else input.initials.trim
      if (initials.nonEmpty) {
        keys += BlockKey(
          "initials:" + sourceCode + ":" + bound(initials, config.maxKeyChars),
          BlockKind.Initials,
          input.source
        )
      }

      val coauthorContext = contextKey(input.coauthorContext)
      if (coauthorContext.nonEmpty) {
        keys += BlockKey(
          "coauthor:" + sourceCode + ":" + boundedName + ":" +
            bound(coauthorContext, config.maxKeyChars),
          BlockKind.Coauthor,
          input.source
        )
      }

      val title = NameNormalizer.normalizeTitle(if (input.title == null) "" else input.title)
      val titleKey = title.split(' ').filter(_.nonEmpty).take(3).mkString(" ")
      if (titleKey.nonEmpty) {
        keys += BlockKey(
          "title:" + sourceCode + ":" + bound(titleKey, config.maxKeyChars),
          BlockKind.Title,
          input.source
        )
      }

      input.venue.map(NameNormalizer.normalizeTitle).filter(_.nonEmpty).foreach { venue =>
        val suffix = input.year.map(year => ":" + year).getOrElse("")
        keys += BlockKey(
          "venue:" + sourceCode + ":" + bound(venue, config.maxKeyChars) + suffix,
          BlockKind.Venue,
          input.source
        )
      }

      input.affiliation
        .map(NameNormalizer.normalizeTitle)
        .filter(_.nonEmpty)
        .foreach { affiliation =>
          keys += BlockKey(
            "affiliation:" + sourceCode + ":" + bound(affiliation, config.maxKeyChars),
            BlockKind.Affiliation,
            input.source
          )
        }

      Right(keys.result())
    }
  }

  /** Split one block into capped buckets.
    *
    * Duplicate member ids are collapsed (a member appears once), because a member assigned to the
    * same block twice is the same member. Blank ids are ignored.
    */
  def bucketBlock(
      baseKey: String,
      members: Vector[String],
      config: BlockingConfig = BlockingConfig()
  ): Either[RejectReason, BlockBucketing] = {
    if (config.maxMembersPerBlock <= 0) {
      Left(
        RejectReason.of(
          ReasonCodes.BlockingInvalidCap,
          "maxMembersPerBlock must be positive"
        )
      )
    } else {
      val distinct =
        members.filter(member => member != null && member.trim.nonEmpty).distinct.sorted
      if (distinct.isEmpty) {
        Right(BlockBucketing(baseKey, 0, config.maxMembersPerBlock, Vector.empty))
      } else {
        val cap = config.maxMembersPerBlock
        var bucketCount = math.max(1, (distinct.size + cap - 1) / cap)
        var buckets = assign(baseKey, distinct, bucketCount, config.seed)
        while (largest(buckets, bucketCount) > cap && bucketCount < distinct.size) {
          bucketCount += 1
          buckets = assign(baseKey, distinct, bucketCount, config.seed)
        }
        Right(BlockBucketing(baseKey, bucketCount, cap, buckets))
      }
    }
  }

  /** The deterministic bucket index of one member id for a fixed bucket count and seed. */
  def bucketIndex(memberId: String, bucketCount: Int, seed: String): Int = {
    if (bucketCount <= 1) {
      0
    } else {
      val digest = StableId.sha256Hex(seed + "\u001f" + memberId)
      val prefix = java.lang.Long.parseLong(digest.substring(0, 8), 16)
      (prefix % bucketCount.toLong).toInt
    }
  }

  /** The bucket key for a base key and index. */
  def bucketKey(baseKey: String, bucketIndex: Int): String = baseKey + "#" + bucketIndex

  private def assign(
      baseKey: String,
      members: Vector[String],
      bucketCount: Int,
      seed: String
  ): Vector[BlockAssignment] =
    members
      .map { member =>
        BlockAssignment(member, bucketKey(baseKey, bucketIndex(member, bucketCount, seed)))
      }
      .sortBy(assignment => (assignment.blockKey, assignment.memberId))

  private def largest(assignments: Vector[BlockAssignment], bucketCount: Int): Int = {
    if (assignments.isEmpty) 0
    else {
      val counts = new Array[Int](bucketCount)
      assignments.foreach { assignment =>
        val index = assignment.blockKey.lastIndexOf('#')
        if (index >= 0) {
          val parsed = assignment.blockKey.substring(index + 1).toInt
          if (parsed >= 0 && parsed < bucketCount) counts(parsed) += 1
        }
      }
      counts.max
    }
  }

  private def contextKey(context: Vector[String]): String =
    context
      .map(entry => NameNormalizer.normalizeName(if (entry == null) "" else entry))
      .filter(_.nonEmpty)
      .map(name => name.codePointAt(0))
      .map(codePoint => new String(Character.toChars(codePoint)))
      .distinct
      .sorted
      .take(2)
      .mkString("-")

  private def bound(value: String, maxChars: Int): String = {
    val limit = if (maxChars > 0) maxChars else 200
    if (value.length <= limit) value
    else value.substring(0, limit) + "#" + StableId.sha256Hex(value).substring(0, 8)
  }
}
