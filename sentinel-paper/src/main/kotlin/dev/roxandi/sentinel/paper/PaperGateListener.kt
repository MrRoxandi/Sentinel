// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import io.papermc.paper.event.player.AsyncChatEvent
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent

class PaperGateListener(private val plugin: SentinelPaperPlugin) : Listener {

    private val configured = ConcurrentHashMap<UUID, Pair<InetSocketAddress, ConnectionInfo>>()

    fun configured(address: InetSocketAddress, conn: ConnectionInfo) {
        val handoff = address to conn
        synchronized(plugin.core.connections) {
            if (!plugin.core.connections.active(conn)) return
            configured[conn.playerId.value] = handoff
        }
        plugin.scope.launch {
            kotlinx.coroutines.delay(30_000)
            if (configured.remove(conn.playerId.value, handoff)) plugin.core.onDisconnect(conn)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        synchronized(plugin.core.connections) {
            val handoff = configured.remove(player.uniqueId)
            if (handoff != null && handoff.first == player.address && plugin.core.connections.active(handoff.second)) {
                plugin.core.track(player, handoff.second)
                if (plugin.core.isVerified(handoff.second.playerId)) return
            }
        }
        val conn = ConnectionInfo(
            connectionId = UUID.randomUUID(),
            playerId = PlayerId(player.uniqueId),
            username = player.name,
            address = player.address?.address ?: java.net.InetAddress.getLoopbackAddress(),
            targetServer = null,
            clientBrand = null,
            clientLocale = player.locale().language,
        )
        plugin.core.track(player, conn)
        if (!plugin.config().authentication.enabled) return
        plugin.scope.launch {
            var waited = 0
            while (plugin.core.connections.active(conn) && !plugin.core.isPrimaryAuthenticated(conn.playerId) && waited < 300) {
                kotlinx.coroutines.delay(1_000)
                waited++
            }
            if (!plugin.core.connections.active(conn) || !plugin.core.isPrimaryAuthenticated(conn.playerId)) return@launch
            plugin.platform.markPending(conn)
            runCatching { plugin.core.gate(conn) }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        plugin.core.connections.get(event.player.uniqueId, event.player)?.let(plugin.core::onDisconnect)
    }

    @EventHandler
    fun onMove(event: PlayerMoveEvent) {
        if (plugin.platform.isFrozen(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler
    fun onChat(event: AsyncChatEvent) {
        if (plugin.platform.isFrozen(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        val player = event.player
        if (!plugin.platform.isFrozen(player.uniqueId)) return
        val command = event.message.substringBefore(' ').lowercase()
        if (command == "/2fa" || command == "/link") return
        event.isCancelled = true
        plugin.send(player, "waiting.command-blocked")
    }

    @EventHandler
    fun onDrop(event: PlayerDropItemEvent) {
        if (plugin.platform.isFrozen(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler
    fun onInteract(event: PlayerInteractEvent) {
        if (plugin.platform.isFrozen(event.player.uniqueId)) event.isCancelled = true
    }

    @EventHandler
    fun onInventory(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        if (plugin.platform.isFrozen(player.uniqueId)) event.isCancelled = true
    }

    @EventHandler
    fun onDamage(event: EntityDamageEvent) {
        val player = event.entity as? Player ?: return
        if (plugin.platform.isFrozen(player.uniqueId)) event.isCancelled = true
    }
}
