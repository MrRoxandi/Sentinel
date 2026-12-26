// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.ConnectionInfo
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Player equality can be UUID-based. Only the exact joining entity owns this gate. */
internal class WorldConnections<P : Any> {
    private val current = ConcurrentHashMap<UUID, Entry<P>>()

    class Entry<P>(val conn: ConnectionInfo, val player: P, pending: Boolean) {
        private enum class Phase { PRIMARY, PENDING, HELD, RELEASED, REFUSED }

        @Volatile private var phase = if (pending) Phase.PENDING else Phase.PRIMARY

        val frozen get() = when (phase) {
            Phase.PRIMARY, Phase.RELEASED -> false
            else -> true
        }

        // Transitions run only at join or on the entity scheduler; chat reads asynchronously.
        fun begin() {
            if (phase == Phase.PRIMARY) phase = Phase.PENDING
        }

        fun confirm(): Boolean {
            if (phase != Phase.PENDING) return false
            phase = Phase.HELD
            return true
        }

        fun release() {
            if (phase != Phase.REFUSED) phase = Phase.RELEASED
        }

        fun refuse(): Boolean {
            if (phase == Phase.REFUSED) return false
            // A plugin can cancel the kick. Never let a refused player through.
            phase = Phase.REFUSED
            return true
        }
    }

    fun join(conn: ConnectionInfo, player: P, pending: Boolean): Entry<P> =
        Entry(conn, player, pending).also { current[conn.playerId.value] = it }

    fun find(conn: ConnectionInfo) =
        current[conn.playerId.value]?.takeIf { it.conn.connectionId == conn.connectionId }

    fun frozen(id: UUID, player: P): Boolean =
        current[id]?.let { it.player === player && it.frozen } == true

    fun quit(id: UUID, player: P): ConnectionInfo? {
        val entry = current[id] ?: return null
        return if (entry.player === player && current.remove(id, entry)) entry.conn else null
    }

    fun clear() = current.clear()
}
