// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.discord

import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import java.time.Instant
import net.dv8tion.jda.api.entities.RoleConnectionMetadata.MetadataType
import net.dv8tion.jda.api.utils.data.DataObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinkedRolesTest {

    @Test
    fun `metadata exposes the four sentinel fields with discord types`() {
        val metadata = LinkedRoles.metadata()
        assertEquals(4, metadata.size)
        val byKey = metadata.associateBy { it.key }
        assertEquals(MetadataType.BOOLEAN_EQUAL, byKey.getValue(LinkedRoles.KEY_LINKED).type)
        assertEquals(MetadataType.DATETIME_GREATER_THAN_OR_EQUAL, byKey.getValue(LinkedRoles.KEY_LINKED_SINCE).type)
        assertEquals(MetadataType.INTEGER_GREATER_THAN_OR_EQUAL, byKey.getValue(LinkedRoles.KEY_SESSIONS).type)
        assertEquals(MetadataType.BOOLEAN_EQUAL, byKey.getValue(LinkedRoles.KEY_FROZEN).type)
        assertTrue(metadata.all { it.name.isNotBlank() && it.description.isNotBlank() })
    }

    @Test
    fun `values use discord strings and epoch seconds`() {
        val snapshot = LinkedRoleSnapshot(
            linked = true,
            linkedSince = Instant.parse("2026-12-07T00:00:00Z"),
            activeSessions = 2,
            frozen = false,
        )
        val values = LinkedRoles.values(snapshot)
        assertEquals("1", values.getValue(LinkedRoles.KEY_LINKED))
        assertEquals("2", values.getValue(LinkedRoles.KEY_SESSIONS))
        assertEquals("0", values.getValue(LinkedRoles.KEY_FROZEN))
        assertEquals("1796601600", values.getValue(LinkedRoles.KEY_LINKED_SINCE))
    }

    @Test
    fun `an unlinked snapshot omits linked-since`() {
        val values = LinkedRoles.values(
            LinkedRoleSnapshot(linked = false, linkedSince = null, activeSessions = 0, frozen = true),
        )
        assertFalse(LinkedRoles.KEY_LINKED_SINCE in values)
        assertEquals("0", values.getValue(LinkedRoles.KEY_LINKED))
        assertEquals("1", values.getValue(LinkedRoles.KEY_FROZEN))
    }

    @Test
    fun `payload is the discord role-connection body`() {
        val body = LinkedRoles.payload(
            LinkedRoleSnapshot(true, Instant.parse("2026-12-07T00:00:00Z"), 1, false),
            platformName = "Sentinel",
        )
        val json = DataObject.fromJson(body.toString())
        assertEquals("Sentinel", json.getString("platform_name"))
        val metadata = json.getObject("metadata")
        assertEquals("1", metadata.getString(LinkedRoles.KEY_LINKED))
        assertEquals("1", metadata.getString(LinkedRoles.KEY_SESSIONS))
        assertEquals(LinkedRoles.values(LinkedRoleSnapshot(true, Instant.parse("2026-12-07T00:00:00Z"), 1, false)).size, metadata.keys().size)
    }

    @Test
    fun `merge combines linked accounts behind one discord user`() {
        val merged = LinkedRoles.merge(
            listOf(
                LinkedRoleSnapshot(true, Instant.parse("2026-12-07T00:00:00Z"), 2, false),
                LinkedRoleSnapshot(true, Instant.parse("2026-11-01T00:00:00Z"), 1, true),
            ),
        )
        assertEquals(true, merged.linked)
        assertEquals(Instant.parse("2026-11-01T00:00:00Z"), merged.linkedSince)
        assertEquals(3, merged.activeSessions)
        assertEquals(true, merged.frozen)
    }

    @Test
    fun `merge of no accounts is unlinked`() {
        val merged = LinkedRoles.merge(emptyList())
        assertEquals(false, merged.linked)
        assertEquals(0, merged.activeSessions)
        assertEquals(null, merged.linkedSince)
    }

    @Test
    fun `authorize url carries the role-connections scope and encoded redirect`() {
        val url = LinkedRoles.authorizeUrl(
            "123",
            "https://sentinel.example.com/linked-roles?x=1",
            "state value",
        )
        assertTrue(url.startsWith("https://discord.com/oauth2/authorize?client_id=123&response_type=code"))
        assertTrue(url.contains("redirect_uri=https%3A%2F%2Fsentinel.example.com%2Flinked-roles%3Fx%3D1"))
        assertTrue(url.contains("scope=role_connections.write%20identify"))
        assertTrue(url.contains("state=state%20value"))
    }
}
