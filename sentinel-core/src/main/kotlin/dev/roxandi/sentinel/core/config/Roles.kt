// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

/** A role on a guild; both ids are Discord snowflakes. */
data class RoleTarget(val guildId: String, val roleId: String) {
    override fun toString(): String = "$guildId/$roleId"
}

enum class RoleDirection {
    GAME_TO_DISCORD,
    BOTH,
}

/**
 * Conditions use the short `source:value` form in YAML and compose with `any`, `all` and
 * `not` maps. The parser is shared by rules and group definitions.
 */
sealed interface RoleCondition {
    data object Linked : RoleCondition
    data object TwoFactorActive : RoleCondition
    data class Group(val name: String) : RoleCondition
    data class Permission(val node: String) : RoleCondition
    data class RecentLogin(val within: Duration) : RoleCondition
    data class Placeholder(val expression: String) : RoleCondition
    data class AnyOf(val conditions: List<RoleCondition>) : RoleCondition
    data class AllOf(val conditions: List<RoleCondition>) : RoleCondition
    data class Not(val condition: RoleCondition) : RoleCondition
}

data class GroupMapping(
    val roles: List<RoleTarget> = emptyList(),
    val inherit: List<String> = emptyList(),
)

data class RoleRule(
    val condition: RoleCondition,
    val give: List<RoleTarget> = emptyList(),
    val take: List<RoleTarget> = emptyList(),
)

/** A Discord role that grants a LuckPerms group when `direction` is `both`. */
data class ReverseRule(val target: RoleTarget, val group: String)

data class NicknameConfig(
    val enabled: Boolean = false,
    val format: String = "{minecraft}",
    val guilds: List<String> = emptyList(),
)

data class RolesConfig(
    val syncInterval: Duration = Duration.ofHours(6),
    val direction: RoleDirection = RoleDirection.GAME_TO_DISCORD,
    val nickname: NicknameConfig = NicknameConfig(),
    val groups: Map<String, GroupMapping> = emptyMap(),
    val rules: List<RoleRule> = emptyList(),
    val reverse: List<ReverseRule> = emptyList(),
)

data class RolesLoadResult(
    val config: RolesConfig,
    val problems: List<ConfigProblem>,
) {
    val ok: Boolean get() = problems.isEmpty()
}

/**
 * Reads `roles.yml`.
 *
 * `give` and `take` accept a role map, a group name or a list of both; groups expand
 * recursively through `inherit`. A group cycle or an unknown group is a validation error,
 * so a broken file is reported instead of producing half a role set.
 */
class RolesConfigLoader(private val dataDir: Path) {

    fun load(): RolesLoadResult {
        val file = dataDir.resolve("roles.yml")
        if (!Files.exists(file)) return RolesLoadResult(RolesConfig(), emptyList())
        val root = try {
            YamlConfigurationLoader.builder().path(file).build().load()
        } catch (e: Exception) {
            return RolesLoadResult(RolesConfig(), listOf(ConfigProblem("roles.yml", "cannot be read: ${e.message}")))
        }

        val problems = mutableListOf<ConfigProblem>()
        val groups = linkedMapOf<String, GroupMapping>()
        root.node("groups").childrenMap().forEach { (key, node) ->
            val name = key.toString()
            val roles = parseTargets(node.node("roles"), "groups.$name.roles", problems)
            val inherit = node.node("inherit").childrenList().mapNotNull { it.getString() }
            groups[name] = GroupMapping(roles, inherit)
        }
        groups.forEach { (name, group) ->
            group.inherit.forEach { parent ->
                if (parent !in groups) problems += ConfigProblem("groups.$name.inherit", "unknown group '$parent'")
            }
        }
        detectCycles(groups, problems)

        val rules = root.node("rules").childrenList().mapIndexedNotNull { index, node ->
            val path = "rules[$index]"
            val condition = parseCondition(node.node("when"), "$path.when", problems) ?: return@mapIndexedNotNull null
            val give = parseTargets(node.node("give"), "$path.give", problems, groups)
            val take = parseTargets(node.node("take"), "$path.take", problems, groups)
            RoleRule(condition, give, take)
        }

        val direction = when (val value = root.node("direction").getString("game-to-discord")) {
            "game-to-discord" -> RoleDirection.GAME_TO_DISCORD
            "both" -> RoleDirection.BOTH
            else -> {
                problems += ConfigProblem("direction", "expected game-to-discord or both, got '$value'")
                RoleDirection.GAME_TO_DISCORD
            }
        }
        val reverse = root.node("reverse").childrenList().mapIndexedNotNull { index, node ->
            val path = "reverse[$index]"
            val target = parseTargets(node.node("role"), "$path.role", problems).firstOrNull()
            val group = node.node("group").getString()?.trim()?.takeIf { it.isNotEmpty() }
            if (target == null) {
                problems += ConfigProblem("$path.role", "missing role")
                null
            } else if (group == null) {
                problems += ConfigProblem("$path.group", "missing group")
                null
            } else {
                ReverseRule(target, group)
            }
        }
        if (reverse.isNotEmpty() && direction != RoleDirection.BOTH) {
            problems += ConfigProblem("reverse", "reverse rules require direction: both")
        }
        val nicknameNode = root.node("nickname")
        val config = RolesConfig(
            syncInterval = root.node("sync-interval").getString("6h")?.let { Durations.parse(it) }
                ?: Duration.ofHours(6).also {
                    if (!root.node("sync-interval").virtual()) {
                        problems += ConfigProblem("sync-interval", "expected a duration such as 6h")
                    }
                },
            direction = direction,
            nickname = NicknameConfig(
                enabled = nicknameNode.node("enabled").getBoolean(false),
                format = nicknameNode.node("format").getString("{minecraft}") ?: "{minecraft}",
                guilds = nicknameNode.node("guilds").childrenList().mapNotNull { it.getString() },
            ),
            groups = groups,
            rules = rules,
            reverse = reverse,
        )
        if (config.syncInterval.isNegative || config.syncInterval.isZero) {
            problems += ConfigProblem("sync-interval", "must be positive")
        }
        if (config.nickname.enabled && config.nickname.format.isBlank()) {
            problems += ConfigProblem("nickname.format", "must not be empty")
        }
        return RolesLoadResult(config, problems)
    }

