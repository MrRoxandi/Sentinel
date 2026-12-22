// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.api.channel.PlayerSession
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.SentinelApi
import dev.roxandi.sentinel.api.SentinelApiHolder
import dev.roxandi.sentinel.api.SentinelAccount
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelMessage
import dev.roxandi.sentinel.api.channel.InGameSetupScope
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import dev.roxandi.sentinel.api.channel.SecondApprovalPrompt
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginNotice
import dev.roxandi.sentinel.api.channel.ChannelStorage
import dev.roxandi.sentinel.api.addon.AuthIntegration
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.auth.ActorRegistry
import dev.roxandi.sentinel.core.auth.AuthInspector
import dev.roxandi.sentinel.core.auth.AuthReducer
import dev.roxandi.sentinel.core.auth.DiscordAccess
import dev.roxandi.sentinel.core.auth.EffectRunner
import dev.roxandi.sentinel.core.auth.TwoFactorRequirement
import dev.roxandi.sentinel.core.cluster.ClusterCoordinator
import dev.roxandi.sentinel.core.cluster.ClusterEvent
import dev.roxandi.sentinel.core.history.LoginHistory
import dev.roxandi.sentinel.core.metrics.Metrics
import dev.roxandi.sentinel.core.channel.CoreChannelContext
import dev.roxandi.sentinel.core.channel.EmptyChannelStorage
import dev.roxandi.sentinel.core.channel.FileSecretBox
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.doctor.Setup
import dev.roxandi.sentinel.core.link.LinkService
import dev.roxandi.sentinel.core.limits.RateLimiter
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.messenger.ChannelRegistry
import dev.roxandi.sentinel.core.messenger.PromptService
import dev.roxandi.sentinel.core.model.AuthEvent
import dev.roxandi.sentinel.core.model.AuthState
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.Effect
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.model.connection
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.platform.GateResult
import dev.roxandi.sentinel.core.platform.PlatformGate
import dev.roxandi.sentinel.core.policy.Policies
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.ApprovalsPort
import dev.roxandi.sentinel.core.port.AuditPort
import dev.roxandi.sentinel.core.port.PendingApproval
import dev.roxandi.sentinel.core.port.AuditRecord
import dev.roxandi.sentinel.core.port.BanRecord
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinkCodesPort
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.NewAuditEntry
import dev.roxandi.sentinel.core.port.PromptsPort
import dev.roxandi.sentinel.core.port.RecoveryCodesPort
import dev.roxandi.sentinel.core.port.SessionsPort
import java.net.http.HttpClient
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ResendResult {
    data object Sent : ResendResult
    data class Cooldown(val seconds: Long) : ResendResult
    data object NoChallenge : ResendResult
}

enum class CodeResult {
    /** The code approves the pending login. */
    ACCEPTED,

    /** The code answered a running in-game channel setup, which reports on its own. */
    SETUP,
    INVALID,
    RATE_LIMITED,
    NO_CHALLENGE,
}

/**
 * The running core: one actor per player, one effect runner, one place that talks to storage,
 * channels and the platform.
 */
