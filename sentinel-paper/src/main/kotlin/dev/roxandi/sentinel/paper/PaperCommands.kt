// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.CodeResult
import dev.roxandi.sentinel.core.ResendResult
import dev.roxandi.sentinel.core.doctor.Severity
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.port.BanRecord
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.launch
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player

class PaperCommands(private val plugin: SentinelPaperPlugin) : CommandExecutor, TabCompleter {

    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<String>): Boolean {
        when (command.name.lowercase()) {
            "link" -> link(sender, args)
            "2fa" -> twoFactor(sender, args)
            "sentinel" -> sentinel(sender, args)
        }
        return true
    }

    private fun link(sender: CommandSender, args: Array<String>) {
        val player = sender as? Player ?: return plugin.send(sender, "command.player-only")
        val arg = args.firstOrNull()
        plugin.scope.launch {
            runCatching {
                val requested = arg?.let { runCatching { ChannelId(it.lowercase()) }.getOrNull() }
                    ?.takeIf { it in plugin.config().channels.order }
                if (!plugin.core.canManageLinks(PlayerId(player.uniqueId))) {
                    plugin.send(sender, "waiting.command-blocked")
                } else if (requested != null && plugin.core.channels.get(requested)?.linking is LinkingFlow.InGameSetup) {
                    val result = plugin.core.setupChannel(PlayerId(player.uniqueId), player.name, "Minecraft", requested) {
                        player.sendMessage(it)
                    }
                    when (result) {
                        is LinkResult.Linked -> {
                            plugin.send(
                                sender,
                                "link.success",
                                mapOf("channel" to plugin.channelName(requested), "name" to player.name),
                            )
                            result.recoveryCodes.forEach { plugin.send(sender, "recovery.code-line", mapOf("code" to it)) }
                        }

                        is LinkResult.AlreadyLinked ->
                            plugin.send(sender, "link.already-linked", mapOf("channel" to plugin.channelName(requested)))

                        else -> plugin.send(sender, "link.setup-failed")
                    }
                } else if (arg == null || requested != null) {
                    val channel = requested ?: plugin.defaultChannel()
                    val code = plugin.core.linkCodeFromGame(PlayerId(player.uniqueId), channel) ?: return@runCatching
                    plugin.send(
                        sender,
                        "link.code",
                        mapOf(
                            "channel" to plugin.channelName(channel),
                            "minutes" to plugin.config().linking.codeTtl.toMinutes().toString(),
                            "code" to code,
                        ),
                    )
                    (plugin.core.channels.get(channel)?.linking as? LinkingFlow.CodeFromGame)
                        ?.deepLink?.invoke(code)
                        ?.let { plugin.send(sender, "link.open", mapOf("url" to it)) }
                } else {
                    when (val result = plugin.core.completeLinkFromGame(PlayerId(player.uniqueId), player.name, arg)) {
                        is LinkResult.Linked -> {
                            plugin.send(
                                sender,
                                "link.success",
                                mapOf("channel" to plugin.channelName(result.account.channel), "name" to player.name),
                            )
                            result.recoveryCodes.forEach { plugin.send(sender, "recovery.code-line", mapOf("code" to it)) }
                        }

                        LinkResult.InvalidCode -> plugin.send(sender, "link.invalid-code")
                        LinkResult.Busy -> plugin.send(sender, "link.busy")
                        LinkResult.LimitReached -> plugin.send(
                            sender,
                            "link.channel-occupied",
                            mapOf("channel" to plugin.channelName(ChannelId.DISCORD)),
                        )

                        is LinkResult.AlreadyLinked -> plugin.send(
                            sender,
                            "link.already-linked",
                            mapOf("channel" to plugin.channelName(ChannelId.DISCORD)),
                        )
                    }
                }
            }.warnOnFailure { "Command of ${sender.name} failed" }
                .onFailure { plugin.send(sender, "command.internal-error") }
        }
    }

    private fun twoFactor(sender: CommandSender, args: Array<String>) {
        val player = sender as? Player ?: return plugin.send(sender, "command.player-only")
        val id = PlayerId(player.uniqueId)
        val sub = args.firstOrNull()?.lowercase()
        plugin.scope.launch {
            runCatching {
                when (sub) {
                    null, "" -> status(sender, player)
                    "logout-all" -> {
                        plugin.core.revoke(id, "player:${player.name}")
                        plugin.send(sender, "session.revoked-all")
                    }

                    "recover" -> {
                        val code = args.getOrNull(1)
                        when {
                            code == null -> plugin.send(
                                sender,
                                "command.invalid-usage",
                                mapOf("usage" to plugin.plain(sender, "command.usage.recover")),
                            )

                            plugin.core.useRecoveryCode(id, code) -> plugin.send(sender, "recovery.used")
                            else -> plugin.send(sender, "recovery.invalid")
                        }
                    }

                    "code" -> {
                        val code = args.getOrNull(1)
                        if (code == null) {
                            plugin.send(sender, "command.invalid-usage", mapOf("usage" to plugin.plain(sender, "command.usage.code")))
                        } else {
                            when (plugin.core.submitCode(PlayerId(player.uniqueId), code)) {
                                CodeResult.ACCEPTED -> plugin.send(sender, "waiting.code-accepted")
                                CodeResult.INVALID -> plugin.send(sender, "waiting.code-invalid")
                                CodeResult.RATE_LIMITED -> plugin.send(sender, "waiting.code-limited")
                                CodeResult.NO_CHALLENGE -> plugin.send(sender, "auth.timeout")
                                CodeResult.SETUP -> Unit
                            }
                        }
                    }

                    "unlink" -> {
                        val channel = args.getOrNull(1)?.let { runCatching { ChannelId(it.lowercase()) }.getOrNull() }
                        when {
                            channel == null -> plugin.send(sender, "command.invalid-usage", mapOf("usage" to plugin.plain(sender, "command.usage.unlink")))
                            !plugin.core.canManageLinks(PlayerId(player.uniqueId)) -> plugin.send(sender, "waiting.command-blocked")
                            plugin.core.unlink(PlayerId(player.uniqueId), channel) ->
                                plugin.send(sender, "link.unlinked", mapOf("channel" to plugin.channelName(channel)))

                            else -> plugin.send(sender, "link.unknown-channel", mapOf("channel" to channel.value))
                        }
                    }

                    "history" -> history(sender, player)
                    "resend" -> when (val result = plugin.core.resend(id)) {
                        ResendResult.Sent -> plugin.send(sender, "waiting.resend")
                        is ResendResult.Cooldown -> plugin.send(
                            sender,
                            "waiting.resend-cooldown",
                            mapOf("seconds" to result.seconds.toString()),
                        )

                        ResendResult.NoChallenge -> plugin.send(sender, "auth.timeout")
                    }

                    "lang" -> {
                        val locale = args.getOrNull(1)
                        if (locale == null) {
                            plugin.send(
                                sender,
                                "command.invalid-usage",
                                mapOf("usage" to plugin.plain(sender, "command.usage.lang")),
                            )
                        } else {
                            plugin.core.setLocale(id, locale)
                            plugin.send(sender, "command.lang.set", mapOf("locale" to locale))
                        }
                    }

                    else -> plugin.send(sender, "command.unknown-subcommand", mapOf("input" to args[0]))
                }
            }.warnOnFailure { "Command of ${sender.name} failed" }
                .onFailure { plugin.send(sender, "command.internal-error") }
        }
    }

    private suspend fun history(sender: CommandSender, player: Player) {
        val entries = plugin.core.history(PlayerId(player.uniqueId), 20)
        plugin.send(sender, "history.header", mapOf("player" to player.name))
        if (entries.isEmpty()) return plugin.send(sender, "history.empty")
        entries.forEach { entry ->
            plugin.send(
                sender,
                "history.entry",
                mapOf(
                    "date" to entry.at.toString(),
                    "action" to entry.action,
                    "address" to (entry.address ?: "-"),
                ),
            )
        }
    }

    private suspend fun status(sender: CommandSender, player: Player) {
        val id = PlayerId(player.uniqueId)
        val linked = plugin.links.forPlayer(id)
        plugin.send(sender, "status.header", mapOf("player" to player.name))
        if (linked.isEmpty()) {
            plugin.send(sender, "status.not-linked")
        } else {
            plugin.send(
                sender,
                "status.linked",
                mapOf("channels" to linked.joinToString(", ") { plugin.channelName(it.channel) }),
            )
        }
        plugin.send(sender, "status.sessions", mapOf("count" to plugin.core.activeSessions(id).toString()))
        plugin.send(
            sender,
            "status.recovery",
            mapOf("count" to plugin.core.remainingRecoveryCodes(id).toString()),
        )
    }

    private fun sentinel(sender: CommandSender, args: Array<String>) {
        val sub = args.firstOrNull()?.lowercase()
            ?: return plugin.send(sender, "command.invalid-usage", mapOf("usage" to plugin.plain(sender, "command.usage.admin")))
        if (sender is Player && !sender.hasPermission("sentinel.admin") && !sender.hasPermission("sentinel.admin.$sub")) {
            return plugin.send(sender, "command.no-permission")
        }
        when (sub) {
            "reload" -> plugin.scope.launch {
                val problems = plugin.reload()
                if (problems == null) {
                    plugin.send(sender, "command.reload.done", mapOf("applied" to "config.yml"))
                } else {
                    plugin.send(sender, "command.reload.failed")
                    problems.forEach {
                        plugin.send(sender, "command.reload.problem", mapOf("path" to it.path, "problem" to it.message))
                    }
                }
            }

            "debug" -> {
                Log.debugEnabled = args.getOrNull(1)?.let { it.equals("on", true) } ?: !Log.debugEnabled
                plugin.send(sender, if (Log.debugEnabled) "admin.debug-on" else "admin.debug-off")
            }

            "status" -> plugin.send(
                sender,
                "admin.status",
                mapOf(
                    "storage" to (plugin.core.channelStatuses().entries.joinToString(", ") { "${it.key}=${it.value}" }),
                    "channels" to plugin.core.channelStatuses().keys.joinToString(", "),
                    "actors" to plugin.core.activeActors().toString(),
                ),
            )

            "revoke" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) {
                    plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                } else {
                    plugin.core.revoke(PlayerId(target.player), "admin:${sender.name}")
                    plugin.send(sender, "admin.revoke-done", mapOf("player" to target.name))
                }
            }

            "info" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) {
                    plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                } else {
                    val id = PlayerId(target.player)
                    plugin.send(sender, "status.header", mapOf("player" to target.name))
                    plugin.send(
                        sender,
                        "status.linked",
                        mapOf("channels" to plugin.links.forPlayer(id).joinToString(", ") { plugin.channelName(it.channel) }),
                    )
                    plugin.send(sender, "status.sessions", mapOf("count" to plugin.core.activeSessions(id).toString()))
                }
            }

            "ban" -> plugin.scope.launch {
                val network = Networks.canonical(args.getOrNull(1).orEmpty()) ?: return@launch
                val reason = args.drop(2).joinToString(" ").ifBlank { plugin.plain(sender, "ban.reason.admin") }
                plugin.bans.add(
                    BanRecord(
                        id = UUID.randomUUID(),
                        network = network,
                        reason = reason,
                        createdBy = "admin:${sender.name}",
                        createdAt = Clock.systemUTC().instant(),
                        expiresAt = null,
                    ),
                )
                plugin.core.auditAction(null, "admin:${sender.name}", "admin.ban", mapOf("network" to network))
                plugin.send(sender, "admin.ban-done", mapOf("network" to network))
            }

            "unban" -> plugin.scope.launch {
                val network = Networks.canonical(args.getOrNull(1).orEmpty()) ?: return@launch
                plugin.bans.remove(network)
                plugin.core.auditAction(null, "admin:${sender.name}", "admin.unban", mapOf("network" to network))
                plugin.send(sender, "admin.unban-done", mapOf("network" to network))
            }

            "bans" -> plugin.scope.launch {
                val active = plugin.bans.active(Clock.systemUTC().instant())
                plugin.send(sender, "admin.bans-header", mapOf("count" to active.size.toString()))
                if (active.isEmpty()) plugin.send(sender, "admin.bans-none")
                active.forEach {
                    plugin.send(
                        sender,
                        "admin.bans-entry",
                        mapOf(
                            "network" to it.network,
                            "date" to (it.expiresAt?.toString() ?: plugin.plain(sender, "admin.never")),
                            "actor" to it.createdBy,
                        ),
                    )
                }
            }

            "freeze" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) return@launch plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                plugin.core.setFrozen(
                    PlayerId(target.player),
                    true,
                    "admin:${sender.name}",
                    args.drop(2).joinToString(" ").ifBlank { null },
                )
                plugin.send(sender, "admin.freeze-done", mapOf("player" to target.name))
            }

            "unfreeze" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) return@launch plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                plugin.core.setFrozen(PlayerId(target.player), false, "admin:${sender.name}")
                plugin.send(sender, "admin.unfreeze-done", mapOf("player" to target.name))
            }

            "stolen" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) return@launch plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                plugin.core.markStolen(PlayerId(target.player), "admin:${sender.name}")
                plugin.send(sender, "admin.stolen-done", mapOf("player" to target.name))
            }

            "audit" -> plugin.scope.launch {
                val target = plugin.core.playerByName(args.getOrNull(1) ?: return@launch)
                if (target == null) {
                    plugin.send(sender, "command.player-not-found", mapOf("player" to args.getOrNull(1).orEmpty()))
                } else {
                    plugin.send(sender, "admin.audit-header", mapOf("player" to target.name))
                    plugin.core.auditRecent(PlayerId(target.player)).forEach { entry ->
                        plugin.send(
                            sender,
                            "admin.audit-entry",
                            mapOf("date" to entry.at.toString(), "action" to entry.action, "actor" to entry.actor),
                        )
                    }
                }
            }

            "bypass" -> plugin.scope.launch {
                if (sender is Player) return@launch plugin.send(sender, "command.console-only")
                val name = args.getOrNull(1)
                val minutes = args.getOrNull(2)?.toLongOrNull()?.takeIf { it in 1..1440L }
                if (name == null || minutes == null) {
                    return@launch plugin.send(sender, "command.invalid-usage", mapOf("usage" to plugin.plain(sender, "command.usage.bypass")))
                }
                val target = plugin.core.playerByName(name)
                    ?: return@launch plugin.send(sender, "command.player-not-found", mapOf("player" to name))
                plugin.core.bypass(PlayerId(target.player), java.time.Duration.ofMinutes(minutes), "console")
                plugin.send(sender, "admin.bypass-done", mapOf("player" to target.name, "minutes" to minutes.toString()))
            }

            "doctor" -> plugin.scope.launch {
                val findings = plugin.diagnose()
                plugin.send(sender, "doctor.header")
                findings.forEach { plugin.send(sender, "doctor.${it.key}", it.placeholders) }
                plugin.send(
                    sender,
                    "doctor.summary",
                    mapOf(
                        "errors" to findings.count { it.severity == Severity.ERROR }.toString(),
                        "warnings" to findings.count { it.severity == Severity.WARN }.toString(),
                    ),
                )
            }

            "migrate" -> plugin.scope.launch {
                if (sender is Player) return@launch plugin.send(sender, "command.console-only")
                val type = dev.roxandi.sentinel.core.config.StorageType.entries
                    .firstOrNull { it.name.equals(args.getOrNull(1), ignoreCase = true) }
                    ?: return@launch plugin.send(sender, "command.invalid-usage", mapOf("usage" to plugin.plain(sender, "command.usage.migrate")))
                val name = type.name.lowercase()
                plugin.send(sender, "admin.migrate-started", mapOf("type" to name))
                runCatching { plugin.migrateTo(type) }
                    .onSuccess { plugin.send(sender, "admin.migrate-done", mapOf("type" to name, "count" to it.toString())) }
                    .onFailure {
                        Log.error("Database copy to $name failed", it)
                        plugin.send(sender, "admin.migrate-failed", mapOf("reason" to (it.message ?: it::class.simpleName.orEmpty())))
                    }
            }

            "roles" -> plugin.send(sender, "command.internal-error")
            else -> plugin.send(sender, "command.unknown-subcommand", mapOf("input" to sub))
        }
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<String>,
    ): List<String> = when (command.name.lowercase()) {
        "sentinel" -> if (args.size == 1) {
            listOf("reload", "debug", "status", "doctor", "revoke", "info", "ban", "unban", "bans", "audit", "freeze", "unfreeze", "stolen", "bypass", "migrate")
                .filter { it.startsWith(args[0].lowercase()) }
        } else {
            emptyList()
        }

        "link" -> plugin.config().channels.order.map { it.value }.filter { it.startsWith(args.getOrElse(0) { "" }.lowercase()) }
        "2fa" -> if (args.size == 1) listOf("logout-all", "recover", "resend", "lang", "history", "code", "unlink") else emptyList()
        else -> emptyList()
    }
}



