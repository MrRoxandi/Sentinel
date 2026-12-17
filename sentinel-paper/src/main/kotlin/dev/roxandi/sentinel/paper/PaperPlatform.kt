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
import java.net.SocketAddress
import dev.roxandi.sentinel.core.platform.Connections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player

class PaperPlatform(
    private val plugin: SentinelPaperPlugin,
    private val messages: Messages,
) : PlatformGate {
    internal val world = WorldConnections<Player>()

    override val connections = Connections()

    override fun forget(conn: ConnectionInfo) {
        dialog(conn)?.let {
            waiting.remove(conn.playerId.value, it)
            it.outcome.complete(messages.render(conn.clientLocale, "auth.unavailable"))
        }
    }

    /** Keep dialog-only API types out of classes loaded on older Paper. */
    class Waiting(val conn: ConnectionInfo, val socket: SocketAddress, val show: (Challenge) -> Unit) {
        val outcome = CompletableFuture<Component?>()
    }

    val waiting = ConcurrentHashMap<UUID, Waiting>()

    fun acceptDialog(player: Player, socket: () -> SocketAddress): Boolean {
        var accepted = false
        waiting.computeIfPresent(player.uniqueId) { _, dialog ->
            if (!dialog.outcome.isDone || dialog.outcome.getNow(null) != null || dialog.socket !== socket()) {
                return@computeIfPresent dialog
            }
            // Publish the world owner before a concurrent revocation can lose the dialog.
            if (!connections.active(dialog.conn)) return@computeIfPresent dialog
            plugin.core.track(player, dialog.conn)
            world.join(dialog.conn, player, pending = false).release()
            accepted = true
            null
        }
        return accepted
    }

    private fun dialog(conn: ConnectionInfo) =
        waiting[conn.playerId.value]?.takeIf { it.conn.connectionId == conn.connectionId }

    fun isFrozen(player: Player) = world.frozen(player.uniqueId, player)

    suspend fun begin(conn: ConnectionInfo) = onPlayer(conn) { it.begin() }

    suspend fun staffCheck(conn: ConnectionInfo, policy: AuthenticationConfig): StaffCheck {
        var result = StaffCheck(Requirement.UNKNOWN)
        onPlayer(conn) { result = policy.checkStaff(it.player::hasPermission) }
        return result
    }

    override suspend fun hold(challenge: Challenge) {
        val conn = challenge.connection
        dialog(conn)?.let {
            if (!it.outcome.isDone) it.show(challenge)
            return
        }
        onPlayer(conn) {
            if (it.confirm()) it.player.sendMessage(messages.render(conn.clientLocale, "waiting.title"))
        }
    }

    override suspend fun release(conn: ConnectionInfo) {
        if (dialog(conn)?.outcome?.complete(null) == true) return
        onPlayer(conn) { it.release() }
    }

    override suspend fun kick(conn: ConnectionInfo, message: Component) {
        val dialog = dialog(conn)
        if (dialog != null) {
            if (dialog.outcome.complete(message)) return
            waiting.remove(conn.playerId.value, dialog)
        }
        onPlayer(conn) { if (it.refuse()) it.player.kick(message) }
    }

    override suspend fun tell(conn: ConnectionInfo, message: Component) {
        onPlayer(conn) { it.player.sendMessage(message) }
    }

    fun close() {
        world.clear()
        waiting.values.forEach { it.outcome.complete(messages.render(it.conn.clientLocale, "auth.unavailable")) }
        waiting.clear()
    }

    private suspend fun onPlayer(conn: ConnectionInfo, block: (WorldConnections.Entry<Player>) -> Unit) {
        val entry = world.find(conn) ?: return
        val done = CompletableDeferred<Result<Unit>>()
        entry.player.scheduler.run(
            plugin,
            {
                done.complete(runCatching {
                    if (world.find(conn) === entry && entry.player.isConnected) block(entry)
                })
            },
            { done.complete(Result.success(Unit)) },
        ) ?: return
        done.await().getOrThrow()
    }
}
