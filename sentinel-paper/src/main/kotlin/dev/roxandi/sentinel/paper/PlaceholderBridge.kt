// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.PlayerId
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch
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

    private data class Snapshot(val channels: List<String>, val sessionExpires: Instant?, val at: Long)

    private val cache = ConcurrentHashMap<UUID, Snapshot>()
    private val refreshing = ConcurrentHashMap.newKeySet<UUID>()
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    override fun getIdentifier() = "sentinel"
    override fun getAuthor() = "Roxandi"
    override fun getVersion(): String = plugin.pluginMeta.version
    override fun persist() = true

    override fun onRequest(player: OfflinePlayer?, params: String): String? {
        val id = player?.uniqueId ?: return null
        if (params == "verified") return plugin.core.isVerified(PlayerId(id)).toString()
        val snapshot = cache[id]
        if (snapshot == null || System.currentTimeMillis() - snapshot.at > MAX_AGE_MS) refresh(id)
        return when (params) {
            "linked" -> snapshot?.let { it.channels.isNotEmpty().toString() } ?: ""
            "channels" -> snapshot?.channels?.joinToString(", ") ?: ""
            "session_expires" -> snapshot?.sessionExpires?.let(format::format) ?: ""
            else -> null
        }
    }

    /** Drops the cached answer so the next request reads it again, after a link or a login. */
    fun invalidate(player: UUID) {
        cache.remove(player)
    }

    private fun refresh(player: UUID) {
        if (!refreshing.add(player)) return
        plugin.scope.launch {
            try {
                val id = PlayerId(player)
                cache[player] = Snapshot(
                    channels = plugin.links.forPlayer(id).map { plugin.channelName(it.channel) },
                    sessionExpires = plugin.core.sessionExpiry(id),
                    at = System.currentTimeMillis(),
                )
            } finally {
                refreshing.remove(player)
            }
        }
    }

    private companion object {
        const val MAX_AGE_MS = 30_000L
    }
}
