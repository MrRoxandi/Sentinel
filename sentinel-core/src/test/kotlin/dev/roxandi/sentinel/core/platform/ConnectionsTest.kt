// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.platform

import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import java.net.InetAddress
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConnectionsTest {
    @Test
    fun `a dialog close cannot remove a world player after the handoff`() {
        val connections = Connections()
        val id = UUID.randomUUID()
        val conn = ConnectionInfo(UUID.randomUUID(), PlayerId(id), "Alex", InetAddress.getLoopbackAddress())
        val configuration = Any()
        connections.put(configuration, conn, configuring = true)
        assertEquals(conn, connections.configuring(id, conn.address))
        connections.put(Any(), conn)
        assertNull(connections.get(id, configuration))
        assertNull(connections.configuring(id, conn.address))
        assertTrue(connections.active(conn))
    }

    @Test
    fun `old command and disconnect cannot reach a new generation even for equal platform players`() {
        val connections = Connections()
        val id = UUID.randomUUID()
        val first = ConnectionInfo(UUID.randomUUID(), PlayerId(id), "Alex", InetAddress.getLoopbackAddress())
        val second = first.copy(connectionId = UUID.randomUUID())
        val oldOwner = listOf(id)
        val newOwner = listOf(id)
        connections.put(oldOwner, first)
        assertEquals(first, connections.put(newOwner, second))
        assertNull(connections.get(id, oldOwner))
        assertFalse(connections.active(first))
        assertFalse(connections.remove(first))
        assertTrue(connections.active(second))
        assertEquals(second, connections.get(id, newOwner))
        assertTrue(connections.remove(second))
        assertFalse(connections.active(second))
    }
}
