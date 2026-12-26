// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.core.model.AuthEvent
import dev.roxandi.sentinel.core.model.AuthState
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.CloseReason
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.Effect
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.policy.FailurePolicy
import dev.roxandi.sentinel.core.policy.Policies
import java.net.InetAddress
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AuthReducerTest {

    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))
    private var policies = Policies(challengeTimeout = Duration.ofSeconds(90))
    private val reducer = AuthReducer({ policies }, clock)
    private val account = ChannelAccount(ChannelId.DISCORD, "42")
    private val secondAccount = ChannelAccount(ChannelId.DISCORD, "99")
    private val totp = ChannelAccount(ChannelId.TOTP, "42")

    private fun conn(id: UUID = UUID.randomUUID()) = ConnectionInfo(
        connectionId = id,
        playerId = PlayerId(UUID.randomUUID()),
        username = "Roxandi",
        address = InetAddress.getByName("203.0.113.7"),
        targetServer = "lobby",
        clientBrand = "vanilla",
    )

    private fun challenged(second: Boolean = false): Pair<AuthState, dev.roxandi.sentinel.core.model.Challenge> {
        val c = conn()
        val checking = reducer.reduce(AuthState.Idle, AuthEvent.Connect(c)).state
        val result = reducer.reduce(checking, AuthEvent.Checked(c, CheckVerdict.ChallengeNeeded(3, setOf("discord"), second)))
        return result.state to (result.state as AuthState.Challenged).challenge
    }

    @Test
    fun `connect starts checking`() {
        val c = conn()
        val result = reducer.reduce(AuthState.Idle, AuthEvent.Connect(c))
        assertEquals(AuthState.Checking(c), result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `a challenge keeps the country and audits it masked`() {
        val c = conn()
        val checking = reducer.reduce(AuthState.Idle, AuthEvent.Connect(c)).state
        val result = reducer.reduce(
            checking,
            AuthEvent.Checked(c, CheckVerdict.ChallengeNeeded(3, setOf("discord"), false, "FR")),
        )
        assertEquals("FR", (result.state as AuthState.Challenged).challenge.country)
        val audit = result.effects.filterIsInstance<Effect.Audit>().single { it.action == "login.challenge" }
        assertEquals("FR", audit.details["country"])
        assertEquals("203.0.113.x", audit.details["address"])
    }

    @Test
    fun `not required releases the player`() {
        val c = conn()
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(c, CheckVerdict.NotRequired))
        assertEquals(false, (result.state as AuthState.Verified).completedTwoFactor)
        assertEquals(listOf<Effect>(Effect.Release(c)), result.effects)
    }

    @Test
    fun `a bypass releases the player without a session and audits it`() {
        val c = conn()
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(c, CheckVerdict.Bypassed))
        assertEquals(false, (result.state as AuthState.Verified).completedTwoFactor)
        assertTrue(result.effects.contains(Effect.Release(c)))
        assertTrue(result.effects.none { it is Effect.GrantSession })
        assertTrue(result.effects.any { it is Effect.Audit && it.action == "login.bypass" })
        assertTrue(result.effects.none { it is Effect.Publish })
    }

    @Test
    fun `valid session releases and touches the session`() {
        val c = conn()
        val id = UUID.randomUUID()
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(c, CheckVerdict.ValidSession(id, "203.0.113.0/24")))
        assertEquals(false, (result.state as AuthState.Verified).completedTwoFactor)
        assertTrue(result.effects.contains(Effect.Release(c)))
        assertTrue(result.effects.contains(Effect.TouchSession(id, Networks.display(c.address))))
        assertTrue(result.effects.any { it is Effect.Audit && it.action == "login.session" })
        assertTrue(result.effects.none { it is Effect.Publish })
        assertTrue(result.effects.none { it is Effect.NotifyNewAddress })
    }

    @Test
    fun `a session login from a new address releases and sends a notice`() {
        val c = conn()
        val verdict = CheckVerdict.ValidSession(UUID.randomUUID(), "203.0.113.0/24", newAddress = true, country = "DE")
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(c, verdict))
        assertTrue(result.state is AuthState.Verified)
        assertTrue(result.effects.contains(Effect.Release(c)))
        assertTrue(result.effects.contains(Effect.NotifyNewAddress(c, "DE")))
    }

    @Test
    fun `link required kicks with the instructions`() {
        val c = conn()
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(c, CheckVerdict.LinkRequired))
        assertEquals(AuthState.Closed(CloseReason.LINK_REQUIRED, c.connectionId), result.state)
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "auth.link-required" })
    }

    @Test
    fun `banned network kicks with the reason`() {
        val c = conn()
        val result = reducer.reduce(
            AuthState.Checking(c),
            AuthEvent.Checked(c, CheckVerdict.Banned("manual ban", "203.0.113.0/24", null)),
        )
        assertEquals(AuthState.Closed(CloseReason.BANNED, c.connectionId), result.state)
        val kick = result.effects.filterIsInstance<Effect.Kick>().single()
        assertEquals("manual ban", kick.placeholders["reason"])
    }

    @Test
    fun `a frozen account is kicked before the challenge`() {
        val c = conn()
        val result = reducer.reduce(
            AuthState.Checking(c),
            AuthEvent.Checked(c, CheckVerdict.Frozen("stolen")),
        )
        assertEquals(AuthState.Closed(CloseReason.FROZEN, c.connectionId), result.state)
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "auth.frozen" })
    }

    @Test
    fun `access denied kicks with the configured message`() {
        val c = conn()
        val result = reducer.reduce(
            AuthState.Checking(c),
            AuthEvent.Checked(c, CheckVerdict.AccessDenied("access.interview-required")),
        )
        assertEquals(AuthState.Closed(CloseReason.ACCESS_DENIED, c.connectionId), result.state)
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "access.interview-required" })
    }

    @Test
    fun `challenge holds the player and schedules the timeout`() {
        val (state, challenge) = challenged()
        assertEquals(90, Duration.between(challenge.createdAt, challenge.expiresAt).seconds)
        assertTrue(state is AuthState.Challenged)
    }

    @Test
    fun `answer for an old connection is ignored`() {
        val c = conn()
        val other = conn()
        val result = reducer.reduce(AuthState.Checking(c), AuthEvent.Checked(other, CheckVerdict.NotRequired))
        assertEquals(AuthState.Checking(c), result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `storage failure follows the policy`() {
        val c = conn()
        val failure = AuthEvent.CheckFailed(c, RuntimeException("db"))

        policies = Policies(storageFailure = FailurePolicy.ALLOW)
        assertEquals(AuthState.Verified::class, reducer.reduce(AuthState.Checking(c), failure).state::class)

        policies = Policies(storageFailure = FailurePolicy.DENY)
        val denied = reducer.reduce(AuthState.Checking(c), failure)
        assertEquals(AuthState.Closed(CloseReason.UNAVAILABLE, c.connectionId), denied.state)
        assertTrue(denied.effects.any { it is Effect.Kick && it.messageKey == "auth.unavailable" })
    }

    @Test
    fun `approve grants a session for the current challenge`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
        assertTrue(result.state is AuthState.Granting)
        assertEquals(listOf<Effect>(Effect.GrantSession(challenge, false)), result.effects)
    }

    @Test
    fun `approve and trust marks the grant as trusted`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE_AND_TRUST))
        assertEquals(listOf<Effect>(Effect.GrantSession(challenge, true)), result.effects)
    }

    @Test
    fun `winning TOTP approval survives competing callbacks and publishes only on current grant`() {
        val (state, challenge) = challenged()
        val approved = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, totp, Decision.APPROVE))
        assertTrue(approved.effects.none { it is Effect.Publish })
        for (decision in Decision.entries) {
            val late = reducer.reduce(approved.state, AuthEvent.DecisionMade(challenge.id, account, decision))
            assertEquals(approved.state, late.state)
            assertTrue(late.effects.isEmpty())
        }
        assertTrue(reducer.reduce(approved.state, AuthEvent.Granted(ChallengeId.random())).effects.isEmpty())
        val granted = AuthEvent.Granted(challenge.id)
        val disconnected = reducer.reduce(approved.state, AuthEvent.Disconnect(challenge.connection.connectionId))
        assertTrue(reducer.reduce(disconnected.state, granted).effects.isEmpty())
        val verified = reducer.reduce(approved.state, granted)
        assertTrue(verified.state is AuthState.Verified)
        assertEquals(
            SentinelEvent.LoginApproved(challenge.connection.playerId.value, ChannelId.TOTP),
            verified.effects.filterIsInstance<Effect.Publish>().single().event,
        )
        assertTrue(reducer.reduce(verified.state, granted).effects.isEmpty())
    }

    @Test
    fun `denial publishes once and a stale or competing decision publishes nothing`() {
        val (state, challenge) = challenged()
        val deny = AuthEvent.DecisionMade(challenge.id, account, Decision.DENY)
        assertTrue(reducer.reduce(state, deny.copy(challengeId = ChallengeId.random())).effects.isEmpty())
        val denied = reducer.reduce(state, deny)
        assertEquals(
            SentinelEvent.LoginDenied(challenge.connection.playerId.value, account.channel, false),
            denied.effects.filterIsInstance<Effect.Publish>().single().event,
        )
        assertTrue(reducer.reduce(denied.state, deny).effects.isEmpty())
        assertTrue(reducer.reduce(denied.state, deny.copy(by = totp, decision = Decision.APPROVE)).effects.isEmpty())
    }

    @Test
    fun `first approval with four eyes waits for a second admin`() {
        val (state, challenge) = challenged(second = true)
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
        assertTrue(result.state is AuthState.AwaitingApproval)
        assertTrue(result.effects.contains(Effect.RequestSecondApproval(challenge, account)))
        assertTrue(result.effects.none { it is Effect.Publish })
        assertTrue(result.effects.none { it is Effect.GrantSession })
    }

    @Test
    fun `second admin approval grants the session`() {
        val (state, challenge) = challenged(second = true)
        val awaiting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, totp, Decision.APPROVE_AND_TRUST)).state
        val result = reducer.reduce(awaiting, AuthEvent.SecondDecisionMade(challenge.id, secondAccount, Decision.APPROVE))
        assertTrue(result.state is AuthState.Granting)
        assertTrue(result.effects.contains(Effect.GrantSession(challenge, true)))
        assertTrue(result.effects.contains(Effect.CloseSecondApproval(challenge.id, PromptOutcome.APPROVED)))
        assertTrue(result.effects.none { it is Effect.Publish })
        val late = AuthEvent.SecondDecisionMade(challenge.id, secondAccount, Decision.DENY)
        assertTrue(reducer.reduce(result.state, late).effects.isEmpty())
        val verified = reducer.reduce(result.state, AuthEvent.Granted(challenge.id))
        assertEquals(
            SentinelEvent.LoginApproved(challenge.connection.playerId.value, totp.channel, secondAccount.channel),
            verified.effects.filterIsInstance<Effect.Publish>().single().event,
        )
    }

    @Test
    fun `second admin denial closes the login`() {
        val (state, challenge) = challenged(second = true)
        val awaiting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, totp, Decision.APPROVE)).state
        val denial = AuthEvent.SecondDecisionMade(challenge.id, secondAccount, Decision.DENY)
        val result = reducer.reduce(awaiting, denial)
        assertEquals(
            SentinelEvent.LoginDenied(challenge.connection.playerId.value, totp.channel, false, secondAccount.channel),
            result.effects.filterIsInstance<Effect.Publish>().single().event,
        )
        assertTrue(reducer.reduce(result.state, denial).effects.isEmpty())
        assertEquals(AuthState.Closed(CloseReason.DENIED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.CloseSecondApproval(challenge.id, PromptOutcome.DENIED)))
    }

    @Test
    fun `a second decision for a stale challenge is ignored`() {
        val (state, challenge) = challenged(second = true)
        val awaiting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE)).state
        val result = reducer.reduce(awaiting, AuthEvent.SecondDecisionMade(ChallengeId.random(), secondAccount, Decision.APPROVE))
        assertEquals(awaiting, result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `timeout while waiting for the second admin closes the service card`() {
        val (state, challenge) = challenged(second = true)
        val awaiting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE)).state
        val result = reducer.reduce(awaiting, AuthEvent.Timeout(challenge.id))
        assertEquals(AuthState.Closed(CloseReason.TIMEOUT, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.CloseSecondApproval(challenge.id, PromptOutcome.EXPIRED)))
    }

    @Test
    fun `deny closes the challenge and the cards`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.DENY))
        assertEquals(AuthState.Closed(CloseReason.DENIED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.DENIED)))
    }

    @Test
    fun `ban closes the challenge and persists the network ban`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.BAN))
        assertEquals(AuthState.Closed(CloseReason.BANNED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.PersistBan(challenge, account)))
        assertEquals(
            SentinelEvent.LoginDenied(challenge.connection.playerId.value, account.channel, true),
            result.effects.filterIsInstance<Effect.Publish>().single().event,
        )
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.BANNED)))
    }

    @Test
    fun `decision for a stale challenge is ignored`() {
        val (state, _) = challenged()
        val stale = ChallengeId.random()
        val result = reducer.reduce(state, AuthEvent.DecisionMade(stale, account, Decision.APPROVE))
        assertEquals(state, result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `decision after the deadline is a timeout`() {
        val (state, challenge) = challenged()
        clock.advance(Duration.ofSeconds(91))
        val result = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE))
        assertEquals(AuthState.Closed(CloseReason.TIMEOUT, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.EXPIRED)))
        assertTrue(result.effects.none { it is Effect.Publish })
    }

    @Test
    fun `granted releases and closes the cards`() {
        val (state, challenge) = challenged()
        val granting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE)).state
        val result = reducer.reduce(granting, AuthEvent.Granted(challenge.id))
        assertTrue(result.state is AuthState.Verified)
        assertTrue(result.effects.contains(Effect.Release(challenge.connection)))
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.APPROVED)))
    }

    @Test
    fun `rejected grant refuses the login`() {
        val (state, challenge) = challenged()
        val granting = reducer.reduce(state, AuthEvent.DecisionMade(challenge.id, account, Decision.APPROVE)).state
        val result = reducer.reduce(granting, AuthEvent.GrantRejected(challenge.id, "epoch changed"))
        assertEquals(AuthState.Closed(CloseReason.GRANT_FAILED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "auth.grant-failed" })
        assertTrue(result.effects.none { it is Effect.Publish })
    }

    @Test
    fun `timeout closes the challenge`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.Timeout(challenge.id))
        assertEquals(AuthState.Closed(CloseReason.TIMEOUT, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.EXPIRED)))
    }

    @Test
    fun `stale timeout is ignored`() {
        val (state, _) = challenged()
        val result = reducer.reduce(state, AuthEvent.Timeout(ChallengeId.random()))
        assertEquals(state, result.state)
        assertTrue(result.effects.isEmpty())
    }

    @Test
    fun `undelivered cards follow the messenger policy`() {
        val (state, challenge) = challenged()
        val failed = AuthEvent.PromptsFailed(challenge.id)

        policies = Policies(messengerFailure = FailurePolicy.ALLOW)
        assertEquals(AuthState.Verified::class, reducer.reduce(state, failed).state::class)

        policies = Policies(messengerFailure = FailurePolicy.SESSION_ONLY)
        val sessionOnly = reducer.reduce(state, failed)
        assertEquals(AuthState.Closed(CloseReason.UNAVAILABLE, challenge.connection.connectionId), sessionOnly.state)
        assertTrue(sessionOnly.effects.any { it is Effect.Kick && it.messageKey == "auth.no-channel" })

        policies = Policies(messengerFailure = FailurePolicy.DENY)
        assertTrue(reducer.reduce(state, failed).effects.any { it is Effect.Kick && it.messageKey == "auth.unavailable" })
    }

    @Test
    fun `disconnect while challenged returns to idle`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.Disconnect(challenge.connection.connectionId))
        assertEquals(AuthState.Idle, result.state)
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.DISCONNECTED)))
    }

    @Test
    fun `disconnect of another connection is ignored`() {
        val (state, _) = challenged()
        assertEquals(state, reducer.reduce(state, AuthEvent.Disconnect(UUID.randomUUID())).state)
    }

    @Test
    fun `revoke bumps the epoch and kicks an online player`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.Revoke("admin:Roxandi"))
        assertEquals(AuthState.Closed(CloseReason.REVOKED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.contains(Effect.BumpEpoch("admin:Roxandi")))
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "auth.revoked" })
    }

    @Test
    fun `a remote revoke kicks without bumping the epoch again`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.RemoteRevoke("cluster:other"))
        assertEquals(AuthState.Closed(CloseReason.REVOKED, challenge.connection.connectionId), result.state)
        assertTrue(result.effects.any { it is Effect.Kick && it.messageKey == "auth.revoked" })
        assertTrue(result.effects.none { it is Effect.BumpEpoch })
    }

    @Test
    fun `revoke of an offline player only bumps the epoch`() {
        val result = reducer.reduce(AuthState.Idle, AuthEvent.Revoke("admin:Roxandi"))
        assertEquals(AuthState.Closed(CloseReason.REVOKED, null), result.state)
        assertTrue(result.effects.contains(Effect.BumpEpoch("admin:Roxandi")))
        assertTrue(result.effects.none { it is Effect.Kick })
    }

    @Test
    fun `a new connection cancels the old challenge cards`() {
        val (state, challenge) = challenged()
        val result = reducer.reduce(state, AuthEvent.Connect(conn()))
        assertTrue(result.state is AuthState.Checking)
        assertTrue(result.effects.contains(Effect.ClosePrompts(challenge.id, PromptOutcome.CANCELLED)))
    }

    @Test
    fun `duplicate connect for the same connection is ignored`() {
        val c = conn()
        val state = AuthState.Checking(c)
        assertEquals(state, reducer.reduce(state, AuthEvent.Connect(c)).state)
    }
}

class MutableClock(private var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId): Clock = this
    override fun instant(): Instant = now
    fun advance(duration: Duration) {
        now = now.plus(duration)
    }
}