class SentinelCore(
    private val scope: CoroutineScope,
    private val dataDirectory: Path,
    private val deployment: Deployment,
    private val configProvider: () -> SentinelConfig,
    private val accounts: AccountsPort,
    private val links: LinksPort,
    private val sessions: SessionsPort,
    private val bans: BansPort,
    private val prompts: PromptsPort,
    private val audit: AuditPort,
    private val linkCodes: LinkCodesPort,
    private val recoveryCodes: RecoveryCodesPort,
    private val messages: Messages,
    private val platform: PlatformGate,
    private val requirements: TwoFactorRequirement,
    private val clock: Clock = Clock.systemUTC(),
    private val discordAccess: DiscordAccess? = null,
    private val channelStorage: ChannelStorage = dev.roxandi.sentinel.core.channel.EmptyChannelStorage,
    private val approvals: ApprovalsPort? = null,
    private val geo: dev.roxandi.sentinel.core.net.GeoProvider? = null,
    val metrics: Metrics = Metrics(),
) : EffectRunner {

    val channels = ChannelRegistry()

    private val events = MutableSharedFlow<SentinelEvent>(extraBufferCapacity = 256)
    val sentinelEvents: SharedFlow<SentinelEvent> = events.asSharedFlow()

    private val reducer = AuthReducer({ policies() }, clock)
    private val actors = ActorRegistry(scope, reducer, this)
    private val inspector = AuthInspector(
        accounts = accounts,
        links = links,
        sessions = sessions,
        bans = bans,
        requirements = requirements,
        config = configProvider,
        clock = clock,
        discordAccess = discordAccess,
        channelQualified = ::qualifiedChannel,
        geo = geo,
        mode = { mode(cfg = it) },
        bypassed = { player -> bypasses[player]?.isAfter(clock.instant()) == true },
    )
    private val promptService = PromptService(channels, links, prompts, configProvider, clock, metrics) { player ->
        accounts.get(player)?.locale
    }
    private val linkService = LinkService(accounts, links, linkCodes, recoveryCodes, configProvider, clock)
    private val history = LoginHistory(audit)
    private val gates = ConcurrentHashMap<UUID, Deferred<GateResult>>()

    // ponytail: in memory and per node; a restart or another proxy forgets the bypass.
    private val bypasses = ConcurrentHashMap<PlayerId, Instant>()
    private val secondPrompts = ConcurrentHashMap<ChallengeId, DeliveryRef>()
    private val integrations = ConcurrentHashMap<String, AuthIntegration>()
    private var cluster: ClusterCoordinator? = null
    private val pendingCodes = ConcurrentHashMap<UUID, CompletableDeferred<String>>()
    val connections get() = platform.connections
    private val playerLimiter: RateLimiter<PlayerId>
    private val networkLimiter: RateLimiter<String>
    private val accountLimiter: RateLimiter<ChannelAccount>

    init {
        val limits = configProvider().security.rateLimits
        playerLimiter = RateLimiter(limits.perPlayer.requests, limits.perPlayer.period, clock)
        networkLimiter = RateLimiter(limits.perNetwork.requests, limits.perNetwork.period, clock)
        accountLimiter = RateLimiter(limits.perChannelAccount.requests, limits.perChannelAccount.period, clock)
        metrics.gauge("sentinel_active_players") { actors.size() }
    }

    private val api = object : SentinelApi {
        override suspend fun account(player: UUID): SentinelAccount? = accounts.get(PlayerId(player))?.let {
            SentinelAccount(
                player = it.player.value,
                name = it.name,
                channels = links.forPlayer(it.player).map { link -> link.channel }.toSet(),
            )
        }

        override suspend fun isLinked(player: UUID, channel: ChannelId?): Boolean =
            if (channel == null) {
                links.forPlayer(PlayerId(player)).isNotEmpty()
            } else {
                links.exists(PlayerId(player), channel)
            }

        override fun isVerified(player: UUID): Boolean = this@SentinelCore.isVerified(PlayerId(player))
        override fun completedTwoFactor(player: UUID): Boolean = this@SentinelCore.completedTwoFactor(PlayerId(player))

        override suspend fun revokeSessions(player: UUID, actor: String) {
            this@SentinelCore.revoke(PlayerId(player), actor)
        }

        override val events: SharedFlow<SentinelEvent> = sentinelEvents

        override fun registerChannel(channel: AuthChannel) {
            registerChannelAsync(channel)
        }
    }

    fun installApi() {
        SentinelApiHolder.instance = api
        scope.launch {
            while (true) {
                delay(30_000)
                if (cluster?.isLeader?.value != false) {
                    runCatching { promptService.closeStale() }.warnOnFailure { "Prompt cleanup failed" }
                }
            }
        }
    }

    suspend fun start(channelsToStart: List<AuthChannel>) {
        // Channels start on their own thread: a slow gateway must not delay the gate.
        channelsToStart.forEach { registerChannelAsync(it) }
        deployment.channelsRegistered()
    }

    fun registerChannelAsync(channel: AuthChannel, directory: Path = dataDirectory) {
        deployment.enforce()
        if (!channels.register(channel, starting = true)) {
            Log.warn("Channel ${channel.id} is registered twice; the second one is ignored")
            return
        }
        scope.launch { startChannel(channel, directory) }
    }

    private suspend fun startChannel(channel: AuthChannel, directory: Path) {
        val started = runCatching {
            withTimeoutOrNull(CHANNEL_START_TIMEOUT_MS) { channel.start(contextFor(directory)) }
                .also { if (it == null) metrics.inc("sentinel_timeouts_channel_total") }
        }.warnOnFailure { "Channel ${channel.id} failed to start" }.getOrNull() != null
        channels.started(channel.id, started)
        if (!started) Log.warn("Channel ${channel.id} failed or timed out; check credentials and connectivity")
        mode()
        if (started) promptService.closeStale()
    }

    private fun statuses() = channels.all().associate { it.id.value to channels.status(it) }

    private fun mode(statuses: Map<String, ChannelStatus> = statuses(), cfg: SentinelConfig = configProvider()) =
        deployment.mode(cfg.authentication.enabled, statuses.filterKeys { qualifiedChannel(ChannelId(it), cfg) }.values)

    fun monitorChannels() {
        mode()
        scope.launch {
            var previous: Map<String, ChannelStatus>? = null
            while (true) {
                val current = statuses()
                mode(current)
                if (previous != current) Log.info("Channels: ${current.ifEmpty { "none" }}")
                previous = current
                delay(1_000)
            }
        }
    }

    fun attachCluster(coordinator: ClusterCoordinator) {
        cluster = coordinator
    }

    suspend fun startChannels(list: List<AuthChannel>) {
        deployment.channelsRegistered()
        list.forEach { channel ->
            if (!channels.register(channel, starting = true)) channels.starting(channel.id)
            startChannel(channel, dataDirectory)
        }
    }

    suspend fun stopChannels() {
        deployment.channelsRegistered()
        channels.all().forEach { channel ->
            channels.started(channel.id, false)
            runCatching { withTimeoutOrNull(5_000) { channel.stop() } }
                .warnOnFailure { "Channel ${channel.id} failed to stop" }
        }
    }

    suspend fun applyClusterEvent(event: ClusterEvent) {
        if (event.kind != "sessions.revoked") return
        val player = runCatching { PlayerId(java.util.UUID.fromString(event.payload)) }.getOrNull() ?: return
        actors.get(player)?.offer(AuthEvent.RemoteRevoke("cluster:${event.nodeId}"))
    }

    fun registerIntegration(integration: AuthIntegration): Boolean =
        integrations.putIfAbsent(integration.id, integration) == null

    fun integrations(): Map<String, AuthIntegration> = integrations.toMap()

    /** True when every registered primary-auth integration says the player is logged in. */
    suspend fun isPrimaryAuthenticated(player: PlayerId): Boolean =
        integrations.values.all { integration ->
            runCatching { integration.isAuthenticated(player.value) }
                // Debug only: the platforms ask once a second while a player is logging in.
                .onFailure { Log.debug("auth") { "${integration.id} failed: $it" } }
                .getOrDefault(false)
        }

    suspend fun changePassword(player: PlayerId, current: String, new: String): Boolean {
        val integration = integrations.values.firstOrNull() ?: return false
        return runCatching { integration.changePassword(player.value, current, new) }.getOrDefault(false)
    }

    private fun admitted(player: PlayerId) = (actors.get(player)?.state?.value as? AuthState.Verified)
        ?.takeIf { connections.active(it.conn) }

    fun isVerified(player: PlayerId): Boolean = admitted(player) != null

    fun completedTwoFactor(player: PlayerId): Boolean = admitted(player)?.completedTwoFactor == true

    fun isVerified(conn: ConnectionInfo): Boolean =
        (actors.get(conn.playerId)?.state?.value as? AuthState.Verified)?.conn?.connectionId == conn.connectionId

    fun activeActors(): Long = actors.size()

    /** The shared `/sentinel doctor` checks, including a live database round trip. */
    suspend fun diagnose(messengers: MessengersConfig): List<dev.roxandi.sentinel.core.doctor.Finding> {
        val ready = runCatching { accounts.findByName("sentinel_doctor") }.isSuccess
        val statuses = statuses()
        return dev.roxandi.sentinel.core.doctor.Doctor.common(
            configProvider(), messengers, statuses, ready, mode(statuses), cluster?.isLeader?.value, geo != null,
        )
    }

    suspend fun setup(
        args: List<String>,
        player: PlayerId?,
        clientLocale: String?,
        messengers: MessengersConfig,
    ): ChannelMessage = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        Setup.run(args, player, cfg.channels, messengers, channels, ::isHeld, links::forPlayer) {
            accounts.get(it)?.locale
                ?: clientLocale.takeIf { cfg.localization.useClientLocale }
                ?: cfg.localization.defaultLocale
        }
    }

    fun channelStatuses(): Map<String, String> =
        statuses().mapValues { it.value.name }

    fun track(owner: Any, conn: ConnectionInfo, configuring: Boolean = false) = synchronized(connections) {
        val previous = connections.put(owner, conn, configuring)
        if (previous != null && previous.connectionId != conn.connectionId) retire(previous)
    }

    suspend fun gate(conn: ConnectionInfo, cfg: SentinelConfig = configProvider()): GateResult {
        val task = synchronized(connections) {
            if (!connections.active(conn)) return GateResult.DENY
            val current = actors.get(conn.playerId)?.state?.value
            if (current?.connection()?.connectionId == conn.connectionId) {
                when (current) {
                    is AuthState.Verified -> return GateResult.ALLOW
                    is AuthState.Challenged, is AuthState.AwaitingApproval, is AuthState.Granting -> return GateResult.HELD
                    else -> Unit
                }
            }
            gates[conn.connectionId] ?: scope.async(start = CoroutineStart.LAZY) { runGate(conn, cfg) }.also { job ->
                gates[conn.connectionId] = job
                job.invokeOnCompletion { gates.remove(conn.connectionId, job) }
            }
        }
        return try {
            task.await().takeIf { connections.active(conn) } ?: GateResult.DENY
        } catch (e: CancellationException) {
            if (connections.active(conn)) throw e
            GateResult.DENY
        }
    }

    private suspend fun runGate(conn: ConnectionInfo, cfg: SentinelConfig): GateResult {
        val network = Networks.of(conn.address, cfg.sessions.ipv4Prefix, cfg.sessions.ipv6Prefix)
        val allowed = synchronized(playerLimiter) {
            playerLimiter.hasTokens(listOf(conn.playerId)) && networkLimiter.tryAcquire(network) && playerLimiter.tryAcquire(conn.playerId)
        }
        if (!allowed) {
            val locale = accounts.get(conn.playerId)?.locale
            Log.info("Rate limit: ${conn.username} was refused")
            platform.kick(conn, messages.render(locale, "auth.rate-limited"))
            return GateResult.DENY
        }
        val actor = actors.actorFor(conn.playerId)
        synchronized(connections) {
            if (!connections.active(conn)) return GateResult.DENY
            actor.offer(AuthEvent.Connect(conn))
        }
        try {
            val verdict = inspector.inspect(conn, cfg)
            Log.debug("gate") { "${conn.username} server=${conn.targetServer} verdict=${verdict::class.simpleName}" }
            actor.offer(AuthEvent.Checked(conn, verdict))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("Login check for ${conn.username} failed; failure-policy.storage applies", e)
            actor.offer(AuthEvent.CheckFailed(conn, e))
        }
        val timeout = policies().challengeTimeout.plusSeconds(5)
        val state = withTimeoutOrNull(timeout.toMillis()) {
            actor.state.first { current ->
                when (current) {
                    is AuthState.Verified -> current.conn.connectionId == conn.connectionId
                    is AuthState.Closed -> current.connectionId == conn.connectionId
                    is AuthState.Challenged -> current.challenge.connection.connectionId == conn.connectionId
                    is AuthState.AwaitingApproval, is AuthState.Granting -> current.connection()?.connectionId == conn.connectionId
                    else -> false
                }
            }
        } ?: run {
            metrics.inc("sentinel_timeouts_gate_total")
            return GateResult.DENY
        }

        return when (state) {
            is AuthState.Verified -> GateResult.ALLOW
            is AuthState.Challenged, is AuthState.AwaitingApproval, is AuthState.Granting -> GateResult.HELD
            is AuthState.Closed -> GateResult.DENY
            else -> GateResult.DENY
        }
    }

    fun onDisconnect(conn: ConnectionInfo) = synchronized(connections) {
        if (connections.remove(conn)) retire(conn)
    }

    private fun retire(conn: ConnectionInfo) {
        gates.remove(conn.connectionId)?.cancel()
        pendingCodes.remove(conn.connectionId)?.cancel()
        platform.forget(conn)
        actors.get(conn.playerId)?.offer(AuthEvent.Disconnect(conn.connectionId))
    }

    suspend fun revoke(player: PlayerId, actor: String) {
        actors.get(player)?.offer(AuthEvent.Revoke(actor)) ?: sessions.revokeAll(player)
        events.tryEmit(SentinelEvent.SessionsRevoked(player.value, actor))
    }

    suspend fun resend(player: PlayerId, owner: Any): ResendResult {
        val state = actors.get(player)?.state?.value as? AuthState.Challenged
            ?: return ResendResult.NoChallenge
        val conn = state.challenge.connection
        if (connections.get(player.value, owner)?.connectionId != conn.connectionId) return ResendResult.NoChallenge
        return promptService.resend(state.challenge)
    }

    suspend fun pruneAudit(): Int = audit.prune(clock.instant().minus(configProvider().audit.retention))

    suspend fun setLocale(player: PlayerId, locale: String?) = accounts.setLocale(player, locale)

    suspend fun setFrozen(player: PlayerId, frozen: Boolean, actor: String, reason: String? = null) {
        accounts.setFrozen(player, frozen, reason, actor)
        if (frozen) revoke(player, actor)
        auditAction(
            player,
            actor,
            if (frozen) "account.frozen" else "account.unfrozen",
            reason?.let { mapOf("reason" to it) }.orEmpty(),
        )
    }

    suspend fun markStolen(player: PlayerId, actor: String) {
        val cfg = configProvider()
        accounts.setFrozen(player, true, "Account marked stolen", actor)
        val connection = actors.get(player)?.state?.value?.connection()
        if (connection != null && cfg.security.ipBan.enabled) {
            val network = Networks.of(connection.address, 32, cfg.security.ipBan.ipv6Prefix)
            bans.add(
                BanRecord(
                    id = UUID.randomUUID(),
                    network = network,
                    reason = "Account marked stolen",
                    createdBy = actor,
                    createdAt = clock.instant(),
                    expiresAt = clock.instant().plus(cfg.security.ipBan.defaultDuration),
                ),
            )
        }
        revoke(player, actor)
        auditAction(player, actor, "account.stolen", emptyMap())
    }

    /**
     * Lets [player] in without a second factor until the window closes, for when every bot is
     * down. Bans and freezes still apply; no session is issued.
     */
    suspend fun bypass(player: PlayerId, window: Duration, actor: String) {
        bypasses[player] = clock.instant().plus(window)
        auditAction(player, actor, "admin.bypass", mapOf("minutes" to window.toMinutes().toString()))
    }

    /** True when one of the player's links can confirm a login with a typed code. */
    suspend fun acceptsCode(player: PlayerId): Boolean = promptService.acceptsCode(player)

    /** True while a login of this player is still undecided. */
    fun isHeld(player: PlayerId): Boolean = when (actors.get(player)?.state?.value) {
        is AuthState.Checking, is AuthState.Challenged, is AuthState.AwaitingApproval, is AuthState.Granting -> true
        else -> false
    }

    /**
     * An account that already has a second factor may change its links only after passing it,
     * otherwise whoever knows the password links their own channel and approves themselves.
     */
    suspend fun canManageLinks(player: PlayerId): Boolean =
        !configProvider().authentication.enabled || isVerified(player) || links.forPlayer(player).isEmpty()

    /** Null when the player may not link right now. */
    suspend fun linkCodeFromGame(player: PlayerId, channel: ChannelId): String? =
        if (canManageLinks(player)) linkService.createFromGame(player, channel) else null

    /**
     * Runs the in-game setup of a channel such as TOTP. [show] prints to the player; their
     * answer arrives through [submitCode]. Null when cancelled, timed out or not allowed.
     */
    suspend fun setupChannel(
        player: PlayerId,
        name: String,
        serverName: String,
        channel: ChannelId,
        owner: Any,
        show: (Component) -> Unit,
    ): LinkResult? {
        val conn = connections.get(player.value, owner) ?: return null
        val flow = channels.ready(channel)?.linking as? LinkingFlow.InGameSetup ?: return null
        if (!canManageLinks(player)) return null
        // Checked first: running the setup would replace the secret of the existing link.
        if (links.exists(player, channel)) return LinkResult.AlreadyLinked(player.value)
        val locale = accounts.get(player)?.locale
        if (!connections.active(conn)) return null
        val scope = object : InGameSetupScope {
            override val playerId = player.value
            override val playerName = name
            override val serverName = serverName

            override fun showText(text: String) = show(Component.text(text))

            override fun showQr(content: String) = show(
                messages.render(locale, "link.setup-uri")
                    .clickEvent(ClickEvent.copyToClipboard(content)),
            )

            override suspend fun askCode(question: String): String? {
                show(if (question.isEmpty()) messages.render(locale, "link.setup-code") else Component.text(question))
                val answer = CompletableDeferred<String>()
                synchronized(connections) {
                    if (!connections.active(conn)) return null
                    pendingCodes.put(conn.connectionId, answer)?.cancel()
                }
                return try {
                    withTimeoutOrNull(configProvider().linking.codeTtl.toMillis()) { answer.await() }
                        .also { if (it == null) metrics.inc("sentinel_timeouts_setup_total") }
                } finally {
                    pendingCodes.remove(conn.connectionId, answer)
                }
            }
        }
        val account = flow.setup(scope) ?: return null
        if (!connections.active(conn)) return null
        val result = linkService.linkPlayer(player, account, name)
        if (result is LinkResult.Linked) events.tryEmit(SentinelEvent.Linked(player.value, channel))
        return result
    }

    /** A code typed in game: it answers a running setup, otherwise the pending login. */
    suspend fun submitCode(player: PlayerId, code: String, owner: Any): CodeResult {
        val conn = connections.get(player.value, owner) ?: return CodeResult.NO_CHALLENGE
        pendingCodes.remove(conn.connectionId)?.let {
            it.complete(code)
            return CodeResult.SETUP
        }
        val challenge = (actors.get(player)?.state?.value as? AuthState.Challenged)?.challenge
            ?: return CodeResult.NO_CHALLENGE
        if (challenge.connection.connectionId != conn.connectionId) return CodeResult.NO_CHALLENGE
        for (link in links.forPlayer(player)) {
            val channel = channels.ready(link.channel) ?: continue
            if (Capability.CODE_VERIFICATION !in channel.capabilities) continue
            val account = ChannelAccount(link.channel, link.externalId)
            if (!accountLimiter.tryAcquireAll(listOf(account))) return CodeResult.RATE_LIMITED
            val valid = runCatching { channel.verifyCode(account, code) }
                .warnOnFailure { "Channel ${link.channel} could not verify a code" }
                .getOrDefault(false)
            Log.debug("code") { "player=${player.value} channel=${link.channel} valid=$valid" }
            if (valid) {
                submitDecision(challenge.id, account, Decision.APPROVE)
                return CodeResult.ACCEPTED
            }
        }
        return CodeResult.INVALID
    }

    suspend fun linkCodeFromChannel(
        channel: ChannelId,
        account: ChannelAccount,
        displayName: String,
        minecraftName: String,
    ): String? = linkService.createFromChannel(channel, account, displayName, minecraftName)

    suspend fun completeLinkFromGame(player: PlayerId, name: String, code: String): LinkResult {
        if (!canManageLinks(player)) return LinkResult.InvalidCode
        val result = linkService.completeFromGame(code, player, name)
        if (result is LinkResult.Linked) {
            events.tryEmit(SentinelEvent.Linked(player.value, result.account.channel))
        }
        return result
    }

    suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean {
        val removed = linkService.unlink(player, channel)
        if (removed) {
            events.tryEmit(SentinelEvent.Unlinked(player.value, channel))
            if (links.forPlayer(player).isEmpty()) revoke(player, "unlink")
        }
        return removed
    }

    suspend fun issueRecoveryCodes(player: PlayerId): List<String> = linkService.issueRecoveryCodes(player)

    suspend fun useRecoveryCode(player: PlayerId, code: String): Boolean {
        val used = linkService.useRecoveryCode(player, code)
        if (used) {
            sessions.revokeAll(player)
            actors.get(player)?.offer(AuthEvent.Revoke("recovery-code"))
        }
        return used
    }

    suspend fun remainingRecoveryCodes(player: PlayerId): Int = linkService.remainingRecoveryCodes(player)

    suspend fun history(player: PlayerId, limit: Int = 20) = history.recent(player, limit)

    suspend fun playerByName(name: String): PlayerRef? = accounts.findByName(name)?.let {
        PlayerRef(it.player.value, it.name)
    }

    suspend fun playerRef(player: PlayerId): PlayerRef? = accounts.get(player)?.let {
        PlayerRef(it.player.value, it.name)
    }

    suspend fun sessionsOf(player: PlayerRef): List<PlayerSession> =
        sessions.listActive(PlayerId(player.player), clock.instant()).map {
            PlayerSession(it.id.toString(), it.network, it.trusted, it.lastSeenAt)
        }

    /** When the longest-lived active session of the player ends; null without one. */
    suspend fun sessionExpiry(player: PlayerId): Instant? =
        sessions.listActive(player, clock.instant()).maxOfOrNull { it.expiresAt }

    suspend fun activeSessions(player: PlayerId): Int = sessions.listActive(player, clock.instant()).size

    fun qualifiedChannel(id: ChannelId, cfg: SentinelConfig): Boolean {
        val channel = channels.get(id) ?: return true
        val required = cfg.channels.requiredCapability
        return when (required) {
            dev.roxandi.sentinel.core.config.RequiredCapability.PUSH_OR_CODE ->
                dev.roxandi.sentinel.api.channel.Capability.PUSH_APPROVAL in channel.capabilities ||
                    dev.roxandi.sentinel.api.channel.Capability.CODE_VERIFICATION in channel.capabilities

            dev.roxandi.sentinel.core.config.RequiredCapability.PUSH ->
                dev.roxandi.sentinel.api.channel.Capability.PUSH_APPROVAL in channel.capabilities

            dev.roxandi.sentinel.core.config.RequiredCapability.CODE ->
                dev.roxandi.sentinel.api.channel.Capability.CODE_VERIFICATION in channel.capabilities
        }
    }

    fun policies(): Policies {
        val auth = configProvider().authentication
        return Policies(
            challengeTimeout = auth.challengeTimeout,
            storageFailure = auth.failurePolicy.storage,
            messengerFailure = auth.failurePolicy.messengers,
            challengeWhen = auth.challengeWhen,
        )
    }


    override suspend fun run(player: PlayerId, effect: Effect): AuthEvent? = when (effect) {
        is Effect.Publish -> {
            events.emit(effect.event)
            null
        }

        is Effect.Hold -> {
            if (connections.active(effect.challenge.connection)) platform.hold(effect.challenge)
            null
        }

        is Effect.Release -> {
            platform.release(effect.conn)
            null
        }

        is Effect.Kick -> {
            val cfg = configProvider()
            val locale = accounts.get(player)?.locale
                ?: if (cfg.localization.useClientLocale) effect.conn.clientLocale else null
            platform.kick(effect.conn, messages.render(locale, effect.messageKey, effect.placeholders))
            null
        }

        is Effect.SendPrompts -> {
            if (!connections.active(effect.challenge.connection)) return null
            metrics.inc("sentinel_challenges_total")
            val started = System.nanoTime()
            val report = promptService.send(effect.challenge) {
                (actors.get(player)?.state?.value as? AuthState.Challenged)?.challenge?.id == effect.challenge.id
            }
            metrics.observe("sentinel_prompt_delivery_millis", (System.nanoTime() - started) / 1_000_000)
            report.failed.forEach { metrics.inc("sentinel_prompt_failures_total") }
            if (report.reachable) {
                val conn = effect.challenge.connection
                val locale = accounts.get(player)?.locale ?: conn.clientLocale
                if (report.failed.isNotEmpty()) {
                    val names = report.failed.joinToString(", ") { id ->
                        messages.plain(locale, "channel.${id.value}").takeUnless { it == "channel.${id.value}" } ?: id.value
                    }
                    platform.tell(conn, messages.render(locale, "waiting.channel-unavailable", mapOf("channels" to names)))
                }
                if (promptService.acceptsCode(player)) platform.tell(conn, messages.render(locale, "waiting.code-hint"))
            }
            if (report.reachable) null else AuthEvent.PromptsFailed(effect.challenge.id)
        }

        is Effect.ClosePrompts -> {
            metrics.inc("sentinel_decisions_" + effect.outcome.name.lowercase() + "_total")
            promptService.close(effect.challengeId, effect.outcome)
            null
        }

        is Effect.ScheduleTimeout -> {
            delay(effect.challenge.expiresAt.toEpochMilli() - clock.millis())
            AuthEvent.Timeout(effect.challenge.id)
        }

        is Effect.GrantSession -> {
            val cfg = configProvider()
            val conn = effect.challenge.connection
            if (!connections.active(conn)) return null
            val network = if (cfg.sessions.bindToNetwork) {
                Networks.of(conn.address, cfg.sessions.ipv4Prefix, cfg.sessions.ipv6Prefix)
            } else {
                "*"
            }
            val ttl = if (effect.trust) cfg.sessions.trustedDuration else cfg.sessions.duration
            val granted = sessions.grant(
                player = player,
                accountEpoch = effect.challenge.accountEpoch,
                network = network,
                brand = conn.clientBrand,
                trusted = effect.trust,
                ttlMillis = ttl.toMillis(),
                maxPerAccount = cfg.sessions.maxPerAccount,
                country = effect.challenge.country,
                address = Networks.display(conn.address),
            )
            if (!connections.active(conn)) return null
            if (granted != null) {
                metrics.inc("sentinel_sessions_granted_total")
                metrics.observe(
                    "sentinel_login_confirm_millis",
                    clock.millis() - effect.challenge.createdAt.toEpochMilli(),
                )
                AuthEvent.Granted(effect.challenge.id)
            } else {
                AuthEvent.GrantRejected(effect.challenge.id, "account epoch changed")
            }
        }

        is Effect.TouchSession -> {
            val now = clock.instant()
            sessions.touch(effect.sessionId, now, effect.address)
            val cfg = configProvider()
            if (cfg.sessions.sliding) {
                sessions.extend(effect.sessionId, now.plus(cfg.sessions.duration))
            }
            null
        }

        is Effect.NotifyNewAddress -> {
            val cfg = configProvider()
            val conn = effect.conn
            val locale = accounts.get(player)?.locale
                ?: conn.clientLocale.takeIf { cfg.localization.useClientLocale }
                ?: cfg.localization.defaultLocale
            val notice = LoginNotice(
                player = PlayerRef(player.value, conn.username),
                maskedAddress = if (cfg.security.maskAddressInPrompts) {
                    Networks.masked(conn.address)
                } else {
                    Networks.display(conn.address)
                },
                geo = effect.country,
                server = conn.targetServer,
                client = conn.clientBrand,
                at = clock.instant(),
                locale = java.util.Locale.forLanguageTag(locale),
            )
            links.forPlayer(player).filter { it.notify }.forEach { link ->
                val channel = channels.get(link.channel)
                if (channel == null || Capability.NOTIFICATIONS !in channel.capabilities) return@forEach
                // Launched: the player is already in, a slow messenger must not hold the actor.
                scope.launch {
                    runCatching {
                        withTimeoutOrNull(NOTICE_TIMEOUT_MS) {
                            channel.deliverNotice(ChannelAccount(link.channel, link.externalId), notice)
                        }
                    }.warnOnFailure { "Login notice through ${link.channel} failed" }
                }
            }
            null
        }

        is Effect.PersistBan -> {
            val cfg = configProvider()
            val conn = effect.challenge.connection
            val network = Networks.of(conn.address, 32, cfg.security.ipBan.ipv6Prefix)
            bans.add(
                BanRecord(
                    id = UUID.randomUUID(),
                    network = network,
                    reason = messages.plain(
                        accounts.get(player)?.locale,
                        "ban.reason.login-denied",
                        mapOf("channel" to effect.by.channel.value),
                    ),
                    createdBy = "${effect.by.channel.value}:${effect.by.id}",
                    createdAt = clock.instant(),
                    expiresAt = clock.instant().plus(cfg.security.ipBan.defaultDuration),
                ),
            )
            null
        }

        is Effect.BumpEpoch -> {
            sessions.revokeAll(player)
            events.tryEmit(SentinelEvent.SessionsRevoked(player.value, effect.actor))
            null
        }

        is Effect.RequestSecondApproval -> {
            val cfg = configProvider()
            val conn = effect.challenge.connection
            if (!connections.active(conn)) return null
            val locale = accounts.get(player)?.locale
                ?: conn.clientLocale.takeIf { cfg.localization.useClientLocale }
                ?: cfg.localization.defaultLocale
            val prompt = SecondApprovalPrompt(
                challengeId = effect.challenge.id,
                player = conn.username,
                maskedAddress = if (cfg.security.maskAddressInPrompts) {
                    Networks.masked(conn.address)
                } else {
                    Networks.display(conn.address)
                },
                server = conn.targetServer,
                client = conn.clientBrand,
                expiresAt = effect.challenge.expiresAt,
                requestedBy = effect.requestedBy,
                locale = java.util.Locale.forLanguageTag(locale),
            )
            val ref = channels.ready(ChannelId.DISCORD)?.sendSecondApproval(prompt)
                ?: return AuthEvent.SecondApprovalFailed(effect.challenge.id)
            secondPrompts[effect.challenge.id] = ref
            approvals?.create(
                PendingApproval(
                    challengeId = effect.challenge.id,
                    player = player,
                    requestedBy = "${effect.requestedBy.channel.value}:${effect.requestedBy.id}",
                    status = "PENDING",
                    createdAt = clock.instant(),
                    expiresAt = effect.challenge.expiresAt,
                ),
            )
            null
        }

        is Effect.CloseSecondApproval -> {
            secondPrompts.remove(effect.challengeId)?.let { ref ->
                channels.get(ChannelId.DISCORD)?.closeSecondApproval(ref, effect.outcome)
            }
            null
        }

        is Effect.ResolveApproval -> {
            approvals?.resolve(effect.challengeId, effect.status, effect.by?.let { "${it.channel.value}:${it.id}" }, clock.instant())
            null
        }

        is Effect.Audit -> {
            if (effect.action == "login.timeout") metrics.inc("sentinel_timeouts_${effect.details.getValue("stage")}_total")
            auditAction(player, "system", effect.action, effect.details)
            null
        }
    }

    fun submitSecondDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) {
        val owner = promptService.ownerOf(challengeId) ?: return
        if (!accountLimiter.tryAcquireAll(listOf(from))) return
        scope.launch {
            val linkedToPlayer = links.findByExternal(from.channel, from.id).any { it.player == owner }
            if (linkedToPlayer) return@launch
            val actor = actors.get(owner) ?: return@launch
            val state = actor.state.value as? AuthState.AwaitingApproval ?: return@launch
            if (state.challenge.id != challengeId || !connections.active(state.challenge.connection)) return@launch
            actor.offer(AuthEvent.SecondDecisionMade(challengeId, from, decision))
        }
    }

    fun submitDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) {
        val owner = promptService.ownerOf(challengeId) ?: return
        scope.launch {
            val linked = links.findByExternal(from.channel, from.id).any { it.player == owner }
            if (!linked) {
                Log.warn("Ignored $decision from ${from.channel}:${from.id}, which is not linked to that player")
                return@launch
            }
            val actor = actors.get(owner) ?: return@launch
            val state = actor.state.value as? AuthState.Challenged ?: return@launch
            if (state.challenge.id != challengeId || !connections.active(state.challenge.connection)) return@launch
            Log.debug("decision") { "challenge=$challengeId channel=${from.channel} decision=$decision" }
            actor.offer(AuthEvent.DecisionMade(challengeId, from, decision))
        }
    }

    /** "It wasn't me" on a login notice: freezes the account, but only for a linked [from]. */
    suspend fun reportUnrecognizedLogin(player: PlayerId, from: ChannelAccount): Boolean {
        val linked = links.findByExternal(from.channel, from.id).any { it.player == player }
        if (!linked) {
            Log.warn("Ignored a login report from ${from.channel}:${from.id}, which is not linked to that player")
            return false
        }
        val reason = messages.plain(
            accounts.get(player)?.locale,
            "notice.freeze-reason",
            mapOf("channel" to from.channel.value),
        )
        setFrozen(player, true, "channel:${from.channel.value}:${from.id}", reason)
        return true
    }

    suspend fun closeStalePrompts() = promptService.closeStale()

    suspend fun close() {
        promptService.shutdown()
        stopChannels()
        actors.close()
        SentinelApiHolder.instance = null
    }

    private fun contextFor(directory: Path = dataDirectory): ChannelContext = CoreChannelContext(
        scope = scope,
        dataDirectory = directory,
        storage = channelStorage,
        secrets = FileSecretBox(dataDirectory.resolve("secret.key")),
        http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build(),
        submit = ::submitDecision,
        submitSecond = ::submitSecondDecision,
        complete = { code, from, displayName ->
            val result = linkService.completeFromChannel(code, from, displayName)
            if (result is LinkResult.Linked) {
                val player = linkService.accountsFor(from).firstOrNull()
                player?.let { events.tryEmit(SentinelEvent.Linked(it.player, from.channel)) }
            }
            result
        },
        createCode = { from, displayName, minecraftName ->
            linkService.createFromChannel(from.channel, from, displayName, minecraftName)
        },
        accounts = linkService::accountsFor,
        findPlayer = ::playerByName,
        sessions = ::sessionsOf,
        revoke = { ref ->
            val count = sessions.listActive(PlayerId(ref.player), clock.instant()).size
            revoke(PlayerId(ref.player), "channel:${ref.name}")
            count
        },
        unlink = { ref, channel -> unlink(PlayerId(ref.player), channel) },
        notifications = { ref, channel, enabled -> linkService.setNotifications(PlayerId(ref.player), channel, enabled) },
        recovery = { ref -> issueRecoveryCodes(PlayerId(ref.player)) },
        history = { ref, limit -> history.recent(PlayerId(ref.player), limit) },
        freeze = { ref, frozen, reason, actor ->
            setFrozen(PlayerId(ref.player), frozen, actor ?: "channel:${ref.name}", reason)
            true
        },
        reportLogin = { player, from -> reportUnrecognizedLogin(PlayerId(player), from) },
        snapshot = { ref ->
            val id = PlayerId(ref.player)
            val playerLinks = links.forPlayer(id)
            LinkedRoleSnapshot(
                linked = playerLinks.isNotEmpty(),
                linkedSince = playerLinks.minOfOrNull { it.createdAt },
                activeSessions = sessions.listActive(id, clock.instant()).size,
                frozen = accounts.isFrozen(id),
            )
        },
    )

    private companion object {
        const val CHANNEL_START_TIMEOUT_MS = 20_000L
        const val NOTICE_TIMEOUT_MS = 10_000L
    }

    suspend fun auditAction(
        player: PlayerId?,
        actor: String,
        action: String,
        details: Map<String, String>,
    ) {
        // One place covers logins, bans, freezes and admin actions.
        Log.info("$action${player?.let { " player=${it.value}" }.orEmpty()} actor=$actor")
        Log.debug("audit") { "$action $details" }
        audit.append(
            NewAuditEntry(
                at = clock.instant(),
                player = player,
                actor = actor,
                action = action,
                details = json(details),
            ),
        )
        val message = ChannelMessage(
            key = "audit.event",
            placeholders = mapOf(
                "action" to action,
                "player" to (player?.value?.toString() ?: "-"),
                "actor" to actor,
                "details" to details.entries.joinToString(" ") { "${it.key}=${it.value}" },
            ),
        )
        channels.all()
            .filter { Capability.AUDIT_SINK in it.capabilities }
            .forEach { channel ->
                runCatching { channel.audit(message) }.warnOnFailure { "Audit message to ${channel.id} failed" }
            }
    }

    suspend fun auditRecent(player: PlayerId, limit: Int = 20): List<AuditRecord> =
        audit.recent(player, limit)

    private fun json(details: Map<String, String>): String =
        details.entries.joinToString(",", "{", "}") { (key, value) ->
            "\"${escape(key)}\":\"${escape(value)}\""
        }

    private fun escape(value: String): String = buildString {
        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(char)
            }
        }
    }


}

























