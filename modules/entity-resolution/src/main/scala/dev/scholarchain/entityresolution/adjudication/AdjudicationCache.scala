package dev.scholarchain.entityresolution.adjudication

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

import dev.scholarchain.entityresolution.features.FeatureNames
import dev.scholarchain.entityresolution.features.FeatureValue
import dev.scholarchain.entityresolution.features.FeatureVector
import dev.scholarchain.entityresolution.json.JsonValue
import dev.scholarchain.entityresolution.json.StrictJson
import dev.scholarchain.entityresolution.normalize.NormalizationNumbers
import dev.scholarchain.entityresolution.policy.MatchEntityKind

/** An immutable, deterministic cache of adjudication answers.
  *
  * The cache is a value, not a service: `put` returns a new cache, so a run decides exactly which
  * answers it carries forward and a test can assert on a cache without touching a global. Entries
  * are keyed by the content address of the question, so a response is reused only for a question
  * that is byte-identical in pair ids, policy version, prompt version, model version and feature
  * values.
  */
final class AdjudicationCache private (private val entries: Map[String, AdjudicationResponse]) {

  /** The cached answer for `key`, or `None`. */
  def get(key: String): Option[AdjudicationResponse] =
    if (key == null) None else entries.get(key)

  /** The cached answer for `request`, or `None`. */
  def get(request: AdjudicationRequest): Option[AdjudicationResponse] =
    get(AdjudicationCache.keyOf(request))

  /** True when `key` is cached. */
  def contains(key: String): Boolean = key != null && entries.contains(key)

  /** A new cache with `response` stored under `key`; a `null` response is ignored. */
  def put(key: String, response: AdjudicationResponse): AdjudicationCache =
    if (key == null || response == null) this
    else new AdjudicationCache(entries + ((key, response)))

  /** The number of cached answers. */
  def size: Int = entries.size

  /** True when no answer is cached. */
  def isEmpty: Boolean = entries.isEmpty

  /** Every entry, sorted by key, so a report over the cache is byte-stable. */
  def entriesSnapshot: Vector[(String, AdjudicationResponse)] =
    entries.toVector.sortWith((left, right) => left._1.compareTo(right._1) < 0)
}

object AdjudicationCache {

  /** The empty cache. */
  val Empty: AdjudicationCache = new AdjudicationCache(Map.empty[String, AdjudicationResponse])

  /** A cache holding `entries`; a later entry with the same key wins. */
  def fromEntries(entries: Vector[(String, AdjudicationResponse)]): AdjudicationCache = {
    val source = if (entries == null) Vector.empty[(String, AdjudicationResponse)] else entries
    var cache = Empty
    var index = 0
    while (index < source.length) {
      val entry = source(index)
      if (entry != null) {
        cache = cache.put(entry._1, entry._2)
      }
      index += 1
    }
    cache
  }

  /** The canonical JSON of the question, with features in the published fixed order.
    *
    * Feature values render with exactly six decimals, so two mathematically equal vectors produce
    * identical bytes and one differing digit produces a different key. A feature name outside the
    * published order is appended in ascending name order rather than dropped: dropping it would
    * make two different questions share a key, which is worse than a key that no other build
    * produces.
    */
  def canonicalText(request: AdjudicationRequest): String =
    if (request == null) "null"
    else {
      val fields = Vector[(String, JsonValue)](
        ("candidateAId", JsonValue.JString(text(request.candidateAId))),
        ("candidateBId", JsonValue.JString(text(request.candidateBId))),
        ("policyVersion", JsonValue.JString(text(request.policyVersion))),
        ("promptVersion", JsonValue.JString(text(request.promptVersion))),
        ("modelVersion", JsonValue.JString(text(request.modelVersion))),
        ("features", JsonValue.JArray(featureObjects(request)))
      )
      StrictJson.Render.render(JsonValue.JObject(fields))
    }

  /** The cache key of `request`: lowercase SHA-256 of [[canonicalText]]. */
  def keyOf(request: AdjudicationRequest): String =
    sha256Hex(canonicalText(request))

  /** Lowercase hexadecimal SHA-256 of the UTF-8 encoding of `value`. */
  def sha256Hex(value: String): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest(if (value == null) Array.emptyByteArray else value.getBytes(UTF_8))
    val out = new StringBuilder(bytes.length * 2)
    var index = 0
    while (index < bytes.length) {
      val unsigned = bytes(index) & 0xff
      out.append(HexDigits.charAt(unsigned >>> 4))
      out.append(HexDigits.charAt(unsigned & 0x0f))
      index += 1
    }
    out.toString
  }

  private val UTF_8: java.nio.charset.Charset = StandardCharsets.UTF_8

  private val HexDigits: String = "0123456789abcdef"

  private def text(value: String): String = if (value == null) "" else value

  private def featureObjects(request: AdjudicationRequest): Vector[JsonValue] = {
    val values = firstOccurrencePerName(request.features)
    val ordered = fixedOrder(request.entityKind).filter(name => values.contains(name))
    val extras = values.keys.filterNot(name => ordered.contains(name)).toVector.sorted
    (ordered ++ extras).map { name =>
      val rounded = NormalizationNumbers.round6(values.getOrElse(name, 0.0))
      JsonValue.JObject(
        Vector[(String, JsonValue)](
          ("name", JsonValue.JString(name)),
          ("value", JsonValue.JNumber(NormalizationNumbers.decimal6(rounded), rounded))
        )
      )
    }
  }

  private def fixedOrder(kind: MatchEntityKind): Vector[String] =
    if (kind == MatchEntityKind.Work) FeatureNames.WorkFixedOrder
    else FeatureNames.AuthorFixedOrder

  private def firstOccurrencePerName(vector: FeatureVector): Map[String, Double] = {
    if (vector == null || vector.values == null) Map.empty[String, Double]
    else {
      var out = Map.empty[String, Double]
      var index = 0
      while (index < vector.values.length) {
        val feature: FeatureValue = vector.values(index)
        if (feature != null && feature.name != null && !out.contains(feature.name)) {
          out = out + ((feature.name, NormalizationNumbers.round6(feature.value)))
        }
        index += 1
      }
      out
    }
  }
}
