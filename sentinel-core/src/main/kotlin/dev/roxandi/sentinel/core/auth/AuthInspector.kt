// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.core.config.AuthenticationConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.net.GeoProvider
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.SessionRecord
import dev.roxandi.sentinel.core.port.SessionsPort
import java.time.Clock
import kotlinx.coroutines.CancellationException

enum class Requirement { REQUIRED, NOT_REQUIRED, UNKNOWN }

data class StaffCheck(val requirement: Requirement, val secondApproval: Boolean = false)

fun AuthenticationConfig.checkStaff(hasPermission: (String) -> Boolean): StaffCheck {
    val required = requiredFor.permissions.any(hasPermission) || requiredFor.groups.any { hasPermission("group.$it") }
    return StaffCheck(
        if (required) Requirement.REQUIRED else Requirement.NOT_REQUIRED,
        fourEyes.groups.any { hasPermission("group.$it") },
    )
}

fun AuthenticationConfig.canUseDialog(): Boolean = enabled && !staffOnly && !fourEyes.enabled

fun interface TwoFactorRequirement {
    suspend fun check(conn: ConnectionInfo, policy: AuthenticationConfig): StaffCheck
}

/** Platform answer to "is this Discord account a member with the role" (whitelist rules). */
fun interface DiscordAccess {
    suspend fun hasRole(player: PlayerId, guildId: String, roleId: String): Boolean
}

/**
 * The single database round of a connection: account, links, session and ban, then the
 * verdict the reducer expects. No policy lives in the platform adapters.
 */
class AuthInspector(
    private val accounts: AccountsPort,
    private val links: LinksPort,
    private val sessions: SessionsPort,
    private val bans: BansPort,
    private val requirements: TwoFactorRequirement,
    private val config: () -> SentinelConfig,
    private val clock: Clock = Clock.systemUTC(),
    private val discordAccess: DiscordAccess? = null,
    private val channelQualified: (dev.roxandi.sentinel.api.ChannelId, SentinelConfig) -> Boolean = { _, _ -> true },
    private val geo: GeoProvider? = null,
    private val mode: (SentinelConfig) -> DeploymentMode = { DeploymentMode.READY },
    /** Emergency access granted from the console, see `sentinel bypass`. */
    private val bypassed: (PlayerId) -> Boolean = { false },
) {

    suspend fun inspect(conn: ConnectionInfo, cfg: SentinelConfig = config()): CheckVerdict {
        val now = clock.instant()
        val account = accounts.ensure(conn.playerId, conn.username)

        if (cfg.security.ipBan.enabled) {
            val banned = bans.active(now).firstOrNull { Networks.contains(it.network, conn.address) }
            if (banned != null) {
                return CheckVerdict.Banned(
                    reason = banned.reason,
                    network = banned.network,
                    expiresAt = banned.expiresAt,
                )
            }
        }

        if (accounts.isFrozen(conn.playerId)) return CheckVerdict.Frozen(accounts.frozenReason(conn.playerId))
        if (bypassed(conn.playerId)) return CheckVerdict.Bypassed

        val playerLinks = links.forPlayer(conn.playerId).filter { channelQualified(it.channel, cfg) }
        val accessRule = cfg.access.servers[conn.targetServer ?: "default"]
        if (accessRule != null) {
            accessRule.requireLink?.let { required ->
                if (playerLinks.none { it.channel.value == required }) {
                    return CheckVerdict.AccessDenied(accessRule.denyMessageKey)
                }
            }
            accessRule.requireDiscordRole?.let { role ->
                val allowed = discordAccess?.hasRole(conn.playerId, role.guild, role.role) == true
                if (!allowed) return CheckVerdict.AccessDenied(accessRule.denyMessageKey)
            }
        }

        val authentication = cfg.authentication
        if (!authentication.enabled) return CheckVerdict.NotRequired

        var secondApproval = false
        if (playerLinks.isEmpty() || !authentication.canUseDialog()) {
            val staff = try {
                requirements.check(conn, authentication)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error("Permission check failed for ${conn.username}", e)
                StaffCheck(Requirement.UNKNOWN)
            }
            when (staff.requirement) {
                Requirement.UNKNOWN -> return CheckVerdict.AccessDenied("auth.unavailable")
                Requirement.NOT_REQUIRED -> if (authentication.staffOnly || playerLinks.isEmpty()) return CheckVerdict.NotRequired
                Requirement.REQUIRED -> if (playerLinks.isEmpty()) {
                    when (mode(cfg)) {
                        DeploymentMode.READY -> return CheckVerdict.LinkRequired
                        DeploymentMode.OBSERVATION -> Unit
                        else -> return CheckVerdict.AccessDenied("auth.unavailable")
                    }
                    Log.warn("Observation mode: ${conn.username} needs a second factor, but no channel is configured; let in")
                    return CheckVerdict.NotRequired
                }
            }
            secondApproval = staff.secondApproval
        }

        val country = geo?.country(conn.address)
        val network = networkOf(conn, cfg)
        sessions.findValid(conn.playerId, network, now)?.let { session ->
            return when {
                requiresNewBrand(conn, session.clientBrand, authentication.challengeWhen.newClientBrand) ||
                    requiresNewCountry(session.country, country, authentication.challengeWhen.newCountry) ->
                    challenge(account.epoch, playerLinks.map { it.channel.value }, secondApproval, country)

                else -> validSession(session, conn, country, cfg)
            }
        }

        val latest = sessions.findLatestValid(conn.playerId, now)
        if (latest != null) {
            val newNetwork = authentication.challengeWhen.newNetwork && latest.network != network
            val newBrand = requiresNewBrand(conn, latest.clientBrand, authentication.challengeWhen.newClientBrand)
            val newCountry = requiresNewCountry(latest.country, country, authentication.challengeWhen.newCountry)
            if (!newNetwork && !newBrand && !newCountry) return validSession(latest, conn, country, cfg)
        }

        val sessionOptional = latest == null && !authentication.challengeWhen.noSession
        if (sessionOptional) {
            // The policy says a session is not mandatory and there is none.
            return CheckVerdict.NotRequired
        }

        return challenge(account.epoch, playerLinks.map { it.channel.value }, secondApproval, country)
    }

    /** A session without a stored address (granted before it was recorded) never asks for a notice. */
    private fun validSession(session: SessionRecord, conn: ConnectionInfo, country: String?, cfg: SentinelConfig): CheckVerdict.ValidSession {
        val previous = session.lastAddress
        val newAddress = cfg.sessions.notifyNewAddress && previous != null && previous != Networks.display(conn.address)
        return CheckVerdict.ValidSession(session.id, session.network, newAddress, country.takeIf { newAddress })
    }

    private fun challenge(epoch: Long, channels: List<String>, secondApproval: Boolean, country: String?) =
        CheckVerdict.ChallengeNeeded(epoch, channels.toSet(), secondApproval, country)

    private fun networkOf(conn: ConnectionInfo, cfg: SentinelConfig): String =
        if (!cfg.sessions.bindToNetwork) {
            "*"
        } else {
            Networks.of(conn.address, cfg.sessions.ipv4Prefix, cfg.sessions.ipv6Prefix)
        }

    private fun requiresNewBrand(conn: ConnectionInfo, sessionBrand: String?, enabled: Boolean): Boolean =
        enabled && sessionBrand != null && sessionBrand != conn.clientBrand

    private fun requiresNewCountry(sessionCountry: String?, currentCountry: String?, enabled: Boolean): Boolean =
        enabled && sessionCountry != null && currentCountry != null && sessionCountry != currentCountry
}






