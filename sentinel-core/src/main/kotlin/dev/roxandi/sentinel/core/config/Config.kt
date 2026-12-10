// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.policy.ChallengeWhen
import dev.roxandi.sentinel.core.policy.FailurePolicy
import java.time.Duration

enum class StorageType {
    SQLITE,
    H2,
    MARIADB,
    MYSQL,
    POSTGRESQL,
}

data class StoragePoolConfig(
    val maxSize: Int = 6,
    val minIdle: Int = 1,
    val connectionTimeout: Duration = Duration.ofSeconds(5),
)

/** Connection settings; read once at startup. */
data class StorageConfig(
    val type: StorageType = StorageType.SQLITE,
    val file: String = "sentinel.db",
    val host: String = "localhost",
    val port: Int = 5432,
    val database: String = "sentinel",
    val username: String = "sentinel",
    val password: String = "",
    val pool: StoragePoolConfig = StoragePoolConfig(),
)

data class LocalizationConfig(
    val defaultLocale: String = "en",
    val useClientLocale: Boolean = true,
)

data class RequiredForConfig(
    val permissions: Set<String> = setOf("sentinel.require"),
    val groups: Set<String> = setOf("admin", "moderator"),
)

data class FailurePolicies(
    val storage: FailurePolicy = FailurePolicy.DENY,
    val messengers: FailurePolicy = FailurePolicy.SESSION_ONLY,
)

data class FourEyesConfig(
    val groups: Set<String> = emptySet(),
) {
    val enabled: Boolean get() = groups.isNotEmpty()
}

data class AuthenticationConfig(
    val enabled: Boolean = true,
    /** Velocity only: backend where a challenged player waits until approved. */
    val waitingServer: String? = null,
    val challengeTimeout: Duration = Duration.ofSeconds(90),
    val requiredFor: RequiredForConfig = RequiredForConfig(),
    /** Only players matching [requiredFor] are ever challenged; other links are ignored. */
    val staffOnly: Boolean = false,
    val challengeWhen: ChallengeWhen = ChallengeWhen(),
    val failurePolicy: FailurePolicies = FailurePolicies(),
    val fourEyes: FourEyesConfig = FourEyesConfig(),
)

data class SessionsConfig(
    val duration: Duration = Duration.ofDays(7),
    val trustedDuration: Duration = Duration.ofDays(30),
    val sliding: Boolean = true,
    val bindToNetwork: Boolean = true,
    val ipv4Prefix: Int = 32,
    val ipv6Prefix: Int = 64,
    val maxPerAccount: Int = 10,
    /** A login through a session from another exact address sends a notice to the linked channels. */
    val notifyNewAddress: Boolean = true,
)

data class LinkingConfig(
    val codeLength: Int = 8,
    val codeTtl: Duration = Duration.ofMinutes(5),
    val maxPlayersPerChannelAccount: Int = 1,
    val recoveryCodes: Int = 6,
)

data class IpBanConfig(
    val enabled: Boolean = true,
    val defaultDuration: Duration = Duration.ofDays(30),
    val ipv6Prefix: Int = 64,
)

data class RateLimitConfig(
    val requests: Int = 3,
    val period: Duration = Duration.ofSeconds(60),
)

data class RateLimitsConfig(
    val perPlayer: RateLimitConfig = RateLimitConfig(requests = 3),
    val perNetwork: RateLimitConfig = RateLimitConfig(requests = 5),
    val perChannelAccount: RateLimitConfig = RateLimitConfig(requests = 10),
    val promptCooldown: Duration = Duration.ofSeconds(15),
)

data class GeoIpConfig(
    /** Path relative to the data directory; an empty value disables GeoIP. */
    val database: String = "GeoLite2-Country.mmdb",
)

data class SecurityConfig(
    val ipBan: IpBanConfig = IpBanConfig(),
    val maskAddressInPrompts: Boolean = true,
    val rateLimits: RateLimitsConfig = RateLimitsConfig(),
    val geoIp: GeoIpConfig = GeoIpConfig(),
)

data class AuditConfig(
    val retention: Duration = Duration.ofDays(90),
)

data class MetricsConfig(
    val enabled: Boolean = false,
    val bind: String = "127.0.0.1",
    val port: Int = 9100,
    val path: String = "/metrics",
    /** Anonymous public server count on bstats.org. */
    val bstats: Boolean = true,
)

enum class RequiredCapability {
    PUSH_OR_CODE,
    PUSH,
    CODE,
}

