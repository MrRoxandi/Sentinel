// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.google.inject.Inject
import com.velocitypowered.api.command.CommandSource
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.Deployment
import com.velocitypowered.api.event.PostOrder
import com.velocitypowered.api.event.ResultedEvent
import com.velocitypowered.api.event.connection.LoginEvent
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.core.log.Startup
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.plugin.annotation.DataDirectory
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.SentinelCore
import dev.roxandi.sentinel.core.addon.AddonManager
import dev.roxandi.sentinel.core.addon.LoadedAddon
import dev.roxandi.sentinel.core.cluster.ClusterCoordinator
import dev.roxandi.sentinel.core.auth.TwoFactorRequirement
import dev.roxandi.sentinel.core.auth.DiscordAccess
import dev.roxandi.sentinel.core.config.ConfigLoader
import dev.roxandi.sentinel.core.config.ConfigProblem
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.MessengersConfigLoader
import dev.roxandi.sentinel.core.doctor.Finding
import dev.roxandi.sentinel.core.doctor.Severity
import dev.roxandi.sentinel.core.config.RolesConfig
import dev.roxandi.sentinel.core.config.RolesConfigLoader
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.config.StorageType
import dev.roxandi.sentinel.core.locale.MessageLoader
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.metrics.MetricsServer
import dev.roxandi.sentinel.core.net.MaxMindGeoProvider
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.roles.PlayerFacts
import dev.roxandi.sentinel.core.roles.RoleGateway
import dev.roxandi.sentinel.core.roles.RoleSync
import dev.roxandi.sentinel.discord.DiscordChannel
import dev.roxandi.sentinel.storage.AccountRepository
import dev.roxandi.sentinel.storage.ApprovalRepository
import dev.roxandi.sentinel.storage.AuditRepository
import dev.roxandi.sentinel.storage.BanRepository
import dev.roxandi.sentinel.storage.ChannelDataRepository
import dev.roxandi.sentinel.storage.ClusterStoreRepository
import dev.roxandi.sentinel.storage.DatabaseCopy
import dev.roxandi.sentinel.storage.LinkCodeRepository
import dev.roxandi.sentinel.storage.LinkRepository
import dev.roxandi.sentinel.storage.Migrator
import dev.roxandi.sentinel.storage.PromptRepository
import dev.roxandi.sentinel.storage.RecoveryCodeRepository
import dev.roxandi.sentinel.storage.RoleGrantRepository
import dev.roxandi.sentinel.storage.SentinelDatabase
import dev.roxandi.sentinel.storage.SessionRepository
import dev.roxandi.sentinel.telegram.TelegramChannel
import dev.roxandi.sentinel.velocity.event.SentinelLoginApprovedEvent
import dev.roxandi.sentinel.velocity.event.SentinelLoginDeniedEvent
import dev.roxandi.sentinel.vk.VkChannel
import java.nio.file.Path
import java.time.Clock
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.kyori.adventure.text.Component
import org.slf4j.Logger

