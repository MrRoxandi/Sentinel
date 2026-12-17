// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.auth.MutableClock
import dev.roxandi.sentinel.core.config.AuthenticationConfig
import dev.roxandi.sentinel.core.policy.ChallengeWhen
import dev.roxandi.sentinel.core.config.AccessConfig
import dev.roxandi.sentinel.core.config.AccessRule
import dev.roxandi.sentinel.core.config.ConfigLoader
import dev.roxandi.sentinel.core.config.DiscordRoleRef
import dev.roxandi.sentinel.core.config.FourEyesConfig
import dev.roxandi.sentinel.core.config.RequiredForConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.model.CheckVerdict
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.net.GeoProvider
import dev.roxandi.sentinel.core.port.AccountRecord
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.BanRecord
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.LinkRecord
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.SessionRecord
import dev.roxandi.sentinel.core.port.SessionsPort
import java.net.InetAddress
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AuthInspectorTest {

    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))
    private val player = PlayerId(UUID.randomUUID())
    private val address = InetAddress.getByName("203.0.113.7")
    private val epoch = 4L

    private val accounts = FakeAccounts(player, epoch)
    private val links = FakeLinks()
    private val sessions = FakeSessions()
    private val bans = FakeBans()
    private var required = false
    private var config = SentinelConfig()

    private fun inspector(
        discordAccess: DiscordAccess? = null,
        requirements: TwoFactorRequirement = TwoFactorRequirement { _, policy ->
            policy.checkStaff { required && it == "sentinel.require" }
        },
        geo: GeoProvider? = null,
        mode: DeploymentMode = DeploymentMode.READY,
        bypassed: Boolean = false,
    ) = AuthInspector(
        accounts = accounts,
        links = links,
        sessions = sessions,
        bans = bans,
        requirements = requirements,
        config = { config },
        clock = clock,
        discordAccess = discordAccess,
        geo = geo,
        mode = { mode },
        bypassed = { bypassed },
    )

    private fun conn(brand: String? = "vanilla", targetServer: String? = null) = ConnectionInfo(
        connectionId = UUID.randomUUID(),
        playerId = player,
        username = "Roxandi",
        address = address,
        clientBrand = brand,
        targetServer = targetServer,
    )

    private fun session(
        network: String,
        brand: String? = "vanilla",
        country: String? = null,
        lastAddress: String? = null,
    ) = SessionRecord(
        id = UUID.randomUUID(),
        player = player,
        network = network,
        epoch = epoch,
        trusted = false,
        clientBrand = brand,
        country = country,
        createdAt = clock.instant(),
        lastSeenAt = clock.instant(),
        expiresAt = clock.instant().plus(Duration.ofDays(7)),
        lastAddress = lastAddress,
    )

    @ParameterizedTest
    @ValueSource(strings = ["paper", "velocity", "velocity-waiting", "postgresql"])
    fun `recipe gates staff and handles voluntary links`(recipe: String) = runBlocking {
        val file = requireNotNull(javaClass.getResource("/examples/2.2/$recipe/config.yml"))
        config = requireNotNull(ConfigLoader(Path.of(file.toURI()).parent, { "fixture" }).load().config)
        val inspector = inspector()
        val login = conn(targetServer = if (recipe == "paper") null else "lobby")
        assertEquals(CheckVerdict.NotRequired, inspector.inspect(login))
        required = true
        assertEquals(CheckVerdict.LinkRequired, inspector.inspect(login))
        links.add(player, ChannelId.TELEGRAM)
        assertTrue(inspector.inspect(login) is CheckVerdict.ChallengeNeeded)
        required = false
        val voluntary = inspector.inspect(login)
        if (recipe == "paper") assertTrue(voluntary is CheckVerdict.ChallengeNeeded)
        else assertEquals(CheckVerdict.NotRequired, voluntary)
    }

    @Test
    fun `a session last used from another address asks for a notice`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.0/24", lastAddress = "203.0.113.99")
        sessions.rows += session
        config = SentinelConfig(sessions = SentinelConfig().sessions.copy(ipv4Prefix = 24))
        assertEquals(
            CheckVerdict.ValidSession(session.id, session.network, newAddress = true, country = "DE"),
            inspector(geo = { "DE" }).inspect(conn()),
        )
    }

    @Test
    fun `a session used from the same address asks for no notice`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.7/32", lastAddress = "203.0.113.7")
        sessions.rows += session
        assertEquals(CheckVerdict.ValidSession(session.id, session.network), inspector(geo = { "DE" }).inspect(conn()))
    }

    @Test
    fun `a session without a stored address asks for no notice`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("*")
        sessions.rows += session
        assertEquals(CheckVerdict.ValidSession(session.id, "*"), inspector().inspect(conn()))
    }

    @Test
    fun `new address notices can be turned off`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("*", lastAddress = "198.51.100.1")
        sessions.rows += session
        config = SentinelConfig(sessions = SentinelConfig().sessions.copy(notifyNewAddress = false))
        assertEquals(CheckVerdict.ValidSession(session.id, "*"), inspector().inspect(conn()))
    }

    @Test
    fun `an unlinked player without the requirement passes`() = runBlocking {
        assertEquals(CheckVerdict.NotRequired, inspector().inspect(conn()))
    }

    @Test
    fun `an unlinked player with the requirement must link`() = runBlocking {
        required = true
        assertEquals(CheckVerdict.LinkRequired, inspector().inspect(conn()))
    }

    @Test
    fun `only fresh observation admits required unlinked players`() = runBlocking {
        required = true
        assertEquals(CheckVerdict.NotRequired, inspector(mode = DeploymentMode.OBSERVATION).inspect(conn()))
        for (mode in listOf(DeploymentMode.CONFIGURED, DeploymentMode.STARTING, DeploymentMode.UNAVAILABLE, DeploymentMode.LOST)) {
            assertEquals(CheckVerdict.AccessDenied("auth.unavailable"), inspector(mode = mode).inspect(conn()))
        }
    }

    @Test
    fun `staff-only ignores the links of other players`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        config = SentinelConfig(authentication = AuthenticationConfig(staffOnly = true))
        assertEquals(CheckVerdict.NotRequired, inspector().inspect(conn()))
        required = true
        assertTrue(inspector().inspect(conn()) is CheckVerdict.ChallengeNeeded)
    }

    @Test
    fun `a bypassed linked player skips the challenge`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        assertEquals(CheckVerdict.Bypassed, inspector(bypassed = true).inspect(conn()))
    }

    @Test
    fun `without any channel a linked player is still challenged`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        for (mode in listOf(DeploymentMode.OBSERVATION, DeploymentMode.UNAVAILABLE, DeploymentMode.LOST)) {
            assertTrue(inspector(mode = mode).inspect(conn()) is CheckVerdict.ChallengeNeeded)
        }
    }

    @Test
    fun `a disabled authentication lets everyone pass`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        config = SentinelConfig(authentication = AuthenticationConfig(enabled = false))
        assertEquals(CheckVerdict.NotRequired, inspector().inspect(conn()))
    }

    @Test
    fun `a banned network is refused before anything else`() = runBlocking {
        bans.bans += BanRecord(UUID.randomUUID(), "203.0.113.0/24", "test", "admin", clock.instant(), null)
        val verdict = inspector().inspect(conn())
        assertTrue(verdict is CheckVerdict.Banned)
        assertEquals("test", (verdict as CheckVerdict.Banned).reason)
    }

    @Test
    fun `a valid session for this network passes`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.7/32")
        sessions.rows += session
        assertEquals(CheckVerdict.ValidSession(session.id, session.network), inspector().inspect(conn()))
    }

    @Test
    fun `a linked player without a session is challenged with the epoch`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        links.add(player, ChannelId.TELEGRAM)
        val verdict = inspector().inspect(conn()) as? CheckVerdict.ChallengeNeeded
        assertTrue(verdict != null)
        assertEquals(epoch, verdict!!.accountEpoch)
        assertEquals(setOf("discord", "telegram"), verdict.linkedChannels)
    }

    @Test
    fun `a session from another network passes when new-network is disabled`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("198.51.100.0/24")
        sessions.rows += session
        config = SentinelConfig(
            authentication = AuthenticationConfig(challengeWhen = ChallengeWhen(newNetwork = false)),
        )
        assertEquals(CheckVerdict.ValidSession(session.id, session.network), inspector().inspect(conn()))
    }

    @Test
    fun `a new client brand is challenged when configured`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        sessions.rows += session("203.0.113.7/32", brand = "fabric")
        config = SentinelConfig(
            authentication = AuthenticationConfig(challengeWhen = ChallengeWhen(newClientBrand = true)),
        )
        assertTrue(inspector().inspect(conn(brand = "vanilla")) is CheckVerdict.ChallengeNeeded)
    }

    @Test
    fun `an unbound session matches any network`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("*")
        sessions.rows += session
        assertEquals(CheckVerdict.ValidSession(session.id, "*"), inspector().inspect(conn()))
    }

    @Test
    fun `a session is optional when the policy says so`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        config = SentinelConfig(
            authentication = AuthenticationConfig(challengeWhen = ChallengeWhen(noSession = false)),
        )
        assertEquals(CheckVerdict.NotRequired, inspector().inspect(conn()))
    }

    @Test
    fun `a frozen account is refused before sessions`() = runBlocking {
        accounts.frozen = true
        links.add(player, ChannelId.DISCORD)
        sessions.rows += session("203.0.113.7/32")
        assertTrue(inspector().inspect(conn()) is CheckVerdict.Frozen)
    }

    @Test
    fun `staff only defers linked players and uses one snapshot through reload`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val initial = AuthenticationConfig(staffOnly = true, requiredFor = RequiredForConfig(setOf("old"), emptySet()))
        config = SentinelConfig(authentication = initial)
        assertTrue(!initial.canUseDialog())
        val updated = initial.copy(
            requiredFor = RequiredForConfig(setOf("new"), setOf("team")),
            fourEyes = FourEyesConfig(setOf("team")),
        )
        var node = "new"
        val inspector = inspector(requirements = { _, policy ->
            config = config.copy(authentication = updated)
            policy.checkStaff { it == node }
        })
        assertEquals(CheckVerdict.NotRequired, inspector.inspect(conn()))
        assertTrue(inspector.inspect(conn()) is CheckVerdict.ChallengeNeeded)
        node = "group.team"
        assertTrue((inspector.inspect(conn()) as CheckVerdict.ChallengeNeeded).secondApproval)
        node = "old"
        assertEquals(CheckVerdict.NotRequired, inspector.inspect(conn()))
    }

    @Test
    fun `unknown permissions cannot exempt staff or unlinked accounts`() = runBlocking {
        val inspector = inspector(requirements = { _, _ -> StaffCheck(Requirement.UNKNOWN) })
        val denied = CheckVerdict.AccessDenied("auth.unavailable")
        assertEquals(denied, inspector.inspect(conn()))
        links.add(player, ChannelId.DISCORD)
        assertTrue(config.authentication.canUseDialog())
        assertTrue(inspector.inspect(conn()) is CheckVerdict.ChallengeNeeded)
        config = config.copy(authentication = AuthenticationConfig(staffOnly = true))
        assertEquals(denied, inspector.inspect(conn()))
        assertEquals(denied, inspector(requirements = { _, _ -> error("lookup failed") }).inspect(conn()))
    }

    @Test
    fun `a four-eyes player gets the second approval flag`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        config = config.copy(authentication = AuthenticationConfig(fourEyes = FourEyesConfig(setOf("admin"))))
        assertTrue(!config.authentication.canUseDialog())
        val verdict = inspector(requirements = { _, policy ->
            policy.checkStaff { it == "group.admin" }
        }).inspect(conn()) as CheckVerdict.ChallengeNeeded
        assertTrue(verdict.secondApproval)
    }

    @Test
    fun `a login from another country is challenged when enabled`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.7/32", country = "DE")
        sessions.rows += session
        config = SentinelConfig(
            authentication = AuthenticationConfig(challengeWhen = ChallengeWhen(newCountry = true)),
        )
        val verdict = inspector(geo = { "FR" }).inspect(conn()) as CheckVerdict.ChallengeNeeded
        assertEquals("FR", verdict.country)
    }

    @Test
    fun `an unknown country never triggers the country rule`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.7/32", country = "DE")
        sessions.rows += session
        config = SentinelConfig(
            authentication = AuthenticationConfig(challengeWhen = ChallengeWhen(newCountry = true)),
        )
        assertEquals(CheckVerdict.ValidSession(session.id, session.network), inspector(geo = { null }).inspect(conn()))
    }

    @Test
    fun `the country rule is off by default`() = runBlocking {
        links.add(player, ChannelId.DISCORD)
        val session = session("203.0.113.7/32", country = "DE")
        sessions.rows += session
        assertEquals(CheckVerdict.ValidSession(session.id, session.network), inspector(geo = { "FR" }).inspect(conn()))
    }

    @Test
    fun `an access rule requires the linked channel`() = runBlocking {
        config = SentinelConfig(
            access = AccessConfig(servers = mapOf("lobby" to AccessRule(requireLink = "discord"))),
        )
        assertEquals(
            CheckVerdict.AccessDenied("access.interview-required"),
            inspector().inspect(conn(targetServer = "lobby")),
        )
        links.add(player, ChannelId.DISCORD)
        assertTrue(inspector().inspect(conn(targetServer = "lobby")) is CheckVerdict.ChallengeNeeded)
    }

    @Test
    fun `an access rule requires the discord role`() = runBlocking {
        config = SentinelConfig(
            access = AccessConfig(
                servers = mapOf(
                    "lobby" to AccessRule(
                        requireDiscordRole = DiscordRoleRef("1", "2"),
                    ),
                ),
            ),
        )
        links.add(player, ChannelId.DISCORD)
        assertEquals(
            CheckVerdict.AccessDenied("access.interview-required"),
            inspector().inspect(conn(targetServer = "lobby")),
        )
        assertTrue(
            inspector(discordAccess = { _, _, _ -> true }).inspect(conn(targetServer = "lobby")) is CheckVerdict.ChallengeNeeded,
        )
    }

    private class FakeAccounts(private val player: PlayerId, private var epoch: Long) : AccountsPort {
        var frozen = false
        override suspend fun ensure(player: PlayerId, name: String, locale: String?): AccountRecord {
            val now = Instant.now()
            return AccountRecord(player, name, epoch, locale, now, now)
        }

        override suspend fun get(player: PlayerId): AccountRecord? = ensure(player, "Roxandi")
        override suspend fun findByName(name: String): AccountRecord? = null
        override suspend fun setLocale(player: PlayerId, locale: String?) = Unit
        override suspend fun bumpEpoch(player: PlayerId): Long = ++epoch
        override suspend fun isFrozen(player: PlayerId): Boolean = frozen
    }

    private class FakeLinks : LinksPort {
        private val rows = mutableMapOf<PlayerId, MutableList<ChannelId>>()

        fun add(player: PlayerId, channel: ChannelId) {
            rows.getOrPut(player) { mutableListOf() }.add(channel)
        }

        override suspend fun forPlayer(player: PlayerId): List<LinkRecord> =
            rows[player].orEmpty().map {
                LinkRecord(UUID.randomUUID(), player, it, "1", "name", true, Instant.EPOCH)
            }

        override suspend fun findByExternal(channel: ChannelId, externalId: String): List<LinkRecord> = emptyList()
        override suspend fun exists(player: PlayerId, channel: ChannelId): Boolean = rows[player]?.contains(channel) == true

        override suspend fun link(
            player: PlayerId,
            channel: ChannelId,
            externalId: String,
            displayName: String,
            maxPlayersPerAccount: Int,
        ) = dev.roxandi.sentinel.core.port.LinkOutcome.AlreadyLinked

        override suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean = false
        override suspend fun setNotify(player: PlayerId, channel: ChannelId, notify: Boolean): Boolean = false
    }

    private class FakeSessions : SessionsPort {
        val rows = mutableListOf<SessionRecord>()

        override suspend fun grant(
            player: PlayerId,
            accountEpoch: Long,
            network: String,
            brand: String?,
            trusted: Boolean,
            ttlMillis: Long,
            maxPerAccount: Int,
            country: String?,
            address: String?,
        ): SessionRecord? = null

        override suspend fun findValid(player: PlayerId, network: String, now: Instant): SessionRecord? =
            rows.firstOrNull { it.network == network || it.network == "*" }

        override suspend fun findLatestValid(player: PlayerId, now: Instant): SessionRecord? = rows.lastOrNull()
        override suspend fun touch(sessionId: UUID, now: Instant, address: String?) = Unit
        override suspend fun listActive(player: PlayerId, now: Instant): List<SessionRecord> = rows
        override suspend fun revokeAll(player: PlayerId) = Unit
        override suspend fun delete(sessionId: UUID): Boolean = false
        override suspend fun deleteExpired(now: Instant): Int = 0
    }

    private class FakeBans : BansPort {
        val bans = mutableListOf<BanRecord>()

        override suspend fun active(now: Instant): List<BanRecord> = bans
        override suspend fun add(ban: BanRecord): BanRecord = ban
        override suspend fun remove(network: String): Boolean = false
        override suspend fun removeExpired(now: Instant): Int = 0
    }
}





