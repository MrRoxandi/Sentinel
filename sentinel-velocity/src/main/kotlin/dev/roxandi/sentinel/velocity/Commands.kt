// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.permission.Tristate
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import com.velocitypowered.api.command.SimpleCommand
import com.velocitypowered.api.proxy.Player
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.CodeResult
import dev.roxandi.sentinel.core.SentinelCore
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.doctor.Severity
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.BanRecord
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.SessionsPort
import dev.roxandi.sentinel.core.config.SentinelConfig
import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class LinkCommand(private val plugin: SentinelVelocityPlugin) : SimpleCommand {
    override fun hasPermission(invocation: SimpleCommand.Invocation): Boolean =
        // Allowed unless a permission plugin denies it: a held player has to reach these.
        invocation.source().getPermissionValue("sentinel.link") != Tristate.FALSE

    override fun execute(invocation: SimpleCommand.Invocation) {
        val source = invocation.source()
        val player = source as? Player ?: return plugin.send(source, "command.player-only")
        val arg = invocation.arguments().firstOrNull()
        plugin.scope.launch {
            runCatching {
                val requestedChannel = arg
                    ?.let { runCatching { ChannelId(it.lowercase()) }.getOrNull() }
                    ?.takeIf { it in plugin.config().channels.order }
                if (!plugin.core.canManageLinks(PlayerId(player.uniqueId))) {
                    plugin.send(source, "waiting.command-blocked")
                } else if (requestedChannel != null && plugin.core.channels.get(requestedChannel)?.linking is LinkingFlow.InGameSetup) {
                    val result = plugin.core.setupChannel(PlayerId(player.uniqueId), player.username, "Minecraft", requestedChannel) {
                        player.sendMessage(it)
                    }
                    when (result) {
                        is LinkResult.Linked -> {
                            plugin.send(
                                source,
                                "link.success",
                                mapOf("channel" to plugin.channelName(requestedChannel), "name" to player.username),
                            )
                            result.recoveryCodes.forEach { plugin.send(source, "recovery.code-line", mapOf("code" to it)) }
                        }

                        is LinkResult.AlreadyLinked ->
                            plugin.send(source, "link.already-linked", mapOf("channel" to plugin.channelName(requestedChannel)))

                        else -> plugin.send(source, "link.setup-failed")
                    }
                } else if (arg == null || requestedChannel != null) {
                    val channel = requestedChannel ?: plugin.defaultChannel()
                    val code = plugin.core.linkCodeFromGame(PlayerId(player.uniqueId), channel) ?: return@runCatching
                    plugin.send(
                        source,
                        "link.code",
                        mapOf(
                            "channel" to plugin.channelName(channel),
                            "minutes" to plugin.config().linking.codeTtl.toMinutes().toString(),
                            "code" to code,
                        ),
                    )
                    val deepLink = (plugin.core.channels.get(channel)?.linking as? LinkingFlow.CodeFromGame)
                        ?.deepLink?.invoke(code)
                    deepLink?.let { plugin.send(source, "link.open", mapOf("url" to it)) }
                } else {
                    when (val result = plugin.core.completeLinkFromGame(PlayerId(player.uniqueId), player.username, arg)) {
                        is LinkResult.Linked -> {
                            plugin.send(
                                source,
                                "link.success",
                                mapOf("channel" to plugin.channelName(result.account.channel), "name" to player.username),
                            )
                            result.recoveryCodes.forEach { plugin.send(source, "recovery.code-line", mapOf("code" to it)) }
                        }

                        LinkResult.InvalidCode -> plugin.send(source, "link.invalid-code")
                        LinkResult.Busy -> plugin.send(source, "link.busy")
                        LinkResult.LimitReached -> plugin.send(source, "link.channel-occupied", mapOf("channel" to plugin.channelName(ChannelId.DISCORD)))
                        is LinkResult.AlreadyLinked -> plugin.send(
                            source,
                            "link.already-linked",
                            mapOf("channel" to plugin.channelName(ChannelId.DISCORD)),
                        )
                    }
                }
            }.warnOnFailure { "Command of ${(source as? Player)?.username ?: "console"} failed" }
                .onFailure { plugin.send(source, "command.internal-error") }
        }
    }
}