@Plugin(
    id = "sentinel",
    name = "Sentinel",
    version = "2.1.0",
    description = "Two-factor authentication confirmed in Discord, Telegram or VK.",
    authors = ["Roxandi"],
)
class SentinelVelocityPlugin @Inject constructor(
    val proxy: ProxyServer,
    private val logger: Logger,
    @DataDirectory private val dataDir: Path,
    private val bstats: org.bstats.velocity.Metrics.Factory,
) {
    lateinit var scope: CoroutineScope
        private set

    lateinit var core: SentinelCore
        private set

    lateinit var messages: Messages
        private set

    lateinit var links: LinksPort
        private set

    lateinit var bans: BansPort
        private set

    lateinit var accounts: AccountsPort
        private set

    lateinit var roleSync: RoleSync
        private set

    lateinit var addons: List<LoadedAddon>
        private set

    private var messengers = MessengersConfig()

    private lateinit var addonManager: AddonManager
    private var clusterCoordinator: ClusterCoordinator? = null
    private var geoProvider: MaxMindGeoProvider? = null
    private var metricsServer: MetricsServer? = null
    private var virtualLimbo: VirtualLimbo? = null

    private var database: SentinelDatabase? = null
    private val configRef = AtomicReference(SentinelConfig())
    private val rolesRef = AtomicReference(RolesConfig())
    private val localeCache = java.util.concurrent.ConcurrentHashMap<java.util.UUID, String>()
    private lateinit var configLoader: ConfigLoader
    private var started = false

    fun config(): SentinelConfig = configRef.get()

    fun storageType(): String = database?.type?.name ?: "none"

    private val deployment = Deployment(dataDir)

    @Subscribe(order = PostOrder.LAST)
    fun onLogin(event: LoginEvent) {
        if (deployment.blocked) event.result = ResultedEvent.ComponentResult.denied(MessageLoader.startupDenial)
    }

    @Subscribe
    fun onProxyInitialize(event: ProxyInitializeEvent) {
        deployment.boot { start() }
    }

    private fun start() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        configLoader = ConfigLoader(dataDir)
        configLoader.installDefaults()

        Startup.banner(
            proxy.pluginManager.fromInstance(this).flatMap { it.description.version }.orElse("?"),
            "${proxy.version.name} ${proxy.version.version}",
        )

        val loaded = configLoader.load()
        if (!loaded.ok) {
            loaded.problems.forEach { logger.error("  {}", it.toString()) }
            error("Invalid Sentinel configuration")
        }
        val cfg = checkNotNull(loaded.config)
        configRef.set(cfg)
        Log.debugEnabled = cfg.debug

        messengers = MessengersConfigLoader(dataDir).load()
        deployment.configured(cfg, messengers)
        val store = SentinelDatabase.open(cfg.storage, dataDir)
        database = store
        Migrator(store).migrate()
        deployment.storageReady()
        messages = MessageLoader.load(dataDir, cfg.localization.defaultLocale)
        val rolesLoaded = RolesConfigLoader(dataDir).load()
        if (!rolesLoaded.ok) {
            logger.error("roles.yml is invalid; role sync will use the defaults:")
            rolesLoaded.problems.forEach { logger.error("  {}", it.toString()) }
        }
        rolesRef.set(rolesLoaded.config)

        accounts = AccountRepository(store)
        links = LinkRepository(store)
        val sessions = SessionRepository(store)
        bans = BanRepository(store)
        val prompts = PromptRepository(store)
        val audit = AuditRepository(store)
        val linkCodes = LinkCodeRepository(store)
        val recovery = RecoveryCodeRepository(store)
        val channelData = ChannelDataRepository(store)
        val approvals = ApprovalRepository(store)
        val geo = cfg.security.geoIp.database.takeIf { it.isNotBlank() }
            ?.let { MaxMindGeoProvider.open(dataDir.resolve(it)) }
        geoProvider = geo

        virtualLimbo = VirtualLimbo.create(proxy, messages)
        val platform = VelocityPlatform(proxy, cfg.authentication.waitingServer, messages, logger, virtualLimbo)
        val luckPerms = LuckPermsBridge(proxy, logger)
        val placeholders = MiniPlaceholdersBridge(proxy)
        val requirement = TwoFactorRequirement { player ->
            val online = proxy.getPlayer(player.value).orElse(null) ?: return@TwoFactorRequirement false
            val required = cfg.authentication.requiredFor
            required.permissions.any { online.hasPermission(it) } ||
                luckPerms.groups(player).any { it in required.groups }
        }
        // Without the virtual limbo, challenged players need a real backend to wait on.
        Startup.report(cfg, messengers, needsWaitingServer = virtualLimbo == null)
        val waiting = cfg.authentication.waitingServer
        if (virtualLimbo != null) {
            logger.info("Challenged players wait in the LimboAPI virtual limbo")
        } else if (waiting != null && proxy.getServer(waiting).isEmpty) {
            logger.warn("Waiting server '{}' is not in velocity.toml: challenged players are disconnected", waiting)
        }
        val discordChannel = if (messengers.discord.enabled && messengers.discord.token.isNotBlank()) DiscordChannel(messengers.discord, messages) else null
        val discordAccess = DiscordAccess { player, guild, role ->
            val link = links.forPlayer(player).firstOrNull { it.channel == ChannelId.DISCORD }
            if (link == null || discordChannel == null) false else discordChannel.hasRole(guild, link.externalId, role)
        }
        val roleGrants = RoleGrantRepository(store)
        val facts = object : PlayerFacts {
            override suspend fun discordId(player: PlayerId): String? =
                links.forPlayer(player).firstOrNull { it.channel == ChannelId.DISCORD }?.externalId

            override suspend fun linked(player: PlayerId): Boolean =
                links.forPlayer(player).any { it.channel == ChannelId.DISCORD }

            override suspend fun twoFactorActive(player: PlayerId): Boolean =
                links.forPlayer(player).any { it.channel == ChannelId.DISCORD && it.notify }

            override suspend fun inGroup(player: PlayerId, group: String): Boolean = luckPerms.inGroup(player, group)

            override suspend fun hasPermission(player: PlayerId, node: String): Boolean =
                proxy.getPlayer(player.value).orElse(null)?.hasPermission(node) == true ||
                    luckPerms.hasPermission(player, node)

            override suspend fun lastLogin(player: PlayerId): java.time.Instant? =
                accounts.get(player)?.updatedAt

            override suspend fun placeholder(player: PlayerId, expression: String): String? =
                placeholders.resolve(player, expression)

            override suspend fun minecraftName(player: PlayerId): String =
                accounts.get(player)?.name ?: player.value.toString()

            override suspend fun discordName(player: PlayerId): String? =
                links.forPlayer(player).firstOrNull { it.channel == ChannelId.DISCORD }?.displayName

            override suspend fun addGroup(player: PlayerId, group: String): Boolean =
                luckPerms.addGroup(player, group)

            override suspend fun removeGroup(player: PlayerId, group: String): Boolean =
                luckPerms.removeGroup(player, group)
        }
        roleSync = RoleSync({ rolesRef.get() }, facts, discordChannel ?: NoopRoleGateway, roleGrants, Clock.systemUTC())

        core = SentinelCore(
            deployment = deployment,
            scope = scope,
            dataDirectory = dataDir,
            configProvider = ::config,
            accounts = accounts,
            links = links,
            sessions = sessions,
            bans = bans,
            prompts = prompts,
            audit = audit,
            linkCodes = linkCodes,
            recoveryCodes = recovery,
            messages = messages,
            platform = platform,
            requirements = requirement,
            clock = Clock.systemUTC(),
            discordAccess = discordAccess,
            channelStorage = channelData,
            approvals = approvals,
            geo = geo,
            fourEyesCheck = { player ->
                val groups = config().authentication.fourEyes.groups
                groups.isNotEmpty() && luckPerms.groups(player).any { it in groups }
            },
        )
        if (cfg.metrics.enabled) {
            metricsServer = runCatching {
                MetricsServer(core.metrics, cfg.metrics.bind, cfg.metrics.port, cfg.metrics.path)
            }.onFailure { logger.warn("Metrics endpoint failed to start", it) }.getOrNull()
        }
        if (cfg.metrics.bstats) {
            runCatching {
                bstats.make(this, BSTATS_ID).addCustomChart(
                    org.bstats.charts.SimplePie("storage") { cfg.storage.type.name.lowercase() },
                )
            }.onFailure { logger.debug("bStats did not start", it) }
        }
        core.installApi()
        LimboAuthBridge.detect(proxy, logger)?.let { core.registerIntegration(it) }
        addonManager = AddonManager(dataDir, core)
        val addonResult = addonManager.loadAll()
        addons = addonResult.addons
        addonResult.problems.forEach { logger.error("Addon: {}", it) }
        if (cfg.cluster.enabled) {
            val coordinator = ClusterCoordinator(scope, ClusterStoreRepository(store), cfg.cluster.nodeId)
            clusterCoordinator = coordinator
            core.attachCluster(coordinator)
            coordinator.start { event -> core.applyClusterEvent(event) }
        }

        proxy.eventManager.register(this, VelocityGateListener(core, scope, { config().authentication.waitingServer.takeIf { virtualLimbo == null } }) { config().authentication.enabled })
        registerCommands()
        started = true

        val disabled = cfg.channels.disabled
        val channels = buildList {
            discordChannel?.takeUnless { ChannelId.DISCORD in disabled }?.let(::add)
            if (messengers.telegram.enabled && messengers.telegram.token.isNotBlank() && ChannelId.TELEGRAM !in disabled) {
                add(TelegramChannel(messengers.telegram, messages))
            }
            if (messengers.vk.enabled && messengers.vk.token.isNotBlank() && ChannelId.VK !in disabled) add(VkChannel(messengers.vk, messages))
        }
        val coordinator = clusterCoordinator
        core.monitorChannels()
        if (coordinator == null) {
            scope.launch {
                runCatching { core.start(channels) }
                    .onFailure { logger.error("A channel failed to start", it) }
                logger.info("Sentinel started")
            }
        } else {
            scope.launch {
                coordinator.isLeader.collect { leader ->
                    if (leader) core.startChannels(channels) else core.stopChannels()
                }
            }
            scope.launch { core.closeStalePrompts() }
            logger.info("Sentinel started in cluster mode: node={}", cfg.cluster.nodeId)
        }
        scope.launch {
            core.sentinelEvents.collect { event ->
                when (event) {
                    is SentinelEvent.LoginApproved ->
                        proxy.eventManager.fireAndForget(SentinelLoginApprovedEvent(event.player, event.via.value))

                    is SentinelEvent.LoginDenied ->
                        proxy.eventManager.fireAndForget(SentinelLoginDeniedEvent(event.player, event.via.value, event.banned))

                    else -> Unit
                }
            }
        }
        scope.launch {
            core.sentinelEvents.collect { event ->
                val player = when (event) {
                    is SentinelEvent.Linked -> event.player
                    is SentinelEvent.LoginApproved -> event.player
                    else -> null
                } ?: return@collect
                runCatching { roleSync.reconcile(PlayerId(player)) }
                    .onFailure { logger.warn("Role sync failed for {}", player, it) }
            }
        }
        scope.launch {
            while (scope.isActive) {
                delay(6 * 60 * 60 * 1000L)
                runCatching { core.pruneAudit() }.warnOnFailure { "Audit pruning failed" }
            }
        }
        scope.launch {
            while (scope.isActive) {
                delay(rolesRef.get().syncInterval.toMillis())
                accounts.all().forEach { account ->
                    runCatching { roleSync.reconcile(account.player) }
                        .warnOnFailure { "Role sync failed for ${account.player.value}" }
                }
            }
        }
    }

    suspend fun diagnose(): List<Finding> = buildList {
        addAll(core.diagnose(messengers))
        val waiting = config().authentication.waitingServer
        add(
            when {
                virtualLimbo != null -> Finding(Severity.OK, "hold-limbo")
                waiting != null && proxy.getServer(waiting).isPresent -> Finding(Severity.OK, "hold-server", mapOf("server" to waiting))
                else -> Finding(Severity.ERROR, "hold-missing")
            },
        )
        // Not part of the API; read from the implementation when it is there.
        runCatching { proxy.configuration.javaClass.getMethod("getPlayerInfoForwardingMode").invoke(proxy.configuration) }
            .getOrNull()?.toString()?.let { mode ->
                add(
                    if (mode == "NONE") {
                        Finding(Severity.WARN, "forwarding-none")
                    } else {
                        Finding(Severity.OK, "forwarding-ok", mapOf("mode" to mode.lowercase()))
                    },
                )
            }
        val primary = core.integrations().keys
        primary.forEach { add(Finding(Severity.OK, "integration", mapOf("name" to it))) }
        if (!proxy.configuration.isOnlineMode && primary.isEmpty()) add(Finding(Severity.WARN, "offline-unprotected"))
    }

    /** Copies the running database into the one `storage` describes with [type]; console only. */
    suspend fun migrateTo(type: StorageType): Int {
        val source = database ?: error("no database is open")
        val current = config().storage
        require(type != current.type) { "storage.type is already ${type.name.lowercase()}" }
        return withContext(Dispatchers.IO) {
            SentinelDatabase.open(current.copy(type = type), dataDir).use { DatabaseCopy.copy(source, it) }.values.sum()
        }
    }

    suspend fun syncRoles(player: PlayerId) = roleSync.reconcile(player)

    suspend fun allPlayers(): List<PlayerId> = accounts.all().map { it.player }

    @Subscribe
    fun onProxyShutdown(event: ProxyShutdownEvent) {
        clusterCoordinator?.close()
        runCatching { metricsServer?.close() }
        runCatching { geoProvider?.close() }
        if (::addonManager.isInitialized) runCatching { addonManager.close() }
        if (started) runBlocking { runCatching { core.close() }.onFailure { logger.warn("Core shutdown failed", it) } }
        runCatching { virtualLimbo?.close() }
        database?.close()
        if (::scope.isInitialized) scope.cancel()
    }

    suspend fun reload(): List<ConfigProblem>? {
        val result = withContext(Dispatchers.IO) { configLoader.load() }
        val roles = withContext(Dispatchers.IO) { RolesConfigLoader(dataDir).load() }
        val config = result.config
        if (!result.ok || config == null) return result.problems
        if (!roles.ok) return roles.problems
        configRef.set(config)
        Log.debugEnabled = config.debug
        rolesRef.set(roles.config)
        logger.info("Configuration reloaded")
        return null
    }

    fun defaultChannel(): ChannelId {
        val cfg = config()
        return cfg.channels.order.firstOrNull { it !in cfg.channels.disabled } ?: ChannelId.DISCORD
    }

    fun channelName(channel: ChannelId): String =
        messages.plain(null, "channel.${channel.value}").takeUnless { it == "channel.${channel.value}" }
            ?: channel.value

    fun plain(source: CommandSource, key: String): String =
        messages.plain((source as? Player)?.effectiveLocale?.language, key)

    fun send(source: CommandSource, key: String, placeholders: Map<String, String> = emptyMap()) {
        val player = source as? Player
        val locale = player?.let { localeCache[it.uniqueId] }
            ?: player?.effectiveLocale?.language?.takeIf { config().localization.useClientLocale }
            ?: config().localization.defaultLocale
        source.sendMessage(messages.render(locale, key, placeholders))
    }

    suspend fun setLocale(player: Player, locale: String) {
        if (!messages.supports(locale)) {
            send(player, "command.lang.unknown", mapOf("locale" to locale))
            return
        }
        core.setLocale(PlayerId(player.uniqueId), locale)
        localeCache[player.uniqueId] = locale
        send(player, "command.lang.set", mapOf("locale" to locale))
    }

    private fun registerCommands() {
        val manager = proxy.commandManager
        manager.register(manager.metaBuilder("link").build(), LinkCommand(this))
        manager.register(manager.metaBuilder("2fa").build(), TwoFactorCommand(this))
        manager.register(manager.metaBuilder("sentinel").build(), AdminCommand(this))
    }


}





/** bstats.org plugin id of Sentinel-Velocity. */
private const val BSTATS_ID = 35959

private object NoopRoleGateway : RoleGateway {
    override suspend fun addRole(guildId: String, userId: String, roleId: String) = false
    override suspend fun removeRole(guildId: String, userId: String, roleId: String) = false
    override suspend fun setNickname(guildId: String, userId: String, nickname: String) = false
}











