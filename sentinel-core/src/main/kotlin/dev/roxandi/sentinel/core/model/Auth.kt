// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.model

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.SentinelEvent
import java.net.InetAddress
import java.time.Instant
import java.util.UUID

@JvmInline
value class PlayerId(val value: UUID)

/** One network connection. A new connection is a new id even for the same player. */
data class ConnectionInfo(
    val connectionId: UUID,
    val playerId: PlayerId,
    val username: String,
    val address: InetAddress,
    val targetServer: String? = null,
    val onlineMode: Boolean = true,
    val clientBrand: String? = null,
    val protocolVersion: Int = 0,
    val clientLocale: String? = null,
)

data class Challenge(
    val id: ChallengeId,
    val connection: ConnectionInfo,
    val accountEpoch: Long,
    val createdAt: Instant,
    val expiresAt: Instant,
    val secondApproval: Boolean = false,
    val country: String? = null,
)

enum class CloseReason {
    LINK_REQUIRED,
    BANNED,
    DENIED,
    TIMEOUT,
    UNAVAILABLE,
    REVOKED,
    GRANT_FAILED,
    RATE_LIMITED,
    ACCESS_DENIED,
    FROZEN,
}

/** The result of the database lookup a connection starts with. */
sealed interface CheckVerdict {
    /** The player does not need 2FA and has no links. */
    data object NotRequired : CheckVerdict

    /** 2FA is mandatory for this player, but no channel is linked. */
    data object LinkRequired : CheckVerdict

    /**
     * A session covers this network and no challenge is needed. [newAddress] asks for a login
     * notice: the session was last used from another exact address. [country] is only filled
     * for that notice.
     */
    data class ValidSession(
        val sessionId: UUID,
        val network: String,
        val newAddress: Boolean = false,
        val country: String? = null,
    ) : CheckVerdict

    data class Banned(val reason: String, val network: String, val expiresAt: Instant?) : CheckVerdict

    data class ChallengeNeeded(
        val accountEpoch: Long,
        val linkedChannels: Set<String>,
        val secondApproval: Boolean = false,
        val country: String? = null,
    ) : CheckVerdict

    /** The target server has an access rule the player does not satisfy. */
    data class AccessDenied(val messageKey: String) : CheckVerdict
    data class Frozen(val reason: String?) : CheckVerdict

    /** An administrator let the player in without a second factor for a limited time. */
    data object Bypassed : CheckVerdict
}

sealed interface AuthState {
    data object Idle : AuthState
    data class Checking(val conn: ConnectionInfo) : AuthState
    data class Challenged(val challenge: Challenge) : AuthState
    data class AwaitingApproval(
        val challenge: Challenge,
        val trust: Boolean,
        val by: dev.roxandi.sentinel.api.ChannelAccount,
    ) : AuthState

    data class Granting(
        val challenge: Challenge,
        val trust: Boolean,
        val via: ChannelId,
        val secondVia: ChannelId? = null,
    ) : AuthState
    data class Verified(val conn: ConnectionInfo, val since: Instant, val completedTwoFactor: Boolean = false) : AuthState
    data class Closed(val reason: CloseReason, val connectionId: UUID? = null) : AuthState
}

/** The connection the state belongs to, null when the player is not connected. */
fun AuthState.connection(): ConnectionInfo? = when (this) {
    is AuthState.Checking -> conn
    is AuthState.Challenged -> challenge.connection
    is AuthState.AwaitingApproval -> challenge.connection
    is AuthState.Granting -> challenge.connection
    is AuthState.Verified -> conn
    else -> null
}

fun AuthState.challenge(): Challenge? = when (this) {
    is AuthState.Challenged -> challenge
    is AuthState.AwaitingApproval -> challenge
    is AuthState.Granting -> challenge
    else -> null
}

sealed interface AuthEvent {
    data class Connect(val conn: ConnectionInfo) : AuthEvent
    data class Checked(val conn: ConnectionInfo, val verdict: CheckVerdict) : AuthEvent
    data class CheckFailed(val conn: ConnectionInfo, val error: Throwable) : AuthEvent
    data class DecisionMade(
        val challengeId: ChallengeId,
        val by: ChannelAccount,
        val decision: Decision,
    ) : AuthEvent

    data class SecondDecisionMade(
        val challengeId: ChallengeId,
        val by: ChannelAccount,
        val decision: Decision,
    ) : AuthEvent

    data class SecondApprovalFailed(val challengeId: ChallengeId) : AuthEvent

    data class Granted(val challengeId: ChallengeId) : AuthEvent
    data class GrantRejected(val challengeId: ChallengeId, val reason: String) : AuthEvent

    /** No prompt could be delivered to any linked channel. */
    data class PromptsFailed(val challengeId: ChallengeId) : AuthEvent

    data class Timeout(val challengeId: ChallengeId) : AuthEvent
    data class Disconnect(val connectionId: UUID) : AuthEvent
    data class Revoke(val actor: String) : AuthEvent
    data class RemoteRevoke(val actor: String) : AuthEvent
}

sealed interface Effect {
    data class Publish(val event: SentinelEvent) : Effect
    data class Hold(val challenge: Challenge) : Effect
    data class Release(val conn: ConnectionInfo) : Effect
    data class Kick(
        val conn: ConnectionInfo,
        val messageKey: String,
        val placeholders: Map<String, String> = emptyMap(),
    ) : Effect

    data class SendPrompts(val challenge: Challenge) : Effect
    data class ClosePrompts(val challengeId: ChallengeId, val outcome: PromptOutcome) : Effect
    data class ScheduleTimeout(val challenge: Challenge) : Effect
    data class GrantSession(val challenge: Challenge, val trust: Boolean) : Effect
    data class RequestSecondApproval(val challenge: Challenge, val requestedBy: ChannelAccount) : Effect
    data class CloseSecondApproval(val challengeId: ChallengeId, val outcome: PromptOutcome) : Effect
    data class ResolveApproval(val challengeId: ChallengeId, val status: String, val by: ChannelAccount?) : Effect
    /** [address] is the exact address the session is now used from, see [Effect.NotifyNewAddress]. */
    data class TouchSession(val sessionId: UUID, val address: String? = null) : Effect

    /** Tells the player's linked channels that a session let [conn] in from a new address. */
    data class NotifyNewAddress(val conn: ConnectionInfo, val country: String?) : Effect
    data class PersistBan(val challenge: Challenge, val by: ChannelAccount) : Effect
    data class BumpEpoch(val actor: String) : Effect
    data class Audit(val action: String, val details: Map<String, String> = emptyMap()) : Effect
}

data class Transition(val state: AuthState, val effects: List<Effect> = emptyList())