class TwoFactorCommand(private val plugin: SentinelVelocityPlugin) : SimpleCommand {
    override fun hasPermission(invocation: SimpleCommand.Invocation): Boolean =
        // Allowed unless a permission plugin denies it: a held player has to reach these.
        invocation.source().getPermissionValue("sentinel.status") != Tristate.FALSE

    override fun execute(invocation: SimpleCommand.Invocation) {
        val source = invocation.source()
        val player = source as? Player ?: return plugin.send(source, "command.player-only")
        val args = invocation.arguments()
        plugin.scope.launch {
            runCatching {
                when (args.firstOrNull()?.lowercase()) {
                    null, "" -> status(source, player)
                    "logout-all" -> {
                        plugin.core.revoke(PlayerId(player.uniqueId), "player:${player.username}")
                        plugin.send(source, "session.revoked-all")
                    }

                    "recover" -> {
                        val code = args.getOrNull(1)
                        if (code == null) {
                            plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.recover")))
                        } else if (plugin.core.useRecoveryCode(PlayerId(player.uniqueId), code)) {
                            plugin.send(source, "recovery.used")
                        } else {
                            plugin.send(source, "recovery.invalid")
                        }
                    }

                    "code" -> {
                        val code = args.getOrNull(1)
                        if (code == null) {
                            plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.code")))
                        } else {
                            when (plugin.core.submitCode(PlayerId(player.uniqueId), code)) {
                                CodeResult.ACCEPTED -> plugin.send(source, "waiting.code-accepted")
                                CodeResult.INVALID -> plugin.send(source, "waiting.code-invalid")
                                CodeResult.RATE_LIMITED -> plugin.send(source, "waiting.code-limited")
                                CodeResult.NO_CHALLENGE -> plugin.send(source, "auth.timeout")
                                CodeResult.SETUP -> Unit
                            }
                        }
                    }

                    "unlink" -> {
                        val channel = args.getOrNull(1)?.let { runCatching { ChannelId(it.lowercase()) }.getOrNull() }
                        when {
                            channel == null -> plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.unlink")))
                            !plugin.core.canManageLinks(PlayerId(player.uniqueId)) -> plugin.send(source, "waiting.command-blocked")
                            plugin.core.unlink(PlayerId(player.uniqueId), channel) ->
                                plugin.send(source, "link.unlinked", mapOf("channel" to plugin.channelName(channel)))

                            else -> plugin.send(source, "link.unknown-channel", mapOf("channel" to channel.value))
                        }
                    }

                    "lang" -> {
                        val locale = args.getOrNull(1)
                        if (locale == null) {
                            plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.lang")))
                        } else {
                            plugin.setLocale(player, locale)
                        }
                    }

                    "history" -> history(source, player)
                    "resend" -> when (val result = plugin.core.resend(PlayerId(player.uniqueId))) {
                        dev.roxandi.sentinel.core.ResendResult.Sent -> plugin.send(source, "waiting.resend")
                        is dev.roxandi.sentinel.core.ResendResult.Cooldown -> plugin.send(
                            source,
                            "waiting.resend-cooldown",
                            mapOf("seconds" to result.seconds.toString()),
                        )

                        dev.roxandi.sentinel.core.ResendResult.NoChallenge -> plugin.send(source, "auth.timeout")
                    }

                    else -> plugin.send(source, "command.unknown-subcommand", mapOf("input" to args[0]))
                }
            }.warnOnFailure { "Command of ${(source as? Player)?.username ?: "console"} failed" }
                .onFailure { plugin.send(source, "command.internal-error") }
        }
    }

    private suspend fun history(source: CommandSource, player: Player) {
        val entries = plugin.core.history(PlayerId(player.uniqueId), 20)
        plugin.send(source, "history.header", mapOf("player" to player.username))
        if (entries.isEmpty()) return plugin.send(source, "history.empty")
        entries.forEach { entry ->
            val action = if (plugin.messages.raw(player.effectiveLocale?.language, "history.action.${entry.action}") != null) {
                plugin.messages.plain(player.effectiveLocale?.language, "history.action.${entry.action}")
            } else {
                entry.action
            }
            plugin.send(
                source,
                "history.entry",
                mapOf(
                    "date" to entry.at.toString(),
                    "action" to action,
                    "address" to (entry.address ?: "-"),
                ),
            )
        }
    }

