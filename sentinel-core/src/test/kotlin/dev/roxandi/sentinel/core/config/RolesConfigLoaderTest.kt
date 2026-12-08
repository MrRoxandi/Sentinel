// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.time.Duration
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RolesConfigLoaderTest {

    @TempDir
    lateinit var dir: Path

    @Test
    fun `groups expand through inheritance and rules accept composites`() {
        write("""
            sync-interval: 2h
            groups:
              member:
                roles: [{ guild: "1", role: "2" }]
              vip:
                inherit: [member]
                roles: [{ guild: "1", role: "3" }]
            rules:
              - when: linked
                give: vip
              - when:
                  all:
                    - linked
                    - not: group:staff
                give: { guild: "1", role: "4" }
              - when: "recent-login:7d"
                take: member
        """.trimIndent())

        val result = RolesConfigLoader(dir).load()
        assertTrue(result.ok, result.problems.toString())
        val config = result.config
        assertEquals(Duration.ofHours(2), config.syncInterval)
        assertEquals(setOf(RoleTarget("1", "2"), RoleTarget("1", "3")), config.rules[0].give.toSet())
        assertTrue(config.rules[1].condition is RoleCondition.AllOf)
        assertEquals(listOf(RoleTarget("1", "2")), config.rules[2].take)
    }

    @Test
    fun `reverse rules parse when direction is both`() {
        write("""
            direction: both
            reverse:
              - role: { guild: "1", role: "9" }
                group: approved
        """.trimIndent())
        val result = RolesConfigLoader(dir).load()
        assertTrue(result.ok, result.problems.toString())
        assertEquals("approved", result.config.reverse.single().group)
        assertEquals(RoleTarget("1", "9"), result.config.reverse.single().target)
    }

    @Test
    fun `reverse rules without direction both are rejected`() {
        write("""
            reverse:
              - role: { guild: "1", role: "9" }
                group: approved
        """.trimIndent())
        assertTrue(RolesConfigLoader(dir).load().problems.any { it.path == "reverse" })
    }

    @Test
    fun `an unknown group is reported`() {
        write("""
            groups:
              vip:
                roles: [{ guild: "1", role: "2" }]
            rules:
              - when: linked
                give: missing
        """.trimIndent())
        val result = RolesConfigLoader(dir).load()
        assertTrue(result.problems.any { it.path.contains("give") && it.message.contains("missing") })
    }

    @Test
    fun `a group cycle is reported`() {
        write("""
            groups:
              a:
                inherit: [b]
              b:
                inherit: [a]
            rules: []
        """.trimIndent())
        val result = RolesConfigLoader(dir).load()
        assertTrue(result.problems.any { it.message.contains("cycle") })
    }

    @Test
    fun `unknown conditions and directions are reported`() {
        write("""
            direction: sideways
            rules:
              - when: "group:"
                give: { guild: "1", role: "2" }
        """.trimIndent())
        val result = RolesConfigLoader(dir).load()
        assertTrue(result.problems.any { it.path == "direction" })
        assertTrue(result.problems.any { it.path == "rules[0].when" })
    }

    private fun write(text: String) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("roles.yml"), text)
    }
}


