// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.limits

import com.github.benmanes.caffeine.cache.Caffeine
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Token bucket over a cache with no manual cleanup.
 *
 * [tryAcquireAll] checks every bucket before spending anything, so a request refused by one
 * limit does not consume another limit's token.
 */
class RateLimiter<K : Any>(
    private val limit: Int,
    private val period: Duration,
    private val clock: Clock = Clock.systemUTC(),
) {
    init {
        require(limit > 0) { "limit must be positive" }
        require(!period.isNegative && !period.isZero) { "period must be positive" }
    }

    private data class Bucket(var tokens: Double, var lastRefill: Instant)

    private val buckets = Caffeine.newBuilder()
        .expireAfterAccess(period.multipliedBy(2))
        .maximumSize(100_000)
        .build<K, Bucket>()

    /** Consumes tokens for [keys]; returns false and consumes nothing when any key is empty. */
    fun tryAcquireAll(keys: Collection<K>): Boolean {
        val unique = keys.distinct()
        if (!hasTokens(unique)) return false
        return consume(unique)
    }

    /** Checks every bucket without spending anything. */
    fun hasTokens(keys: Collection<K>): Boolean {
        val now = clock.instant()
        return keys.distinct().all { key -> refill(key, now).tokens >= 1.0 }
    }

    /** Spends one token per key; call [hasTokens] first to keep a refusal side-effect free. */
    fun consume(keys: Collection<K>): Boolean {
        val now = clock.instant()
        val buckets = keys.distinct().map { key -> refill(key, now) }
        if (buckets.any { it.tokens < 1.0 }) return false
        buckets.forEach { it.tokens -= 1.0 }
        return true
    }

    fun tryAcquire(key: K): Boolean = tryAcquireAll(listOf(key))

    fun reset() = buckets.invalidateAll()

    private fun refill(key: K, now: Instant): Bucket {
        val bucket = buckets.get(key) { Bucket(limit.toDouble(), now) }
        val elapsed = Duration.between(bucket.lastRefill, now)
        if (elapsed > Duration.ZERO) {
            val perMilli = limit.toDouble() / period.toMillis()
            bucket.tokens = (bucket.tokens + elapsed.toMillis() * perMilli).coerceAtMost(limit.toDouble())
            bucket.lastRefill = now
        }
        return bucket
    }
}
