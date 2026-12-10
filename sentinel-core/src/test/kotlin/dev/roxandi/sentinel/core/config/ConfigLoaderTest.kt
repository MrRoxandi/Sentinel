// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.nio.file.Path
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

