package dev.scholarchain.hadoop.io

import java.nio.charset.StandardCharsets

import org.apache.hadoop.io.Text
import org.apache.hadoop.mapreduce.Partitioner

/** The partitioner every Phase 4 map+reduce job sets explicitly.
  *
  * The default `HashPartitioner` hashes with `Object.hashCode`, and `Text.hashCode` is a
  * content-derived hash that has historically changed between Hadoop minor versions. A run whose
  * partition assignment depends on the library version is not reproducible across clusters, and a
  * report of "which reducer held this key" would not survive an upgrade. This class replaces that
  * with an explicit, version-independent rule:
  *
  * {{{
  * partition = (FNV-1a-64(UTF-8 bytes of key) & 0x7FFFFFFFFFFFFFFF) % numPartitions
  * }}}
  *
  * The properties that matter downstream:
  *
  *   - it is a pure function of the key TEXT and the partition count: no identity hash code, no
  *     JVM, no clock and no random source is involved, so two runs of the same input into the same
  *     reducer count place every key in the same partition;
  *   - equal keys always land in the same partition, which is the only property correctness needs;
  *   - the mask makes the result non-negative, so `%` is a true modulo and never yields a negative
  *     partition for a key whose hash has its sign bit set. `Long.MinValue` is deliberately not
  *     passed through `Math.abs`, which would return it unchanged;
  *   - a single reducer is always partition `0`, and a non-positive count is refused rather than
  *     silently folded into partition `0`, because a job with no reducer indicates a configuration
  *     error the caller must see.
  *
  * Hash choice: FNV-1a over the raw UTF-8 bytes is specified here, in one place, so the partition
  * of a key is reproducible by a reader who has only this file. It is not a cryptographic hash and
  * is not used as one; collision resistance is irrelevant because a collision only co-locates two
  * keys in one reducer, which is exactly what `HashPartitioner` may also do.
  */
class DeterministicTextPartitioner extends Partitioner[Text, Text] {

  override def getPartition(key: Text, value: Text, numPartitions: Int): Int =
    DeterministicTextPartitioner.partitionOf(key, numPartitions)
}

object DeterministicTextPartitioner {

  /** The offset basis of 64-bit FNV-1a. */
  private val FnvOffsetBasis: Long = -3750763034362895579L

  /** The prime of 64-bit FNV-1a. */
  private val FnvPrime: Long = 1099511628211L

  /** The mask that clears the sign bit, so the partition is never negative. */
  private val NonNegativeMask: Long = Long.MaxValue

  /** The stable 64-bit FNV-1a hash of the UTF-8 bytes of `key`; a null key hashes as empty. */
  def hashOf(key: Text): Long = {
    val bytes =
      if (key == null) Array.emptyByteArray else key.toString.getBytes(StandardCharsets.UTF_8)
    var hash = FnvOffsetBasis
    var index = 0
    while (index < bytes.length) {
      hash ^= (bytes(index) & 0xffL)
      hash *= FnvPrime
      index += 1
    }
    hash
  }

  /** The partition of one key, in `[0, numPartitions)`, refusing a non-positive count. */
  def partitionOf(key: Text, numPartitions: Int): Int = {
    if (numPartitions <= 0) {
      throw new IllegalArgumentException(
        "DeterministicTextPartitioner needs at least one partition, got " + numPartitions +
          "; a job with no reducer cannot partition anything"
      )
    }
    if (numPartitions == 1) 0
    else ((hashOf(key) & NonNegativeMask) % numPartitions.toLong).toInt
  }
}
