// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import java.net.InetAddress
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WorldConnectionsTest {
    private val id = UUID.randomUUID()
    private val world = WorldConnections<Player>()
    private val conn = ConnectionInfo(UUID.randomUUID(), PlayerId(id), "Alex", InetAddress.getLoopbackAddress())
    private data class Player(val id: UUID)
    private val player = Player(id)

    @Test
    fun `approval before the queued hold cannot refreeze a player`() {
        val entry = world.join(conn, player, pending = true)
        assertTrue(world.frozen(id, player))
        entry.release()
        entry.begin()
        assertFalse(entry.confirm())
        assertFalse(world.frozen(id, player))
    }

    @Test
    fun `primary login gates once and approval allows a later revocation`() {
        val entry = world.join(conn, player, pending = false)
        assertFalse(world.frozen(id, player))
        entry.begin()
        assertTrue(entry.confirm())
        assertFalse(entry.confirm())
        entry.release()
        entry.release()
        assertFalse(world.frozen(id, player))
        assertTrue(entry.refuse())
        assertTrue(world.frozen(id, player))
    }

    @Test
    fun `denial or timeout stays closed through a cancelled kick until quit`() {
        val entry = world.join(conn, player, pending = true)
        assertTrue(entry.confirm())
        assertTrue(entry.refuse())
        assertFalse(entry.refuse())
        entry.release()
        assertTrue(world.frozen(id, player))
        assertEquals(conn, world.quit(id, player))
        assertNull(world.find(conn))
        assertFalse(world.frozen(id, player))
    }

    @Test
    fun `late effects and quit cannot affect an equal replacement entity`() {
        val old = world.join(conn, player, pending = true)
        val next = conn.copy(connectionId = UUID.randomUUID())
        val replacement = Player(id)
        world.join(next, replacement, pending = true)
        assertNull(world.find(conn))
        assertNull(world.quit(id, player))
        old.release()
        assertFalse(world.frozen(id, player))
        assertTrue(world.frozen(id, replacement))
        assertEquals(next, world.quit(id, replacement))
    }

    @Test
    fun `disable invalidates queued work even before primary authentication`() {
        val entry = world.join(conn, player, pending = false)
        world.clear()
        entry.begin()
        assertNull(world.find(conn))
        assertFalse(world.frozen(id, player))
    }
}
