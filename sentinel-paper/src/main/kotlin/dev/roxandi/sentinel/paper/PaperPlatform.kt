// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.platform.PlatformGate
import dev.roxandi.sentinel.core.platform.Connections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import net.kyori.adventure.text.Component
import net.kyori.adventure.title.Title
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType

/**
 * In-world hold for a standalone server: the player joins, is lifted into the sky, frozen
 * and blinded, and is returned to the saved location after approval.
 */
class PaperPlatform(
    private val plugin: JavaPlugin,
    private val messages: Messages,
) : PlatformGate {

    private data class Saved(
        val location: Location,
        val mode: GameMode,
        val allowFlight: Boolean,
        val flying: Boolean,
        val invulnerable: Boolean,
    )

    override val connections = Connections()
    private val saved = ConcurrentHashMap<UUID, Saved>()
    private val frozen = ConcurrentHashMap<UUID, UUID>()

    /** A connection held before it enters the world, see [PaperDialogGate]. */
    class Waiting(val show: (Challenge) -> Unit) {
        /** Null lets the player in, a message disconnects them. */
        val outcome = CompletableFuture<Component?>()
    }

    val waiting = ConcurrentHashMap<UUID, Waiting>()

    override fun forget(conn: ConnectionInfo) {
        frozen.remove(conn.playerId.value, conn.connectionId)
        saved.remove(conn.connectionId)
        waiting.remove(conn.connectionId)?.outcome?.complete(Component.empty())
    }

    fun markPending(conn: ConnectionInfo) = synchronized(connections) {
        if (connections.active(conn)) frozen[conn.playerId.value] = conn.connectionId
    }

    fun isFrozen(player: UUID): Boolean = frozen.containsKey(player)

    override suspend fun hold(challenge: Challenge) {
        val conn = challenge.connection
        waiting[conn.connectionId]?.let { return it.show(challenge) }
        onPlayer(conn) { player ->
            if (frozen[player.uniqueId] != conn.connectionId) return@onPlayer
            saved.putIfAbsent(conn.connectionId, Saved(player.location.clone(), player.gameMode, player.allowFlight, player.isFlying, player.isInvulnerable))
            player.gameMode = GameMode.ADVENTURE
            player.allowFlight = true
            player.isFlying = true
            player.isInvulnerable = true
            player.addPotionEffect(PotionEffect(PotionEffectType.BLINDNESS, 20 * 600, 0, false, false, false))
            player.showTitle(
                Title.title(
                    messages.render(player.locale().language, "waiting.title"),
                    messages.render(player.locale().language, "waiting.subtitle", mapOf("channels" to "")),
                ),
            )
            player.teleportAsync(player.location.clone().add(0.0, 120.0, 0.0))
        }
    }

    override suspend fun release(conn: ConnectionInfo) {
        frozen.remove(conn.playerId.value, conn.connectionId)
        waiting[conn.connectionId]?.let {
            it.outcome.complete(null)
            return
        }
        onPlayer(conn) { player ->
            val state = saved.remove(conn.connectionId) ?: return@onPlayer
            player.removePotionEffect(PotionEffectType.BLINDNESS)
            player.gameMode = state.mode
            player.allowFlight = state.allowFlight
            player.isFlying = state.flying
            player.isInvulnerable = state.invulnerable
            player.teleportAsync(state.location)
        }
    }

    override suspend fun kick(conn: ConnectionInfo, message: Component) {
        saved.remove(conn.connectionId)
        waiting[conn.connectionId]?.let {
            it.outcome.complete(message)
            return
        }
        onPlayer(conn) { it.kick(message) }
    }

    override suspend fun tell(conn: ConnectionInfo, message: Component) {
        // The dialog of a waiting connection has its own code field.
        onPlayer(conn) { it.sendMessage(message) }
    }

    /**
     * Runs [block] on the thread that owns the player: the main thread on Paper, the player's
     * region on Folia. Returns without running it when the player is gone.
     */
    private suspend fun onPlayer(conn: ConnectionInfo, block: (Player) -> Unit) {
        val player = plugin.server.getPlayer(conn.playerId.value) ?: return
        val done = CompletableDeferred<Result<Unit>>()
        player.scheduler.run(
            plugin,
            { done.complete(runCatching {
                if (connections.get(player.uniqueId, player)?.connectionId == conn.connectionId) block(player)
            }) },
            { done.complete(Result.success(Unit)) },
        ) ?: return
        done.await().getOrThrow()
    }
}

