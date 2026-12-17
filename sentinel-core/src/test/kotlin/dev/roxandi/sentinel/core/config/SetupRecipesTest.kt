// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.doctor.Doctor
import dev.roxandi.sentinel.core.doctor.Severity
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SetupRecipesTest {
    @ParameterizedTest
    @ValueSource(strings = ["paper", "velocity", "velocity-waiting", "postgresql"])
    fun `installed recipes enforce the documented policy`(recipe: String, @TempDir dir: Path) {
        fun copy(folder: String, file: String) {
            requireNotNull(javaClass.getResourceAsStream("/examples/2.2/$folder/$file")).use {
                Files.copy(it, dir.resolve(file))
            }
        }
        copy(recipe, "config.yml")
        copy("common", "messengers.yml")
        copy("common", "roles.yml")
        val env = mapOf("SENTINEL_DB_PASSWORD" to "db-fixture", "SENTINEL_TELEGRAM_TOKEN" to "bot-fixture")
        val loader = ConfigLoader(dir, env::get)
        loader.installDefaults()
        val result = loader.load()
        assertTrue(result.ok, result.problems.toString())
        val config = requireNotNull(result.config)
        val paper = recipe == "paper"
        val postgres = recipe == "postgresql"
        assertEquals(if (postgres) StorageType.POSTGRESQL else StorageType.SQLITE, config.storage.type)
        if (postgres) {
            assertEquals("db-fixture", config.storage.password)
            assertTrue(ConfigLoader(dir, { null }).load().problems.any { it.path == "storage.password" })
        } else {
            assertEquals("sentinel.db", config.storage.file)
        }
        assertEquals(if (postgres) 24 else 32, config.sessions.ipv4Prefix)
        assertEquals(if (recipe == "velocity-waiting") "waiting" else null, config.authentication.waitingServer)
        assertEquals(!paper, config.authentication.staffOnly)
        assertEquals(setOf("sentinel.require"), config.authentication.requiredFor.permissions)
        assertEquals(if (paper) emptySet() else setOf("staff"), config.authentication.requiredFor.groups)
        assertEquals(ChannelsConfig(order = listOf(ChannelId.TELEGRAM)), config.channels)

        val bots = MessengersConfigLoader(dir, env::get).load()
        assertEquals(MessengersConfig(telegram = TelegramSettings(true, "bot-fixture", "ReplaceWithYourBot")), bots)
        val roles = RolesConfigLoader(dir).load()
        assertTrue(roles.ok, roles.problems.toString())
        assertEquals(RolesConfig(), roles.config)
        val findings = Doctor.common(config, bots, mapOf("telegram" to ChannelStatus.READY), null, DeploymentMode.READY)
        assertTrue(findings.all { it.severity == Severity.OK }, findings.toString())
    }
}
