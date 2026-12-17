// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.Deployment
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.AsyncPlayerPreLoginEvent
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.core.log.Startup
import dev.roxandi.sentinel.core.SentinelCore
import dev.roxandi.sentinel.core.addon.AddonManager
import dev.roxandi.sentinel.core.cluster.ClusterCoordinator
import dev.roxandi.sentinel.core.auth.DiscordAccess
import dev.roxandi.sentinel.core.auth.TwoFactorRequirement
import dev.roxandi.sentinel.core.config.ConfigLoader
import dev.roxandi.sentinel.core.config.ConfigProblem
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.MessengersConfigLoader
import dev.roxandi.sentinel.core.doctor.Finding
import dev.roxandi.sentinel.core.doctor.Severity
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.locale.MessageLoader
import dev.roxandi.sentinel.core.locale.Messages
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.metrics.MetricsServer
import dev.roxandi.sentinel.core.net.MaxMindGeoProvider
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.discord.DiscordChannel
import dev.roxandi.sentinel.storage.AccountRepository
import dev.roxandi.sentinel.storage.ApprovalRepository
import dev.roxandi.sentinel.storage.AuditRepository
import dev.roxandi.sentinel.storage.BanRepository
import dev.roxandi.sentinel.storage.ChannelDataRepository
import dev.roxandi.sentinel.core.config.StorageType
import dev.roxandi.sentinel.storage.ClusterStoreRepository
import dev.roxandi.sentinel.storage.DatabaseCopy
import dev.roxandi.sentinel.storage.LinkCodeRepository
import dev.roxandi.sentinel.storage.LinkRepository
import dev.roxandi.sentinel.storage.Migrator
import dev.roxandi.sentinel.storage.PromptRepository
import dev.roxandi.sentinel.storage.RecoveryCodeRepository
import dev.roxandi.sentinel.storage.SentinelDatabase
import dev.roxandi.sentinel.storage.SessionRepository
import dev.roxandi.sentinel.api.SentinelEvent
import dev.roxandi.sentinel.paper.event.SentinelLoginApprovedEvent
import dev.roxandi.sentinel.paper.event.SentinelLoginDeniedEvent
import dev.roxandi.sentinel.telegram.TelegramChannel
import dev.roxandi.sentinel.vk.VkChannel
import java.time.Clock
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin

/**
 * Standalone Paper server. A challenged player waits in a configuration-phase dialog
 * ([PaperDialogGate]); where that is not possible they join and are frozen in a sky hold.
 */
class SentinelPaperPlugin : JavaPlugin() {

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

    lateinit var platform: PaperPlatform
        private set

    private var messengers = MessengersConfig()
    private lateinit var addonManager: AddonManager
    private var clusterCoordinator: ClusterCoordinator? = null
    private var geoProvider: MaxMindGeoProvider? = null
    private var metricsServer: MetricsServer? = null
    private var database: SentinelDatabase? = null
    private val configRef = AtomicReference(SentinelConfig())
    private lateinit var configLoader: ConfigLoader
    private var started = false

    fun config(): SentinelConfig = configRef.get()

    /** Checked here so [PaperDialogGate] is never loaded on a server without dialogs (< 1.21.7). */
    private fun dialogsSupported(): Boolean = runCatching {
        Class.forName("io.papermc.paper.dialog.Dialog")
        Class.forName("io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent")
    }.isSuccess

