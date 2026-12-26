// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelMessage
import dev.roxandi.sentinel.core.config.ChannelsConfig
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.messenger.ChannelRegistry
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.LinkRecord
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal object Setup {
    private const val TIMEOUT_MS = 10_000L

    suspend fun run(
        args: List<String>,
        player: PlayerId?,
        config: ChannelsConfig,
        bots: MessengersConfig,
        registry: ChannelRegistry,
        held: (PlayerId) -> Boolean,
        links: suspend (PlayerId) -> List<LinkRecord>,
        locale: suspend (PlayerId) -> String,
    ): ChannelMessage {
        if (player != null && held(player)) return ChannelMessage("waiting.command-blocked")
        if (args.isEmpty()) return ChannelMessage("setup.choose")
        val test = args.size == 2 && args[1] == "test"
        if (args.size != 1 && !test) return ChannelMessage("setup.usage")
        val name = args.first()
        val configured = when (name) {
            "discord" -> bots.discord.enabled && bots.discord.token.isNotBlank()
            "telegram" -> bots.telegram.enabled && bots.telegram.token.isNotBlank()
            "vk" -> bots.vk.enabled && bots.vk.token.isNotBlank()
            else -> return ChannelMessage("setup.usage")
        }
        if (test && player == null) return ChannelMessage("command.player-only")
        val id = ChannelId(name)
        val values = mapOf("channel" to name)
        fun reply(key: String) = ChannelMessage("setup.$key", values)
        if (id in config.disabled || id !in config.order) return reply("disabled")
        if (!configured) {
            return ChannelMessage("setup.configure", values + ("env" to "\${SENTINEL_${name.uppercase()}_TOKEN}"))
        }
        fun ready() = registry.ready(id)?.takeIf { Capability.NOTIFICATIONS in it.capabilities }
        if (ready() == null) return reply("unavailable")
        if (player == null) return reply("console")

        return try {
            withTimeoutOrNull(TIMEOUT_MS) {
                // Resolve the locale before taking the link snapshot: the player can unlink during lookup.
                val testLocale = if (test) Locale.forLanguageTag(locale(player)) else null
                val link = links(player).singleOrNull { it.player == player && it.channel == id }
                    ?: return@withTimeoutOrNull reply("link")
                val peer = link.externalId.toLongOrNull()
                if (peer == null || peer <= 0 || (id == ChannelId.VK && peer >= 2_000_000_000L)) {
                    return@withTimeoutOrNull reply("private")
                }
                if (!link.notify) return@withTimeoutOrNull reply("muted")
                if (!test) return@withTimeoutOrNull reply("ready")

                val message = ChannelMessage("setup.message", locale = testLocale)
                currentCoroutineContext().ensureActive()
                if (held(player)) return@withTimeoutOrNull ChannelMessage("waiting.command-blocked")
                val channel = ready() ?: return@withTimeoutOrNull reply("unavailable")
                channel.notify(ChannelAccount(id, link.externalId), message)
                reply("requested")
            } ?: reply("failed")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reply("failed")
        }
    }
}