data class ChannelsConfig(
    val order: List<ChannelId> = listOf(ChannelId.DISCORD, ChannelId.TELEGRAM, ChannelId.VK, ChannelId.TOTP),
    val disabled: Set<ChannelId> = emptySet(),
    val requiredCapability: RequiredCapability = RequiredCapability.PUSH_OR_CODE,
)

data class DiscordRoleRef(val guild: String, val role: String)

/** Per-backend access rule; unknown servers fall back to the `default` entry. */
data class AccessRule(
    val requireLink: String? = null,
    val requireDiscordRole: DiscordRoleRef? = null,
    val denyMessageKey: String = "access.interview-required",
)

data class AccessConfig(
    val servers: Map<String, AccessRule> = mapOf("default" to AccessRule()),
)

data class ClusterConfig(
    val enabled: Boolean = false,
    val nodeId: String = "proxy-1",
)

data class SentinelConfig(
    val configVersion: Int = 1,
    /** The preset the defaults came from; null when config.yml names none. */
    val preset: String? = null,
    val debug: Boolean = false,
    val localization: LocalizationConfig = LocalizationConfig(),
    val storage: StorageConfig = StorageConfig(),
    val authentication: AuthenticationConfig = AuthenticationConfig(),
    val sessions: SessionsConfig = SessionsConfig(),
    val linking: LinkingConfig = LinkingConfig(),
    val security: SecurityConfig = SecurityConfig(),
    val audit: AuditConfig = AuditConfig(),
    val metrics: MetricsConfig = MetricsConfig(),
    val channels: ChannelsConfig = ChannelsConfig(),
    val access: AccessConfig = AccessConfig(),
    val cluster: ClusterConfig = ClusterConfig(),
)

/**
 * Named starting points: each one changes a few defaults, and config.yml still overrides
 * every key it sets. A config.yml without `preset` keeps the plain defaults.
 */
object Presets {
    val names: List<String> = listOf("small-server", "network", "strict")

    fun base(name: String): SentinelConfig? {
        val plain = SentinelConfig(preset = name)
        return when (name) {
            "small-server" -> plain.copy(authentication = plain.authentication.copy(staffOnly = true))
            "network" -> plain.copy(sessions = plain.sessions.copy(ipv4Prefix = 24))
            "strict" -> plain.copy(
                authentication = plain.authentication.copy(
                    challengeTimeout = Duration.ofSeconds(60),
                    challengeWhen = ChallengeWhen(newClientBrand = true, newCountry = true),
                    failurePolicy = FailurePolicies(messengers = FailurePolicy.DENY),
                ),
                sessions = plain.sessions.copy(
                    duration = Duration.ofDays(1),
                    trustedDuration = Duration.ofDays(7),
                    sliding = false,
                ),
            )

            else -> null
        }
    }
}

/** One invalid field, reported with its YAML path so a reload can print it. */
data class ConfigProblem(val path: String, val message: String) {
    override fun toString(): String = "$path: $message"
}