    private suspend fun status(source: CommandSource, player: Player) {
        val id = PlayerId(player.uniqueId)
        val ref = plugin.core.playerRef(id)
        val links = plugin.links.forPlayer(id)
        plugin.send(source, "status.header", mapOf("player" to player.username))
        if (links.isEmpty()) {
            plugin.send(source, "status.not-linked")
        } else {
            plugin.send(
                source,
                "status.linked",
                mapOf("channels" to links.joinToString(", ") { plugin.channelName(it.channel) }),
            )
        }
        plugin.send(source, "status.sessions", mapOf("count" to plugin.core.activeSessions(id).toString()))
        plugin.send(
            source,
            "status.recovery",
            mapOf("count" to plugin.core.remainingRecoveryCodes(id).toString()),
        )

    }
}

class AdminCommand(private val plugin: SentinelVelocityPlugin) : SimpleCommand {

    override fun hasPermission(invocation: SimpleCommand.Invocation): Boolean =
        invocation.source().hasPermission("sentinel.admin")

    override fun execute(invocation: SimpleCommand.Invocation) {
        val source = invocation.source()
        val args = invocation.arguments()
        val sub = args.firstOrNull()?.lowercase()
        if (sub == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.admin")))
        if (!isAllowed(source, sub)) return plugin.send(source, "command.no-permission")
        // A held admin has only proven the password.
        if (source is Player && plugin.core.isHeld(PlayerId(source.uniqueId))) {
            return plugin.send(source, "waiting.command-blocked")
        }

        plugin.scope.launch {
            runCatching {
                when (sub) {
                    "reload" -> reload(source)
                    "debug" -> {
                        Log.debugEnabled = args.getOrNull(1)?.let { it.equals("on", true) } ?: !Log.debugEnabled
                        plugin.send(source, if (Log.debugEnabled) "admin.debug-on" else "admin.debug-off")
                    }

                    "status" -> status(source)
                    "revoke" -> revoke(source, args.getOrNull(1))
                    "info" -> info(source, args.getOrNull(1))
                    "ban" -> ban(source, args)
                    "unban" -> unban(source, args.getOrNull(1))
                    "bans" -> bans(source)
                    "roles" -> roles(source, args)
                    "audit" -> auditLog(source, args.getOrNull(1))
                    "addons" -> addons(source)
                    "freeze" -> freeze(source, args)
                    "unfreeze" -> unfreeze(source, args.getOrNull(1))
                    "stolen" -> stolen(source, args.getOrNull(1))
                    "bypass" -> bypass(source, args)
                    "migrate" -> migrate(source, args.getOrNull(1))
                    "doctor" -> {
                        val findings = plugin.diagnose()
                        plugin.send(source, "doctor.header")
                        findings.forEach { plugin.send(source, "doctor.${it.key}", it.placeholders) }
                        plugin.send(
                            source,
                            "doctor.summary",
                            mapOf(
                                "errors" to findings.count { it.severity == Severity.ERROR }.toString(),
                                "warnings" to findings.count { it.severity == Severity.WARN }.toString(),
                            ),
                        )
                    }
                    else -> plugin.send(source, "command.unknown-subcommand", mapOf("input" to sub))
                }
            }.warnOnFailure { "Command of ${(source as? Player)?.username ?: "console"} failed" }
                .onFailure { plugin.send(source, "command.internal-error") }
        }
    }

    private fun isAllowed(source: CommandSource, sub: String): Boolean =
        source !is Player ||
            source.hasPermission("sentinel.admin.$sub") ||
            source.hasPermission("sentinel.admin")

    private suspend fun reload(source: CommandSource) {
        val problems = plugin.reload()
        if (problems == null) {
            plugin.send(source, "command.reload.done", mapOf("applied" to "config.yml"))
        } else {
            plugin.send(source, "command.reload.failed")
            problems.forEach { problem ->
                plugin.send(
                    source,
                    "command.reload.problem",
                    mapOf("path" to problem.path, "problem" to problem.message),
                )
            }
        }
    }

    private fun status(source: CommandSource) {
        plugin.send(
            source,
            "admin.status",
            mapOf(
                "storage" to plugin.storageType(),
                "channels" to plugin.core.channelStatuses().entries.joinToString(", ") { "${it.key}=${it.value}" },
                "actors" to plugin.core.activeActors().toString(),
            ),
        )
    }

    private suspend fun revoke(source: CommandSource, name: String?) {
        if (name == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.revoke")))
        val target = plugin.core.playerByName(name)
        if (target == null) return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        plugin.core.revoke(PlayerId(target.player), "admin:${sourceName(source)}")
        plugin.core.auditAction(PlayerId(target.player), "admin:${sourceName(source)}", "admin.revoke", mapOf("player" to target.name))
        plugin.send(source, "admin.revoke-done", mapOf("player" to target.name))
    }

    private suspend fun info(source: CommandSource, name: String?) {
        if (name == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.info")))
        val target = plugin.core.playerByName(name)
        if (target == null) return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        val id = PlayerId(target.player)
        val links = plugin.links.forPlayer(id)
        plugin.send(source, "status.header", mapOf("player" to target.name))
        plugin.send(
            source,
            "status.linked",
            mapOf("channels" to links.joinToString(", ") { plugin.channelName(it.channel) }),
        )
        plugin.send(source, "status.sessions", mapOf("count" to plugin.core.activeSessions(id).toString()))
        plugin.send(source, "status.recovery", mapOf("count" to plugin.core.remainingRecoveryCodes(id).toString()))
    }

    private suspend fun ban(source: CommandSource, args: Array<String>) {
        val network = args.getOrNull(1)
        if (network == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.ban")))
        val canonical = dev.roxandi.sentinel.core.net.Networks.canonical(network)
        if (canonical == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.network")))
        val reason = args.drop(2).joinToString(" ").ifBlank { plugin.plain(source, "ban.reason.admin") }
        plugin.bans.add(
            BanRecord(
                id = UUID.randomUUID(),
                network = canonical,
                reason = reason,
                createdBy = "admin:${sourceName(source)}",
                createdAt = Clock.systemUTC().instant(),
                expiresAt = null,
            ),
        )
        plugin.core.auditAction(null, "admin:${sourceName(source)}", "admin.ban", mapOf("network" to canonical, "reason" to reason))
        plugin.send(source, "admin.ban-done", mapOf("network" to canonical))
    }

    private suspend fun unban(source: CommandSource, network: String?) {
        if (network == null) return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.unban")))
        val canonical = dev.roxandi.sentinel.core.net.Networks.canonical(network) ?: network
        plugin.bans.remove(canonical)
        plugin.core.auditAction(null, "admin:${sourceName(source)}", "admin.unban", mapOf("network" to canonical))
        plugin.send(source, "admin.unban-done", mapOf("network" to canonical))
    }

    private suspend fun bans(source: CommandSource) {
        val active = plugin.bans.active(Clock.systemUTC().instant())
        plugin.send(source, "admin.bans-header", mapOf("count" to active.size.toString()))
        if (active.isEmpty()) return plugin.send(source, "admin.bans-none")
        active.forEach { ban ->
            plugin.send(
                source,
                "admin.bans-entry",
                mapOf(
                    "network" to ban.network,
                    "date" to (ban.expiresAt?.toString() ?: plugin.plain(source, "admin.never")),
                    "actor" to ban.createdBy,
                ),
            )
        }
    }

    private suspend fun freeze(source: CommandSource, args: Array<String>) {
        val name = args.getOrNull(1)
            ?: return plugin.send(source, "command.invalid-usage", mapOf("usage" to "/sentinel freeze <player> [reason]"))
        val target = plugin.core.playerByName(name)
            ?: return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        plugin.core.setFrozen(
            PlayerId(target.player),
            true,
            "admin:${sourceName(source)}",
            args.drop(2).joinToString(" ").ifBlank { null },
        )
        plugin.send(source, "admin.freeze-done", mapOf("player" to target.name))
    }

    private suspend fun unfreeze(source: CommandSource, name: String?) {
        if (name == null) {
            return plugin.send(source, "command.invalid-usage", mapOf("usage" to "/sentinel unfreeze <player>"))
        }
        val target = plugin.core.playerByName(name)
            ?: return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        plugin.core.setFrozen(PlayerId(target.player), false, "admin:${sourceName(source)}")
        plugin.send(source, "admin.unfreeze-done", mapOf("player" to target.name))
    }

    private suspend fun stolen(source: CommandSource, name: String?) {
        if (name == null) {
            return plugin.send(source, "command.invalid-usage", mapOf("usage" to "/sentinel stolen <player>"))
        }
        val target = plugin.core.playerByName(name)
            ?: return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        plugin.core.markStolen(PlayerId(target.player), "admin:${sourceName(source)}")
        plugin.send(source, "admin.stolen-done", mapOf("player" to target.name))
    }

    private suspend fun bypass(source: CommandSource, args: Array<String>) {
        if (source is Player) return plugin.send(source, "command.console-only")
        val name = args.getOrNull(1)
        val minutes = args.getOrNull(2)?.toLongOrNull()?.takeIf { it in 1..MAX_BYPASS_MINUTES }
        if (name == null || minutes == null) {
            return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.bypass")))
        }
        val target = plugin.core.playerByName(name)
            ?: return plugin.send(source, "command.player-not-found", mapOf("player" to name))
        plugin.core.bypass(PlayerId(target.player), java.time.Duration.ofMinutes(minutes), "console")
        plugin.send(source, "admin.bypass-done", mapOf("player" to target.name, "minutes" to minutes.toString()))
    }

    private suspend fun migrate(source: CommandSource, typeName: String?) {
        if (source is Player) return plugin.send(source, "command.console-only")
        val type = dev.roxandi.sentinel.core.config.StorageType.entries.firstOrNull { it.name.equals(typeName, ignoreCase = true) }
            ?: return plugin.send(source, "command.invalid-usage", mapOf("usage" to plugin.plain(source, "command.usage.migrate")))
        val name = type.name.lowercase()
        plugin.send(source, "admin.migrate-started", mapOf("type" to name))
        runCatching { plugin.migrateTo(type) }
            .onSuccess { plugin.send(source, "admin.migrate-done", mapOf("type" to name, "count" to it.toString())) }
            .onFailure {
                Log.error("Database copy to $name failed", it)
                plugin.send(source, "admin.migrate-failed", mapOf("reason" to (it.message ?: it::class.simpleName.orEmpty())))
            }
    }

    private fun addons(source: CommandSource) {
        plugin.send(source, "admin.addons-header", mapOf("count" to plugin.addons.size.toString()))
        if (plugin.addons.isEmpty()) return plugin.send(source, "admin.addons-none")
        plugin.addons.forEach { addon ->
            plugin.send(
                source,
                "admin.addons-entry",
                mapOf(
                    "id" to addon.info.id,
                    "version" to addon.info.version,
                    "channels" to addon.channels.joinToString(", ") { it.id.value },
                ),
            )
        }
    }

    private suspend fun auditLog(source: CommandSource, name: String?) {
        val target = name?.let { plugin.core.playerByName(it) }
        if (target == null) {
            return plugin.send(source, "command.player-not-found", mapOf("player" to name.orEmpty()))
        }
        val entries = plugin.core.auditRecent(PlayerId(target.player), 20)
        plugin.send(source, "admin.audit-header", mapOf("player" to target.name))
        entries.forEach { entry ->
            plugin.send(
                source,
                "admin.audit-entry",
                mapOf(
                    "date" to entry.at.toString(),
                    "action" to entry.action,
                    "actor" to entry.actor,
                ),
            )
        }
    }

    private suspend fun roles(source: CommandSource, args: Array<String>) {
        if (args.getOrNull(1) != "sync") {
            return plugin.send(
                source,
                "command.invalid-usage",
                mapOf("usage" to plugin.plain(source, "command.usage.roles")),
            )
        }
        val name = args.getOrNull(2)
        val ids = if (name == null) {
            plugin.allPlayers()
        } else {
            listOfNotNull(plugin.core.playerByName(name)?.let { PlayerId(it.player) })
        }
        if (ids.isEmpty()) return plugin.send(source, "command.player-not-found", mapOf("player" to name.orEmpty()))
        var added = 0
        var removed = 0
        ids.forEach { player ->
            val result = plugin.syncRoles(player)
            added += result.added
            removed += result.removed
        }
        plugin.send(
            source,
            "admin.roles-synced",
            mapOf("player" to (name ?: "all"), "added" to added.toString(), "removed" to removed.toString()),
        )
    }

    private fun sourceName(source: CommandSource): String =
        (source as? Player)?.username ?: "console"

    private companion object {
        const val MAX_BYPASS_MINUTES = 1440L
    }
}












