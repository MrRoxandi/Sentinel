// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.core.CodeResult
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import io.papermc.paper.connection.PlayerConfigurationConnection
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent
import io.papermc.paper.event.player.PlayerCustomClickEvent
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener

/**
 * Asks for the second factor before the player enters the world.
 *
 * Only accounts that already have a link are handled here. Permissions do not exist yet in
 * this phase, so everything that depends on them (`required-for`, four-eyes) and a primary
 * login plugin, which authenticates in the world, stay with [PaperGateListener].
 */
class PaperDialogGate(
    private val plugin: SentinelPaperPlugin,
    private val world: PaperGateListener,
) : Listener {

    @EventHandler
    fun onConfigure(event: AsyncPlayerConnectionConfigureEvent) {
        val config = plugin.config()
        val connection = event.connection
        val uuid = connection.profile.id ?: return
        val name = connection.profile.name ?: return
        if (!config.authentication.enabled || config.authentication.fourEyes.groups.isNotEmpty()) return
        if (plugin.core.integrations().isNotEmpty()) return
        if (runBlocking { plugin.links.forPlayer(PlayerId(uuid)) }.isEmpty()) return

        val locale = runBlocking { plugin.accounts.get(PlayerId(uuid)) }?.locale ?: config.localization.defaultLocale
        val conn = ConnectionInfo(
            connectionId = UUID.randomUUID(),
            playerId = PlayerId(uuid),
            username = name,
            address = connection.clientAddress.address,
            clientLocale = locale,
        )
        val waiting = PaperPlatform.Waiting { show(connection, it, locale) }
        plugin.platform.waiting[conn.connectionId] = waiting
        plugin.core.track(connection, conn, configuring = true)
        try {
            plugin.scope.launch {
                runCatching { plugin.core.gate(conn) }
                    .onFailure { waiting.outcome.complete(plugin.messages.render(locale, "auth.unavailable")) }
            }
            val refusal = runCatching {
                waiting.outcome.get(config.authentication.challengeTimeout.plus(GRACE).toMillis(), TimeUnit.MILLISECONDS)
            }.getOrElse {
                if (it is java.util.concurrent.TimeoutException) plugin.core.metrics.inc("sentinel_timeouts_dialog_total")
                plugin.messages.render(locale, "auth.timeout")
            }
            if (refusal != null) {
                plugin.core.onDisconnect(conn)
                connection.disconnect(refusal)
            } else {
                world.configured(connection.clientAddress, conn)
            }
        } finally {
            plugin.platform.waiting.remove(conn.connectionId, waiting)
        }
    }

    @EventHandler
    fun onClick(event: PlayerCustomClickEvent) {
        val connection = event.commonConnection as? PlayerConfigurationConnection ?: return
        val uuid = connection.profile.id ?: return
        val conn = plugin.core.connections.get(uuid, connection) ?: return
        val waiting = plugin.platform.waiting[conn.connectionId] ?: return
        val player = PlayerId(uuid)
        when (event.identifier) {
            RESEND -> plugin.scope.launch { plugin.core.resend(player, connection) }
            CANCEL -> waiting.outcome.complete(plugin.messages.render(null, "auth.denied"))
            SUBMIT -> {
                val code = event.dialogResponseView?.getText(CODE)?.trim().orEmpty()
                if (code.isEmpty()) return
                plugin.scope.launch {
                    // A wrong code leaves the dialog open; the title says why.
                    when (plugin.core.submitCode(player, code, connection)) {
                        CodeResult.INVALID -> notice(connection, "waiting.code-invalid")
                        CodeResult.RATE_LIMITED -> notice(connection, "waiting.code-limited")
                        else -> Unit
                    }
                }
            }
        }
    }

    @EventHandler
    fun onClose(event: com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent) {
        // Paper supplies no connection ID. Fail closed on ambiguous same-address drops, never touch a joined player.
        synchronized(plugin.core.connections) {
            val conn = plugin.core.connections.configuring(event.playerUniqueId, event.ipAddress) ?: return
            plugin.core.onDisconnect(conn)
        }
    }

    private fun show(connection: PlayerConfigurationConnection, challenge: Challenge, locale: String) {
        val seconds = Duration.between(challenge.createdAt, challenge.expiresAt).seconds
        plugin.scope.launch {
            val player = challenge.connection.playerId
            val channels = plugin.links.forPlayer(player).joinToString(", ") { plugin.channelName(it.channel) }
            val code = plugin.core.acceptsCode(player)
            if (!plugin.core.connections.active(challenge.connection)) return@launch
            connection.audience.showDialog(
                dialog(
                    locale,
                    plugin.messages.render(
                        locale,
                        "waiting.dialog-body",
                        mapOf("channels" to channels, "seconds" to seconds.toString()),
                    ),
                    code,
                ),
            )
        }
    }

    private fun notice(connection: PlayerConfigurationConnection, key: String) {
        val locale = plugin.config().localization.defaultLocale
        connection.audience.showDialog(dialog(locale, plugin.messages.render(locale, key), code = true))
    }

    private fun dialog(locale: String, body: Component, code: Boolean): Dialog {
        fun button(key: String, action: Key) = ActionButton.builder(plugin.messages.render(locale, key))
            .action(DialogAction.customClick(action, null))
            .build()

        val inputs = if (code) {
            listOf(DialogInput.text(CODE, plugin.messages.render(locale, "waiting.dialog-code")).maxLength(8).build())
        } else {
            emptyList()
        }
        val buttons = buildList {
            if (code) add(button("waiting.dialog-submit", SUBMIT))
            add(button("waiting.dialog-resend", RESEND))
            add(button("waiting.dialog-cancel", CANCEL))
        }
        return Dialog.create { factory ->
            factory.empty()
                .base(
                    DialogBase.builder(plugin.messages.render(locale, "waiting.dialog-title"))
                        .canCloseWithEscape(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(listOf(DialogBody.plainMessage(body)))
                        .inputs(inputs)
                        .build(),
                )
                .type(DialogType.multiAction(buttons).build())
        }
    }

    companion object {
        private const val CODE = "code"
        private val RESEND = Key.key("sentinel", "resend")
        private val CANCEL = Key.key("sentinel", "cancel")
        private val SUBMIT = Key.key("sentinel", "code")

        /** Time for the state machine to deliver its own timeout kick first. */
        private val GRACE: Duration = Duration.ofSeconds(10)
    }
}
