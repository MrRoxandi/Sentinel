// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.core.model.AuthEvent
import dev.roxandi.sentinel.core.model.AuthState
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.CloseReason
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.Effect
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.policy.Policies
import java.net.InetAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerActorTest {

    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId): Clock = this
        override fun instant(): Instant = Instant.parse("2026-12-07T00:00:00Z")
    }
    private val reducer = AuthReducer({ Policies(challengeTimeout = Duration.ofSeconds(90)) }, clock)
    private val player = PlayerId(UUID.randomUUID())
    private val account = ChannelAccount(ChannelId.DISCORD, "42")

    private fun conn() = ConnectionInfo(
        connectionId = UUID.randomUUID(),
        playerId = player,
        username = "Roxandi",
        address = InetAddress.getByName("203.0.113.7"),
    )

    @Test
    fun `reconnect cancels suspended effects but closes old prompts`() = runTest {
        var delivered = false
        val runner = object : EffectRunner {
            var closed = false
            override suspend fun run(player: PlayerId, effect: Effect): AuthEvent? {
                if (effect is Effect.Hold) {
                    delay(1000)
                    delivered = true
                }
                if (effect is Effect.ClosePrompts) closed = true
                return null
            }
        }
        val actor = PlayerActor(player, backgroundScope, reducer, runner)
        val first = conn()
        actor.offer(AuthEvent.Connect(first))
        actor.offer(AuthEvent.Checked(first, CheckVerdict.ChallengeNeeded(0, setOf("discord"))))
        runCurrent()
        val second = conn()
        actor.offer(AuthEvent.Connect(second))
        actor.offer(AuthEvent.Disconnect(first.connectionId))
        delay(1500)
        assertEquals(AuthState.Checking(second), actor.state.value)
        assertTrue(runner.closed && !delivered)
    }

    @Test
    fun `a decision after a disconnect is ignored`() = runTest {
        val runner = RecordingRunner()
        val actor = PlayerActor(player, this, reducer, runner)
        try {
            val conn = conn()
            actor.offer(AuthEvent.Connect(conn))
            actor.offer(AuthEvent.Checked(conn, CheckVerdict.ChallengeNeeded(0, setOf("discord"))))
            advanceUntilIdle()
            val challenge = (actor.state.value as AuthState.Challenged).challenge

            actor.offer(AuthEvent.Disconnect(conn.connectionId))
            advanceUntilIdle()
            actor.offer(AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
            advanceUntilIdle()

            assertEquals(AuthState.Idle, actor.state.value)
            assertTrue(runner.effects.none { it is Effect.GrantSession })
        } finally {
            actor.close()
        }
    }

    @Test
    fun `queued competing decisions publish only the winner after verification`() = runTest {
        lateinit var actor: PlayerActor
        var stateAtPublication: AuthState? = null
        val runner = RecordingRunner { effect ->
            when (effect) {
                is Effect.GrantSession -> AuthEvent.Granted(effect.challenge.id)
                is Effect.Publish -> {
                    stateAtPublication = actor.state.value
                    null
                }
                else -> null
            }
        }
        actor = PlayerActor(player, this, reducer, runner)
        try {
            val conn = conn()
            actor.offer(AuthEvent.Connect(conn))
            actor.offer(AuthEvent.Checked(conn, CheckVerdict.ChallengeNeeded(0, setOf("discord"))))
            advanceUntilIdle()
            val challenge = (actor.state.value as AuthState.Challenged).challenge

            actor.offer(AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
            actor.offer(AuthEvent.DecisionMade(challenge.id, ChannelAccount(ChannelId.TELEGRAM, "12"), Decision.DENY))
            advanceUntilIdle()

            assertTrue(actor.state.value is AuthState.Verified)
            assertEquals(actor.state.value, stateAtPublication)
            assertEquals(
                SentinelEvent.LoginApproved(player.value, account.channel),
                runner.effects.filterIsInstance<Effect.Publish>().single().event,
            )
            assertTrue((actor.state.value as AuthState.Verified).completedTwoFactor)
            assertTrue(runner.effects.any { it is Effect.GrantSession })
        } finally {
            actor.close()
        }
    }

    @Test
    fun `a rejected grant closes the login`() = runTest {
        val runner = RecordingRunner { effect ->
            when (effect) {
                is Effect.GrantSession -> AuthEvent.GrantRejected(effect.challenge.id, "epoch changed")
                else -> null
            }
        }
        val actor = PlayerActor(player, this, reducer, runner)
        try {
            val conn = conn()
            actor.offer(AuthEvent.Connect(conn))
            actor.offer(AuthEvent.Checked(conn, CheckVerdict.ChallengeNeeded(0, setOf("discord"))))
            advanceUntilIdle()
            val challenge = (actor.state.value as AuthState.Challenged).challenge

            actor.offer(AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
            advanceUntilIdle()

            assertEquals(AuthState.Closed(CloseReason.GRANT_FAILED, conn.connectionId), actor.state.value)
        } finally {
            actor.close()
        }
    }

    @Test
    fun `the scheduled timeout closes the login`() = runTest {
        val runner = RecordingRunner { effect ->
            when (effect) {
                is Effect.ScheduleTimeout -> AuthEvent.Timeout(effect.challenge.id)
                else -> null
            }
        }
        val actor = PlayerActor(player, this, reducer, runner)
        try {
            val conn = conn()
            actor.offer(AuthEvent.Connect(conn))
            actor.offer(AuthEvent.Checked(conn, CheckVerdict.ChallengeNeeded(0, setOf("discord"))))
            advanceUntilIdle()

            assertEquals(AuthState.Closed(CloseReason.TIMEOUT, conn.connectionId), actor.state.value)
        } finally {
            actor.close()
        }
    }

    private class RecordingRunner(
        private val respond: (Effect) -> AuthEvent? = { null },
    ) : EffectRunner {
        val effects = mutableListOf<Effect>()

        override suspend fun run(player: PlayerId, effect: Effect): AuthEvent? {
            effects += effect
            return respond(effect)
        }
    }
}
