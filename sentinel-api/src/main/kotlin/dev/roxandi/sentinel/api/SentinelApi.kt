// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api

import dev.roxandi.sentinel.api.channel.AuthChannel
import java.util.UUID
import kotlinx.coroutines.flow.SharedFlow

/** Public read model of a game account. */
data class PlayerRef(val player: UUID, val name: String)

data class SentinelAccount(
    val player: UUID,
    val name: String,
    val channels: Set<ChannelId>,
)

sealed interface SentinelEvent {
    data class Linked(val player: UUID, val channel: ChannelId) : SentinelEvent
    data class Unlinked(val player: UUID, val channel: ChannelId) : SentinelEvent
    /** Session persisted and verification committed, not proof of admission. [via] is the player's factor. */
    data class LoginApproved(val player: UUID, val via: ChannelId, val secondVia: ChannelId?) : SentinelEvent {
        constructor(player: UUID, via: ChannelId) : this(player, via, null)
    }

    /** Accepted denial by [secondVia] if present, otherwise [via]. [banned] means a ban was requested. */
    data class LoginDenied(val player: UUID, val via: ChannelId, val banned: Boolean, val secondVia: ChannelId?) : SentinelEvent {
        constructor(player: UUID, via: ChannelId, banned: Boolean) : this(player, via, banned, null)
    }
    data class SessionsRevoked(val player: UUID, val actor: String) : SentinelEvent
}

/** Public API for other plugins and addons. */
interface SentinelApi {
    suspend fun account(player: UUID): SentinelAccount?

    suspend fun isLinked(player: UUID, channel: ChannelId? = null): Boolean

    /** Sentinel admitted this connection, including session reuse, exemption, bypass or fail-open. */
    fun isVerified(player: UUID): Boolean

    /** A fresh challenge was approved and its session granted on this connection. */
    fun completedTwoFactor(player: UUID): Boolean = false

    suspend fun revokeSessions(player: UUID, actor: String)

    val events: SharedFlow<SentinelEvent>

    /** Registers a channel; a channel with an existing id is rejected. */
    fun registerChannel(channel: AuthChannel)

    companion object {
        @JvmStatic
        fun get(): SentinelApi = SentinelApiHolder.instance
            ?: error("Sentinel is not initialized")
    }
}

/** Set by the core during startup and cleared on shutdown. */
object SentinelApiHolder {
    @Volatile
    var instance: SentinelApi? = null
}
