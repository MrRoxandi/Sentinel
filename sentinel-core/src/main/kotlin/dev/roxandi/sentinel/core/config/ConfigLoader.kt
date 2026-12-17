// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.policy.ChallengeWhen
import dev.roxandi.sentinel.core.policy.FailurePolicy
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

data class ConfigLoadResult(
    val config: SentinelConfig?,
    val problems: List<ConfigProblem>,
) {
    val ok: Boolean get() = config != null && problems.isEmpty()
}

/**
 * Reads `config.yml` into [SentinelConfig].
 *
 * Defaults exist only in the data classes; a missing key is not an error. A malformed value
 * is reported with its path and the whole load fails, so a bad reload never changes the
 * running configuration. `${ENV}` is substituted in secrets only.
 */
class ConfigLoader(
    private val dataDir: Path,
    private val env: (String) -> String? = System::getenv,
    private val classLoader: ClassLoader = ConfigLoader::class.java.classLoader,
) {

    private var startup = emptyMap<String, String?>()
    @Volatile
    var pending: List<String> = emptyList()
        private set

    @Synchronized
    fun reload(active: AtomicReference<SentinelConfig>, roles: AtomicReference<RolesConfig>? = null): ReloadReport {
        val result = load()
        val next = result.config
        if (!result.ok || next == null) return ReloadReport(result.problems)
        val rules = roles?.let { RolesConfigLoader(dataDir).load() }
        if (rules != null && !rules.ok) return ReloadReport(rules.problems)
        val current = active.get()
        val restart = mutableListOf<String>()
        val live = current.liveChanges(next, restart)
        val files = startupFiles(dataDir)
        if (files["messengers.yml"] != startup["messengers.yml"]) restart.add("messengers.yml")
        if (files.filterKeys { it.startsWith("lang/") } != startup.filterKeys { it.startsWith("lang/") }) restart.add("lang/")
        val applied = buildList {
            addAll(current.changedSections(live))
            if (rules != null && rules.config != roles.get()) add("roles.yml")
        }
        active.set(live)
        if (rules != null) roles.set(rules.config)
        dev.roxandi.sentinel.core.log.Log.debugEnabled = live.debug
        pending = restart
        return ReloadReport(applied = applied, pending = restart)
    }

    /** Writes the bundled defaults to [dataDir] when they are absent; never overwrites. */
    fun installDefaults() {
        copyResource("config.yml", dataDir.resolve("config.yml"))
        // Documentation, not configuration: always the version of the running build.
        copyResource("config.reference.yml", dataDir.resolve("config.reference.yml"), replace = true)
        copyResource("messengers.yml", dataDir.resolve("messengers.yml"))
        copyResource("roles.yml", dataDir.resolve("roles.yml"))
        copyResource("lang/en.yml", dataDir.resolve("lang/en.yml"))
        copyResource("lang/ru.yml", dataDir.resolve("lang/ru.yml"))
        if (startup.isEmpty()) startup = startupFiles(dataDir)
    }

    fun load(): ConfigLoadResult = load(requireExplicitStorage = false)

    fun load(requireExplicitStorage: Boolean): ConfigLoadResult {
        val file = dataDir.resolve("config.yml")
        if (!Files.exists(file) && !requireExplicitStorage) installDefaults()
        if (!Files.exists(file)) {
            return ConfigLoadResult(null, listOf(ConfigProblem("config.yml", "file is missing and could not be written")))
        }

        val root = try {
            YamlConfigurationLoader.builder()
                .path(file)
                .nodeStyle(NodeStyle.BLOCK)
                .build()
                .load()
        } catch (e: IOException) {
            return ConfigLoadResult(null, listOf(ConfigProblem("config.yml", "cannot be read: ${e.javaClass.simpleName}")))
        }

        val reader = Reader(root)
        // Configurate can materialize defaults while reading, so check the original nodes first.
        if (requireExplicitStorage) {
            val keys = when (root.node("storage", "type").string?.lowercase()) {
                "sqlite", "h2" -> listOf("type", "file")
                else -> listOf("type", "host", "port", "database", "username")
            }
            for (key in keys) {
                if (root.node("storage", key).string.isNullOrBlank()) {
                    reader.problems += ConfigProblem("storage.$key", "required for offline copy")
                }
            }
        }
        val config = reader.config()
        return ConfigLoadResult(config, reader.problems + config.validate())
    }

    private fun copyResource(resource: String, target: Path, replace: Boolean = false) {
        if (Files.exists(target) && !replace) return
        val stream = classLoader.getResourceAsStream(resource) ?: return
        Files.createDirectories(target.parent)
        runCatching {
            stream.use { Files.copy(it, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        }
    }

    private inner class Reader(private val root: ConfigurationNode) {
        val problems = mutableListOf<ConfigProblem>()

        fun config(): SentinelConfig {
            val preset = string("preset", "").trim().takeUnless { it.isEmpty() }
            val defaults = preset?.let { name ->
                Presets.base(name) ?: run {
                    problems += ConfigProblem("preset", "unknown preset '$name', expected ${Presets.names.joinToString(", ")}")
                    null
                }
            } ?: SentinelConfig()
            return SentinelConfig(
                configVersion = int("config-version", defaults.configVersion),
                preset = defaults.preset,
                debug = bool("debug", defaults.debug),
                localization = LocalizationConfig(
                    defaultLocale = string("localization.default-locale", defaults.localization.defaultLocale),
                    useClientLocale = bool("localization.use-client-locale", defaults.localization.useClientLocale),
                ),
                storage = storage(defaults.storage),
                authentication = authentication(defaults.authentication),
                sessions = sessions(defaults.sessions),
                linking = linking(defaults.linking),
                security = security(defaults.security),
                audit = AuditConfig(retention = duration("audit.retention", defaults.audit.retention)),
                metrics = MetricsConfig(
                    enabled = bool("metrics.enabled", defaults.metrics.enabled),
                    bind = string("metrics.bind", defaults.metrics.bind),
                    port = int("metrics.port", defaults.metrics.port),
                    path = string("metrics.path", defaults.metrics.path),
                    bstats = bool("metrics.bstats", defaults.metrics.bstats),
                ),
                channels = channels(defaults.channels),
                access = access(defaults.access),
                cluster = ClusterConfig(
                    enabled = bool("cluster.enabled", defaults.cluster.enabled),
                    nodeId = string("cluster.node-id", defaults.cluster.nodeId),
                ),
            )
        }

        private fun storage(default: StorageConfig): StorageConfig {
            val type = string("storage.type", default.type.name.lowercase())
            val parsed = StorageType.entries.firstOrNull { it.name.equals(type, ignoreCase = true) }
            if (parsed == null) {
                problems += ConfigProblem("storage.type", "unknown type '$type'")
            }
            val rawPassword = string("storage.password", default.password)
            val name = ENV.matchEntire(rawPassword)?.groupValues?.get(1)
            val password = when {
                rawPassword.isBlank() -> ""
                name != null -> {
                    env(name) ?: run {
                        // The default file ships a placeholder; a single-server sqlite install has no password.
                        if (parsed != null && parsed != StorageType.SQLITE && parsed != StorageType.H2) {
                            problems += ConfigProblem("storage.password", "environment variable $name is not set")
                        }
                        ""
                    }
                }

                else -> rawPassword
            }
            return StorageConfig(
                type = parsed ?: default.type,
                file = string("storage.file", default.file),
                host = string("storage.host", default.host),
                port = int("storage.port", default.port),
                database = string("storage.database", default.database),
                username = string("storage.username", default.username),
                password = password,
                pool = StoragePoolConfig(
                    maxSize = int("storage.pool.max-size", default.pool.maxSize),
                    minIdle = int("storage.pool.min-idle", default.pool.minIdle),
                    connectionTimeout = duration("storage.pool.connection-timeout", default.pool.connectionTimeout),
                ),
            )
        }

        private fun authentication(default: AuthenticationConfig): AuthenticationConfig {
            return AuthenticationConfig(
                enabled = bool("authentication.enabled", default.enabled),
                waitingServer = string("authentication.waiting-server", default.waitingServer ?: "")
                    .takeUnless { it.isBlank() },
                challengeTimeout = duration("authentication.challenge-timeout", default.challengeTimeout),
                requiredFor = RequiredForConfig(
                    permissions = strings("authentication.required-for.permissions", default.requiredFor.permissions),
                    groups = strings("authentication.required-for.groups", default.requiredFor.groups),
                ),
                staffOnly = bool("authentication.staff-only", default.staffOnly),
                challengeWhen = ChallengeWhen(
                    noSession = bool("authentication.challenge-when.no-session", default.challengeWhen.noSession),
                    newNetwork = bool("authentication.challenge-when.new-network", default.challengeWhen.newNetwork),
                    newClientBrand = bool("authentication.challenge-when.new-client-brand", default.challengeWhen.newClientBrand),
                    newCountry = bool("authentication.challenge-when.new-country", default.challengeWhen.newCountry),
                ),
                failurePolicy = FailurePolicies(
                    storage = failurePolicy("authentication.failure-policy.storage", default.failurePolicy.storage),
                    messengers = failurePolicy("authentication.failure-policy.messengers", default.failurePolicy.messengers),
                ),
                fourEyes = FourEyesConfig(strings("authentication.four-eyes.groups", default.fourEyes.groups)),
            )
        }

        private fun sessions(default: SessionsConfig) = SessionsConfig(
            duration = duration("sessions.duration", default.duration),
            trustedDuration = duration("sessions.trusted-duration", default.trustedDuration),
            sliding = bool("sessions.sliding", default.sliding),
            bindToNetwork = bool("sessions.bind-to-network", default.bindToNetwork),
            ipv4Prefix = int("sessions.ipv4-prefix", default.ipv4Prefix),
            ipv6Prefix = int("sessions.ipv6-prefix", default.ipv6Prefix),
            maxPerAccount = int("sessions.max-per-account", default.maxPerAccount),
            notifyNewAddress = bool("sessions.notify-new-address", default.notifyNewAddress),
        )

        private fun linking(default: LinkingConfig) = LinkingConfig(
            codeLength = int("linking.code-length", default.codeLength),
            codeTtl = duration("linking.code-ttl", default.codeTtl),
            maxPlayersPerChannelAccount = int("linking.max-players-per-channel-account", default.maxPlayersPerChannelAccount),
            recoveryCodes = int("linking.recovery-codes", default.recoveryCodes),
        )

        private fun security(default: SecurityConfig) = SecurityConfig(
            ipBan = IpBanConfig(
                enabled = bool("security.ip-ban.enabled", default.ipBan.enabled),
                defaultDuration = duration("security.ip-ban.default-duration", default.ipBan.defaultDuration),
                ipv6Prefix = int("security.ip-ban.ipv6-prefix", default.ipBan.ipv6Prefix),
            ),
            maskAddressInPrompts = bool("security.mask-address-in-prompts", default.maskAddressInPrompts),
            rateLimits = RateLimitsConfig(
                perPlayer = rateLimit("security.rate-limits.per-player", default.rateLimits.perPlayer),
                perNetwork = rateLimit("security.rate-limits.per-network", default.rateLimits.perNetwork),
                perChannelAccount = rateLimit("security.rate-limits.per-channel-account", default.rateLimits.perChannelAccount),
                promptCooldown = duration("security.rate-limits.prompt-cooldown", default.rateLimits.promptCooldown),
            ),
            geoIp = GeoIpConfig(
                database = string("security.geoip.database", default.geoIp.database),
            ),
        )

        private fun rateLimit(path: String, default: RateLimitConfig) = RateLimitConfig(
            requests = int("$path.requests", default.requests),
            period = duration("$path.period", default.period),
        )

        private fun channels(default: ChannelsConfig) = ChannelsConfig(
            order = channelIds("channels.order", default.order.map(ChannelId::value)),
            disabled = channelIds("channels.disabled", default.disabled.map(ChannelId::value)).toSet(),
            requiredCapability = when (val value = string("channels.required-capability", "push-or-code")) {
                "push-or-code" -> RequiredCapability.PUSH_OR_CODE
                "push" -> RequiredCapability.PUSH
                "code" -> RequiredCapability.CODE
                else -> {
                    problems += ConfigProblem("channels.required-capability", "expected push-or-code, push or code")
                    default.requiredCapability
                }
            },
        )

        private fun access(default: AccessConfig): AccessConfig {
            val node = node("access.servers")
            if (node.virtual()) return default
            val servers = node.childrenMap().entries.associate { (key, value) ->
                val name = key.toString()
                val requireLink = value.node("require-link").getString()
                    ?.takeUnless { it.equals("none", ignoreCase = true) }
                val guild = value.node("require-discord-role", "guild").getString()
                val role = value.node("require-discord-role", "role").getString()
                name to AccessRule(
                    requireLink = requireLink,
                    requireDiscordRole = if (guild != null && role != null) DiscordRoleRef(guild, role) else null,
                    denyMessageKey = value.node("deny-message-key").getString("access.interview-required")
                        ?: "access.interview-required",
                )
            }
            return AccessConfig(servers.ifEmpty { default.servers })
        }

        private fun failurePolicy(path: String, default: FailurePolicy): FailurePolicy =
            when (val value = string(path, default.name.lowercase().replace('_', '-'))) {
                "allow" -> FailurePolicy.ALLOW
                "deny" -> FailurePolicy.DENY
                "session-only" -> FailurePolicy.SESSION_ONLY
                else -> {
                    problems += ConfigProblem(path, "expected allow, deny or session-only")
                    default
                }
            }

        private fun node(path: String): ConfigurationNode =
            root.node(*path.split('.').toTypedArray())

        private fun string(path: String, default: String): String =
            node(path).getString(default) ?: default

        private fun bool(path: String, default: Boolean): Boolean {
            val node = node(path)
            if (node.virtual()) return default
            return node.getBoolean(default)
        }

        private fun int(path: String, default: Int): Int {
            val node = node(path)
            if (node.virtual()) return default
            val value = node.getString() ?: return default
            return value.toIntOrNull() ?: run {
                problems += ConfigProblem(path, "expected a number, got '$value'")
                default
            }
        }

        private fun duration(path: String, default: Duration): Duration {
            val node = node(path)
            if (node.virtual()) return default
            val value = node.getString() ?: return default
            return Durations.parse(value) ?: run {
                problems += ConfigProblem(path, "expected a duration such as 90s or 7d, got '$value'")
                default
            }
        }

        private fun strings(path: String, default: Set<String>): Set<String> {
            val node = node(path)
            if (node.virtual()) return default
            return node.childrenList().mapNotNull { it.getString() }.toSet()
        }

        private fun channelIds(path: String, default: List<String>): List<ChannelId> {
            val node = node(path)
            if (node.virtual()) return default.map(::ChannelId)
            return node.childrenList().mapNotNull { child ->
                val raw = child.getString() ?: return@mapNotNull null
                runCatching { ChannelId(raw) }.getOrElse {
                    problems += ConfigProblem(path, "invalid channel id '$raw'")
                    null
                }
            }
        }
    }

    private companion object {
        val ENV = Regex("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}")
    }
}

/** `90s`, `5m`, `7d`, ISO-8601 durations, or a plain number of seconds. */
object Durations {
    private val SIMPLE = Regex("(\\d+)(ms|s|m|h|d|w)")

    fun parse(text: String): Duration? {
        val trimmed = text.trim()
        SIMPLE.matchEntire(trimmed)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: return null
            return when (match.groupValues[2]) {
                "ms" -> Duration.ofMillis(amount)
                "s" -> Duration.ofSeconds(amount)
                "m" -> Duration.ofMinutes(amount)
                "h" -> Duration.ofHours(amount)
                "d" -> Duration.ofDays(amount)
                "w" -> Duration.ofDays(amount * 7)
                else -> null
            }
        }
        trimmed.toLongOrNull()?.let { return Duration.ofSeconds(it) }
        return runCatching { Duration.parse(trimmed) }.getOrNull()
    }
}





