// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.discord

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginNotice
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.api.channel.SecondApprovalPrompt
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.DeliveryResult
import net.dv8tion.jda.api.exceptions.ErrorResponseException
import net.dv8tion.jda.api.requests.ErrorResponse
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.roles.RoleGateway
import dev.roxandi.sentinel.core.locale.Messages
import java.awt.Color
import java.time.Instant
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.JDABuilder
import net.dv8tion.jda.api.components.label.Label
import net.dv8tion.jda.api.components.textinput.TextInput
import net.dv8tion.jda.api.components.textinput.TextInputStyle
import net.dv8tion.jda.api.entities.Activity
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent
import net.dv8tion.jda.api.events.interaction.command.UserContextInteractionEvent
import net.dv8tion.jda.api.interactions.InteractionContextType
import net.dv8tion.jda.api.interactions.callbacks.IReplyCallback
import net.dv8tion.jda.api.modals.Modal
import net.dv8tion.jda.api.entities.Message
import net.dv8tion.jda.api.entities.MessageEmbed
import net.dv8tion.jda.api.entities.User
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.components.actionrow.ActionRow
import net.dv8tion.jda.api.components.buttons.Button
import net.dv8tion.jda.api.components.buttons.ButtonStyle
import net.dv8tion.jda.api.requests.GatewayIntent
import net.dv8tion.jda.api.requests.restaction.MessageCreateAction
import net.dv8tion.jda.api.requests.restaction.MessageEditAction
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction
import net.dv8tion.jda.api.requests.RestAction
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Discord as a full channel: DM cards with buttons, slash commands, self-service.
 *
 * JDA callbacks only parse the interaction and hand it to [ChannelContext]; the core owns
 * every decision.
 */
