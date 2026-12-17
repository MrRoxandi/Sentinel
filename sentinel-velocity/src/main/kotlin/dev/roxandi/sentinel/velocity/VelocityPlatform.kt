// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.platform.PlatformGate
import dev.roxandi.sentinel.core.platform.Connections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.kyori.adventure.text.Component
import org.slf4j.Logger

/**
 * Velocity side of the gate.
 *
 * A challenged player waits in the [VirtualLimbo] when LimboAPI is installed, otherwise on
 * the configured waiting backend. The target is remembered in [ConnectionInfo] and used
 * again when the login is approved.
 */
class VelocityPlatform(
    private val proxy: ProxyServer,
    private val waitingServer: String?,
    private val messages: Messages,
    private val logger: Logger,
    private val limbo: VirtualLimbo? = null,
) : PlatformGate {

    override val connections = Connections()
    private val held = ConcurrentHashMap.newKeySet<UUID>()

    override fun forget(conn: ConnectionInfo) {
        held.remove(conn.connectionId)
    }

    override suspend fun hold(challenge: Challenge) {
        val player = player(challenge.connection) ?: return
        synchronized(connections) {
            if (!connections.active(challenge.connection)) return
            held.add(challenge.connection.connectionId)
        }
        if (limbo != null) return limbo.hold(player)
        if (waitingServer == null) {
            logger.warn(
                "No authentication.waiting-server configured; {} is refused instead of being held",
                challenge.connection.username,
            )
            player.disconnect(messages.render(null, "auth.unavailable"))
            return
        }
        val server = proxy.getServer(waitingServer).orElse(null)
        if (server == null) {
            logger.warn("Waiting server '{}' does not exist; refusing {}", waitingServer, challenge.connection.username)
            player.disconnect(messages.render(null, "auth.unavailable"))
            return
        }
        if (player.currentServer.map { it.serverInfo.name }.orElse(null) != waitingServer) {
            val message = messages.render(player.effectiveLocale?.language, "waiting.title")
            player.createConnectionRequest(server).connect().thenAccept { player.sendMessage(message) }
        } else {
            player.sendMessage(messages.render(player.effectiveLocale?.language, "waiting.title"))
        }
    }

    override suspend fun release(conn: ConnectionInfo) {
        // Also called when a login is allowed outright; a second connection request would
        // then race the one Velocity is already making.
        if (!held.remove(conn.connectionId)) return
        val player = player(conn) ?: return
        val target = conn.targetServer?.let { proxy.getServer(it).orElse(null) } ?: return
        if (limbo?.release(player, target) != true) player.createConnectionRequest(target).connect()
    }

    override suspend fun kick(conn: ConnectionInfo, message: Component) {
        player(conn)?.disconnect(message)
    }

    override suspend fun tell(conn: ConnectionInfo, message: Component) {
        val player = player(conn) ?: return
        if (limbo?.tell(player, message) != true) player.sendMessage(message)
    }

    private fun player(conn: ConnectionInfo): Player? =
        proxy.getPlayer(conn.playerId.value).orElse(null)?.takeIf {
            connections.get(it.uniqueId, it)?.connectionId == conn.connectionId
        }
}
