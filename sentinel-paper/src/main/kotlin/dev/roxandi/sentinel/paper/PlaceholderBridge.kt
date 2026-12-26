// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.platform.PlaceholderCache
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.OfflinePlayer

/**
 * `%sentinel_linked%`, `%sentinel_channels%`, `%sentinel_session_expires%` and
 * `%sentinel_verified%` for PlaceholderAPI.
 *
 * PlaceholderAPI asks on the main thread, so answers come from a cache that is refreshed in
 * the background; the first request for a player returns an empty value.
 */
class PlaceholderBridge(private val plugin: SentinelPaperPlugin) : PlaceholderExpansion() {

    private data class Snapshot(val channels: List<String>, val sessionExpires: Instant?)

    private val cache = PlaceholderCache(plugin.scope) { player ->
        val id = PlayerId(player)
        Snapshot(plugin.links.forPlayer(id).map { plugin.channelName(it.channel) }, plugin.core.sessionExpiry(id))
    }
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    override fun getIdentifier() = "sentinel"
    override fun getAuthor() = "Roxandi"
    override fun getVersion(): String = plugin.pluginMeta.version
    override fun persist() = true

    override fun onRequest(player: OfflinePlayer?, params: String): String? {
        val id = player?.uniqueId ?: return null
        if (params == "verified") return plugin.core.isVerified(PlayerId(id)).toString()
        if (params == "completed_2fa") return plugin.core.completedTwoFactor(PlayerId(id)).toString()
        if (params != "linked" && params != "channels" && params != "session_expires") return null
        val snapshot = cache[id]
        return when (params) {
            "linked" -> snapshot?.let { it.channels.isNotEmpty().toString() } ?: ""
            "channels" -> snapshot?.channels?.joinToString(", ") ?: ""
            "session_expires" -> snapshot?.sessionExpires?.takeIf { it.isAfter(Instant.now()) }?.let(format::format) ?: ""
            else -> null
        }
    }

    /** Drops the cached answer so the next request reads it again, after a link or a login. */
    fun invalidate(player: UUID) {
        cache.invalidate(player)
    }
}