    private fun parseCondition(node: ConfigurationNode, path: String, problems: MutableList<ConfigProblem>): RoleCondition? {
        if (node.virtual()) {
            problems += ConfigProblem(path, "missing condition")
            return null
        }
        node.node("any").takeUnless { it.virtual() }?.let { return RoleCondition.AnyOf(parseList(it, "$path.any", problems)) }
        node.node("all").takeUnless { it.virtual() }?.let { return RoleCondition.AllOf(parseList(it, "$path.all", problems)) }
        node.node("not").takeUnless { it.virtual() }?.let { inner ->
            val condition = parseCondition(inner, "$path.not", problems) ?: return null
            return RoleCondition.Not(condition)
        }
        val raw = node.getString() ?: return null
        return parseConditionString(raw, path, problems)
    }

    private fun parseList(node: ConfigurationNode, path: String, problems: MutableList<ConfigProblem>): List<RoleCondition> =
        node.childrenList().mapIndexedNotNull { index, child ->
            parseCondition(child, "$path[$index]", problems)
        }

    private fun parseConditionString(raw: String, path: String, problems: MutableList<ConfigProblem>): RoleCondition? {
        val value = raw.trim()
        return when {
            value == "linked" -> RoleCondition.Linked
            value == "2fa-active" -> RoleCondition.TwoFactorActive
            value.startsWith("group:") -> required(value.removePrefix("group:"), path, problems)
                ?.let(RoleCondition::Group)

            value.startsWith("permission:") -> required(value.removePrefix("permission:"), path, problems)
                ?.let(RoleCondition::Permission)

            value.startsWith("placeholder:") -> required(value.removePrefix("placeholder:"), path, problems)
                ?.let(RoleCondition::Placeholder)
            value.startsWith("recent-login:") -> {
                val duration = Durations.parse(value.removePrefix("recent-login:").trim())
                if (duration == null) {
                    problems += ConfigProblem(path, "expected recent-login:<duration>")
                    null
                } else {
                    RoleCondition.RecentLogin(duration)
                }
            }

            else -> {
                problems += ConfigProblem(path, "unknown condition '$value'")
                null
            }
        }
    }

    private fun required(value: String, path: String, problems: MutableList<ConfigProblem>): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            problems += ConfigProblem(path, "condition value must not be empty")
            return null
        }
        return trimmed
    }

    private fun parseTargets(
        node: ConfigurationNode,
        path: String,
        problems: MutableList<ConfigProblem>,
        groups: Map<String, GroupMapping> = emptyMap(),
    ): List<RoleTarget> {
        if (node.virtual()) return emptyList()
        val values = if (node.isList) node.childrenList() else listOf(node)
        return values.flatMapIndexed { index, child ->
            val childPath = if (values.size == 1) path else "$path[$index]"
            when {
                child.isMap -> {
                    val guild = child.node("guild").getString()?.takeIf { it.isNotBlank() }
                    val role = child.node("role").getString()?.takeIf { it.isNotBlank() }
                    if (guild == null || role == null) {
                        problems += ConfigProblem(childPath, "expected { guild: ..., role: ... }")
                        emptyList()
                    } else {
                        listOf(RoleTarget(guild, role))
                    }
                }

                else -> {
                    val name = child.getString()?.removePrefix("group:")?.trim().orEmpty()
                    val group = groups[name]
                    if (group == null) {
                        problems += ConfigProblem(childPath, "unknown group '$name'")
                        emptyList()
                    } else {
                        expandGroup(name, groups)
                    }
                }
            }
        }.distinct()
    }

    private fun expandGroup(name: String, groups: Map<String, GroupMapping>, seen: MutableSet<String> = mutableSetOf()): List<RoleTarget> {
        if (!seen.add(name)) return emptyList()
        val group = groups[name] ?: return emptyList()
        return (group.roles + group.inherit.flatMap { expandGroup(it, groups, seen) }).distinct()
    }

    private fun detectCycles(groups: Map<String, GroupMapping>, problems: MutableList<ConfigProblem>) {
        val visiting = mutableSetOf<String>()
        val done = mutableSetOf<String>()
        fun visit(name: String): Boolean {
            if (name in done) return false
            if (!visiting.add(name)) return true
            val cycle = groups[name]?.inherit?.any { visit(it) } == true
            visiting.remove(name)
            done += name
            return cycle
        }
        groups.keys.forEach { name ->
            if (visit(name)) problems += ConfigProblem("groups.$name.inherit", "group inheritance cycle")
        }
    }
}

