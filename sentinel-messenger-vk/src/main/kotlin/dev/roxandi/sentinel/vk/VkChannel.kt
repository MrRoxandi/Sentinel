// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.vk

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
import dev.roxandi.sentinel.core.config.VkSettings
import dev.roxandi.sentinel.core.locale.Messages
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * VK community channel: Bots Long Poll, callback buttons, text commands.
 *
 * A community can only message a user after the user wrote to it, so linking always starts
 * with a message containing the code from the game.
 */
class VkChannel(
    private val settings: VkSettings,
    private val messages: Messages,
) : AuthChannel {

    override val id: ChannelId = ChannelId.VK
    override val capabilities: Set<Capability> = setOf(
        Capability.PUSH_APPROVAL,
        Capability.NOTIFICATIONS,
        Capability.SELF_SERVICE,
    )
    override val linking: LinkingFlow = LinkingFlow.CodeFromGame(instructionKey = "link.code")

    private val _status = MutableStateFlow(ChannelStatus.CONNECTING)
    override fun status(): ChannelStatus = _status.value
    val statusFlow: StateFlow<ChannelStatus> = _status.asStateFlow()

    private val logger = org.slf4j.LoggerFactory.getLogger(VkChannel::class.java)
    private val api = VkApi(settings.groupId, settings.token, settings.apiVersion)
    private var context: ChannelContext? = null
    private var poller: Job? = null

    override suspend fun start(ctx: ChannelContext) {
        context = ctx
        if (!settings.enabled || settings.token.isBlank() || settings.groupId == 0L) {
            _status.value = ChannelStatus.DOWN
            return
        }
        try {
            val server = api.getLongPollServer()
            _status.value = ChannelStatus.READY
            poller = ctx.scope.launch { poll(ctx, server) }
        } catch (e: Exception) {
            _status.value = ChannelStatus.DOWN
            logger.error("VK channel failed to start", e)
            throw e
        }
    }

    override suspend fun stop() {
        poller?.cancel()
        poller = null
        _status.value = ChannelStatus.DOWN
    }

    override suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef? {
        val peerId = to.id.toLongOrNull() ?: return null
        if (!runCatching { api.messagesAllowed(peerId) }.getOrDefault(true)) return null
        val messageId = api.sendMessage(peerId, render(prompt), keyboard(prompt))
        return DeliveryRef("$peerId:$messageId")
    }

    override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult = try {
        super.deliverCard(to, prompt)
    } catch (e: VkRateLimited) {
        DeliveryResult.Temporary(e.retryAfterSeconds * 1_000L)
    } catch (e: VkException) {
        DeliveryResult.Permanent
    }

    override suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt): Boolean {
        edit(ref, prompt, null)
        return true
    }

    override suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome) = edit(ref, prompt, outcome)

    private suspend fun edit(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome?) {
        val parts = ref.value.split(':')
        require(parts.size == 2)
        val keys = if (outcome == null) keyboard(prompt) else VkApi.emptyKeyboard()
        api.editMessage(parts[0].toLong(), parts[1].toLong(), render(prompt, outcome), keys)
    }

    override suspend fun deliverNotice(to: ChannelAccount, notice: LoginNotice) {
        val peer = to.id.toLongOrNull() ?: return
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
        val button = messages.plain(locale, "notice.not-me") to VkApi.payload(NOT_ME, notice.player.player.toString())
        api.sendMessage(peer, text, VkApi.keyboard(listOf(listOf(button))))
    }

    override suspend fun notify(to: ChannelAccount, message: ChannelMessage) {
        val peer = to.id.toLongOrNull() ?: return
        api.sendMessage(peer, messages.plain(message.locale?.language, message.key, message.placeholders))
    }

    override suspend fun audit(message: ChannelMessage) {
        val peer = settings.auditPeer ?: return
        api.sendMessage(peer, messages.plain(null, message.key, message.placeholders))
    }

    private suspend fun poll(ctx: ChannelContext, initial: VkLongPollServer) {
        var server = initial
        var backoff = 1_000L
        while (ctx.scope.isActive) {
            try {
                val response = api.poll(server)
                _status.value = if (response.failed in 1..3) ChannelStatus.DEGRADED else ChannelStatus.READY
                when (response.failed) {
                    1 -> server = server.copy(key = api.getLongPollServer().key, ts = response.ts)
                    2, 3 -> server = api.getLongPollServer()
                    else -> {
                        server = server.copy(ts = response.ts)
                        response.updates.forEach { update -> runCatching { handle(ctx, update) } }
                        backoff = 1_000L
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: VkRateLimited) {
                _status.value = ChannelStatus.DEGRADED
                delay(e.retryAfterSeconds * 1_000L)
            } catch (e: Exception) {
                _status.value = ChannelStatus.DOWN
                logger.warn("VK long poll failed: {}", e.message)
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000L)
                server = runCatching { api.getLongPollServer() }.getOrDefault(server)
            }
        }
    }

    private suspend fun handle(ctx: ChannelContext, update: JsonObject) {
        when (update["type"]?.jsonPrimitive?.contentOrNull) {
            "message_new" -> handleMessage(ctx, update)
            "message_event" -> handleEvent(ctx, update)
        }
    }

    private suspend fun handleMessage(ctx: ChannelContext, update: JsonObject) {
        val root = update["object"]?.jsonObject ?: return
        val message = root["message"]?.jsonObject ?: root
        val peer = message["peer_id"]?.jsonPrimitive?.longOrNull
            ?: message["from_id"]?.jsonPrimitive?.longOrNull
            ?: return
        val text = message["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return
        val account = ChannelAccount(id, peer.toString())
        val lower = text.lowercase()

        if (lower.startsWith("/start") || lower.startsWith("/link") || lower.startsWith("начать")) {
            val code = text.substringAfter(' ', "").trim()
            if (code.isEmpty()) {
                reply(peer, messages.plain(null, "link.vk-usage"))
            } else {
                reply(peer, linkResult(ctx.completeLink(code, account, peer.toString())))
            }
            return
        }
        if (lower == "/sessions" || lower == "сессии") return sessions(ctx, account, peer)
        if (lower == "/history" || lower == "история") return history(ctx, account, peer)
        if (lower == "/logout_all" || lower == "выйти везде") return logoutAll(ctx, account, peer)
        if (lower == "/unlink" || lower == "отвязать") return unlink(ctx, account, peer)
        if (lower.startsWith("/notifications") || lower.startsWith("уведомления")) {
            val enabled = !lower.endsWith("off") && !lower.endsWith("выкл")
            ctx.accountsFor(account).forEach { ctx.setNotifications(it, id, enabled) }
            reply(peer, messages.plain(null, if (enabled) "notify.on" else "notify.off"))
            return
        }
        if (lower == "/recovery" || lower == "коды") return recovery(ctx, account, peer)
        if (lower == "/freeze" || lower == "заморозить") return setFrozen(ctx, account, peer, true)
        if (lower == "/unfreeze" || lower == "разморозить") return setFrozen(ctx, account, peer, false)
        if (lower == "/help" || lower == "помощь") return reply(peer, messages.plain(null, "link.vk-help"))

        // A bare message is treated as a linking code.
        reply(peer, linkResult(ctx.completeLink(text, account, peer.toString())))
    }

    private suspend fun handleEvent(ctx: ChannelContext, update: JsonObject) {
        val event = update["object"]?.jsonObject ?: return
        val eventId = event["event_id"]?.jsonPrimitive?.contentOrNull ?: return
        val userId = event["user_id"]?.jsonPrimitive?.longOrNull ?: return
        val peer = event["peer_id"]?.jsonPrimitive?.longOrNull ?: userId
        api.answerEvent(eventId, userId, peer)
        val payload = event["payload"]?.jsonObject ?: return
        val action = payload["a"]?.jsonPrimitive?.contentOrNull ?: return
        val challenge = payload["c"]?.jsonPrimitive?.contentOrNull ?: return
        if (action == NOT_ME) {
            val message = event["conversation_message_id"]?.jsonPrimitive?.longOrNull
            return reportNotMe(ctx, userId, peer, message, challenge)
        }
        val decision = decisionOf(action) ?: return
        val challengeId = runCatching { ChallengeId(UUID.fromString(challenge)) }.getOrNull() ?: return
        ctx.submitDecision(challengeId, ChannelAccount(id, userId.toString()), decision)
    }

    /** "It wasn't me": the core checks the link and freezes; the notice loses its button. */
    private suspend fun reportNotMe(ctx: ChannelContext, userId: Long, peer: Long, message: Long?, player: String) {
        val uuid = runCatching { UUID.fromString(player) }.getOrNull() ?: return
        if (!ctx.reportUnrecognizedLogin(uuid, ChannelAccount(id, userId.toString()))) {
            return reply(peer, messages.plain(null, "prompt.invalid"))
        }
        val text = messages.plain(null, "notice.frozen")
        if (message == null) return reply(peer, text)
        api.editConversationMessage(peer, message, text, VkApi.emptyKeyboard())
    }

    private suspend fun sessions(ctx: ChannelContext, account: ChannelAccount, peer: Long) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(peer, messages.plain(null, "link.not-linked"))
        val text = buildString {
            players.forEach { player ->
                val list = ctx.sessions(player)
                appendLine(messages.plain(null, "session.header", mapOf("count" to list.size.toString())))
                list.forEach { session ->
                    appendLine(
                        messages.plain(
                            null,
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
        reply(peer, text)
    }

    private suspend fun history(ctx: ChannelContext, account: ChannelAccount, peer: Long) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(peer, messages.plain(null, "link.not-linked"))
        val entries = players.flatMap { ctx.history(it, 20) }.sortedByDescending { it.at }.take(20)
        val text = buildString {
            appendLine(messages.plain(null, "history.header", mapOf("player" to players.first().name)))
            if (entries.isEmpty()) {
                append(messages.plain(null, "history.empty"))
            } else {
                entries.forEach { entry ->
                    appendLine(
                        messages.plain(
                            null,
                            "history.entry",
                            mapOf(
                                "date" to entry.at.toString(),
                                "action" to historyAction(entry.action),
                                "address" to (entry.address ?: "-"),
                            ),
                        ),
                    )
                }
            }
        }
        reply(peer, text)
    }

    private fun historyAction(action: String): String =
        if (messages.raw(null, "history.action.$action") != null) {
            messages.plain(null, "history.action.$action")
        } else {
            action
        }

    private suspend fun logoutAll(ctx: ChannelContext, account: ChannelAccount, peer: Long) {
        ctx.accountsFor(account).forEach { ctx.revokeSessions(it) }
        reply(peer, messages.plain(null, "session.revoked-all"))
    }

    private suspend fun unlink(ctx: ChannelContext, account: ChannelAccount, peer: Long) {
        val removed = ctx.accountsFor(account).firstOrNull()?.let { ctx.unlink(it, id) } == true
        reply(
            peer,
            messages.plain(
                null,
                if (removed) "link.unlinked" else "link.not-linked",
                mapOf("channel" to messages.plain(null, "channel.vk")),
            ),
        )
    }

    private suspend fun recovery(ctx: ChannelContext, account: ChannelAccount, peer: Long) {
        val player = ctx.accountsFor(account).firstOrNull()
        if (player == null) return reply(peer, messages.plain(null, "link.not-linked"))
        val codes = ctx.issueRecoveryCodes(player)
        reply(peer, messages.plain(null, "recovery.issued") + "\n" + codes.joinToString("\n"))
    }

    private suspend fun setFrozen(ctx: ChannelContext, account: ChannelAccount, peer: Long, frozen: Boolean) {
        val players = ctx.accountsFor(account)
        if (players.isEmpty()) return reply(peer, messages.plain(null, "link.not-linked"))
        players.forEach { ctx.setFrozen(it, frozen) }
        reply(peer, messages.plain(null, if (frozen) "account.frozen-self" else "account.unfrozen-self"))
    }

    private suspend fun reply(peer: Long, text: String) {
        api.sendMessage(peer, text)
    }

    private fun linkResult(result: LinkResult): String = when (result) {
        is LinkResult.Linked -> buildString {
            append(
                messages.plain(
                    null,
                    "link.success",
                    mapOf("channel" to messages.plain(null, "channel.vk"), "name" to result.account.id),
                ),
            )
            if (result.recoveryCodes.isNotEmpty()) {
                append('\n')
                append(messages.plain(null, "recovery.issued"))
                result.recoveryCodes.forEach { append("\n$it") }
            }
        }

        LinkResult.InvalidCode -> messages.plain(null, "link.invalid-code")
        LinkResult.Busy -> messages.plain(null, "link.busy")
        LinkResult.LimitReached -> messages.plain(
            null,
            "link.channel-occupied",
            mapOf("channel" to messages.plain(null, "channel.vk")),
        )

        is LinkResult.AlreadyLinked -> messages.plain(
            null,
            "link.already-linked",
            mapOf("channel" to messages.plain(null, "channel.vk")),
        )
    }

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

    private fun keyboard(prompt: LoginPrompt): JsonObject {
        val rows = prompt.actions.map { decision ->
            val wire = wireOf(decision)
            messages.plain(prompt.locale.language, labelKey(decision)) to
                VkApi.payload(wire, prompt.challengeId.value.toString())
        }.chunked(2)
        return VkApi.keyboard(rows)
    }

    private fun labelKey(decision: Decision): String = when (decision) {
        Decision.APPROVE -> "prompt.approve"
        Decision.APPROVE_AND_TRUST -> "prompt.trust"
        Decision.DENY -> "prompt.deny"
        Decision.BAN -> "prompt.ban"
    }

    private fun outcomeKey(outcome: PromptOutcome): String = when (outcome) {
        PromptOutcome.APPROVED -> "prompt.approved"
        PromptOutcome.DENIED -> "prompt.denied"
        PromptOutcome.BANNED -> "prompt.banned"
        PromptOutcome.EXPIRED -> "prompt.expired"
        PromptOutcome.CANCELLED -> "prompt.cancelled"
        PromptOutcome.DISCONNECTED -> "prompt.disconnected"
    }

    private fun decisionOf(action: String): Decision? = when (action) {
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

    private companion object {
        /** Payload action of "It wasn't me"; its "c" carries the player UUID, not a challenge. */
        const val NOT_ME = "x"
    }
}





