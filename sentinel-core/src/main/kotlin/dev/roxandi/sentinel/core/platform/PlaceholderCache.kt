// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.platform

import com.github.benmanes.caffeine.cache.Caffeine
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Semaphore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A miss never waits. Invalidating a pending future also discards its eventual answer. */
class PlaceholderCache<T : Any>(
    private val scope: CoroutineScope,
    ticker: () -> Long = System::nanoTime,
    private val load: suspend (UUID) -> T,
) {
    private val slots = Semaphore(32)
    private val cache = Caffeine.newBuilder()
        .maximumSize(4096)
        .ticker(ticker)
        .expireAfterWrite(Duration.ofSeconds(30))
        .build<UUID, CompletableFuture<T>>()

    operator fun get(player: UUID): T? {
        cache.getIfPresent(player)?.let { return it.getNow(null) }
        if (!slots.tryAcquire()) return null
        val answer = CompletableFuture<T>()
        if (cache.asMap().putIfAbsent(player, answer) != null) {
            slots.release()
            return null
        }
        scope.launch { answer.complete(load(player)) }.invokeOnCompletion {
            if (!answer.isDone) cache.asMap().remove(player, answer)
            slots.release()
        }
        return null
    }

    fun invalidate(player: UUID) = cache.invalidate(player)
}
