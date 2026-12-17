// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.core.config.StorageConfig
import dev.roxandi.sentinel.core.config.StorageType
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.BanRecord
import dev.roxandi.sentinel.core.port.PendingApproval
import dev.roxandi.sentinel.core.port.LinkOutcome
import dev.roxandi.sentinel.core.port.NewAuditEntry
import dev.roxandi.sentinel.core.port.PromptRecord
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.exists
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.JdbcDatabaseContainer
import org.testcontainers.mariadb.MariaDBContainer
import org.testcontainers.postgresql.PostgreSQLContainer

class StorageTest {

    @TempDir
    lateinit var dir: Path

    private val clock = object : Clock() {
        private var now = Instant.parse("2026-12-07T00:00:00Z")
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private fun database(type: StorageType) = SentinelDatabase.open(
        server(type)?.let {
            StorageConfig(
                type = type,
                host = it.host,
                port = it.getMappedPort(it.exposedPorts.single()),
                database = it.databaseName,
                username = it.username,
                password = it.password,
            )
        } ?: StorageConfig(type = type, file = "test-${type.name.lowercase()}.db"),
        dir,
    )

    /** The container behind a server type, emptied so every test starts from a blank schema. */
    private fun fresh(type: StorageType) {
        val server = server(type) ?: return
        server.createConnection("").use { connection ->
            connection.createStatement().use { statement ->
                when (type) {
                    StorageType.POSTGRESQL -> statement.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public")
                    else -> {
                        statement.execute("DROP DATABASE ${server.databaseName}")
                        statement.execute("CREATE DATABASE ${server.databaseName}")
                    }
                }
            }
        }
    }

    private fun flow(type: StorageType) = runBlocking {
        fresh(type)
        database(type).use { db ->
            Migrator(db).migrateSuspend()
            val accounts = AccountRepository(db, clock)
            val links = LinkRepository(db, clock)
            val sessions = SessionRepository(db, clock)
            val bans = BanRepository(db)
            val prompts = PromptRepository(db)
            val audit = AuditRepository(db)
            val channelData = ChannelDataRepository(db)

            val player = PlayerId(UUID.randomUUID())
            val account = accounts.ensure(player, "Roxandi")
            assertEquals(0L, account.epoch)
            assertEquals("Roxandi", accounts.findByName("roxandi")?.name)
            accounts.ensure(player, "Renamed")
            assertEquals("Renamed", accounts.get(player)?.name)

            assertTrue(links.link(player, ChannelId.DISCORD, "42", "Roxandi", 1) is LinkOutcome.Created)
            assertEquals(LinkOutcome.AlreadyLinked, links.link(player, ChannelId.DISCORD, "42", "Roxandi", 1))
            val other = PlayerId(UUID.randomUUID())
            accounts.ensure(other, "Other")
            assertEquals(LinkOutcome.ChannelOccupied, links.link(other, ChannelId.DISCORD, "42", "Other", 1))
            assertTrue(links.exists(player, ChannelId.DISCORD))
            assertFalse(accounts.isFrozen(player))
            val approvals = ApprovalRepository(db)
            val approval = PendingApproval(
                ChallengeId.random(),
                player,
                "discord:1",
                "PENDING",
                clock.instant(),
                clock.instant().plusSeconds(60),
            )
            approvals.create(approval)
            assertEquals(1, approvals.pending(clock.instant()).size)
            approvals.resolve(approval.challengeId, "APPROVED", "discord:2", clock.instant())
            assertTrue(approvals.pending(clock.instant()).isEmpty())
            accounts.setFrozen(player, true, "stolen", "admin")
            assertTrue(accounts.isFrozen(player))
            accounts.setFrozen(player, false, null, "admin")
            assertFalse(accounts.isFrozen(player))

            val network = "203.0.113.0/24"
            val session = sessions.grant(player, 0, network, "vanilla", false, Duration.ofDays(7).toMillis(), 10, "DE")
            assertNotNull(session)
            assertEquals("DE", session?.country)
            assertEquals(session, sessions.findValid(player, network, clock.instant()).let { it })

            assertEquals(1L, accounts.bumpEpoch(player))
            assertNull(sessions.findValid(player, network, clock.instant()))
            assertNull(sessions.grant(player, 0, network, null, false, 1000, 10))
            assertNotNull(sessions.grant(player, 1, network, null, true, 1000, 10))

            repeat(3) { sessions.grant(player, 1, network, null, false, 1000, 2) }
            assertEquals(2, sessions.listActive(player, clock.instant()).size)

            sessions.revokeAll(player)
            assertEquals(2L, accounts.get(player)?.epoch)
            assertNull(sessions.findValid(player, network, clock.instant()))

            val ban = BanRecord(UUID.randomUUID(), "203.0.113.0/24", "test", "admin:Roxandi", clock.instant(), null)
            bans.add(ban)
            bans.add(ban.copy(id = UUID.randomUUID(), network = "198.51.100.0/24", expiresAt = clock.instant().minusSeconds(1)))
            assertEquals(listOf("203.0.113.0/24"), bans.active(clock.instant()).map { it.network })
            assertTrue(bans.remove("203.0.113.0/24"))
            assertTrue(bans.active(clock.instant()).isEmpty())

            val challenge = ChallengeId.random()
            val first = PromptRecord(challenge, ChannelId.DISCORD, "42", "1:2", clock.instant().plusSeconds(60), "a")
            val next = first.copy(id = UUID.randomUUID(), messageRef = "1:3")
            prompts.record(first)
            prompts.record(next)
            assertEquals(setOf(first, next), prompts.pending("a", clock.instant()).toSet())
            assertTrue(prompts.pending("b", clock.instant()).isEmpty())
            assertTrue(prompts.settle(first.id, dev.roxandi.sentinel.api.PromptOutcome.DENIED))
            assertFalse(prompts.settle(first.id, dev.roxandi.sentinel.api.PromptOutcome.CANCELLED))
            assertEquals(first.id, prompts.pending("b", clock.instant()).single().id)
            prompts.close(first.id)
            assertEquals(next, prompts.pending("b", next.expiresAt).single())

            val channelAccount = ChannelAccount(ChannelId.TOTP, player.value.toString())
            channelData.put(channelAccount, "secret", "s3cret")
            assertEquals("s3cret", channelData.get(channelAccount, "secret"))
            assertTrue(channelData.markUsedOnce(channelAccount, "step", "1"))
            assertFalse(channelData.markUsedOnce(channelAccount, "step", "1"))
            assertTrue(channelData.markUsedOnce(channelAccount, "step", "2"))

            audit.append(NewAuditEntry(clock.instant(), player, "system", "login.approved", "{}"))
            assertEquals(1, audit.recent(player, 10).size)
            assertEquals(1, audit.prune(clock.instant()))
        }
    }

    @Test
    fun `sqlite identity flow`() = flow(StorageType.SQLITE)

    @Test
    fun `h2 identity flow`() = flow(StorageType.H2)

    @ParameterizedTest
    @EnumSource(names = ["POSTGRESQL", "MARIADB"])
    fun `server identity flow`(type: StorageType) = flow(type)

    @ParameterizedTest
    @EnumSource(names = ["POSTGRESQL", "MARIADB"])
    fun `concurrent migrations on a server apply once`(type: StorageType) = runBlocking {
        fresh(type)
        val nodes = List(3) { database(type) }
        try {
            nodes.map { async(kotlinx.coroutines.Dispatchers.IO) { Migrator(it).migrateSuspend() } }.awaitAll()
            Migrator(nodes.first()).migrateSuspend()
            assertEquals(8L, nodes.first().tx { SchemaVersion.selectAll().count() })
        } finally {
            nodes.forEach { it.close() }
        }
    }

    @ParameterizedTest
    @EnumSource(names = ["H2", "POSTGRESQL", "MARIADB"])
    fun `a copy from sqlite preserves sessions links and audit`(type: StorageType) = runBlocking {
        fresh(type)
        val player = PlayerId(UUID.randomUUID())
        database(StorageType.SQLITE).use { source ->
            Migrator(source).migrateSuspend()
            AccountRepository(source, clock).ensure(player, "Roxandi")
            LinkRepository(source, clock).link(player, ChannelId.DISCORD, "42", "roxandi", 1)
            SessionRepository(source, clock).grant(player, 0, "203.0.113.0/24", null, false, 60_000, 10, "DE")
            AuditRepository(source).append(NewAuditEntry(clock.instant(), player, "system", "login.approved", "{}"))
            database(type).use { target ->
                val copied = DatabaseCopy.copy(source, target)
                assertEquals(1L, copied["sentinel_accounts"])
                assertEquals(1L, copied["sentinel_links"])
                assertEquals(1L, copied["sentinel_sessions"])
                assertEquals("42", LinkRepository(target, clock).forPlayer(player).single().externalId)
                assertEquals("DE", SessionRepository(target, clock).listActive(player, clock.instant()).single().country)
                assertEquals(1, AuditRepository(target).recent(player, 10).size)
                assertTrue(runCatching { DatabaseCopy.copy(source, target) }.isFailure)
            }
        }
    }

    @Test
    fun `cluster leases and events fan out once per node`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            val cluster = ClusterStoreRepository(db)
            val now = clock.instant()
            assertTrue(cluster.acquire("leader", "node-a", java.time.Duration.ofSeconds(30), now))
            assertFalse(cluster.acquire("leader", "node-b", java.time.Duration.ofSeconds(30), now))
            assertEquals("node-a", cluster.owner("leader", now))
            assertFalse(cluster.renew("leader", "node-b", java.time.Duration.ofSeconds(30), now))

            val later = now.plusSeconds(31)
            assertTrue(cluster.acquire("leader", "node-b", java.time.Duration.ofSeconds(30), later))
            assertFalse(cluster.renew("leader", "node-a", java.time.Duration.ofSeconds(30), later))

            cluster.enqueue("sessions.revoked", "player-1", "node-a", now)
            assertEquals(1, cluster.poll("node-a", 10, now).size)
            assertEquals(0, cluster.poll("node-a", 10, now).size)
            assertEquals(1, cluster.poll("node-b", 10, now).size)

            assertEquals(1, cluster.purge(now.plusSeconds(60)))
            assertEquals(0, cluster.poll("node-b", 10, now).size)
        }
    }

    @Test
    fun `migrations apply once and are idempotent`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            Migrator(db).migrateSuspend()
            assertEquals(8L, db.tx { SchemaVersion.selectAll().count() })
        }
    }

    @Test
    fun `migration 7 adds the last address to existing sessions`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            val existing = PlayerId(UUID.randomUUID())
            AccountRepository(db, clock).ensure(existing, "Existing")
            LinkRepository(db, clock).link(existing, ChannelId.DISCORD, "42", "existing", 1)
            val old = SessionRepository(db, clock).grant(existing, 0, "203.0.113.0/24", null, false, 60_000, 10, "DE")!!
            // Roll back to a version 6 database: no last_address column yet.
            db.tx {
                exec("ALTER TABLE sentinel_sessions DROP COLUMN last_address")
                SchemaVersion.deleteWhere { version greaterEq 7 }
            }
            Migrator(db).migrateSuspend()

            val accounts = AccountRepository(db, clock)
            val sessions = SessionRepository(db, clock)
            assertEquals(old, sessions.listActive(existing, clock.instant()).single())
            assertEquals("42", LinkRepository(db, clock).forPlayer(existing).single().externalId)
            val player = PlayerId(UUID.randomUUID())
            accounts.ensure(player, "Roxandi")
            val network = "203.0.113.0/24"
            val granted = sessions.grant(player, 0, network, null, false, 60_000, 10, address = "203.0.113.7")
            assertEquals("203.0.113.7", granted?.lastAddress)
            assertEquals("203.0.113.7", sessions.findValid(player, network, clock.instant())?.lastAddress)

            sessions.touch(granted!!.id, clock.instant(), "203.0.113.8")
            assertEquals("203.0.113.8", sessions.findValid(player, network, clock.instant())?.lastAddress)
            sessions.touch(granted.id, clock.instant())
            assertEquals("203.0.113.8", sessions.findValid(player, network, clock.instant())?.lastAddress)
        }
    }

    @Test
    fun `migration 8 recovers only pending legacy refs after expiry`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            val expires = clock.instant().plusSeconds(60)
            db.tx {
                SchemaVersion.deleteWhere { version eq 8 }
                exec("DROP TABLE sentinel_prompt_deliveries")
                for (done in listOf(false, true)) {
                    Prompts.insert {
                        it[challengeId] = UUID.randomUUID()
                        it[channel] = ChannelId.DISCORD.value
                        it[externalId] = "42"
                        it[messageRef] = if (done) "closed" else "open"
                        it[expiresAt] = expires.toEpochMilli()
                        it[closed] = done
                    }
                }
            }
            Migrator(db).migrateSuspend()
            val journal = PromptRepository(db)
            assertTrue(journal.pending("a", clock.instant()).isEmpty())
            assertEquals("open", journal.pending("a", expires).single().messageRef)
        }
    }

    @Test
    fun `a newer schema refuses to start`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            db.tx {
                SchemaVersion.insert {
                    it[version] = 99
                    it[description] = "from the future"
                    it[appliedAt] = 0
                }
            }
        }
        database(StorageType.SQLITE).use { db ->
            val error = kotlin.runCatching { Migrator(db).migrateSuspend() }.exceptionOrNull()
            assertNotNull(error)
            assertTrue(error!!.message!!.contains("version 99"))
        }
    }

    @Test
    fun `deleting an account cascades to links and sessions`() = runBlocking {
        database(StorageType.SQLITE).use { db ->
            Migrator(db).migrateSuspend()
            val accounts = AccountRepository(db, clock)
            val links = LinkRepository(db, clock)
            val sessions = SessionRepository(db, clock)
            val player = PlayerId(UUID.randomUUID())
            accounts.ensure(player, "Gone")
            links.link(player, ChannelId.DISCORD, "7", "Gone", 1)
            sessions.grant(player, 0, "203.0.113.0/24", null, false, 60_000, 10)

            db.tx { dev.roxandi.sentinel.storage.Accounts.deleteWhere { dev.roxandi.sentinel.storage.Accounts.player eq player.value } }

            assertFalse(links.exists(player, ChannelId.DISCORD))
            assertTrue(sessions.listActive(player, clock.instant()).isEmpty())
        }
    }

    @Test
    fun `late failure rolls back multiple pages and the same target can be retried`() = runBlocking {
        val player = PlayerId(UUID.randomUUID())
        database(StorageType.SQLITE).use { source ->
            Migrator(source).migrateSuspend()
            AccountRepository(source, clock).ensure(player, "Roxandi")
            source.tx {
                repeat(501) { index ->
                    Audit.insert {
                        it[id] = UUID.randomUUID()
                        it[at] = index.toLong()
                        it[actor] = "test"
                        it[action] = "login"
                    }
                }
                PendingApprovals.insert {
                    it[challengeId] = UUID.randomUUID()
                    it[PendingApprovals.player] = player.value
                    it[requestedBy] = "test"
                    it[status] = "pending"
                    it[createdAt] = 1L
                    it[expiresAt] = 2L
                }
            }
            database(StorageType.H2).use { target ->
                Migrator(target).migrateSuspend()
                target.tx { exec("ALTER TABLE sentinel_pending_approvals ADD CONSTRAINT late_failure CHECK (created_at < 0)") }
                val failure = runCatching { DatabaseCopy.copy(source, target) }.exceptionOrNull()
                assertTrue(failure is java.sql.SQLException, failure.toString())
                target.tx {
                    (SCHEMA_TABLES.toList() + PendingApprovals).forEach { assertEquals(0L, it.selectAll().count()) }
                    exec("ALTER TABLE sentinel_pending_approvals DROP CONSTRAINT late_failure")
                }
                val copied = DatabaseCopy.copy(source, target)
                assertEquals(501L, copied["sentinel_audit"])
                assertEquals(1L, target.tx { PendingApprovals.selectAll().count() })
            }
        }
    }

    @Test
    fun `offline tool requires explicit storage and check creates no schema`() {
        val target = Files.createDirectory(dir.resolve("target"))
        val args = arrayOf("--check", dir.toString(), target.toString())
        database(StorageType.SQLITE).use { Migrator(it).migrate() }
        Files.writeString(dir.resolve("config.yml"), "storage: {type: sqlite, file: test-sqlite.db}")
        Files.writeString(target.resolve("config.yml"), "storage: {type: h2}")
        assertEquals("storage.file", runCatching { DatabaseCopy.main(args) }.exceptionOrNull()?.message)
        Files.writeString(target.resolve("config.yml"), "storage: {type: h2, file: target.db}")
        DatabaseCopy.main(args)
        val config = StorageConfig(type = StorageType.H2, file = "target.db")
        SentinelDatabase.open(config, target).use { db -> runBlocking { db.tx { assertFalse(SchemaVersion.exists()) } } }
        args[0] = "--offline-copy"
        DatabaseCopy.main(args)
        SentinelDatabase.open(config, target).use { db -> runBlocking { Migrator(db).requireCurrent() } }
    }

    @Test
    fun `preflight refuses an audit-only target before schema creation`() = runBlocking {
        database(StorageType.SQLITE).use { source ->
            Migrator(source).migrateSuspend()
            database(StorageType.H2).use { target ->
                target.tx { SchemaUtils.create(Audit) }
                AuditRepository(target).append(NewAuditEntry(clock.instant(), null, "test", "existing", "{}"))
                val failure = runCatching { DatabaseCopy.copy(source, target) }.exceptionOrNull()
                assertEquals(Audit.tableName, failure?.message)
                target.tx {
                    assertEquals("existing", Audit.selectAll().single()[Audit.action])
                    assertFalse(SchemaVersion.exists())
                }
            }
        }
    }

    companion object {
        // One container per server type for the whole class, started on first use.
        private val postgres = lazy { PostgreSQLContainer("postgres:18-alpine").apply { start() } }
        private val mariadb = lazy { MariaDBContainer("mariadb:11.8").apply { start() } }

        private fun server(type: StorageType): JdbcDatabaseContainer<*>? = when (type) {
            StorageType.POSTGRESQL -> postgres
            StorageType.MARIADB -> mariadb
            else -> null
        }?.let {
            // Skip, not fail, on a machine without Docker.
            assumeTrue(DockerClientFactory.instance().isDockerAvailable, "Docker is not available")
            it.value
        }

        @JvmStatic
        @AfterAll
        fun stopContainers() {
            listOf(postgres, mariadb).filter { it.isInitialized() }.forEach { it.value.stop() }
        }
    }
}
