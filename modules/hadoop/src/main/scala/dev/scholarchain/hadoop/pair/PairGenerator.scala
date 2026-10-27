package dev.scholarchain.hadoop.pair

import scala.collection.mutable.ArrayBuffer

/** Canonical unordered pair generation from an ordered author-mention list.
  *
  * For `n` mentions there are exactly `n * (n - 1) / 2` unordered pairs. The generator is pure and
  * deterministic:
  *
  *   - [[orderedPairs]] walks the input order (`i < j`) and reports each pair's two positions, so
  *     the caller can keep `positionA`/`positionB` and the work's year;
  *   - [[pairs]] returns only the id pairs, with each pair in canonical ascending id order and the
  *     whole vector sorted lexicographically, which is the order the MapReduce reducer writes.
  *
  * Memory: [[pairs]] allocates the output array once and sorts it in place. There is no
  * intermediate collection proportional to `n^2` beyond the output itself, so `n = 500` (124,750
  * pairs) and larger teams are safe until the pair count stops fitting in an `Int` index.
  *
  * Bound: a `Vector` can hold at most `Int.MaxValue` elements, and `pairCount(n)` overflows `Long`
  * nowhere near that (`n = 65,537` already yields 2,147,516,416 pairs). [[pairs]] and
  * [[orderedPairs]] therefore REFUSE a team whose pair count exceeds `Int.MaxValue` with an
  * `IllegalArgumentException` naming the team size and the exact count, instead of truncating with
  * a silent `toInt`. [[pairCount]] itself stays `Long` and stays exact for every `Int` input, so a
  * caller can compute the expansion cost of a team, and reject or cap it, without materialising
  * anything.
  *
  * Duplicate ids are NOT consolidated here. If the same mention id occurs twice, `i < j` still
  * produces a pair `(id, id)`; consolidation is the caller's decision and must be recorded as a
  * duplicate counter, not silently applied. [[distinctPairs]] is provided for callers that have
  * made that decision explicitly.
  */
object PairGenerator {

  /** One generated pair with its input positions and canonical id order.
    *
    * `firstIndex`/`secondIndex` are the author positions of `firstId`/`secondId` in the input
    * vector. `mentionAId <= mentionBId` is the canonical id order.
    */
  final case class OrderedPair(
      firstIndex: Int,
      secondIndex: Int,
      firstId: String,
      secondId: String
  ) {
    def mentionAId: String = if (firstId.compareTo(secondId) <= 0) firstId else secondId

    def mentionBId: String = if (firstId.compareTo(secondId) <= 0) secondId else firstId

    def positionA: Int = if (firstId.compareTo(secondId) <= 0) firstIndex else secondIndex

    def positionB: Int = if (firstId.compareTo(secondId) <= 0) secondIndex else firstIndex
  }

  /** The number of unordered pairs for `n` mentions: `n * (n - 1) / 2`, and zero for `n < 2`. */
  def pairCount(n: Int): Long =
    if (n < 2) 0L else (n.toLong * (n.toLong - 1L)) / 2L

  /** The pair count as an array index, refusing a count that `Int` cannot index.
    *
    * `pairCount(65537)` is 2,147,516,416, which is larger than `Int.MaxValue`; a `toInt` there
    * would wrap negative and make the allocation, or the write loop that follows it, fail in a way
    * that does not name the real cause. The guard is a pure computation over `n`, so it is also the
    * cheapest way for a caller to ask "would expanding this team fit?".
    */
  private def indexableCount(n: Int, operation: String): Int = {
    val count = pairCount(n)
    if (count > Int.MaxValue.toLong) {
      throw new IllegalArgumentException(
        operation + " refuses " + n + " mentions: their " + count + " unordered pairs exceed " +
          "Int.MaxValue (" + Int.MaxValue + ") and cannot be held in one vector. Cap or reject " +
          "the team before expanding it, or call pairCount first to decide"
      )
    }
    count.toInt
  }

  /** Every pair in input order, with positions preserved. */
  def orderedPairs(mentionIds: Vector[String]): Vector[OrderedPair] = {
    val size = mentionIds.size
    val count = indexableCount(size, "orderedPairs")
    val result = new Array[OrderedPair](count)
    var write = 0
    var i = 0
    while (i < size) {
      var j = i + 1
      while (j < size) {
        result(write) = OrderedPair(i, j, mentionIds(i), mentionIds(j))
        write += 1
        j += 1
      }
      i += 1
    }
    result.toVector
  }

  /** Every pair as canonical `(mentionAId, mentionBId)` with `mentionAId <= mentionBId`, sorted
    * lexicographically.
    */
  def pairs(mentionIds: Vector[String]): Vector[(String, String)] = {
    val size = mentionIds.size
    val result = new Array[(String, String)](indexableCount(size, "pairs"))
    var write = 0
    var i = 0
    while (i < size) {
      var j = i + 1
      while (j < size) {
        val first = mentionIds(i)
        val second = mentionIds(j)
        result(write) =
          if (first.compareTo(second) <= 0) (first, second) else (second, first)
        write += 1
        j += 1
      }
      i += 1
    }
    val ordering = Ordering.Tuple2(Ordering.String, Ordering.String)
    scala.util.Sorting.quickSort(result)(ordering)
    result.toVector
  }

  /** The distinct canonical pairs, still lexicographically sorted. Use this only when a caller has
    * explicitly decided to consolidate duplicate mention ids.
    */
  def distinctPairs(mentionIds: Vector[String]): Vector[(String, String)] = {
    val sorted = pairs(mentionIds)
    if (sorted.isEmpty) {
      sorted
    } else {
      val buffer = ArrayBuffer.empty[(String, String)]
      buffer += sorted.head
      var index = 1
      while (index < sorted.size) {
        if (sorted(index) != buffer.last) buffer += sorted(index)
        index += 1
      }
      buffer.toVector
    }
  }
}