fun SentinelConfig.validate(): List<ConfigProblem> = buildList {
    if (configVersion < 1) add(ConfigProblem("config-version", "must be 1 or newer"))

    if (storage.pool.maxSize < 1) add(ConfigProblem("storage.pool.max-size", "must be at least 1"))
    if (storage.pool.minIdle < 0) add(ConfigProblem("storage.pool.min-idle", "must not be negative"))
    if (storage.pool.connectionTimeout.isNegative || storage.pool.connectionTimeout.isZero) {
        add(ConfigProblem("storage.pool.connection-timeout", "must be positive"))
    }
    if (storage.type == StorageType.SQLITE && storage.file.isBlank()) {
        add(ConfigProblem("storage.file", "must name a file for sqlite"))
    }
    if (storage.type == StorageType.H2 && storage.file.isBlank()) {
        add(ConfigProblem("storage.file", "must name a file for h2"))
    }
    if (storage.type != StorageType.SQLITE && storage.type != StorageType.H2) {
        if (storage.host.isBlank()) add(ConfigProblem("storage.host", "must not be empty"))
        if (storage.port !in 1..65535) add(ConfigProblem("storage.port", "must be 1..65535"))
        if (storage.database.isBlank()) add(ConfigProblem("storage.database", "must not be empty"))
    }

    val auth = authentication
    if (auth.challengeTimeout < Duration.ofSeconds(1)) {
        add(ConfigProblem("authentication.challenge-timeout", "must be at least 1s"))
    }
    if (auth.failurePolicy.storage == FailurePolicy.SESSION_ONLY) {
        add(ConfigProblem("authentication.failure-policy.storage", "must be deny or allow"))
    }
    if (auth.failurePolicy.messengers == FailurePolicy.SESSION_ONLY && !auth.enabled) {
        add(ConfigProblem("authentication.failure-policy.messengers", "irrelevant while authentication is disabled"))
    }

    val sessions = sessions
    if (sessions.duration.isNegative || sessions.duration.isZero) {
        add(ConfigProblem("sessions.duration", "must be positive"))
    }
    if (sessions.trustedDuration < sessions.duration) {
        add(ConfigProblem("sessions.trusted-duration", "must not be shorter than sessions.duration"))
    }
    if (sessions.ipv4Prefix !in 8..32) add(ConfigProblem("sessions.ipv4-prefix", "expected 8..32"))
    if (sessions.ipv6Prefix !in 16..128) add(ConfigProblem("sessions.ipv6-prefix", "expected 16..128"))
    if (sessions.maxPerAccount < 1) add(ConfigProblem("sessions.max-per-account", "must be at least 1"))

    val linking = linking
    if (linking.codeLength !in 4..64) add(ConfigProblem("linking.code-length", "expected 4..64"))
    if (linking.codeTtl.isNegative || linking.codeTtl.isZero) {
        add(ConfigProblem("linking.code-ttl", "must be positive"))
    }
    if (linking.maxPlayersPerChannelAccount < 1) {
        add(ConfigProblem("linking.max-players-per-channel-account", "must be at least 1"))
    }
    if (linking.recoveryCodes !in 0..20) add(ConfigProblem("linking.recovery-codes", "expected 0..20"))

    val security = security
    if (security.ipBan.defaultDuration.isNegative || security.ipBan.defaultDuration.isZero) {
        add(ConfigProblem("security.ip-ban.default-duration", "must be positive"))
    }
    if (security.ipBan.ipv6Prefix !in 16..128) {
        add(ConfigProblem("security.ip-ban.ipv6-prefix", "expected 16..128"))
    }
    val rates = security.rateLimits
    listOf(
        "per-player" to rates.perPlayer,
        "per-network" to rates.perNetwork,
        "per-channel-account" to rates.perChannelAccount,
    ).forEach { (name, limit) ->
        if (limit.requests < 1) add(ConfigProblem("security.rate-limits.$name.requests", "must be at least 1"))
        if (limit.period.isNegative || limit.period.isZero) {
            add(ConfigProblem("security.rate-limits.$name.period", "must be positive"))
        }
    }
    if (rates.promptCooldown.isNegative) {
        add(ConfigProblem("security.rate-limits.prompt-cooldown", "must not be negative"))
    }

    if (audit.retention.isNegative || audit.retention.isZero) {
        add(ConfigProblem("audit.retention", "must be positive"))
    }

    val channels = channels
    if (channels.order.isEmpty()) add(ConfigProblem("channels.order", "must list at least one channel"))
    if (channels.order.distinct().size != channels.order.size) {
        add(ConfigProblem("channels.order", "must not contain duplicates"))
    }
    channels.disabled.forEach { id ->
        if (id !in channels.order) {
            add(ConfigProblem("channels.disabled", "channel ${id.value} is not in channels.order"))
        }
    }

    access.servers.forEach { (name, rule) ->
        if (name.isBlank()) add(ConfigProblem("access.servers", "server name must not be empty"))
        rule.requireLink?.let { link ->
            if (link != "none") {
                runCatching { ChannelId(link) }.onFailure {
                    add(ConfigProblem("access.servers.$name.require-link", "unknown channel '$link'"))
                }
            }
        }
        rule.requireDiscordRole?.let { role ->
            if (role.guild.isBlank() || role.role.isBlank()) {
                add(ConfigProblem("access.servers.$name.require-discord-role", "guild and role must be set"))
            }
        }
        if (rule.denyMessageKey.isBlank()) {
            add(ConfigProblem("access.servers.$name.deny-message-key", "must not be empty"))
        }
    }

    if (cluster.enabled && cluster.nodeId.isBlank()) {
        add(ConfigProblem("cluster.node-id", "must be set when the cluster mode is enabled"))
    }

    if (!LOCALE.matches(localization.defaultLocale)) {
        add(ConfigProblem("localization.default-locale", "expected a language tag such as en"))
    }
}

private val LOCALE = Regex("[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,8})*")