    override fun onEnable() {
        val deployment = Deployment(dataFolder.toPath())
        server.pluginManager.registerEvents(object : Listener {
            @EventHandler(priority = EventPriority.HIGHEST)
            fun onLogin(event: AsyncPlayerPreLoginEvent) {
                if (deployment.blocked) {
                    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, MessageLoader.startupDenial)
                }
            }
        }, this)
        deployment.boot { start(deployment) }
    }

    private fun start(deployment: Deployment) {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        configLoader = ConfigLoader(dataFolder.toPath())
        configLoader.installDefaults()
        Startup.banner(pluginMeta.version, "${server.name} ${server.minecraftVersion}")
        val loaded = configLoader.load()
        if (!loaded.ok) {
            loaded.problems.forEach { logger.severe("  $it") }
            error("Invalid Sentinel configuration")
        }
        val cfg = checkNotNull(loaded.config)
        configRef.set(cfg)
        Log.debugEnabled = cfg.debug

        messengers = MessengersConfigLoader(dataFolder.toPath()).load()
        deployment.configured(cfg, messengers)
        val store = SentinelDatabase.open(cfg.storage, dataFolder.toPath())
        database = store
        Migrator(store).migrate()
        deployment.storageReady()
        messages = MessageLoader.load(dataFolder.toPath(), cfg.localization.defaultLocale)

        accounts = AccountRepository(store)
        links = LinkRepository(store)
        val sessions = SessionRepository(store)
        bans = BanRepository(store)
        val prompts = PromptRepository(store)
        val audit = AuditRepository(store)
        val codes = LinkCodeRepository(store)
        val recovery = RecoveryCodeRepository(store)
        val channelData = ChannelDataRepository(store)
        val approvals = ApprovalRepository(store)
        val geo = cfg.security.geoIp.database.takeIf { it.isNotBlank() }
            ?.let { MaxMindGeoProvider.open(dataFolder.toPath().resolve(it)) }
        geoProvider = geo
        platform = PaperPlatform(this, messages)

        val requirement = TwoFactorRequirement { player ->
            val online = server.getPlayer(player.value) ?: return@TwoFactorRequirement false
            cfg.authentication.requiredFor.permissions.any { online.hasPermission(it) }
        }
        Startup.report(cfg, messengers, needsWaitingServer = false)
        if (cfg.cluster.enabled) logger.warning("cluster.enabled has no effect on Paper")
        val discord = if (messengers.discord.enabled && messengers.discord.token.isNotBlank()) DiscordChannel(messengers.discord, messages) else null
        val discordAccess = DiscordAccess { player, guild, role ->
            val link = links.forPlayer(player).firstOrNull { it.channel == ChannelId.DISCORD }
            if (link == null || discord == null) false else discord.hasRole(guild, link.externalId, role)
        }

        core = SentinelCore(
            deployment = deployment,
            scope = scope,
            dataDirectory = dataFolder.toPath(),
            configProvider = ::config,
            accounts = accounts,
            links = links,
            sessions = sessions,
            bans = bans,
            prompts = prompts,
            audit = audit,
            linkCodes = codes,
            recoveryCodes = recovery,
            messages = messages,
            platform = platform,
            requirements = requirement,
            clock = Clock.systemUTC(),
            discordAccess = discordAccess,
            approvals = approvals,
            channelStorage = channelData,
            geo = geo,
            fourEyesCheck = { player ->
                val groups = config().authentication.fourEyes.groups
                val online = server.getPlayer(player.value)
                groups.isNotEmpty() && online != null && groups.any { online.hasPermission("group.$it") }
            },
        )
        if (cfg.metrics.enabled) {
            metricsServer = runCatching {
                MetricsServer(core.metrics, cfg.metrics.bind, cfg.metrics.port, cfg.metrics.path)
            }.onFailure { logger.warning("Metrics endpoint failed to start: ${it.message}") }.getOrNull()
        }
        if (cfg.metrics.bstats) {
            runCatching {
                org.bstats.bukkit.Metrics(this, BSTATS_ID).addCustomChart(
                    org.bstats.charts.SimplePie("storage") { cfg.storage.type.name.lowercase() },
                )
            }
        }
        core.installApi()
        AuthMeBridge.detect(this)?.let {
            core.registerIntegration(it)
            logger.info("Using AuthMe API")
        }
        val gate = PaperGateListener(this)
        server.pluginManager.registerEvents(gate, this)
        if (dialogsSupported()) server.pluginManager.registerEvents(PaperDialogGate(this, gate), this)
        addonManager = AddonManager(dataFolder.toPath(), core)
        addonManager.loadAll().problems.forEach { logger.severe("Addon: $it") }
        val commands = PaperCommands(this)
        listOf("link", "2fa", "sentinel").forEach { name ->
            getCommand(name)?.let { command ->
                command.setExecutor(commands)
                command.tabCompleter = commands
            }
        }
        started = true

        val channels = buildList {
            val disabled = cfg.channels.disabled
            discord?.takeUnless { ChannelId.DISCORD in disabled }?.let(::add)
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
                    .onFailure { logger.warning("A channel failed to start: ${it.message}") }
            }
        } else {
            scope.launch {
                coordinator.isLeader.collect { leader ->
                    if (leader) core.startChannels(channels) else core.stopChannels()
                }
            }
            scope.launch { core.closeStalePrompts() }
        }
        val placeholders = if (server.pluginManager.getPlugin("PlaceholderAPI") != null) {
            PlaceholderBridge(this).also {
                it.register()
                logger.info("PlaceholderAPI placeholders registered")
            }
        } else {
            null
        }
        scope.launch {
            core.sentinelEvents.collect { event ->
                when (event) {
                    is SentinelEvent.Linked -> placeholders?.invalidate(event.player)
                    is SentinelEvent.Unlinked -> placeholders?.invalidate(event.player)
                    is SentinelEvent.SessionsRevoked -> placeholders?.invalidate(event.player)
                    else -> Unit
                }
                when (event) {
                    is SentinelEvent.LoginApproved -> {
                        placeholders?.invalidate(event.player)
                        server.pluginManager.callEvent(SentinelLoginApprovedEvent(event.player, event.via.value))
                    }

                    is SentinelEvent.LoginDenied ->
                        server.pluginManager.callEvent(SentinelLoginDeniedEvent(event.player, event.via.value, event.banned))

                    else -> Unit
                }
            }
        }
        scope.launch {
            while (scope.isActive) {
                kotlinx.coroutines.delay(6 * 60 * 60 * 1000L)
                runCatching { core.pruneAudit() }.warnOnFailure { "Audit pruning failed" }
            }
        }
        logger.info("Sentinel enabled on Paper")
    }

    override fun onDisable() {
        if (started) {
            runBlocking { runCatching { core.close() } }
        }
        if (::addonManager.isInitialized) runCatching { addonManager.close() }
        runCatching { metricsServer?.close() }
        database?.close()
        runCatching { geoProvider?.close() }
        if (::scope.isInitialized) scope.cancel()
    }

    /** Copies the running database into the one `storage` describes with [type]; console only. */
    suspend fun migrateTo(type: StorageType): Int {
        val source = database ?: error("no database is open")
        val current = config().storage
        require(type != current.type) { "storage.type is already ${type.name.lowercase()}" }
        return withContext(Dispatchers.IO) {
            SentinelDatabase.open(current.copy(type = type), dataFolder.toPath()).use { DatabaseCopy.copy(source, it) }.values.sum()
        }
    }

    suspend fun diagnose(): List<Finding> = buildList {
        addAll(core.diagnose(messengers))
        add(if (dialogsSupported()) Finding(Severity.OK, "dialog-ok") else Finding(Severity.WARN, "dialog-fallback"))
        val primary = core.integrations().keys
        primary.forEach { add(Finding(Severity.OK, "integration", mapOf("name" to it))) }
        if (!server.onlineMode && primary.isEmpty()) add(Finding(Severity.WARN, "offline-unprotected"))
    }

    fun send(source: CommandSender, key: String, placeholders: Map<String, String> = emptyMap()) {
        val player = source as? Player
        val locale = player?.locale()?.language?.takeIf { config().localization.useClientLocale }
            ?: config().localization.defaultLocale
        source.sendMessage(messages.render(locale, key, placeholders))
    }

    suspend fun reload(): List<ConfigProblem>? {
        val result = withContext(Dispatchers.IO) { configLoader.load() }
        val config = result.config
        if (!result.ok || config == null) return result.problems
        configRef.set(config)
        Log.debugEnabled = config.debug
        Log.info("Configuration reloaded")
        return null
    }

    fun defaultChannel(): ChannelId {
        val cfg = config()
        return cfg.channels.order.firstOrNull { it !in cfg.channels.disabled } ?: ChannelId.DISCORD
    }

    fun channelName(channel: ChannelId): String =
        messages.plain(null, "channel.${channel.value}").takeUnless { it == "channel.${channel.value}" }
            ?: channel.value

    fun plain(source: CommandSender, key: String): String {
        val locale = (source as? Player)?.locale()?.language
        return messages.plain(locale, key)
    }


}

/** bstats.org plugin id of Sentinel-Paper. */
private const val BSTATS_ID = 35960
