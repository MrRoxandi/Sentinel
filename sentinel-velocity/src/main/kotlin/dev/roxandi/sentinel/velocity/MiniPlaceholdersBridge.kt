// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.proxy.ProxyServer
import dev.roxandi.sentinel.core.model.PlayerId
import io.github.miniplaceholders.api.MiniPlaceholders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.text.minimessage.MiniMessage

/**
 * Optional MiniPlaceholders hook for role conditions and nickname formats.
 *
 * PlaceholderAPI's `%name%` syntax is accepted as an alias for MiniPlaceholders'
 * `<name>` tags; an unknown tag stays as text, so a condition fails instead of matching
 * accidentally. The bridge is silent when the plugin is absent.
 */
class MiniPlaceholdersBridge(private val proxy: ProxyServer) {

    val available: Boolean get() = proxy.pluginManager.getPlugin("miniplaceholders").isPresent

    suspend fun resolve(player: PlayerId, expression: String): String? = withContext(Dispatchers.Default) {
        if (!available) return@withContext null
        val audience = proxy.getPlayer(player.value).orElse(null) ?: return@withContext null
        val normalized = expression.replace(Regex("%([A-Za-z0-9_]+)%")) { "<${it.groupValues[1]}>" }
        runCatching {
            val component = MiniMessage.miniMessage().deserialize(
                normalized,
                audience,
                MiniPlaceholders.getAudienceGlobalPlaceholders(audience),
            )
            PlainTextComponentSerializer.plainText().serialize(component)
        }.getOrNull()
    }
}
