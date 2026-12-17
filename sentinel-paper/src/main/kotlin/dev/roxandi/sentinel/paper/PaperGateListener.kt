// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import io.papermc.paper.event.player.AsyncChatEvent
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

    val connections = ConcurrentHashMap<UUID, ConnectionInfo>()

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val config = plugin.config()
        if (!config.authentication.enabled) return
        val player = event.player
        if (connections[player.uniqueId]?.let { plugin.core.isVerified(it) } == true) return
        val conn = ConnectionInfo(
            connectionId = UUID.randomUUID(),
            playerId = PlayerId(player.uniqueId),
            username = player.name,
            address = player.address?.address ?: java.net.InetAddress.getLoopbackAddress(),
            targetServer = null,
            clientBrand = null,
            clientLocale = player.locale().language,
        )
        connections[player.uniqueId] = conn
        // Freeze before returning from join, except while a primary plugin needs its login commands.
        val primary = plugin.core.integrations().isNotEmpty()
        if (!primary) plugin.platform.markPending(player.uniqueId)
        plugin.scope.launch {
            var waited = 0
            while (!plugin.core.isPrimaryAuthenticated(PlayerId(player.uniqueId)) && waited < 300) {
                if (connections[player.uniqueId] != conn) return@launch
                kotlinx.coroutines.delay(1_000)
                waited++
            }
            if (!plugin.core.isPrimaryAuthenticated(PlayerId(player.uniqueId)) || connections[player.uniqueId] != conn) return@launch
            if (primary) plugin.platform.markPending(player.uniqueId)
            runCatching { plugin.core.gate(conn, config) }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val conn = connections.remove(event.player.uniqueId) ?: return
        plugin.platform.clearPending(event.player.uniqueId)
        plugin.scope.launch { plugin.core.onDisconnect(conn) }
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