class DiscordChannel(
    private val settings: DiscordSettings,
    private val messages: Messages,
) : AuthChannel, ListenerAdapter(), RoleGateway {

    override val id: ChannelId = ChannelId.DISCORD
    override val capabilities: Set<Capability> = setOf(
        Capability.PUSH_APPROVAL,
        Capability.NOTIFICATIONS,
        Capability.SELF_SERVICE,
        Capability.AUDIT_SINK,
    )

    override val linking: LinkingFlow = LinkingFlow.CodeFromGame(
        instructionKey = "link.code",
    )

    private val logger = org.slf4j.LoggerFactory.getLogger(DiscordChannel::class.java)
    private val _status = MutableStateFlow(ChannelStatus.CONNECTING)
    override fun status(): ChannelStatus = _status.value
    val statusFlow: StateFlow<ChannelStatus> = _status.asStateFlow()

    @Volatile
    private var jda: JDA? = null

    @Volatile
    private var context: ChannelContext? = null

    private val kind: ChannelId = ChannelId.DISCORD
    private val linkedRoles = LinkedRolesService(settings.linkedRoles, messages)

    override suspend fun start(ctx: ChannelContext) {
        context = ctx
        linkedRoles.start(ctx)
        if (!settings.enabled || settings.token.isBlank()) {
            _status.value = ChannelStatus.DOWN
            return
        }
        try {
            val builder = JDABuilder.createDefault(settings.token)
                .enableIntents(EnumSet.of(GatewayIntent.DIRECT_MESSAGES))
                .addEventListeners(this@DiscordChannel)
            dev.roxandi.sentinel.core.net.Proxies.fromEnvironment()?.let { proxy ->
                builder.setHttpClientBuilder(
                    okhttp3.OkHttpClient.Builder()
                        .proxy(java.net.Proxy(java.net.Proxy.Type.HTTP, proxy.address())),
                )
                builder.setWebsocketFactory(
                    com.neovisionaries.ws.client.WebSocketFactory().apply {
                        proxySettings.setHost(proxy.host).setPort(proxy.port)
                    },
                )
            }
            _status.value = ChannelStatus.CONNECTING
            val instance = withContext(Dispatchers.IO) { builder.build() }
            jda = instance
            linkedRoles.register(instance)
        } catch (e: Exception) {
            _status.value = ChannelStatus.DOWN
            ctx.scope.let { }
            throw e
        }
    }

    override suspend fun stop() {
        linkedRoles.close()
        jda?.shutdown()
        jda = null
        _status.value = ChannelStatus.DOWN
    }

    override suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef? {
        val instance = jda ?: return null
        val user = instance.retrieveUserById(to.id).await()
        val channel = user.openPrivateChannel().await()
        val message = suspendCancellableCoroutine<Message> { continuation ->
            channel.sendMessageEmbeds(render(prompt)).addComponents(row(prompt)).queue({ sent ->
                // JDA can finish a queued send after the core's delivery deadline.
                continuation.resume(sent) { _, late, _ -> late.editMessageComponents(emptyList()).queue() }
            }, { continuation.resumeWithException(it) })
        }
        return DeliveryRef("${to.id}:${channel.id}:${message.id}")
    }

    override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult = try {
        if (jda == null) DeliveryResult.Temporary() else super.deliverCard(to, prompt)
    } catch (e: ErrorResponseException) {
        if (e.errorCode <= 0) DeliveryResult.Unknown else DeliveryResult.Permanent
    }

    override suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt) = edit(ref, prompt, null)

    override suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome) {
        edit(ref, prompt, outcome)
    }

    private suspend fun edit(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome?): Boolean {
        val instance = checkNotNull(jda)
        val parts = ref.value.split(':')
        require(parts.size == 3)
        val user = instance.retrieveUserById(parts[0]).await()
        val channel = user.openPrivateChannel().await()
        try {
            channel.editMessageEmbedsById(parts[2], render(prompt, outcome))
                .setComponents(if (outcome == null) listOf(row(prompt)) else emptyList()).await()
        } catch (e: ErrorResponseException) {
            if (e.errorResponse == ErrorResponse.UNKNOWN_MESSAGE) return false
            throw e
        }
        return true
    }

    override suspend fun deliverNotice(to: ChannelAccount, notice: LoginNotice) {
        val instance = jda ?: return
        val locale = notice.locale.language
        val embed = EmbedBuilder()
            .setColor(COLOR_WAITING)
            .setTitle(messages.plain(locale, "notice.title"))
            .addField(messages.plain(locale, "prompt.player"), notice.player.name, true)
            .addField(messages.plain(locale, "prompt.address"), notice.maskedAddress, true)
            .addField(messages.plain(locale, "notice.time"), notice.at.toString(), true)
        notice.geo?.let { embed.addField(messages.plain(locale, "prompt.geo"), it, true) }
        notice.server?.let { embed.addField(messages.plain(locale, "prompt.server"), it, true) }
        notice.client?.let { embed.addField(messages.plain(locale, "prompt.client"), it, true) }
        val button = Button.danger("$COMPONENT_PREFIX:$NOT_ME:${notice.player.player}", messages.plain(locale, "notice.not-me"))
        instance.retrieveUserById(to.id).await().openPrivateChannel().await()
            .sendMessageEmbeds(embed.build()).addComponents(ActionRow.of(button)).await()
    }

    override suspend fun notify(to: ChannelAccount, message: dev.roxandi.sentinel.api.channel.ChannelMessage) {
        val instance = jda ?: return
        val text = messages.plain(message.locale?.language, message.key, message.placeholders)
        instance.retrieveUserById(to.id).await().openPrivateChannel().await()
            .sendMessage(text).await()
    }

    override suspend fun sendSecondApproval(prompt: SecondApprovalPrompt): DeliveryRef? {
        val channelId = settings.serviceChannel ?: return null
        val instance = jda ?: return null
        val channel = instance.getTextChannelById(channelId) ?: return null
        val challenge = prompt.challengeId.value.toString()
        val message = channel.sendMessageEmbeds(renderSecond(prompt))
            .addComponents(
                ActionRow.of(
                    Button.success("$COMPONENT_PREFIX:ya:$challenge", messages.plain(null, "prompt.second-approve")),
                    Button.danger("$COMPONENT_PREFIX:yn:$challenge", messages.plain(null, "prompt.second-deny")),
                ),
            )
            .await()
        return DeliveryRef("service:${channel.id}:${message.id}")
    }

    override suspend fun closeSecondApproval(ref: DeliveryRef, outcome: PromptOutcome) {
        val parts = ref.value.split(':')
        if (parts.size != 3 || parts[0] != "service") return
        val instance = jda ?: return
        instance.getTextChannelById(parts[1])?.editMessageEmbedsById(parts[2], renderSecondOutcome(outcome))
            ?.setComponents(emptyList())?.await()
    }

    override suspend fun audit(message: dev.roxandi.sentinel.api.channel.ChannelMessage) {
        val channelId = settings.auditChannel ?: return
        val instance = jda ?: return
        val text = messages.plain(null, message.key, message.placeholders)
        instance.getTextChannelById(channelId)?.sendMessage(text)?.await()
    }

    /** Whitelist check used by the gate; false when the bot or the member is not available. */
    suspend fun hasRole(guildId: String, userId: String, roleId: String): Boolean {
        val guild = jda?.getGuildById(guildId) ?: return false
        return runCatching {
            guild.retrieveMemberById(userId).await().roles.any { it.id == roleId }
        }.getOrDefault(false)
    }

    override suspend fun addRole(guildId: String, userId: String, roleId: String): Boolean {
        val guild = jda?.getGuildById(guildId) ?: return false
        val role = guild.getRoleById(roleId) ?: return false
        return runCatching {
            guild.addRoleToMember(net.dv8tion.jda.api.entities.UserSnowflake.fromId(userId), role).await()
            true
        }.getOrDefault(false)
    }

    override suspend fun removeRole(guildId: String, userId: String, roleId: String): Boolean {
        val guild = jda?.getGuildById(guildId) ?: return false
        val role = guild.getRoleById(roleId) ?: return false
        return runCatching {
            guild.removeRoleFromMember(net.dv8tion.jda.api.entities.UserSnowflake.fromId(userId), role).await()
            true
        }.getOrDefault(false)
    }

    override suspend fun setNickname(guildId: String, userId: String, nickname: String): Boolean {
        val guild = jda?.getGuildById(guildId) ?: return false
        return runCatching {
            val member = guild.retrieveMemberById(userId).await()
            guild.modifyNickname(member, nickname).await()
            true
        }.getOrDefault(false)
    }

    override suspend fun memberRoles(guildId: String, userId: String): Set<String>? {
        val guild = jda?.getGuildById(guildId) ?: return null
        return runCatching {
            guild.retrieveMemberById(userId).await().roles.map { it.id }.toSet()
        }.getOrNull()
    }

    override fun onStatusChange(event: net.dv8tion.jda.api.events.StatusChangeEvent) {
        if (event.jda !== jda) return
        when (event.newStatus) {
            JDA.Status.CONNECTED -> _status.value = ChannelStatus.READY
            JDA.Status.DISCONNECTED, JDA.Status.SHUTDOWN, JDA.Status.FAILED_TO_LOGIN -> _status.value = ChannelStatus.DOWN
            else -> Unit
        }
    }

    override fun onReady(event: net.dv8tion.jda.api.events.session.ReadyEvent) {
        _status.value = ChannelStatus.READY
        registerCommands(event.jda)
        applyActivity(event.jda)
    }

    override fun onButtonInteraction(event: ButtonInteractionEvent) {
        val parts = event.componentId.split(':', limit = 3)
        if (parts.size != 3 || parts[0] != COMPONENT_PREFIX) return
        val ctx = context
        if (parts[1] == NOT_ME && ctx != null) return reportNotMe(event, ctx, parts[2])
        val decision = decisionOf(parts[1])
        val challengeId = runCatching { ChallengeId(java.util.UUID.fromString(parts[2])) }.getOrNull()
        if ((parts[1] == "ya" || parts[1] == "yn") && challengeId != null && ctx != null) {
            // Second-admin card: only an admin, and only the card in the service channel.
            if (event.channel.id != settings.serviceChannel || !isAdmin(event.member)) {
                event.reply(messages.plain(null, "command.no-permission")).setEphemeral(true).queue()
                return
            }
            event.deferEdit().queue()
            val second = if (parts[1] == "ya") Decision.APPROVE else Decision.DENY
            ctx.submitSecondDecision(challengeId, ChannelAccount(kind, event.user.id), second)
            return
        }
        if (decision == null || challengeId == null || ctx == null) {
            event.reply(messages.plain(null, "prompt.invalid")).setEphemeral(true).queue()
            return
        }
        event.deferEdit().queue()
        ctx.submitDecision(challengeId, ChannelAccount(kind, event.user.id), decision)
        event.user.let { user ->
            ctx.scope.launch { runCatching { linkedRoles.refresh(ctx, user.id) } }
        }
    }

    /** "It wasn't me": the core checks the link and freezes; the notice loses its button. */
    private fun reportNotMe(event: ButtonInteractionEvent, ctx: ChannelContext, player: String) {
        val uuid = runCatching { java.util.UUID.fromString(player) }.getOrNull()
        if (uuid == null) {
            event.reply(messages.plain(null, "prompt.invalid")).setEphemeral(true).queue()
            return
        }
        event.deferEdit().queue()
        ctx.scope.launch {
            val locale = event.userLocale.locale.substringBefore('-')
            if (!ctx.reportUnrecognizedLogin(uuid, ChannelAccount(kind, event.user.id))) {
                event.hook.sendMessage(messages.plain(locale, "prompt.invalid")).setEphemeral(true).queue()
                return@launch
            }
            val notice = event.message.embeds.firstOrNull()?.let { EmbedBuilder(it) } ?: EmbedBuilder()
            notice.setColor(COLOR_DONE).setDescription(messages.plain(locale, "notice.frozen"))
            event.hook.editOriginalEmbeds(notice.build()).setComponents(emptyList()).queue()
        }
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        val ctx = context ?: return
        val scope = ctx.scope
        kotlinx.coroutines.CoroutineScope(scope.coroutineContext).launch {
            runCatching { handle(event, ctx) }
                .onFailure { event.reply(messages.plain(null, "command.internal-error")).setEphemeral(true).queue() }
        }
    }

    private suspend fun handle(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        if (event.name in GUILD_ONLY_COMMANDS && !guildAllowed(event.guild)) {
            event.reply(messages.plain(null, "command.guild-not-allowed")).setEphemeral(true).queue()
            return
        }
        when (event.name) {
            "link" -> handleLink(event, ctx)
            "sessions" -> handleSessions(event, ctx)
            "history" -> handleHistory(event, ctx)
            "logout-all" -> handleLogoutAll(event, ctx)
            "unlink" -> handleUnlink(event, ctx)
            "notifications" -> handleNotifications(event, ctx)
            "recovery" -> handleRecovery(event, ctx)
            "linked-roles" -> handleLinkedRoles(event)
            "freeze" -> handleFreeze(event, ctx, true)
            "unfreeze" -> handleFreeze(event, ctx, false)
            "sentinel" -> handleAdminLookup(event, ctx)
        }
    }

    private suspend fun completeLink(event: IReplyCallback, ctx: ChannelContext, code: String) {
        val result = ctx.completeLink(code, ChannelAccount(kind, event.user.id), event.user.name)
        val channel = mapOf("channel" to messages.plain(null, "channel.discord"))
        val text = when (result) {
            is LinkResult.Linked -> buildString {
                append(messages.plain(null, "link.success", channel + ("name" to event.user.name)))
                if (result.recoveryCodes.isNotEmpty()) {
                    append('\n')
                    append(messages.plain(null, "recovery.issued"))
                    result.recoveryCodes.forEach { append("\n`$it`") }
                }
            }

            LinkResult.InvalidCode -> messages.plain(null, "link.invalid-code")
            LinkResult.Busy -> messages.plain(null, "link.busy")
            LinkResult.LimitReached -> messages.plain(null, "link.channel-occupied", channel)
            is LinkResult.AlreadyLinked -> messages.plain(null, "link.already-linked", channel)
        }
        event.reply(text).setEphemeral(true).queue()
        if (result is LinkResult.Linked) linkedRoles.refresh(ctx, event.user.id)
    }

    private suspend fun handleLink(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val from = ChannelAccount(kind, event.user.id)
        val code = event.getOption("code")?.asString
        if (code != null) return completeLink(event, ctx, code)

        val minecraft = event.getOption("minecraft")?.asString
        if (minecraft != null) {
            val generated = ctx.createLinkCode(from, event.user.name, minecraft)
            val text = if (generated == null) {
                messages.plain(null, "link.minecraft-unknown", mapOf("player" to minecraft))
            } else {
                messages.plain(
                    null,
                    "link.minecraft-code",
                    mapOf("player" to minecraft, "minutes" to "5", "code" to generated),
                )
            }
            event.reply(text).setEphemeral(true).queue()
            return
        }

        event.replyModal(modal(MODAL_LINK, "link", "code", "code-modal")).queue()
    }

    /** A one-field form; titles and labels reuse the command descriptions. */
    private fun modal(id: String, titleKey: String, field: String, labelKey: String): Modal =
        Modal.create(id, messages.plain(null, "discord.command.$titleKey").take(Modal.MAX_TITLE_LENGTH))
            .addComponents(
                Label.of(
                    messages.plain(null, "discord.command.$labelKey").take(Label.LABEL_MAX_LENGTH),
                    TextInput.create(field, TextInputStyle.SHORT).setMaxLength(100).build(),
                ),
            )
            .build()

    override fun onModalInteraction(event: ModalInteractionEvent) {
        val ctx = context ?: return
        ctx.scope.launch {
            runCatching {
                // The guild and role checks run again: a modal can be submitted long after it was opened.
                val id = event.modalId
                when {
                    !guildAllowed(event.guild) ->
                        event.reply(messages.plain(null, "command.guild-not-allowed")).setEphemeral(true).queue()

                    id == MODAL_LINK -> completeLink(event, ctx, event.getValue("code")?.asString.orEmpty().trim())
                    id.startsWith(MODAL_FREEZE) -> freezeTarget(
                        event,
                        ctx,
                        id.removePrefix(MODAL_FREEZE),
                        event.getValue("reason")?.asString?.trim().orEmpty(),
                    )
                }
            }.onFailure { event.reply(messages.plain(null, "command.internal-error")).setEphemeral(true).queue() }
        }
    }

    override fun onUserContextInteraction(event: UserContextInteractionEvent) {
        val ctx = context ?: return
        ctx.scope.launch {
            runCatching {
                when {
                    !guildAllowed(event.guild) ->
                        event.reply(messages.plain(null, "command.guild-not-allowed")).setEphemeral(true).queue()

                    !isAdmin(event.member) ->
                        event.reply(messages.plain(null, "command.no-permission")).setEphemeral(true).queue()

                    event.name == contextName("freeze-context") ->
                        event.replyModal(modal(MODAL_FREEZE + event.target.id, "freeze", "reason", "reason-modal")).queue()

                    event.name == contextName("status-context") -> {
                        val players = ctx.accountsFor(ChannelAccount(kind, event.target.id))
                        val text = if (players.isEmpty()) {
                            messages.plain(null, "status.not-linked")
                        } else {
                            players.map { statusOf(ctx, it) }.joinToString("\n")
                        }
                        event.reply(text).setEphemeral(true).queue()
                    }
                }
            }.onFailure { event.reply(messages.plain(null, "command.internal-error")).setEphemeral(true).queue() }
        }
    }

    private suspend fun freezeTarget(event: ModalInteractionEvent, ctx: ChannelContext, userId: String, reason: String) {
        if (!isAdmin(event.member)) {
            event.reply(messages.plain(null, "command.no-permission")).setEphemeral(true).queue()
            return
        }
        val players = ctx.accountsFor(ChannelAccount(kind, userId))
        players.forEach { ctx.setFrozen(it, true, reason.ifBlank { null }, "discord:${event.user.id}") }
        val text = if (players.isEmpty()) {
            messages.plain(null, "status.not-linked")
        } else {
            players.joinToString("\n") { messages.plain(null, "admin.freeze-done", mapOf("player" to it.name)) }
        }
        event.reply(text).setEphemeral(true).queue()
        linkedRoles.refresh(ctx, userId)
    }

    private suspend fun statusOf(ctx: ChannelContext, player: PlayerRef): String =
        messages.plain(null, "status.header", mapOf("player" to player.name)) + "\n" +
            messages.plain(null, "status.sessions", mapOf("count" to ctx.sessions(player).size.toString()))

    private suspend fun handleSessions(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        if (players.isEmpty()) {
            event.reply(messages.plain(null, "link.not-linked")).setEphemeral(true).queue()
            return
        }
        val text = buildString {
            players.forEach { player ->
                val sessions = ctx.sessions(player)
                append(messages.plain(null, "session.header", mapOf("count" to sessions.size.toString())))
                append('\n')
                sessions.forEach { session ->
                    append(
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
                    append('\n')
                }
            }
        }
        event.reply(text).setEphemeral(true).queue()
    }

    private suspend fun handleHistory(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        if (players.isEmpty()) {
            return event.reply(messages.plain(null, "link.not-linked")).setEphemeral(true).queue()
        }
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
                                "action" to historyAction(null, entry.action),
                                "address" to (entry.address ?: "-"),
                            ),
                        ),
                    )
                }
            }
        }
        event.reply(text).setEphemeral(true).queue()
    }

    private fun historyAction(locale: String?, action: String): String =
        if (messages.raw(locale, "history.action.$action") != null) {
            messages.plain(locale, "history.action.$action")
        } else {
            action
        }

    private suspend fun handleLinkedRoles(event: SlashCommandInteractionEvent) {
        val url = linkedRoles.authorizeUrl()
        if (url == null) {
            event.reply(messages.plain(null, "linked-roles.unavailable")).setEphemeral(true).queue()
            return
        }
        event.reply(messages.plain(null, "linked-roles.authorize", mapOf("url" to url))).setEphemeral(true).queue()
    }

    private suspend fun handleLogoutAll(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        players.forEach { ctx.revokeSessions(it) }
        linkedRoles.refresh(ctx, event.user.id)
        event.reply(messages.plain(null, "session.revoked-all")).setEphemeral(true).queue()
    }

    private suspend fun handleUnlink(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        if (players.size != 1) {
            event.reply(messages.plain(null, "link.not-linked")).setEphemeral(true).queue()
            return
        }
        val removed = ctx.unlink(players.first(), kind)
        linkedRoles.refresh(ctx, event.user.id)
        val key = if (removed) "link.unlinked" else "link.invalid-code"
        event.reply(messages.plain(null, key, mapOf("channel" to "Discord"))).setEphemeral(true).queue()
    }

    private suspend fun handleNotifications(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val enabled = event.getOption("enabled")?.asString?.equals("on", ignoreCase = true) ?: true
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        players.forEach { ctx.setNotifications(it, kind, enabled) }
        event.reply(messages.plain(null, if (enabled) "notify.on" else "notify.off")).setEphemeral(true).queue()
    }

    private suspend fun handleRecovery(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        if (players.isEmpty()) {
            event.reply(messages.plain(null, "link.not-linked")).setEphemeral(true).queue()
            return
        }
        val codes = ctx.issueRecoveryCodes(players.first())
        val text = buildString {
            append(messages.plain(null, "recovery.issued"))
            codes.forEach { append("\n`$it`") }
        }
        event.reply(text).setEphemeral(true).queue()
    }

    private suspend fun handleFreeze(event: SlashCommandInteractionEvent, ctx: ChannelContext, frozen: Boolean) {
        val players = ctx.accountsFor(ChannelAccount(kind, event.user.id))
        if (players.isEmpty()) {
            return event.reply(messages.plain(null, "link.not-linked")).setEphemeral(true).queue()
        }
        players.forEach { ctx.setFrozen(it, frozen) }
        linkedRoles.refresh(ctx, event.user.id)
        event.reply(
            messages.plain(null, if (frozen) "account.frozen-self" else "account.unfrozen-self"),
        ).setEphemeral(true).queue()
    }

    private suspend fun handleAdminLookup(event: SlashCommandInteractionEvent, ctx: ChannelContext) {
        if (!isAdmin(event.member)) {
            event.reply(messages.plain(null, "command.no-permission")).setEphemeral(true).queue()
            return
        }
        val name = event.getOption("player")?.asString
        if (name == null) {
            event.reply(messages.plain(null, "command.invalid-usage")).setEphemeral(true).queue()
            return
        }
        val player = ctx.findPlayer(name)
        if (player == null) {
            event.reply(messages.plain(null, "command.player-not-found", mapOf("player" to name)))
                .setEphemeral(true).queue()
            return
        }
        event.reply(statusOf(ctx, player)).setEphemeral(true).queue()
    }

    private fun guildAllowed(guild: Guild?): Boolean {
        val allowed = settings.allowedGuilds.ifEmpty { settings.guilds.toSet() }
        return allowed.isEmpty() || guild?.id in allowed
    }

    private fun isAdmin(member: Member?): Boolean =
        member?.roles?.any { it.id in settings.adminRoles } == true

    private fun contextName(key: String): String =
        messages.plain(null, "discord.command.$key").take(32)

    private fun registerCommands(instance: JDA) {
        fun text(key: String) = messages.plain(null, "discord.command.$key")
        val commands = listOf(
            Commands.slash("link", text("link"))
                .addOption(OptionType.STRING, "code", text("code-option"), false)
                .addOption(OptionType.STRING, "minecraft", text("minecraft-option"), false),
            Commands.slash("sessions", text("sessions")),
            Commands.slash("history", text("history")),
            Commands.slash("logout-all", text("logout-all")),
            Commands.slash("unlink", text("unlink")),
            Commands.slash("notifications", text("notifications"))
                .addOption(OptionType.STRING, "enabled", text("notifications-option"), true, false),
            Commands.slash("recovery", text("recovery")),
            Commands.slash("linked-roles", text("linked-roles")),
            Commands.slash("freeze", text("freeze")),
            Commands.slash("unfreeze", text("unfreeze")),
            Commands.slash("sentinel", text("sentinel"))
                .addOption(OptionType.STRING, "player", text("player-option"), true),
            Commands.user(contextName("status-context")).setContexts(InteractionContextType.GUILD),
            Commands.user(contextName("freeze-context")).setContexts(InteractionContextType.GUILD),
        )
        val failure = java.util.function.Consumer<Throwable> { error ->
            logger.error("Cannot register Discord commands; check the applications.commands scope", error)
        }
        if (settings.commandScope == "guilds" && settings.guilds.isNotEmpty()) {
            settings.guilds.forEach { guildId ->
                instance.getGuildById(guildId)?.updateCommands()?.addCommands(commands)?.queue({}, failure)
            }
        } else {
            instance.updateCommands().addCommands(commands).queue({}, failure)
        }
    }

    private fun applyActivity(instance: JDA) {
        if (!settings.activityEnabled) return
        val type = when (settings.activityType.lowercase()) {
            "playing" -> Activity.ActivityType.PLAYING
            "listening" -> Activity.ActivityType.LISTENING
            "competing" -> Activity.ActivityType.COMPETING
            else -> Activity.ActivityType.WATCHING
        }
        instance.presence.activity = Activity.of(type, settings.activityText)
    }

    private fun row(prompt: LoginPrompt): ActionRow =
        ActionRow.of(prompt.actions.map { decision -> button(decision, prompt.challengeId) })

    private fun button(decision: Decision, challengeId: ChallengeId): Button {
        val wire = wireOf(decision)
        val id = "$COMPONENT_PREFIX:$wire:${challengeId.value}"
        val label = messages.plain(null, "prompt.${labelKey(decision)}")
        return when (decision) {
            Decision.APPROVE -> Button.of(ButtonStyle.SUCCESS, id, label)
            Decision.APPROVE_AND_TRUST -> Button.of(ButtonStyle.PRIMARY, id, label)
            Decision.DENY -> Button.of(ButtonStyle.SECONDARY, id, label)
            Decision.BAN -> Button.of(ButtonStyle.DANGER, id, label)
        }
    }

    private fun renderSecond(prompt: SecondApprovalPrompt): MessageEmbed {
        val locale = prompt.locale.language
        return EmbedBuilder()
            .setColor(COLOR_WAITING)
            .setTitle(messages.plain(locale, "prompt.second-title"))
            .addField(messages.plain(locale, "prompt.player"), prompt.player, true)
            .addField(messages.plain(locale, "prompt.address"), prompt.maskedAddress, true)
            .addField(messages.plain(locale, "prompt.expires"), prompt.expiresAt.toString(), true)
            .addField(
                messages.plain(locale, "prompt.second-requested"),
                prompt.requestedBy.id,
                true,
            )
            .build()
    }

    private fun renderSecondOutcome(outcome: PromptOutcome): MessageEmbed =
        EmbedBuilder()
            .setColor(COLOR_DONE)
            .setTitle(messages.plain(null, "prompt.second-title"))
            .setDescription(
                messages.plain(
                    null,
                    when (outcome) {
                        PromptOutcome.APPROVED -> "prompt.second-approved"
                        PromptOutcome.DENIED -> "prompt.second-denied"
                        PromptOutcome.EXPIRED -> "prompt.expired"
                        else -> "prompt.cancelled"
                    },
                ),
            )
            .build()

    private fun render(prompt: LoginPrompt, outcome: PromptOutcome? = null): MessageEmbed {
        val locale = prompt.locale.language
        val embed = EmbedBuilder()
            .setColor(if (outcome == null) COLOR_WAITING else COLOR_DONE)
            .setTitle(messages.plain(locale, "prompt.title"))
            .addField(messages.plain(locale, "prompt.player"), prompt.player, true)
            .addField(messages.plain(locale, "prompt.address"), prompt.maskedAddress, true)
            .addField(messages.plain(locale, "prompt.expires"), prompt.expiresAt.toString(), true)
        prompt.geo?.let { embed.addField(messages.plain(locale, "prompt.geo"), it, true) }
        prompt.server?.let { embed.addField(messages.plain(locale, "prompt.server"), it, true) }
        prompt.client?.let { embed.addField(messages.plain(locale, "prompt.client"), it, true) }
        outcome?.let {
            val key = when (it) {
                PromptOutcome.APPROVED -> "prompt.approved"
                PromptOutcome.DENIED -> "prompt.denied"
                PromptOutcome.BANNED -> "prompt.banned"
                PromptOutcome.EXPIRED -> "prompt.expired"
                PromptOutcome.CANCELLED -> "prompt.cancelled"
                PromptOutcome.DISCONNECTED -> "prompt.disconnected"
            }
            embed.setDescription(messages.plain(locale, key))
        }
        return embed.build()
    }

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

    private companion object {
        const val COMPONENT_PREFIX = "sn"

        /** Button wire of "It wasn't me"; the third part is the player UUID, not a challenge. */
        const val NOT_ME = "x"
        const val MODAL_LINK = "sn:link"
        const val MODAL_FREEZE = "sn:freeze:"
        val GUILD_ONLY_COMMANDS = setOf("link", "unlink", "recovery", "notifications", "sentinel")
        val COLOR_WAITING: Color = Color(0x3DDC84)
        val COLOR_DONE: Color = Color(0x555555)
    }
}

private suspend fun <T> RestAction<T>.await(): T = suspendCancellableCoroutine { continuation ->
    queue({ value -> continuation.resume(value) }, { error -> continuation.resumeWithException(error) })
}













