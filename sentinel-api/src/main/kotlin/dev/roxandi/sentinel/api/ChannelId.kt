// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api

/**
 * Identifies a way to confirm a login: a built-in messenger or a third-party channel.
 *
 * Ids are lower-case ASCII. Addon channels must namespace their id, for example
 * `acme:matrix`; the short ids of the built-in channels are reserved.
 */
@JvmInline
value class ChannelId(val value: String) {

    init {
        require(value.length in 1..MAX_LENGTH) {
            "channel id must be 1..$MAX_LENGTH characters: '$value'"
        }
        require(VALID.matches(value)) {
            "channel id must match $VALID: '$value'"
        }
    }

    override fun toString(): String = value

    companion object {
        const val MAX_LENGTH: Int = 48

        private val VALID = Regex("[a-z0-9]+(?:[._-][a-z0-9]+)*(?::[a-z0-9]+(?:[._-][a-z0-9]+)*)?")

        val DISCORD: ChannelId = ChannelId("discord")

        val TELEGRAM: ChannelId = ChannelId("telegram")

        val VK: ChannelId = ChannelId("vk")

        val TOTP: ChannelId = ChannelId("totp")
    }
}
