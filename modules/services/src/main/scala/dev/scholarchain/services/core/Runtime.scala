package dev.scholarchain.services.core

import scala.collection.mutable

/** A token bucket per principal.
  *
  * The limiter is bounded: it keeps at most `capacity` principals. The least recently seen bucket
  * is evicted first, so an attacker cannot grow the map without limit.
  */
final class RateLimiter(permitsPerMinute: Int, clock: () => Long) {

  require(permitsPerMinute > 0, "the rate limit must be positive")

  private final class Bucket(var tokens: Double, var lastRefillMillis: Long)

  private val capacity: Double = permitsPerMinute.toDouble
  private val refillPerMilli: Double = permitsPerMinute.toDouble / 60000.0
  private val buckets = mutable.LinkedHashMap.empty[String, Bucket]
  private val maxPrincipals: Int = math.max(64, permitsPerMinute * 4)

  /** Try to take one permit. */
  def tryAcquire(principal: String): Boolean = synchronized {
    val now = clock()
    val bucket = buckets.remove(principal).getOrElse(new Bucket(capacity, now))
    val elapsed = math.max(0L, now - bucket.lastRefillMillis)
    bucket.tokens = math.min(capacity, bucket.tokens + elapsed.toDouble * refillPerMilli)
    bucket.lastRefillMillis = now
    val acquired = bucket.tokens >= 1.0
    if (acquired) bucket.tokens -= 1.0
    buckets.put(principal, bucket)
    while (buckets.size > maxPrincipals) {
      val eldest = buckets.head._1
      buckets.remove(eldest): Unit
    }
    acquired
  }
}

/** A consecutive-failure circuit breaker.
  *
  * States: `closed` (calls allowed), `open` (calls refused until the cooldown elapses), `half-open`
  * (one probe allowed; success closes, failure re-opens).
  */
final class CircuitBreaker(failureThreshold: Int, cooldownMillis: Long, clock: () => Long) {

  require(failureThreshold > 0, "the failure threshold must be positive")
  require(cooldownMillis >= 0L, "the cooldown must not be negative")

  private var failures: Int = 0
  private var openedAtMillis: Long = -1L
  private var halfOpenProbeInFlight: Boolean = false

  /** Whether the circuit is open right now (a fast-fail check that consumes no probe). */
  def isOpenNow: Boolean = synchronized {
    openedAtMillis >= 0L && (clock() - openedAtMillis) < cooldownMillis
  }

  /** Whether a call may proceed now. */
  def allow(): Boolean = synchronized {
    if (openedAtMillis < 0L) true
    else {
      val elapsed = clock() - openedAtMillis
      if (elapsed < cooldownMillis) false
      else if (halfOpenProbeInFlight) false
      else {
        halfOpenProbeInFlight = true
        true
      }
    }
  }

  def recordSuccess(): Unit = synchronized {
    failures = 0
    openedAtMillis = -1L
    halfOpenProbeInFlight = false
  }

  def recordFailure(): Unit = synchronized {
    failures += 1
    if (openedAtMillis >= 0L || failures >= failureThreshold) {
      openedAtMillis = clock()
      halfOpenProbeInFlight = false
    }
  }

  /** The current state name, for health and metrics only. */
  def state: String = synchronized {
    if (openedAtMillis < 0L) "closed"
    else if (clock() - openedAtMillis < cooldownMillis) "open"
    else "half-open"
  }
}
