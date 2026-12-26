// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.core.model.AuthEvent
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.core.model.AuthState
import dev.roxandi.sentinel.core.model.Effect
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.model.connection
import dev.roxandi.sentinel.core.model.challenge
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Runs the effects of one player's transitions and turns every failure into an event, so a
 * broken database or channel can never leave the state machine waiting forever.
 */
interface EffectRunner {
    suspend fun run(player: PlayerId, effect: Effect): AuthEvent?
}

private fun Any.name(): String = javaClass.simpleName

/** One player, one state, events processed strictly in order. */
class PlayerActor(
    val playerId: PlayerId,
    scope: CoroutineScope,
    private val reducer: AuthReducer,
    private val effects: EffectRunner,
) {
    private val inbox = Channel<AuthEvent>(Channel.UNLIMITED)
    private val _state = MutableStateFlow<AuthState>(AuthState.Idle)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val job: Job = scope.launch(CoroutineName("sentinel-actor-$playerId")) {
        val pending = mutableListOf<Job>()
        var timeout: Job? = null
        for (event in inbox) {
            val previous = _state.value
            val transition = reducer.reduce(previous, event)
            // Class names only: the states and events carry addresses.
            Log.debug("state") {
                "player=${playerId.value} ${previous.name()} + ${event.name()} -> ${transition.state.name()} " +
                    "effects=${transition.effects.map { it.name() }}"
            }
            _state.value = transition.state
            val before = previous.connection()?.connectionId ?: (previous as? AuthState.Closed)?.connectionId
            val after = transition.state.connection()?.connectionId ?: (transition.state as? AuthState.Closed)?.connectionId
            if (before != after) {
                pending.forEach { it.cancel() }
                pending.clear()
            }
            pending.removeAll { it.isCompleted }
            if (previous.challenge()?.id != transition.state.challenge()?.id) timeout?.cancel()
            for (effect in transition.effects) {
                val task = launch {
                    val next = runCatching { effects.run(playerId, effect) }
                        .onFailure { if (it is CancellationException) throw it }
                        .warnOnFailure { "${effect.name()} failed for ${playerId.value}" }
                        .getOrNull()
                    if (next != null) inbox.trySend(next)
                }
                // Cleanup, audit, bans and revocation must survive a reconnect.
                when (effect) {
                    is Effect.ScheduleTimeout -> timeout = task
                    is Effect.Hold, is Effect.Release, is Effect.Kick, is Effect.SendPrompts,
                    is Effect.RequestSecondApproval, is Effect.GrantSession -> pending.add(task)
                    else -> Unit
                }
            }
        }
    }

    /** Never blocks the caller: the inbox is unbounded and the rate limiter is upstream. */
    fun offer(event: AuthEvent): Boolean = inbox.trySend(event).isSuccess

    /** Waits until this connection is verified or refused; already-settled states return at once. */
    suspend fun awaitOutcome(connectionId: UUID): AuthState = state.first { current ->
        (current is AuthState.Verified && current.conn.connectionId == connectionId) ||
            (current is AuthState.Closed && current.connectionId == connectionId)
    }

    fun close() {
        inbox.close()
        job.cancel()
    }
}

/**
 * The only registry of players. An actor stays loaded for [idleTimeout] after its last event
 * and is closed when it leaves, so a disconnected player leaves nothing behind.
 */
class ActorRegistry(
    private val scope: CoroutineScope,
    private val reducer: AuthReducer,
    private val effects: EffectRunner,
    idleTimeout: Duration = Duration.ofMinutes(10),
) {
    private val actors = com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
        .expireAfterAccess(idleTimeout)
        .removalListener<PlayerId, PlayerActor> { _, actor, _ -> actor?.close() }
        .build<PlayerId, PlayerActor>()

    fun actorFor(playerId: PlayerId): PlayerActor = actors.get(playerId) {
        PlayerActor(playerId, scope, reducer, effects)
    }

    fun get(playerId: PlayerId): PlayerActor? = actors.getIfPresent(playerId)

    fun unload(playerId: PlayerId) {
        actors.invalidate(playerId)
    }

    fun size(): Long = actors.estimatedSize()

    fun close() {
        actors.asMap().values.forEach(PlayerActor::close)
        actors.invalidateAll()
    }
}
