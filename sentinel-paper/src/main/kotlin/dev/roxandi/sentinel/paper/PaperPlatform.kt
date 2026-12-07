// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.platform.PlatformGate
import java.util.UUID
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

    fun markPending(player: UUID) {
        frozen += player
    }

    fun isFrozen(player: UUID): Boolean = player in frozen

    override suspend fun hold(challenge: Challenge) {
        val uuid = challenge.connection.playerId.value
        main {
            val player = plugin.server.getPlayer(uuid) ?: return@main
            saved.putIfAbsent(uuid, Saved(player.location.clone(), player.gameMode, player.allowFlight, player.isFlying, player.isInvulnerable))
            frozen += uuid
            player.teleport(player.location.clone().add(0.0, 120.0, 0.0))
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
        }
    }

    override suspend fun release(conn: ConnectionInfo) {
        val uuid = conn.playerId.value
        frozen -= uuid
        main {
            val player = plugin.server.getPlayer(uuid) ?: return@main
            val state = saved.remove(uuid) ?: return@main
            player.removePotionEffect(PotionEffectType.BLINDNESS)
            player.gameMode = state.mode
            player.allowFlight = state.allowFlight
            player.isFlying = state.flying
            player.isInvulnerable = state.invulnerable
            player.teleport(state.location)
        }
    }

    override suspend fun kick(conn: ConnectionInfo, message: Component) {
        frozen -= conn.playerId.value
        saved.remove(conn.playerId.value)
        main {
            plugin.server.getPlayer(conn.playerId.value)?.kick(message)
        }
    }

    private suspend fun main(block: () -> Unit) {
        val deferred = CompletableDeferred<Result<Unit>>()
        val task = object : Runnable {
            override fun run() {
                deferred.complete(runCatching(block))
            }
        }
        plugin.server.scheduler.runTask(plugin, task)
        deferred.await().getOrThrow()
    }
}

