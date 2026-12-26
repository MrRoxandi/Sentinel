// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api

import java.time.Instant
import java.util.Locale

/** An account in one channel: a Discord snowflake, a Telegram user id, a VK user id, and so on. */
data class ChannelAccount(val channel: ChannelId, val id: String)

/** Platform-neutral reference to a delivered card, opaque to the core. */
@JvmInline
value class DeliveryRef(val value: String)

/**
 * Everything a channel needs to render a login card. The channel decides how it looks
 * (embed, inline keyboard, ...); the core decides what it says.
 */
data class LoginPrompt(
    val challengeId: ChallengeId,
    val player: String,
    val maskedAddress: String,
    val geo: String? = null,
    val server: String? = null,
    val client: String? = null,
    val expiresAt: Instant,
    val actions: List<Decision>,
    val locale: Locale,
)

/**
 * A login that passed through an existing session from an address the session was not last
 * used from. Nothing waits for an answer; a channel may offer "It wasn't me", which calls
 * [dev.roxandi.sentinel.api.channel.ChannelContext.reportUnrecognizedLogin].
 */
data class LoginNotice(
    val player: PlayerRef,
    val maskedAddress: String,
    val geo: String? = null,
    val server: String? = null,
    val client: String? = null,
    val at: Instant,
    val locale: Locale,
)
