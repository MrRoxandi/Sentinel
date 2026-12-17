// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.auth.Requirement
import dev.roxandi.sentinel.core.auth.StaffCheck
import dev.roxandi.sentinel.core.auth.checkStaff
import dev.roxandi.sentinel.core.config.AuthenticationConfig
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.platform.PlatformGate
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

    private val saved = ConcurrentHashMap<UUID, Saved>()
    private val frozen = ConcurrentHashMap.newKeySet<UUID>()

    /** A connection held before it enters the world, see [PaperDialogGate]. */
    class Waiting(val show: (Challenge) -> Unit) {
        /** Null lets the player in, a message disconnects them. */
        val outcome = CompletableFuture<Component?>()
    }

    val waiting = ConcurrentHashMap<UUID, Waiting>()

    fun markPending(player: UUID) {
        frozen += player
    }

    fun clearPending(player: UUID) {
        frozen -= player
    }

    fun isFrozen(player: UUID): Boolean = player in frozen

    suspend fun staffCheck(uuid: UUID, policy: AuthenticationConfig): StaffCheck {
        var result = StaffCheck(Requirement.UNKNOWN)
        onPlayer(uuid) { player -> result = policy.checkStaff(player::hasPermission) }
        return result
    }

    override suspend fun hold(challenge: Challenge) {
        val uuid = challenge.connection.playerId.value
        waiting[uuid]?.let { return it.show(challenge) }
        onPlayer(uuid) { player ->
            saved.putIfAbsent(uuid, Saved(player.location.clone(), player.gameMode, player.allowFlight, player.isFlying, player.isInvulnerable))
            frozen += uuid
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
        val uuid = conn.playerId.value
        frozen -= uuid
        waiting[uuid]?.let {
            it.outcome.complete(null)
            return
        }
        onPlayer(uuid) { player ->
            val state = saved.remove(uuid) ?: return@onPlayer
            player.removePotionEffect(PotionEffectType.BLINDNESS)
            player.gameMode = state.mode
            player.allowFlight = state.allowFlight
            player.isFlying = state.flying
            player.isInvulnerable = state.invulnerable
            player.teleportAsync(state.location)
        }
    }

    override suspend fun kick(conn: ConnectionInfo, message: Component) {
        frozen -= conn.playerId.value
        saved.remove(conn.playerId.value)
        waiting[conn.playerId.value]?.let {
            it.outcome.complete(message)
            return
        }
        onPlayer(conn.playerId.value) { it.kick(message) }
    }

    override suspend fun tell(conn: ConnectionInfo, message: Component) {
        // The dialog of a waiting connection has its own code field.
        onPlayer(conn.playerId.value) { it.sendMessage(message) }
    }

    /**
     * Runs [block] on the thread that owns the player: the main thread on Paper, the player's
     * region on Folia. Returns without running it when the player is gone.
     */
    private suspend fun onPlayer(uuid: UUID, block: (Player) -> Unit) {
        val player = plugin.server.getPlayer(uuid) ?: return
        val done = CompletableDeferred<Result<Unit>>()
        player.scheduler.run(
            plugin,
            { done.complete(runCatching { block(player) }) },
            { done.complete(Result.success(Unit)) },
        ) ?: return
        done.await().getOrThrow()
    }
}

