// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import java.time.Duration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ConfigLoaderTest {

    @TempDir
    lateinit var dir: Path

    @Test
    fun `reload retains startup settings across repeated reloads while live policy changes`() {
        val loader = ConfigLoader(dir)
        loader.installDefaults()
        val active = AtomicReference(SentinelConfig())
        write("""
            debug: true
            storage: {file: other.db}
            authentication: {waiting-server: another, challenge-timeout: 50s}
            security:
              rate-limits:
                per-player: {requests: 8}
                prompt-cooldown: 4s
            metrics: {enabled: true}
        """)
        java.nio.file.Files.writeString(dir.resolve("messengers.yml"), "discord: {token: private}")
        java.nio.file.Files.writeString(dir.resolve("lang/en.yml"), "prefix: custom")
        val first = loader.reload(active)
        assertEquals(listOf("debug", "authentication", "security"), first.applied)
        assertEquals(setOf("storage", "authentication.waiting-server", "security.rate-limits.per-player",
            "metrics", "messengers.yml", "lang/"), first.pending.toSet())
        assertEquals("sentinel.db", active.get().storage.file)
        assertEquals(null, active.get().authentication.waitingServer)
        assertEquals(Duration.ofSeconds(50), active.get().authentication.challengeTimeout)
        assertEquals(Duration.ofSeconds(4), active.get().security.rateLimits.promptCooldown)
        assertEquals(3, active.get().security.rateLimits.perPlayer.requests)
        val repeated = loader.reload(active)
        assertTrue(repeated.applied.isEmpty())
        assertEquals(first.pending, repeated.pending)
        write("debug: false")
        val roles = AtomicReference(RolesConfig())
        java.nio.file.Files.writeString(dir.resolve("roles.yml"), "groups: [")
        assertTrue(loader.reload(active, roles).problems.isNotEmpty())
        assertTrue(active.get().debug)
        assertEquals(first.pending, loader.pending)
        java.nio.file.Files.writeString(dir.resolve("roles.yml"), "sync-interval: 2h")
        assertEquals(listOf("debug", "authentication", "security", "roles.yml"), loader.reload(active, roles).applied)
        assertEquals(SentinelConfig(), active.get())
        assertEquals(Duration.ofHours(2), roles.get().syncInterval)
        assertEquals(listOf("messengers.yml", "lang/"), loader.pending)
    }

    @Test
    fun `legacy bStats settings leave Prometheus intact and require no restart`() {
        val loader = ConfigLoader(dir)
        loader.installDefaults()
        write("metrics: {bstats: true, enabled: true, port: 9200}")
        val active = AtomicReference(loader.load().config!!)
        assertEquals(MetricsConfig(enabled = true, port = 9200), active.get().metrics)

        write("metrics: {bstats: false, enabled: true, port: 9200}")
        val report = loader.reload(active)
        assertTrue(report.problems.isEmpty(), report.problems.toString())
        assertTrue(report.pending.isEmpty(), report.pending.toString())
    }

    @Test
    fun `channel order cannot contradict the active disabled list`() {
        val disabled = setOf(dev.roxandi.sentinel.api.ChannelId.DISCORD)
        val original = SentinelConfig(channels = ChannelsConfig(disabled = disabled))
        val next = SentinelConfig(channels = ChannelsConfig(order = original.channels.order - disabled))
        val pending = mutableListOf<String>()
        val active = original.liveChanges(next, pending)
        assertEquals(original, active)
        assertTrue(active.validate().isEmpty())
        assertEquals(listOf("channels.disabled", "channels.order"), pending)
    }

    @Test
    fun `bundled defaults load and validate`() {
        val result = ConfigLoader(dir).load()
        assertTrue(result.ok, result.problems.toString())
        val config = result.config!!
        assertEquals(StorageType.SQLITE, config.storage.type)
        assertEquals(Duration.ofSeconds(90), config.authentication.challengeTimeout)
        assertEquals(Duration.ofDays(7), config.sessions.duration)
        assertEquals(Duration.ofSeconds(5), config.storage.pool.connectionTimeout)
        assertTrue(Files.exists(dir.resolve("config.yml")))
        assertTrue(Files.exists(dir.resolve("lang/ru.yml")))
        assertTrue(Files.exists(dir.resolve("config.reference.yml")))
        assertEquals("small-server", config.preset)
        assertTrue(config.authentication.staffOnly)
    }

    @Test
    fun `the reference file loads as a config and matches the plain defaults`() {
        ConfigLoader(dir).installDefaults()
        Files.copy(dir.resolve("config.reference.yml"), dir.resolve("config.yml"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        val result = ConfigLoader(dir).load()
        assertTrue(result.ok, result.problems.toString())
        assertEquals(SentinelConfig().copy(authentication = SentinelConfig().authentication.copy(waitingServer = "limbo")), result.config)
    }

    @Test
    fun `a preset changes defaults and the file still wins`() {
        write(
            """
            preset: strict
            sessions:
              duration: 2d
            """.trimIndent(),
        )
        val config = ConfigLoader(dir).load().config!!
        assertEquals(Duration.ofSeconds(60), config.authentication.challengeTimeout)
        assertEquals(Duration.ofDays(2), config.sessions.duration)
        assertFalse(config.sessions.sliding)
    }

    @Test
    fun `a config without a preset keeps the plain defaults`() {
        write("debug: false")
        assertEquals(SentinelConfig(), ConfigLoader(dir).load().config)
    }

    @Test
    fun `new address notices are on by default and can be turned off`() {
        assertTrue(SentinelConfig().sessions.notifyNewAddress)
        write(
            """
            sessions:
              notify-new-address: false
            """.trimIndent(),
        )
        assertFalse(ConfigLoader(dir).load().config!!.sessions.notifyNewAddress)
    }

    @Test
    fun `an unknown preset is reported`() {
        write("preset: huge")
        assertTrue(ConfigLoader(dir).load().problems.any { it.path == "preset" })
    }

    @Test
    fun `four-eyes groups are read from the file`() {
        write("""
            authentication:
              four-eyes:
                groups: [admin]
        """.trimIndent())
        assertEquals(setOf("admin"), ConfigLoader(dir).load().config!!.authentication.fourEyes.groups)
    }

    @Test
    fun `invalid duration is reported with its path`() {
        write("""
            authentication:
              challenge-timeout: soon
        """.trimIndent())
        val result = ConfigLoader(dir).load()
        assertFalse(result.ok)
        assertTrue(result.problems.any { it.path == "authentication.challenge-timeout" })
    }

    @Test
    fun `invalid policy and session values are reported`() {
        write("""
            authentication:
              failure-policy:
                storage: session-only
            sessions:
              duration: 30d
              trusted-duration: 7d
              ipv4-prefix: 4
        """.trimIndent())
        val problems = ConfigLoader(dir).load().problems.map { it.path }.toSet()
        assertTrue("authentication.failure-policy.storage" in problems)
        assertTrue("sessions.trusted-duration" in problems)
        assertTrue("sessions.ipv4-prefix" in problems)
    }

    @Test
    fun `environment variables are substituted in secrets only`() {
        write("""
            storage:
              password: ${'$'}{SENTINEL_DB_PASSWORD}
        """.trimIndent())
        val loaded = ConfigLoader(dir, env = { if (it == "SENTINEL_DB_PASSWORD") "s3cret" else null }).load()
        assertEquals("s3cret", loaded.config!!.storage.password)
    }

    @Test
    fun `a missing secret environment variable fails the load`() {
        write("""
            storage:
              type: postgresql
              password: ${'$'}{SENTINEL_DB_PASSWORD}
        """.trimIndent())
        val result = ConfigLoader(dir, env = { null }).load()
        assertFalse(result.ok)
        assertTrue(result.problems.any { it.path == "storage.password" })
    }

    @Test
    fun `environment syntax in a message is not substituted`() {
        write("""
            storage:
              password: plain
        """.trimIndent())
        val result = ConfigLoader(dir).load()
        assertNotNull(result.config)
        assertEquals("plain", result.config!!.storage.password)
    }

    @Test
    fun `access rules with unknown channels are rejected`() {
        write("""
            access:
              servers:
                rp-main:
                  require-link: "Carrier Pigeon"
        """.trimIndent())
        val problems = ConfigLoader(dir).load().problems
        assertTrue(problems.any { it.path.startsWith("access.servers.rp-main.require-link") })
    }

    @Test
    fun `duration parser accepts the documented forms`() {
        assertEquals(Duration.ofSeconds(90), Durations.parse("90s"))
        assertEquals(Duration.ofMinutes(5), Durations.parse("5m"))
        assertEquals(Duration.ofHours(6), Durations.parse("6h"))
        assertEquals(Duration.ofDays(7), Durations.parse("7d"))
        assertEquals(Duration.ofDays(30), Durations.parse("30d"))
        assertEquals(Duration.ofSeconds(15), Durations.parse("15"))
        assertEquals(Duration.parse("PT1H"), Durations.parse("PT1H"))
        assertEquals(null, Durations.parse("soon"))
    }

    private fun write(text: String) {
        Files.createDirectories(dir)
        Files.writeString(dir.resolve("config.yml"), text)
    }
}

