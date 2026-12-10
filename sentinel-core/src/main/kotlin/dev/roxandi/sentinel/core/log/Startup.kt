// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.log

import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.policy.FailurePolicy

/** What an administrator sees first: the banner, the effective setup and risky settings. */
object Startup {

    private val BANNER = """
         ___          _   _          _
        / __| ___ _ _| |_(_)_ _  ___| |
        \__ \/ -_) ' \  _| | ' \/ -_) |
        |___/\___|_||_\__|_|_||_\___|_|
    """.trimIndent()

    fun banner(version: String, platform: String) {
        BANNER.lines().forEach(Log::info)
        Log.info("v$version on $platform - second factor for Minecraft logins")
    }

    /** [needsWaitingServer] is set on a proxy that has no other place to hold a player. */
    fun report(config: SentinelConfig, messengers: MessengersConfig, needsWaitingServer: Boolean) {
        val enabled = enabled(config, messengers)
        Log.info(
            "storage=${config.storage.type.name.lowercase()} messengers=${enabled.ifEmpty { listOf("none") }.joinToString(",")} " +
                "locale=${config.localization.defaultLocale} debug=${config.debug}",
        )
        warnings(config, messengers, needsWaitingServer).forEach(Log::warn)
    }

    /** Messengers that will actually start: enabled, with a token and not disabled in config.yml. */
    fun enabled(config: SentinelConfig, messengers: MessengersConfig): List<String> = listOfNotNull(
        "discord".takeIf { messengers.discord.enabled && messengers.discord.token.isNotBlank() },
        "telegram".takeIf { messengers.telegram.enabled && messengers.telegram.token.isNotBlank() },
        "vk".takeIf { messengers.vk.enabled && messengers.vk.token.isNotBlank() },
    ).filter { name -> config.channels.disabled.none { it.value == name } }

    internal fun warnings(config: SentinelConfig, messengers: MessengersConfig, needsWaitingServer: Boolean): List<String> =
        buildList {
            val auth = config.authentication
            if (!auth.enabled) add("authentication.enabled is false: nobody is asked for a second factor")
            if (auth.failurePolicy.storage == FailurePolicy.ALLOW) {
                add("failure-policy.storage is allow: players get in while the database is unreachable")
            }
            if (auth.failurePolicy.messengers == FailurePolicy.ALLOW) {
                add("failure-policy.messengers is allow: players get in while no card can be delivered")
            }
            if (needsWaitingServer && auth.waitingServer == null) {
                add("authentication.waiting-server is empty: challenged players are disconnected")
            }
            if (messengers.discord.enabled && messengers.discord.token.isBlank()) {
                add("discord is enabled but has no token (is the environment variable set?)")
            }
            if (messengers.telegram.enabled && messengers.telegram.token.isBlank()) {
                add("telegram is enabled but has no token (is the environment variable set?)")
            }
            if (messengers.vk.enabled && messengers.vk.token.isBlank()) {
                add("vk is enabled but has no token (is the environment variable set?)")
            }
            if (enabled(config, messengers).isEmpty()) {
                add(
                    "No messenger is configured: Sentinel runs in observation mode and holds nobody " +
                        "until a channel is set up in messengers.yml (an addon channel such as TOTP also counts). " +
                        "Run /sentinel doctor for details.",
                )
            }
            if (auth.fourEyes.enabled && (messengers.discord.serviceChannel == null || messengers.discord.adminRoles.isEmpty())) {
                add("four-eyes needs discord.service-channel and discord.admin-roles; those logins will fail")
            }
        }
}
