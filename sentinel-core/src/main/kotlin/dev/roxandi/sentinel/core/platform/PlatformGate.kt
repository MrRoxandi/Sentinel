// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.platform

import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.kyori.adventure.text.Component

/** What the platform has to do for the state machine. */
interface PlatformGate {
    val connections: Connections

    fun forget(conn: ConnectionInfo)

    /** Moves the player to the waiting screen; called after the state is Challenged. */
    suspend fun hold(challenge: Challenge)

    /** Lets the player continue to the target server. */
    suspend fun release(conn: ConnectionInfo)

    suspend fun kick(conn: ConnectionInfo, message: Component)

    /** An extra line for a held player, such as how to type a code. */
    suspend fun tell(conn: ConnectionInfo, message: Component) {}
}

/** Platform player equality can be UUID-based. A reconnect always has a different owner object. */
class Connections {
    private class Binding(val owner: Any, val conn: ConnectionInfo, val configuring: Boolean)
    private val current = ConcurrentHashMap<UUID, Binding>()

    fun get(id: UUID, owner: Any): ConnectionInfo? = current[id]?.takeIf { it.owner === owner }?.conn

    fun active(conn: ConnectionInfo): Boolean = current[conn.playerId.value]?.conn?.connectionId == conn.connectionId

    fun configuring(id: UUID, address: java.net.InetAddress): ConnectionInfo? =
        current[id]?.takeIf { it.configuring && it.conn.address == address }?.conn

    internal fun put(owner: Any, conn: ConnectionInfo, configuring: Boolean = false): ConnectionInfo? =
        current.put(conn.playerId.value, Binding(owner, conn, configuring))?.conn

    internal fun remove(conn: ConnectionInfo): Boolean {
        val binding = current[conn.playerId.value] ?: return false
        return binding.conn.connectionId == conn.connectionId && current.remove(conn.playerId.value, binding)
    }
}

enum class GateResult {
    /** The connection may continue to the backend. */
    ALLOW,

    /** The player was sent to the waiting screen; the pre-connect must be denied. */
    HELD,

    /** The player was refused; a kick or a redirect is already done. */
    DENY,
}
