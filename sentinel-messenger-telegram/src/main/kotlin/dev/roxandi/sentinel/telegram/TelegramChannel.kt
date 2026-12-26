// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.telegram

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginNotice
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.DeliveryResult
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelMessage
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.config.TelegramSettings
import dev.roxandi.sentinel.core.locale.Messages
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal fun telegramLinking(configured: String, username: String?) = LinkingFlow.CodeFromGame(
    instructionKey = "link.code",
    deepLink = if (!username.isNullOrBlank() && username.equals(configured, ignoreCase = true)) {
        { code -> "https://t.me/$username?start=$code" }
    } else null,
)

/**
 * Telegram Bot API channel: long polling, inline login cards and self-service commands.
 *
 * The bot can only message a user after the user wrote to it, so linking always starts
 * with `/start <code>` or with any message containing a code from the game.
 */
class TelegramChannel(
    private val settings: TelegramSettings,
    private val messages: Messages,
) : AuthChannel {

    override val id: ChannelId = ChannelId.TELEGRAM
    override val capabilities: Set<Capability> = setOf(
        Capability.PUSH_APPROVAL,
        Capability.NOTIFICATIONS,
        Capability.SELF_SERVICE,
    )
    private val manualLinking = telegramLinking(settings.botUsername, null)
    @Volatile
    override var linking: LinkingFlow = manualLinking
        private set

    private val _status = MutableStateFlow(ChannelStatus.CONNECTING)
    override fun status(): ChannelStatus = _status.value
    val statusFlow: StateFlow<ChannelStatus> = _status.asStateFlow()

    private val logger = org.slf4j.LoggerFactory.getLogger(TelegramChannel::class.java)
    private val api = TelegramApi(settings.apiUrl, settings.token)
    private var context: ChannelContext? = null
    private var poller: Job? = null

    override suspend fun start(ctx: ChannelContext) {
        linking = manualLinking
        context = ctx
        if (!settings.enabled || settings.token.isBlank()) {
            _status.value = ChannelStatus.DOWN
            return
        }
        try {
            val bot = api.getMe()
            api.deleteWebhook()
            api.setMyCommands(commands())
            linking = telegramLinking(settings.botUsername, bot.username)
            _status.value = ChannelStatus.READY
            poller = ctx.scope.launch { poll(ctx) }
        } catch (e: Exception) {
            _status.value = ChannelStatus.DOWN
            logger.error("Telegram channel failed to start", e)
            throw e
        }
    }

    override suspend fun stop() {
        poller?.cancel()
        poller = null
        linking = manualLinking
        _status.value = ChannelStatus.DOWN
    }

    override suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef {
        val message = api.sendMessage(to.id, render(prompt), buttons(prompt))
        return DeliveryRef("${to.id}:${message.messageId}")
    }

    override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult = try {
        super.deliverCard(to, prompt)
    } catch (e: TelegramRateLimited) {
        DeliveryResult.Temporary(e.retryAfterSeconds * 1_000L)
    } catch (e: TelegramException) {
        DeliveryResult.Permanent
    }

    override suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt) = edit(ref, prompt, null)

    override suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome) {
        edit(ref, prompt, outcome)
    }

    private suspend fun edit(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome?): Boolean {
        val parts = ref.value.split(':')
        require(parts.size == 2)
        try {
            api.editMessageText(parts[0], parts[1].toLong(), render(prompt, outcome), if (outcome == null) buttons(prompt) else null)
        } catch (e: TelegramException) {
            if (e.message?.contains("message to edit not found", ignoreCase = true) == true) return false
            if (e.message?.contains("message is not modified", ignoreCase = true) != true) throw e
        }
        return true
    }

    override suspend fun deliverNotice(to: ChannelAccount, notice: LoginNotice) {
        val locale = notice.locale.language
        val text = buildString {
            appendLine(messages.plain(locale, "notice.title"))
            appendLine("${messages.plain(locale, "prompt.player")}: ${notice.player.name}")
            appendLine("${messages.plain(locale, "prompt.address")}: ${notice.maskedAddress}")
            notice.geo?.let { appendLine("${messages.plain(locale, "prompt.geo")}: $it") }
            notice.server?.let { appendLine("${messages.plain(locale, "prompt.server")}: $it") }
            notice.client?.let { appendLine("${messages.plain(locale, "prompt.client")}: $it") }
            appendLine("${messages.plain(locale, "notice.time")}: ${notice.at}")
        }
        val button = messages.plain(locale, "notice.not-me") to "sn:$NOT_ME:${notice.player.player}"
        api.sendMessage(to.id, text, listOf(listOf(button)))
    }

    override suspend fun notify(to: ChannelAccount, message: ChannelMessage) {
        api.sendMessage(to.id, messages.plain(message.locale?.language, message.key, message.placeholders))
    }

    override suspend fun audit(message: ChannelMessage) {
        val chat = settings.auditChat ?: return
        api.sendMessage(chat.toString(), messages.plain(null, message.key, message.placeholders))
    }

    private suspend fun poll(ctx: ChannelContext) {
        var offset = 0L
        var backoff = 1_000L
        while (ctx.scope.isActive) {
            try {
                val updates = api.getUpdates(offset, timeoutSeconds = 50)
                _status.value = ChannelStatus.READY
                if (updates.isNotEmpty()) {
                    updates.forEach { update ->
                        offset = update.updateId + 1
                        runCatching { handle(ctx, update) }
                    }
                    backoff = 1_000L
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TelegramRateLimited) {
                _status.value = ChannelStatus.DEGRADED
                delay(e.retryAfterSeconds * 1_000L)
            } catch (e: Exception) {
                _status.value = ChannelStatus.DOWN
                logger.warn("Telegram polling failed: {}", e.message)
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    private suspend fun handle(ctx: ChannelContext, update: TgUpdate) {
        update.callbackQuery?.let { query ->
            handleCallback(ctx, query)
            return
        }
        val message = update.message ?: return
        val from = message.from ?: return
        val text = message.text?.trim() ?: return
        val account = ChannelAccount(id, from.id.toString())
        val displayName = from.username ?: from.firstName ?: from.id.toString()

        if (text.startsWith("/start")) {
            val code = text.removePrefix("/start").trim()
            if (code.isNotEmpty()) {
                reply(message.chat.id, linkResult(ctx.completeLink(code, account, displayName)))
            } else {
                reply(message.chat.id, welcome(from))
            }
            return
        }
        if (text.startsWith("/link")) {
            val code = text.removePrefix("/link").trim()
            if (code.isEmpty()) {
                reply(message.chat.id, messages.plain(localeOf(from), "link.telegram-usage"))
            } else {
                reply(message.chat.id, linkResult(ctx.completeLink(code, account, displayName)))
            }
            return
        }
        if (!text.startsWith("/")) {
            // A bare message is treated as a linking code: the VK-style flow.
            reply(message.chat.id, linkResult(ctx.completeLink(text, account, displayName)))
            return
        }

        when (text.substringBefore(' ').lowercase()) {
            "/sessions" -> sessions(ctx, account, from, message.chat.id)
            "/history" -> history(ctx, account, message.chat.id, from)
            "/logout_all" -> logoutAll(ctx, account, message.chat.id)
            "/unlink" -> unlink(ctx, account, message.chat.id)
            "/notifications" -> notifications(ctx, account, message.chat.id, from, text)
            "/recovery" -> recovery(ctx, account, message.chat.id)
            "/freeze" -> setFrozen(ctx, account, message.chat.id, true)
            "/unfreeze" -> setFrozen(ctx, account, message.chat.id, false)
            "/help" -> reply(message.chat.id, help(from))
            else -> reply(message.chat.id, help(from))
        }
    }

    private suspend fun handleCallback(ctx: ChannelContext, query: TgCallbackQuery) {
        val parts = query.data?.split(':') ?: return
        api.answerCallbackQuery(query.id)
        if (parts.size != 3 || parts[0] != "sn") return
        if (parts[1] == NOT_ME) return reportNotMe(ctx, query, parts[2])
        val decision = decisionOf(parts[1]) ?: return
        val challengeId = runCatching { ChallengeId(UUID.fromString(parts[2])) }.getOrNull() ?: return
        ctx.submitDecision(challengeId, ChannelAccount(id, query.from.id.toString()), decision)
    }

    /** "It wasn't me": the core checks the link and freezes; the notice loses its button. */
    private suspend fun reportNotMe(ctx: ChannelContext, query: TgCallbackQuery, player: String) {
        val uuid = runCatching { UUID.fromString(player) }.getOrNull() ?: return
        val message = query.message ?: return
        val locale = localeOf(query.from)
        if (!ctx.reportUnrecognizedLogin(uuid, ChannelAccount(id, query.from.id.toString()))) {
            return reply(message.chat.id, messages.plain(locale, "prompt.invalid"))
        }
        val text = message.text.orEmpty().trimEnd() + "\n\n" + messages.plain(locale, "notice.frozen")
        api.editMessageText(message.chat.id.toString(), message.messageId, text)
    }

    private suspend fun sessions(ctx: ChannelContext, account: ChannelAccount, from: TgUser, chatId: Long) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(chatId, messages.plain(null, "link.not-linked"))
        val text = buildString {
            players.forEach { player ->
                val list = ctx.sessions(player)
                appendLine(messages.plain(localeOf(from), "session.header", mapOf("count" to list.size.toString())))
                list.forEach { session ->
                    appendLine(
                        messages.plain(
                            localeOf(from),
                            "session.entry",
                            mapOf(
                                "network" to session.network,
                                "client" to messages.plain(null, if (session.trusted) "session.trusted" else "session.device"),
                                "date" to session.lastSeenAt.toString(),
                            ),
                        ),
                    )
                }
            }
        }
        reply(chatId, text)
    }

    private suspend fun history(ctx: ChannelContext, account: ChannelAccount, chatId: Long, from: TgUser) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(chatId, messages.plain(localeOf(from), "link.not-linked"))
        val entries = players.flatMap { ctx.history(it, 20) }.sortedByDescending { it.at }.take(20)
        val text = buildString {
            appendLine(messages.plain(localeOf(from), "history.header", mapOf("player" to players.first().name)))
            if (entries.isEmpty()) {
                append(messages.plain(localeOf(from), "history.empty"))
            } else {
                entries.forEach { entry ->
                    appendLine(
                        messages.plain(
                            localeOf(from),
                            "history.entry",
                            mapOf(
                                "date" to entry.at.toString(),
                                "action" to historyAction(localeOf(from), entry.action),
                                "address" to (entry.address ?: "-"),
                            ),
                        ),
                    )
                }
            }
        }
        reply(chatId, text)
    }

    private fun historyAction(locale: String?, action: String): String =
        if (messages.raw(locale, "history.action.$action") != null) {
            messages.plain(locale, "history.action.$action")
        } else {
            action
        }

    private suspend fun logoutAll(ctx: ChannelContext, account: ChannelAccount, chatId: Long) {
        ctx.accountsFor(account).forEach { ctx.revokeSessions(it) }
        reply(chatId, messages.plain(null, "session.revoked-all"))
    }

    private suspend fun unlink(ctx: ChannelContext, account: ChannelAccount, chatId: Long) {
        val players = ctx.accountsFor(account)
        val removed = players.firstOrNull()?.let { ctx.unlink(it, id) } == true
        val key = if (removed) "link.unlinked" else "link.not-linked"
        reply(chatId, messages.plain(null, key, mapOf("channel" to messages.plain(null, "channel.telegram"))))
    }

    private suspend fun notifications(
        ctx: ChannelContext,
        account: ChannelAccount,
        chatId: Long,
        from: TgUser,
        text: String,
    ) {
        val enabled = !text.endsWith("off", ignoreCase = true)
        ctx.accountsFor(account).forEach { ctx.setNotifications(it, id, enabled) }
        reply(chatId, messages.plain(localeOf(from), if (enabled) "notify.on" else "notify.off"))
    }

    private suspend fun recovery(ctx: ChannelContext, account: ChannelAccount, chatId: Long) {
        val player = ctx.accountsFor(account).firstOrNull()
            ?: return reply(chatId, messages.plain(null, "link.not-linked"))
        val codes = ctx.issueRecoveryCodes(player)
        reply(chatId, messages.plain(null, "recovery.issued") + "\n" + codes.joinToString("\n"))
    }

    private suspend fun setFrozen(ctx: ChannelContext, account: ChannelAccount, chatId: Long, frozen: Boolean) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(chatId, messages.plain(null, "link.not-linked"))
        players.forEach { ctx.setFrozen(it, frozen) }
        reply(chatId, messages.plain(null, if (frozen) "account.frozen-self" else "account.unfrozen-self"))
    }

    private suspend fun reply(chatId: Long, text: String) {
        api.sendMessage(chatId.toString(), text)
    }

    private fun linkResult(result: LinkResult): String = when (result) {
        is LinkResult.Linked -> buildString {
            append(messages.plain(null, "link.success", mapOf("channel" to messages.plain(null, "channel.telegram"), "name" to result.account.id)))
            if (result.recoveryCodes.isNotEmpty()) {
                append('\n')
                append(messages.plain(null, "recovery.issued"))
                result.recoveryCodes.forEach { append("\n`$it`") }
            }
        }

        LinkResult.InvalidCode -> messages.plain(null, "link.invalid-code")
        LinkResult.Busy -> messages.plain(null, "link.busy")
        LinkResult.LimitReached -> messages.plain(null, "link.channel-occupied", mapOf("channel" to messages.plain(null, "channel.telegram")))
        is LinkResult.AlreadyLinked -> messages.plain(null, "link.already-linked", mapOf("channel" to messages.plain(null, "channel.telegram")))
    }

    private fun welcome(from: TgUser): String = buildString {
        appendLine(messages.plain(localeOf(from), "link.telegram-welcome"))
        append(messages.plain(localeOf(from), "link.telegram-usage"))
    }

    private fun help(from: TgUser): String = buildString {
        appendLine(messages.plain(localeOf(from), "link.telegram-welcome"))
        appendLine(messages.plain(localeOf(from), "link.telegram-usage"))
        append(messages.plain(localeOf(from), "link.telegram-help"))
    }

    private fun commands(): List<Pair<String, String>> = listOf(
        "start" to messages.plain(null, "telegram.command.start"),
        "link" to messages.plain(null, "telegram.command.link"),
        "sessions" to messages.plain(null, "telegram.command.sessions"),
        "history" to messages.plain(null, "telegram.command.history"),
        "logout_all" to messages.plain(null, "telegram.command.logout_all"),
        "unlink" to messages.plain(null, "telegram.command.unlink"),
        "notifications" to messages.plain(null, "telegram.command.notifications"),
        "recovery" to messages.plain(null, "telegram.command.recovery"),
        "freeze" to messages.plain(null, "telegram.command.freeze"),
        "unfreeze" to messages.plain(null, "telegram.command.unfreeze"),
        "help" to messages.plain(null, "telegram.command.help"),
    )

    private fun render(prompt: LoginPrompt, outcome: PromptOutcome? = null): String {
        val locale = prompt.locale.language
        return buildString {
            appendLine(messages.plain(locale, "prompt.title"))
            appendLine("${messages.plain(locale, "prompt.player")}: ${prompt.player}")
            appendLine("${messages.plain(locale, "prompt.address")}: ${prompt.maskedAddress}")
            prompt.geo?.let { appendLine("${messages.plain(locale, "prompt.geo")}: $it") }
            prompt.server?.let { appendLine("${messages.plain(locale, "prompt.server")}: $it") }
            prompt.client?.let { appendLine("${messages.plain(locale, "prompt.client")}: $it") }
            appendLine("${messages.plain(locale, "prompt.expires")}: ${prompt.expiresAt}")
            outcome?.let { appendLine(messages.plain(locale, outcomeKey(it))) }
        }
    }

    private fun outcomeKey(outcome: PromptOutcome): String = when (outcome) {
        PromptOutcome.APPROVED -> "prompt.approved"
        PromptOutcome.DENIED -> "prompt.denied"
        PromptOutcome.BANNED -> "prompt.banned"
        PromptOutcome.EXPIRED -> "prompt.expired"
        PromptOutcome.CANCELLED -> "prompt.cancelled"
        PromptOutcome.DISCONNECTED -> "prompt.disconnected"
    }

    private fun buttons(prompt: LoginPrompt): List<List<Pair<String, String>>> =
        prompt.actions.map { decision ->
            val wire = wireOf(decision)
            messages.plain(prompt.locale.language, "prompt.${labelKey(decision)}") to
                "sn:$wire:${prompt.challengeId.value}"
        }.chunked(2)

    private fun decisionOf(wire: String): Decision? = when (wire) {
        "a" -> Decision.APPROVE
        "t" -> Decision.APPROVE_AND_TRUST
        "d" -> Decision.DENY
        "b" -> Decision.BAN
        else -> null
    }

    private fun wireOf(decision: Decision): String = when (decision) {
        Decision.APPROVE -> "a"
        Decision.APPROVE_AND_TRUST -> "t"
        Decision.DENY -> "d"
        Decision.BAN -> "b"
    }

    private fun labelKey(decision: Decision): String = when (decision) {
        Decision.APPROVE -> "approve"
        Decision.APPROVE_AND_TRUST -> "trust"
        Decision.DENY -> "deny"
        Decision.BAN -> "ban"
    }

    private fun localeOf(from: TgUser): String? = from.languageCode

    private companion object {
        /** Callback wire of "It wasn't me"; the third part is the player UUID, not a challenge. */
        const val NOT_ME = "x"
    }

}









