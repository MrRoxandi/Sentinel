// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.plugin.PluginContainer
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.server.RegisteredServer
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import java.util.concurrent.ConcurrentHashMap
import net.elytrium.limboapi.api.Limbo
import net.elytrium.limboapi.api.LimboFactory
import net.elytrium.limboapi.api.LimboSessionHandler
import net.elytrium.limboapi.api.chunk.Dimension
import net.elytrium.limboapi.api.player.GameMode
import net.elytrium.limboapi.api.player.LimboPlayer
import net.kyori.adventure.text.Component

/**
 * A waiting room inside the proxy, provided by the LimboAPI plugin, so that no backend is
 * needed to hold a challenged player.
 *
 * This is the only class that touches LimboAPI types; it must not be loaded when the plugin
 * is absent.
 */
class VirtualLimbo private constructor(
    private val proxy: ProxyServer,
    private val messages: Messages,
    private val limbo: Limbo,
) {
    private val sessions = ConcurrentHashMap<Player, Session>()

    fun hold(player: Player) {
        val title = messages.render(player.effectiveLocale?.language, "waiting.title")
        sessions[player]?.let { return it.tell(title) }
        val session = Session(player)
        session.tell(title)
        sessions[player] = session
        try {
            limbo.spawnPlayer(player, session)
        } catch (e: Exception) {
            // Fail closed: a player who cannot be held must not stay connected.
            sessions.remove(player)
            Log.error("Cannot move ${player.username} to the virtual limbo", e)
            player.disconnect(messages.render(player.effectiveLocale?.language, "auth.unavailable"))
        }
    }

    /** Sends a waiting player to [target]; false when the player is not waiting here. */
    fun release(player: Player, target: RegisteredServer): Boolean {
        val session = sessions.remove(player) ?: return false
        session.leave(target)
        return true
    }

    /** False when the player is not waiting here and can be messaged directly. */
    fun tell(player: Player, message: Component): Boolean {
        val session = sessions[player] ?: return false
        session.tell(message)
        return true
    }

    fun close() = limbo.dispose()

    private inner class Session(private val player: Player) : LimboSessionHandler {
        private var inside: LimboPlayer? = null
        private var leaveTo: RegisteredServer? = null
        private val queued = mutableListOf<Component>()

        // The client cannot take chat packets while it is still switching to the limbo.
        @Synchronized
        override fun onSpawn(server: Limbo, player: LimboPlayer) {
            inside = player
            leaveTo?.let { return player.disconnect(it) }
            player.disableFalling()
            queued.forEach(this.player::sendMessage)
            queued.clear()
        }

        @Synchronized
        fun tell(message: Component) {
            if (inside == null) queued += message else player.sendMessage(message)
        }

        @Synchronized
        fun leave(target: RegisteredServer) {
            inside?.disconnect(target) ?: run { leaveTo = target }
        }

        // Proxy commands do not run inside a limbo, so the ones a held player needs are passed on.
        override fun onChat(chat: String) {
            val command = limboCommand(chat)
            if (command == null) {
                if (chat.startsWith("/")) {
                    player.sendMessage(messages.render(player.effectiveLocale?.language, "waiting.command-blocked"))
                }
                return
            }
            proxy.commandManager.executeAsync(player, command).whenComplete { _, error ->
                error?.let { Result.failure<Unit>(it).warnOnFailure { "Limbo command of ${player.username} failed" } }
            }
        }

        override fun onDisconnect() {
            sessions.remove(player, this)
        }
    }

    companion object {
        /** Null when LimboAPI is not installed or cannot build the waiting room. */
        fun create(proxy: ProxyServer, messages: Messages): VirtualLimbo? {
            val plugin = proxy.pluginManager.getPlugin("limboapi").flatMap(PluginContainer::getInstance).orElse(null)
                ?: return null
            return runCatching {
                val factory = plugin as LimboFactory
                val world = factory.createVirtualWorld(Dimension.THE_END, 0.0, 100.0, 0.0, 0f, 0f)
                val limbo = factory.createLimbo(world).setName("Sentinel").setGameMode(GameMode.ADVENTURE)
                VirtualLimbo(proxy, messages, limbo)
            }.warnOnFailure { "LimboAPI is installed but its waiting room cannot be created" }.getOrNull()
        }
    }
}
