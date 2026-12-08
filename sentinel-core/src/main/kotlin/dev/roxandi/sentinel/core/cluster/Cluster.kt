// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.cluster

import java.time.Clock
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ClusterEvent(
    val id: UUID,
    val kind: String,
    val payload: String,
    val nodeId: String,
    val createdAt: Instant,
)

/** Database operations behind the cluster lease and event queue. */
interface ClusterStore {
    suspend fun acquire(lease: String, owner: String, ttl: Duration, now: Instant): Boolean
    suspend fun renew(lease: String, owner: String, ttl: Duration, now: Instant): Boolean
    suspend fun release(lease: String, owner: String)
    suspend fun owner(lease: String, now: Instant): String?
    suspend fun enqueue(kind: String, payload: String, nodeId: String, at: Instant): UUID

    /** Events this node has not acknowledged yet; each event is delivered once per node. */
    suspend fun poll(nodeId: String, limit: Int, now: Instant): List<ClusterEvent>

    suspend fun purge(before: Instant): Int
}

/**
 * Lease-based leader election plus a fan-out event queue.
 *
 * The messenger bot must poll exactly once in a network, so channels start only while this
 * node holds the `sentinel-messenger` lease. Events (session revocations and other state
 * changes) are acknowledged per node, so every proxy applies them exactly once.
 */
class ClusterCoordinator(
    private val scope: CoroutineScope,
    private val store: ClusterStore,
    val nodeId: String,
    private val clock: Clock = Clock.systemUTC(),
    private val leaseName: String = "sentinel-messenger",
    private val leaseTtl: Duration = Duration.ofSeconds(30),
    private val renewEvery: Duration = Duration.ofSeconds(10),
) {
    private val _isLeader = MutableStateFlow(false)
    val isLeader: StateFlow<Boolean> = _isLeader.asStateFlow()

    private val jobs = mutableListOf<Job>()

    fun start(onEvent: suspend (ClusterEvent) -> Unit) {
        jobs += scope.launch { leaderLoop() }
        jobs += scope.launch { eventLoop(onEvent) }
    }

    suspend fun publish(kind: String, payload: String): UUID =
        store.enqueue(kind, payload, nodeId, clock.instant())

    private suspend fun leaderLoop() {
        while (scope.isActive) {
            val now = clock.instant()
            // A database hiccup must not end the loop; without the lease this node stands down.
            val elected = runCatching {
                store.acquire(leaseName, nodeId, leaseTtl, now) || store.renew(leaseName, nodeId, leaseTtl, now)
            }.warnOnFailure { "Cluster lease could not be renewed" }.getOrDefault(false)
            if (elected != _isLeader.value) Log.info("Cluster node $nodeId leader=$elected")
            _isLeader.value = elected
            delay(renewEvery.toMillis())
        }
    }

    private suspend fun eventLoop(onEvent: suspend (ClusterEvent) -> Unit) {
        while (scope.isActive) {
            val events = runCatching { store.poll(nodeId, 50, clock.instant()) }
                .warnOnFailure { "Cluster events could not be read" }
                .getOrDefault(emptyList())
            events.forEach { event ->
                Log.debug("cluster") { "event=${event.kind} from=${event.nodeId}" }
                runCatching { onEvent(event) }.warnOnFailure { "Cluster event ${event.kind} failed" }
            }
            delay(1_000)
        }
    }

    fun close() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        _isLeader.value = false
    }
}
