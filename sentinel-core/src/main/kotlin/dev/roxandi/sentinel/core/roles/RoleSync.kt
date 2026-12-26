// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.roles

import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.config.RoleCondition
import dev.roxandi.sentinel.core.config.RoleDirection
import dev.roxandi.sentinel.core.config.RoleTarget
import dev.roxandi.sentinel.core.config.RolesConfig
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.RoleGrantsPort
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Discord operations needed by role synchronization. */
interface RoleGateway {
    suspend fun addRole(guildId: String, userId: String, roleId: String): Boolean
    suspend fun removeRole(guildId: String, userId: String, roleId: String): Boolean
    suspend fun setNickname(guildId: String, userId: String, nickname: String): Boolean

    /** Null when the member cannot be read; an empty set means no roles. */
    suspend fun memberRoles(guildId: String, userId: String): Set<String>? = null
}

/** Facts about a player, supplied by the platform and its permission plugins. */
interface PlayerFacts {
    suspend fun discordId(player: PlayerId): String?
    suspend fun linked(player: PlayerId): Boolean
    suspend fun twoFactorActive(player: PlayerId): Boolean
    suspend fun inGroup(player: PlayerId, group: String): Boolean
    suspend fun hasPermission(player: PlayerId, node: String): Boolean
    suspend fun lastLogin(player: PlayerId): java.time.Instant?
    suspend fun placeholder(player: PlayerId, expression: String): String?
    suspend fun minecraftName(player: PlayerId): String
    suspend fun discordName(player: PlayerId): String?

    /** LuckPerms group mutations for `direction: both`; false when no permission plugin. */
    suspend fun addGroup(player: PlayerId, group: String): Boolean = false
    suspend fun removeGroup(player: PlayerId, group: String): Boolean = false
}

data class RoleSyncResult(
    val added: Int = 0,
    val removed: Int = 0,
    val nicknameChanged: Boolean = false,
)

/**
 * Reconciles the roles Sentinel granted with the roles the rules ask for.
 *
 * Only rows from `sentinel_role_grants` are removed, so a role given by a moderator stays.
 * A player without a Discord link is skipped; adding a role that Discord refuses (the bot
 * role is below the target role) is not recorded, so the next run retries it.
 */
class RoleSync(
    private val config: () -> RolesConfig,
    private val facts: PlayerFacts,
    private val gateway: RoleGateway,
    private val grants: RoleGrantsPort,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val locks = ConcurrentHashMap<PlayerId, Mutex>()

    suspend fun reconcile(player: PlayerId): RoleSyncResult {
        val discordId = facts.discordId(player) ?: return RoleSyncResult()
        return locks.computeIfAbsent(player) { Mutex() }.withLock {
            val cfg = config()
            val desired = desiredRoles(player, cfg)
            val current = grants.grantedTo(discordId)

            var added = 0
            val addedTargets = mutableSetOf<RoleTarget>()
            (desired - current).forEach { target ->
                if (gateway.addRole(target.guildId, discordId, target.roleId)) {
                    grants.record(discordId, target)
                    added++
                    addedTargets += target
                    Log.debug("roles") { "added $target to $discordId" }
                } else {
                    Log.warn("Discord role $target was not granted to $discordId (check the bot's role position)")
                }
            }

            var removed = 0
            (current - desired).forEach { target ->
                if (gateway.removeRole(target.guildId, discordId, target.roleId)) {
                    grants.forget(discordId, target)
                    removed++
                    Log.debug("roles") { "removed $target from $discordId" }
                }
            }

            if (cfg.direction == RoleDirection.BOTH && cfg.reverse.isNotEmpty()) {
                reverseRoles(player, cfg, discordId, current + addedTargets)
            }

            val nickname = if (cfg.nickname.enabled) syncNickname(player, cfg, discordId) else false
            RoleSyncResult(added, removed, nickname)
        }
    }

    /**
     * Discord role -> LuckPerms group.
     *
     * A role Sentinel granted itself is skipped: it is derived from the game side, and
     * feeding it back would turn a temporary game group into a permanent group.
     */
    private suspend fun reverseRoles(
        player: PlayerId,
        cfg: RolesConfig,
        discordId: String,
        managed: Set<RoleTarget>,
    ) {
        val byGuild = cfg.reverse.map { it.target.guildId }.distinct()
            .associateWith { guild -> gateway.memberRoles(guild, discordId) }
        cfg.reverse.forEach { rule ->
            if (rule.target in managed) return@forEach
            val memberRoles = byGuild[rule.target.guildId] ?: return@forEach
            val hasRole = rule.target.roleId in memberRoles
            val inGroup = facts.inGroup(player, rule.group)
            if (hasRole && !inGroup) {
                facts.addGroup(player, rule.group)
            } else if (!hasRole && inGroup) {
                facts.removeGroup(player, rule.group)
            }
        }
    }

    private suspend fun desiredRoles(player: PlayerId, cfg: RolesConfig): Set<RoleTarget> {
        val result = mutableSetOf<RoleTarget>()
        cfg.rules.forEach { rule ->
            if (matches(rule.condition, player, cfg)) {
                result += rule.give
                if (cfg.direction == RoleDirection.GAME_TO_DISCORD) {
                    result -= rule.take.toSet()
                }
            }
        }
        return result
    }

    private suspend fun syncNickname(player: PlayerId, cfg: RolesConfig, discordId: String): Boolean {
        val format = cfg.nickname.format
            .replace("{minecraft}", facts.minecraftName(player))
            .replace("{discord}", facts.discordName(player) ?: "")
        var changed = false
        cfg.nickname.guilds.forEach { guild ->
            changed = gateway.setNickname(guild, discordId, format) || changed
        }
        return changed
    }

    private suspend fun matches(condition: RoleCondition, player: PlayerId, cfg: RolesConfig): Boolean = when (condition) {
        RoleCondition.Linked -> facts.linked(player)
        RoleCondition.TwoFactorActive -> facts.twoFactorActive(player)
        is RoleCondition.Group -> facts.inGroup(player, condition.name)
        is RoleCondition.Permission -> facts.hasPermission(player, condition.node)
        is RoleCondition.RecentLogin -> facts.lastLogin(player)
            ?.isAfter(clock.instant().minus(condition.within)) == true

        is RoleCondition.Placeholder -> placeholderMatches(player, condition.expression)
        is RoleCondition.AnyOf -> condition.conditions.any { matches(it, player, cfg) }
        is RoleCondition.AllOf -> condition.conditions.all { matches(it, player, cfg) }
        is RoleCondition.Not -> !matches(condition.condition, player, cfg)
    }

    private suspend fun placeholderMatches(player: PlayerId, expression: String): Boolean {
        val operator = listOf(">=", "<=", "==", "!=", ">", "<").firstOrNull { expression.contains(it) }
        if (operator == null) {
            val value = facts.placeholder(player, expression)?.trim() ?: return false
            return value.equals("true", ignoreCase = true) || value == "1" || value.equals("yes", ignoreCase = true)
        }
        val left = expression.substringBefore(operator).trim()
        val right = expression.substringAfter(operator).trim()
        val actual = facts.placeholder(player, left)?.trim() ?: return false
        // A non-numeric side never matches an ordering operator instead of failing the sync.
        val order = actual.toDoubleOrNull()?.let { a -> right.toDoubleOrNull()?.let { b -> a.compareTo(b) } }
        return when (operator) {
            ">=" -> order != null && order >= 0
            "<=" -> order != null && order <= 0
            ">" -> order != null && order > 0
            "<" -> order != null && order < 0
            "==" -> actual == right
            "!=" -> actual != right
            else -> false
        }
    }
}

