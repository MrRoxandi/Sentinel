// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.core.model.AuthEvent
import dev.roxandi.sentinel.core.model.AuthState
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.CloseReason
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.Effect
import dev.roxandi.sentinel.core.model.Transition
import dev.roxandi.sentinel.core.model.challenge
import dev.roxandi.sentinel.core.model.connection
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.policy.FailurePolicy
import dev.roxandi.sentinel.core.policy.Policies
import java.time.Clock

/**
 * The whole login decision, as a pure function of the current state and one event.
 *
 * Stale events (a decision or a timeout for an earlier challenge, an answer for an earlier
 * connection) never change the state and never produce effects. Everything that touches the
 * database, a channel or the platform is returned as an [Effect] and runs after the caller
 * has committed [Transition.state].
 */
class AuthReducer(
    private val policies: () -> Policies,
    private val clock: Clock,
) {

    fun reduce(state: AuthState, event: AuthEvent): Transition = when (event) {
        is AuthEvent.Connect -> connect(state, event)
        is AuthEvent.Checked -> checked(state, event)
        is AuthEvent.CheckFailed -> checkFailed(state, event)
        is AuthEvent.DecisionMade -> decided(state, event)
        is AuthEvent.SecondDecisionMade -> secondDecision(state, event)
        is AuthEvent.SecondApprovalFailed -> secondApprovalFailed(state, event)
        is AuthEvent.Granted -> granted(state, event)
        is AuthEvent.GrantRejected -> grantRejected(state, event)
        is AuthEvent.PromptsFailed -> promptsFailed(state, event)
        is AuthEvent.Timeout -> timeout(state, event)
        is AuthEvent.Disconnect -> disconnect(state, event)
        is AuthEvent.Revoke -> revoke(state, event)
        is AuthEvent.RemoteRevoke -> remoteRevoke(state, event)
    }

    private fun connect(state: AuthState, event: AuthEvent.Connect): Transition {
        val previous = state.connection()
        if (state is AuthState.Checking && previous?.connectionId == event.conn.connectionId) {
            return Transition(state)
        }
        val effects = state.challenge()
            ?.let { listOf(Effect.ClosePrompts(it.id, PromptOutcome.CANCELLED)) }
            .orEmpty()
        return Transition(AuthState.Checking(event.conn), effects)
    }

    private fun checked(state: AuthState, event: AuthEvent.Checked): Transition {
        val checking = state as? AuthState.Checking ?: return Transition(state)
        if (checking.conn.connectionId != event.conn.connectionId) return Transition(state)

        val conn = event.conn
        return when (val verdict = event.verdict) {
            CheckVerdict.NotRequired -> verified(conn)
            CheckVerdict.LinkRequired -> close(
                conn = conn,
                reason = CloseReason.LINK_REQUIRED,
                messageKey = "auth.link-required",
                challengeId = null,
                outcome = null,
                audit = "login.link-required",
            )

            is CheckVerdict.ValidSession -> Transition(
                AuthState.Verified(conn, clock.instant()),
                buildList {
                    add(Effect.Release(conn))
                    add(Effect.TouchSession(verdict.sessionId, Networks.display(conn.address)))
                    add(Effect.Audit("login.session", mapOf("address" to Networks.masked(conn.address))))
                    if (verdict.newAddress) add(Effect.NotifyNewAddress(conn, verdict.country))
                },
            )

            is CheckVerdict.Banned -> Transition(
                AuthState.Closed(CloseReason.BANNED, conn.connectionId),
                listOf(
                    Effect.Kick(conn, "auth.banned", buildMap {
                        put("reason", verdict.reason)
                        put("network", verdict.network)
                        verdict.expiresAt?.let { put("date", it.toString()) }
                    }),
                    Effect.Audit("login.banned", mapOf("network" to verdict.network, "address" to Networks.masked(conn.address))),
                ),
            )

            is CheckVerdict.ChallengeNeeded -> challenged(conn, verdict)

            is CheckVerdict.Frozen -> Transition(
                AuthState.Closed(CloseReason.FROZEN, conn.connectionId),
                listOf(
                    Effect.Kick(conn, "auth.frozen", mapOf("reason" to (verdict.reason ?: "-"))),
                    Effect.Audit("login.frozen", mapOf("address" to Networks.masked(conn.address))),
                ),
            )

            CheckVerdict.Bypassed -> Transition(
                AuthState.Verified(conn, clock.instant()),
                listOf(Effect.Release(conn), Effect.Audit("login.bypass", mapOf("address" to Networks.masked(conn.address)))),
            )

            is CheckVerdict.AccessDenied -> close(
                conn = conn,
                reason = CloseReason.ACCESS_DENIED,
                messageKey = verdict.messageKey,
                challengeId = null,
                outcome = null,
                audit = "login.access-denied",
            )
        }
    }

    private fun challenged(conn: ConnectionInfo, verdict: CheckVerdict.ChallengeNeeded): Transition {
        val now = clock.instant()
        val challenge = Challenge(
            id = ChallengeId.random(),
            connection = conn,
            accountEpoch = verdict.accountEpoch,
            createdAt = now,
            expiresAt = now.plus(policies().challengeTimeout),
            secondApproval = verdict.secondApproval,
            country = verdict.country,
        )
        return Transition(
            AuthState.Challenged(challenge),
            listOf(
                Effect.Hold(challenge),
                Effect.SendPrompts(challenge),
                Effect.ScheduleTimeout(challenge),
                Effect.Audit(
                    "login.challenge",
                    mapOf(
                        "country" to (verdict.country ?: "-"),
                        "address" to Networks.masked(conn.address),
                    ),
                ),
            ),
        )
    }

    private fun checkFailed(state: AuthState, event: AuthEvent.CheckFailed): Transition {
        val conn = state.connection()
        if (conn?.connectionId != event.conn.connectionId) return Transition(state)
        return when (policies().storageFailure) {
            FailurePolicy.ALLOW -> verified(event.conn)
            FailurePolicy.SESSION_ONLY, FailurePolicy.DENY -> close(
                conn = event.conn,
                reason = CloseReason.UNAVAILABLE,
                messageKey = "auth.unavailable",
                challengeId = null,
                outcome = null,
                audit = "login.unavailable",
            )
        }
    }

    private fun decided(state: AuthState, event: AuthEvent.DecisionMade): Transition {
        val challenged = state as? AuthState.Challenged ?: return Transition(state)
        val challenge = challenged.challenge
        if (challenge.id != event.challengeId) return Transition(state)
        if (clock.instant().isAfter(challenge.expiresAt)) return expire(state, challenge)

        return when (event.decision) {
            Decision.APPROVE, Decision.APPROVE_AND_TRUST -> {
                val trust = event.decision == Decision.APPROVE_AND_TRUST
                if (challenge.secondApproval) {
                    Transition(
                        AuthState.AwaitingApproval(challenge, trust, event.by),
                        listOf(
                            Effect.RequestSecondApproval(challenge, event.by),
                            Effect.Audit("login.second-requested", mapOf("by" to event.by.id)),
                        ),
                    )
                } else {
                    Transition(
                        AuthState.Granting(challenge, trust, event.by.channel),
                        listOf(Effect.GrantSession(challenge, trust)),
                    )
                }
            }

            Decision.DENY -> close(
                conn = challenge.connection,
                reason = CloseReason.DENIED,
                messageKey = "auth.denied",
                challengeId = challenge.id,
                outcome = PromptOutcome.DENIED,
                audit = "login.denied",
                denial = SentinelEvent.LoginDenied(challenge.connection.playerId.value, event.by.channel, false),
            )

            Decision.BAN -> Transition(
                AuthState.Closed(CloseReason.BANNED, challenge.connection.connectionId),
                listOf(
                    Effect.Kick(challenge.connection, "auth.banned"),
                    Effect.ClosePrompts(challenge.id, PromptOutcome.BANNED),
                    Effect.PersistBan(challenge, event.by),
                    Effect.Publish(SentinelEvent.LoginDenied(challenge.connection.playerId.value, event.by.channel, true)),
                    Effect.Audit("login.banned", mapOf("channel" to event.by.channel.value)),
                ),
            )
        }
    }

    private fun secondDecision(state: AuthState, event: AuthEvent.SecondDecisionMade): Transition {
        val awaiting = state as? AuthState.AwaitingApproval ?: return Transition(state)
        val challenge = awaiting.challenge
        if (challenge.id != event.challengeId) return Transition(state)
        if (clock.instant().isAfter(challenge.expiresAt)) return expire(state, challenge)

        return when (event.decision) {
            Decision.APPROVE, Decision.APPROVE_AND_TRUST -> Transition(
                AuthState.Granting(challenge, awaiting.trust, awaiting.by.channel, event.by.channel),
                listOf(
                    Effect.ResolveApproval(challenge.id, "APPROVED", event.by),
                    Effect.CloseSecondApproval(challenge.id, PromptOutcome.APPROVED),
                    Effect.GrantSession(challenge, awaiting.trust),
                    Effect.Audit("login.second-approved", mapOf("by" to event.by.id)),
                ),
            )

            Decision.DENY, Decision.BAN -> Transition(
                AuthState.Closed(CloseReason.DENIED, challenge.connection.connectionId),
                listOf(
                    Effect.Kick(challenge.connection, "auth.denied"),
                    Effect.ClosePrompts(challenge.id, PromptOutcome.DENIED),
                    Effect.CloseSecondApproval(challenge.id, PromptOutcome.DENIED),
                    Effect.ResolveApproval(challenge.id, "DENIED", event.by),
                    Effect.Publish(
                        SentinelEvent.LoginDenied(challenge.connection.playerId.value, awaiting.by.channel, false, event.by.channel),
                    ),
                    Effect.Audit("login.second-denied", mapOf("by" to event.by.id)),
                ),
            )
        }
    }

    private fun secondApprovalFailed(state: AuthState, event: AuthEvent.SecondApprovalFailed): Transition {
        val awaiting = state as? AuthState.AwaitingApproval ?: return Transition(state)
        if (awaiting.challenge.id != event.challengeId) return Transition(state)
        return Transition(
            AuthState.Closed(CloseReason.UNAVAILABLE, awaiting.challenge.connection.connectionId),
            listOf(
                Effect.Kick(awaiting.challenge.connection, "auth.unavailable"),
                Effect.ClosePrompts(awaiting.challenge.id, PromptOutcome.CANCELLED),
                Effect.ResolveApproval(awaiting.challenge.id, "FAILED", null),
                Effect.Audit("login.second-unavailable"),
            ),
        )
    }

    private fun granted(state: AuthState, event: AuthEvent.Granted): Transition {
        val granting = state as? AuthState.Granting ?: return Transition(state)
        if (granting.challenge.id != event.challengeId) return Transition(state)
        return Transition(
            AuthState.Verified(granting.challenge.connection, clock.instant(), completedTwoFactor = true),
            listOf(
                Effect.Release(granting.challenge.connection),
                Effect.Publish(
                    SentinelEvent.LoginApproved(granting.challenge.connection.playerId.value, granting.via, granting.secondVia),
                ),
                Effect.ClosePrompts(granting.challenge.id, PromptOutcome.APPROVED),
                Effect.Audit("login.approved", mapOf("address" to Networks.masked(granting.challenge.connection.address))),
            ),
        )
    }

    private fun grantRejected(state: AuthState, event: AuthEvent.GrantRejected): Transition {
        val granting = state as? AuthState.Granting ?: return Transition(state)
        if (granting.challenge.id != event.challengeId) return Transition(state)
        return Transition(
            AuthState.Closed(CloseReason.GRANT_FAILED, granting.challenge.connection.connectionId),
            listOf(
                Effect.Kick(granting.challenge.connection, "auth.grant-failed"),
                Effect.ClosePrompts(granting.challenge.id, PromptOutcome.CANCELLED),
                Effect.Audit("login.grant-failed", mapOf("reason" to event.reason, "address" to Networks.masked(granting.challenge.connection.address))),
            ),
        )
    }

    private fun promptsFailed(state: AuthState, event: AuthEvent.PromptsFailed): Transition {
        val challenge = state.challenge() ?: return Transition(state)
        if (challenge.id != event.challengeId) return Transition(state)

        val policies = policies()
        return when (policies.messengerFailure) {
            FailurePolicy.ALLOW -> Transition(
                AuthState.Verified(challenge.connection, clock.instant()),
                listOf(Effect.Release(challenge.connection), Effect.ClosePrompts(challenge.id, PromptOutcome.CANCELLED)),
            )
            FailurePolicy.SESSION_ONLY -> close(
                conn = challenge.connection,
                reason = CloseReason.UNAVAILABLE,
                messageKey = "auth.no-channel",
                challengeId = challenge.id,
                outcome = PromptOutcome.CANCELLED,
                audit = "login.no-channel",
            )

            FailurePolicy.DENY -> close(
                conn = challenge.connection,
                reason = CloseReason.UNAVAILABLE,
                messageKey = "auth.unavailable",
                challengeId = challenge.id,
                outcome = PromptOutcome.CANCELLED,
                audit = "login.unavailable",
            )
        }
    }

    private fun timeout(state: AuthState, event: AuthEvent.Timeout): Transition {
        val challenge = state.challenge() ?: return Transition(state)
        if (challenge.id != event.challengeId) return Transition(state)
        return expire(state, challenge)
    }

    private fun expire(state: AuthState, challenge: Challenge): Transition {
        val effects = buildList {
            add(Effect.Kick(challenge.connection, "auth.timeout"))
            add(Effect.ClosePrompts(challenge.id, PromptOutcome.EXPIRED))
            if (state is AuthState.AwaitingApproval) {
                add(Effect.CloseSecondApproval(challenge.id, PromptOutcome.EXPIRED))
                add(Effect.ResolveApproval(challenge.id, "EXPIRED", null))
            }
            val stage = when (state) {
                is AuthState.AwaitingApproval -> "approval"
                is AuthState.Granting -> "grant"
                else -> "challenge"
            }
            add(Effect.Audit("login.timeout", mapOf("stage" to stage, "address" to Networks.masked(challenge.connection.address))))
        }
        return Transition(AuthState.Closed(CloseReason.TIMEOUT, challenge.connection.connectionId), effects)
    }

    private fun disconnect(state: AuthState, event: AuthEvent.Disconnect): Transition {
        val current = state.connection()?.connectionId
        val closed = (state as? AuthState.Closed)?.connectionId
        if (state is AuthState.Idle) return Transition(state)
        if (current != event.connectionId && closed != event.connectionId) return Transition(state)

        val effects = state.challenge()
            ?.let { challenge ->
                buildList {
                    add(Effect.ClosePrompts(challenge.id, PromptOutcome.DISCONNECTED))
                    if (state is AuthState.AwaitingApproval) {
                        add(Effect.CloseSecondApproval(challenge.id, PromptOutcome.CANCELLED))
                        add(Effect.ResolveApproval(challenge.id, "CANCELLED", null))
                    }
                }
            }
            .orEmpty()
        return Transition(AuthState.Idle, effects)
    }

    private fun revoke(state: AuthState, event: AuthEvent.Revoke): Transition {
        val conn = state.connection()
        val effects = buildList {
            add(Effect.BumpEpoch(event.actor))
            add(Effect.Audit("sessions.revoked", mapOf("actor" to event.actor, "address" to (conn?.let { Networks.masked(it.address) } ?: ""))))
            state.challenge()?.let { challenge ->
                add(Effect.ClosePrompts(challenge.id, PromptOutcome.CANCELLED))
                if (state is AuthState.AwaitingApproval) {
                    add(Effect.CloseSecondApproval(challenge.id, PromptOutcome.CANCELLED))
                    add(Effect.ResolveApproval(challenge.id, "CANCELLED", null))
                }
            }
            if (conn != null) add(Effect.Kick(conn, "auth.revoked"))
        }
        return Transition(AuthState.Closed(CloseReason.REVOKED, conn?.connectionId), effects)
    }

    private fun remoteRevoke(state: AuthState, event: AuthEvent.RemoteRevoke): Transition {
        val conn = state.connection()
        val effects = buildList {
            state.challenge()?.let { challenge ->
                add(Effect.ClosePrompts(challenge.id, PromptOutcome.CANCELLED))
                if (state is AuthState.AwaitingApproval) {
                    add(Effect.CloseSecondApproval(challenge.id, PromptOutcome.CANCELLED))
                    add(Effect.ResolveApproval(challenge.id, "CANCELLED", null))
                }
            }
            if (conn != null) add(Effect.Kick(conn, "auth.revoked"))
            add(Effect.Audit("sessions.revoked", mapOf("actor" to event.actor, "address" to (conn?.let { Networks.masked(it.address) } ?: ""))))
        }
        return Transition(AuthState.Closed(CloseReason.REVOKED, conn?.connectionId), effects)
    }

    private fun verified(conn: ConnectionInfo): Transition = Transition(
        AuthState.Verified(conn, clock.instant()),
        listOf(Effect.Release(conn)),
    )

    private fun close(
        conn: ConnectionInfo,
        reason: CloseReason,
        messageKey: String,
        challengeId: ChallengeId?,
        outcome: PromptOutcome?,
        audit: String,
        denial: SentinelEvent.LoginDenied? = null,
    ): Transition {
        val effects = buildList {
            add(Effect.Kick(conn, messageKey))
            if (denial != null) add(Effect.Publish(denial))
            if (challengeId != null && outcome != null) add(Effect.ClosePrompts(challengeId, outcome))
            add(Effect.Audit(audit, mapOf("address" to Networks.masked(conn.address))))
        }
        return Transition(AuthState.Closed(reason, conn.connectionId), effects)
    }
}





