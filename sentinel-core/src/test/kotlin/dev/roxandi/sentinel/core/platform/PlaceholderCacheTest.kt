// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.platform

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaceholderCacheTest {
    @Test
    fun `miss and expiry return blank while a stale refresh cannot repopulate`() = runTest {
        val player = UUID.randomUUID()
        var now = 0L
        var reads = 0
        val delayed = CompletableDeferred<String>()
        val cache = PlaceholderCache(this, { now }) {
            if (++reads == 1) delayed.await() else "current"
        }
        repeat(5) { assertNull(cache[player]) }
        runCurrent()
        assertEquals(1, reads)
        cache.invalidate(player)
        assertNull(cache[player])
        runCurrent()
        delayed.complete("obsolete")
        runCurrent()
        assertEquals("current", cache[player])
        now = 30_000_000_000L
        assertNull(cache[player])
        runCurrent()
        assertEquals(3, reads)
    }

    @Test
    fun `offline player floods cannot enqueue unlimited work`() = runTest {
        var reads = 0
        val cache = PlaceholderCache(this) { ++reads }
        repeat(5000) { assertNull(cache[UUID.randomUUID()]) }
        runCurrent()
        assertEquals(32, reads)
    }
}
