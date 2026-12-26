// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.limits

import dev.roxandi.sentinel.core.auth.MutableClock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RateLimiterTest {

    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))

    @Test
    fun `concurrent requests cannot overspend or waste unrelated tokens`() {
        val limiter = RateLimiter<String>(limit = 5, period = Duration.ofSeconds(60), clock = clock)
        Executors.newFixedThreadPool(12).use { pool ->
            val attempts = (1..200).map { i ->
                pool.submit<Boolean> { limiter.tryAcquireAll(listOf("player-$i", "network")) }
            }
            assertEquals(5, attempts.count { it.get() })
            attempts.forEachIndexed { index, result ->
                val left = (1..5).count { limiter.tryAcquire("player-${index + 1}") }
                assertEquals(if (result.get()) 4 else 5, left)
            }
        }
    }

    @Test
    fun `bucket empties and refills`() {
        val limiter = RateLimiter<String>(limit = 2, period = Duration.ofSeconds(60), clock = clock)
        assertTrue(limiter.tryAcquire("a"))
        assertTrue(limiter.tryAcquire("a"))
        assertFalse(limiter.tryAcquire("a"))

        clock.advance(Duration.ofSeconds(30))
        assertTrue(limiter.tryAcquire("a"))
        assertFalse(limiter.tryAcquire("a"))
    }

    @Test
    fun `a refused limit does not spend the other token`() {
        val limiter = RateLimiter<String>(limit = 1, period = Duration.ofSeconds(60), clock = clock)
        assertTrue(limiter.tryAcquire("network"))
        assertFalse(limiter.tryAcquireAll(listOf("player", "network")))
        assertTrue(limiter.tryAcquire("player"))
    }

    @Test
    fun `checking does not spend a token`() {
        val limiter = RateLimiter<String>(limit = 1, period = Duration.ofSeconds(60), clock = clock)
        assertTrue(limiter.hasTokens(listOf("a")))
        assertTrue(limiter.hasTokens(listOf("a")))
        assertTrue(limiter.consume(listOf("a")))
        assertFalse(limiter.hasTokens(listOf("a")))
    }

    @Test
    fun `keys are independent`() {
        val limiter = RateLimiter<String>(limit = 1, period = Duration.ofSeconds(60), clock = clock)
        assertTrue(limiter.tryAcquire("a"))
        assertTrue(limiter.tryAcquire("b"))
        assertFalse(limiter.tryAcquire("a"))
    }
}

