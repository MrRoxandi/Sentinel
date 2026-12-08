// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.limits

import dev.roxandi.sentinel.core.auth.MutableClock
import java.time.Duration
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RateLimiterTest {

    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))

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

