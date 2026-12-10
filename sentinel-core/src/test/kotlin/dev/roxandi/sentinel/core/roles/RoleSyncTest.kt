// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.roles

import dev.roxandi.sentinel.core.auth.MutableClock
import dev.roxandi.sentinel.core.config.RoleCondition
import dev.roxandi.sentinel.core.config.RoleDirection
import dev.roxandi.sentinel.core.config.ReverseRule
import dev.roxandi.sentinel.core.config.RoleRule
import dev.roxandi.sentinel.core.config.RoleTarget
import dev.roxandi.sentinel.core.config.RolesConfig
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.RoleGrantsPort
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RoleSyncTest {

    private val player = PlayerId(UUID.randomUUID())
    private val guild = "1"
    private val role = RoleTarget(guild, "2")
    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))
    private val grants = FakeGrants()
    private val gateway = FakeGateway()
    private val facts = FakeFacts()

    @Test
    fun `a matching rule adds only missing roles`() = runBlocking {
        val sync = RoleSync(
            { RolesConfig(rules = listOf(RoleRule(RoleCondition.Linked, listOf(role)))) },
            facts,
            gateway,
            grants,
            clock,
        )
        val first = sync.reconcile(player)
        assertEquals(1, first.added)
        assertEquals(0, first.removed)
        assertTrue(grants.grantedTo(facts.discordId(player)!!).contains(role))

        val second = sync.reconcile(player)
        assertEquals(0, second.added)
        assertEquals(0, second.removed)
        assertEquals(1, gateway.added)
    }

    @Test
    fun `a role that no rule wants any more is removed`() = runBlocking {
        val config = RolesConfig(rules = listOf(RoleRule(RoleCondition.Group("vip"), listOf(role))))
        facts.groups += "vip"
        val sync = RoleSync({ config }, facts, gateway, grants, clock)
        sync.reconcile(player)

        facts.groups -= "vip"
        val result = sync.reconcile(player)
        assertEquals(1, result.removed)
        assertFalse(grants.grantedTo(facts.discordId(player)!!).contains(role))
        assertEquals(1, gateway.removed)
    }

    @Test
    fun `a take rule removes a role from the desired set`() = runBlocking {
        val config = RolesConfig(
            rules = listOf(
                RoleRule(RoleCondition.Linked, listOf(role)),
                RoleRule(RoleCondition.Linked, take = listOf(role)),
            ),
        )
        val result = RoleSync({ config }, facts, gateway, grants, clock).reconcile(player)
        assertEquals(0, result.added)
        assertTrue(grants.grantedTo(facts.discordId(player)!!).isEmpty())
    }

    @Test
    fun `a player without discord is skipped`() = runBlocking {
        facts.discordIdValue = null
        val sync = RoleSync(
            { RolesConfig(rules = listOf(RoleRule(RoleCondition.Linked, listOf(role)))) },
            facts,
            gateway,
            grants,
            clock,
        )
        assertEquals(RoleSyncResult(), sync.reconcile(player))
        assertEquals(0, gateway.added)
    }

    @Test
    fun `any and not compose`() = runBlocking {
        facts.groups += "staff"
        val condition = RoleCondition.AllOf(
            listOf(
                RoleCondition.Linked,
                RoleCondition.Not(RoleCondition.Group("vip")),
            ),
        )
        val config = RolesConfig(rules = listOf(RoleRule(condition, listOf(role))), direction = RoleDirection.GAME_TO_DISCORD)
        val result = RoleSync({ config }, facts, gateway, grants, clock).reconcile(player)
        assertEquals(1, result.added)
    }

    @Test
    fun `direction both maps a discord role to a group`() = runBlocking {
        val reverseRole = RoleTarget(guild, "9")
        gateway.memberRolesValue = setOf(reverseRole.roleId)
        facts.groups -= "approved"
        val config = RolesConfig(
            direction = RoleDirection.BOTH,
            reverse = listOf(ReverseRule(reverseRole, "approved")),
        )
        RoleSync({ config }, facts, gateway, grants, clock).reconcile(player)
        assertTrue("approved" in facts.groups)
    }

    @Test
    fun `a role granted by sentinel does not feed back into a group`() = runBlocking {
        val reverseRole = RoleTarget(guild, "9")
        gateway.memberRolesValue = setOf(reverseRole.roleId)
        facts.groups -= "approved"
        grants.record(facts.discordId(player)!!, reverseRole)
        val config = RolesConfig(
            direction = RoleDirection.BOTH,
            reverse = listOf(ReverseRule(reverseRole, "approved")),
        )
        RoleSync({ config }, facts, gateway, grants, clock).reconcile(player)
        assertFalse("approved" in facts.groups)
    }

    @Test
    fun `nickname is only changed when configured`() = runBlocking {
        val config = RolesConfig(
            nickname = dev.roxandi.sentinel.core.config.NicknameConfig(true, "{minecraft}", listOf(guild)),
        )
        val result = RoleSync({ config }, facts, gateway, grants, clock).reconcile(player)
        assertTrue(result.nicknameChanged)
        assertEquals(listOf("Roxandi"), gateway.nicknames)
    }

    @Test
    fun `an ordering placeholder with a non-numeric side does not match`() = runBlocking {
        facts.placeholderValue = "10"
        val config = { rule: String -> RolesConfig(rules = listOf(RoleRule(RoleCondition.Placeholder(rule), listOf(role)))) }
        assertEquals(0, RoleSync({ config("%level% > abc") }, facts, gateway, grants, clock).reconcile(player).added)
        assertEquals(1, RoleSync({ config("%level% >= 5") }, facts, gateway, grants, clock).reconcile(player).added)
    }

    private inner class FakeFacts : PlayerFacts {
        var discordIdValue: String? = "42"
        val groups = mutableSetOf<String>()

        override suspend fun discordId(player: PlayerId): String? = discordIdValue
        override suspend fun linked(player: PlayerId) = discordIdValue != null
        override suspend fun twoFactorActive(player: PlayerId) = discordIdValue != null
        override suspend fun inGroup(player: PlayerId, group: String) = group in groups
        override suspend fun hasPermission(player: PlayerId, node: String) = false
        override suspend fun lastLogin(player: PlayerId): Instant = clock.instant()
        var placeholderValue: String? = null
        override suspend fun placeholder(player: PlayerId, expression: String): String? = placeholderValue
        override suspend fun minecraftName(player: PlayerId) = "Roxandi"
        override suspend fun discordName(player: PlayerId) = "roxandi"
        override suspend fun addGroup(player: PlayerId, group: String): Boolean {
            groups += group
            return true
        }
    }

    private inner class FakeGateway : RoleGateway {
        var added = 0
        var removed = 0
        val nicknames = mutableListOf<String>()
        var memberRolesValue: Set<String> = emptySet()

        override suspend fun addRole(guildId: String, userId: String, roleId: String): Boolean {
            added++
            return true
        }

        override suspend fun removeRole(guildId: String, userId: String, roleId: String): Boolean {
            removed++
            return true
        }

        override suspend fun setNickname(guildId: String, userId: String, nickname: String): Boolean {
            nicknames += nickname
            return true
        }

        override suspend fun memberRoles(guildId: String, userId: String): Set<String> = memberRolesValue
    }

    private inner class FakeGrants : RoleGrantsPort {
        private val rows = mutableMapOf<String, MutableSet<RoleTarget>>()

        override suspend fun grantedTo(userId: String): Set<RoleTarget> = rows[userId].orEmpty().toSet()
        override suspend fun record(userId: String, target: RoleTarget) {
            rows.getOrPut(userId) { mutableSetOf() } += target
        }

        override suspend fun forget(userId: String, target: RoleTarget) {
            rows[userId]?.remove(target)
        }
    }
}

