// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.platform.GateResult
import io.papermc.paper.event.player.AsyncChatEvent
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent

class PaperGateListener(private val plugin: SentinelPaperPlugin) : Listener {

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val config = plugin.config()
        if (!config.authentication.enabled) return
        val player = event.player
        val platform = plugin.platform
        synchronized(plugin.core.connections) {
            if (platform.acceptDialog(player) { player.connection.address }) return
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
        val primary = plugin.core.integrations().isNotEmpty()
        val entry = platform.world.join(conn, player, pending = !primary)
        plugin.scope.launch {
            if (primary) {
                var waited = 0
                while (platform.world.find(conn) === entry && !plugin.core.isPrimaryAuthenticated(conn.playerId)) {
                    if (waited++ >= 300) {
                        platform.kick(conn, plugin.messages.render(conn.clientLocale, "auth.timeout"))
                        return@launch
                    }
                    delay(1_000)
                }
                platform.begin(conn)
            }
            if (platform.world.find(conn) !== entry || !entry.frozen) return@launch
            try {
                if (plugin.core.gate(conn, config) == GateResult.DENY) {
                    // Give the actor's localized kick priority; a gate timeout has no effect.
                    delay(1_000)
                    if (platform.world.find(conn) === entry && entry.frozen) {
                        platform.kick(conn, plugin.messages.render(conn.clientLocale, "auth.unavailable"))
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                platform.kick(conn, plugin.messages.render(conn.clientLocale, "auth.unavailable"))
            }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val conn = plugin.platform.world.quit(event.player.uniqueId, event.player) ?: return
        plugin.core.onDisconnect(conn)
    }

    @EventHandler
    fun onMove(event: PlayerMoveEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onChat(event: AsyncChatEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        val player = event.player
        if (!plugin.platform.isFrozen(player)) return
        val command = event.message.substringBefore(' ').lowercase()
        if (command == "/2fa" || command == "/link") return
        event.isCancelled = true
        plugin.send(player, "waiting.command-blocked")
    }

    @EventHandler
    fun onDrop(event: PlayerDropItemEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onInteract(event: PlayerInteractEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onBreak(event: BlockBreakEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onPlace(event: BlockPlaceEvent) {
        if (plugin.platform.isFrozen(event.player)) event.isCancelled = true
    }

    @EventHandler
    fun onPickup(event: EntityPickupItemEvent) {
        val player = event.entity as? Player ?: return
        if (plugin.platform.isFrozen(player)) event.isCancelled = true
    }

    @EventHandler
    fun onInventory(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player ?: return
        if (plugin.platform.isFrozen(player)) event.isCancelled = true
    }

    @EventHandler
    fun onDrag(event: InventoryDragEvent) {
        val player = event.whoClicked as? Player ?: return
        if (plugin.platform.isFrozen(player)) event.isCancelled = true
    }

    @EventHandler
    fun onDamage(event: EntityDamageEvent) {
        val attacker = (event as? EntityDamageByEntityEvent)?.damager as? Player
        val victim = event.entity as? Player
        if (attacker?.let(plugin.platform::isFrozen) == true || victim?.let(plugin.platform::isFrozen) == true) {
            event.isCancelled = true
        }
    }
}
