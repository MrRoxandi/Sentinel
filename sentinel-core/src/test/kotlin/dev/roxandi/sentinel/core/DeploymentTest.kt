// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.config.AuthenticationConfig
import dev.roxandi.sentinel.core.config.ConfigLoader
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.MessengersConfigLoader
import dev.roxandi.sentinel.core.config.SentinelConfig
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class DeploymentTest {
    @TempDir lateinit var directory: Path
    private val configured = MessengersConfig(discord = DiscordSettings(enabled = true, token = "invalid"))

    @Test
    fun `fresh defaults allow setup until a configured boot even if storage then fails`() {
        repeat(2) {
            val fresh = Deployment(directory)
            fresh.boot {
                val loader = ConfigLoader(directory)
                loader.installDefaults()
                fresh.configured(checkNotNull(loader.load().config), MessengersConfigLoader(directory) { null }.load())
                fresh.storageReady()
            }
            assertFalse(fresh.blocked)
            assertEquals(DeploymentMode.OBSERVATION, fresh.mode(true, emptyList()))
        }
        val failed = Deployment(directory)
        failed.boot {
            failed.configured(SentinelConfig(), configured)
            error("database down")
        }
        assertTrue(failed.blocked)
        assertEquals(DeploymentMode.STORAGE_FAILED, failed.mode(true, emptyList()))
        val restart = Deployment(directory)
        restart.boot { restart.configured(SentinelConfig(), MessengersConfig()) }
        assertEquals(DeploymentMode.UNAVAILABLE, restart.mode(true, emptyList()))
    }

    @Test
    fun `existing installs enforce throughout startup loss and recovery`() {
        Files.createFile(directory.resolve("config.yml"))
        val deployment = Deployment(directory)
        deployment.boot { deployment.configured(SentinelConfig(), configured) }
        assertEquals(DeploymentMode.CONFIGURED, deployment.mode(true, emptyList()))
        deployment.channelsRegistered()
        assertEquals(DeploymentMode.STARTING, deployment.mode(true, listOf(ChannelStatus.CONNECTING)))
        assertEquals(DeploymentMode.UNAVAILABLE, deployment.mode(true, listOf(ChannelStatus.DOWN)))
        assertEquals(DeploymentMode.READY, deployment.mode(true, listOf(ChannelStatus.READY)))
        assertEquals(DeploymentMode.LOST, deployment.mode(true, emptyList()))
        assertEquals(DeploymentMode.READY, deployment.mode(true, listOf(ChannelStatus.READY)))
        val upgrade = Deployment(directory)
        upgrade.boot { upgrade.configured(SentinelConfig(), MessengersConfig()) }
        assertEquals(DeploymentMode.UNAVAILABLE, upgrade.mode(true, emptyList()))
    }

    @Test
    fun `startup denies until success unless maintenance was explicitly validated`() {
        val invalid = Deployment(directory)
        assertTrue(invalid.blocked)
        invalid.boot { error("bad yaml") }
        assertTrue(invalid.blocked)
        assertEquals(DeploymentMode.CONFIGURATION_FAILED, invalid.mode(true, emptyList()))
        val maintenance = Deployment(directory)
        maintenance.boot {
            maintenance.configured(SentinelConfig(authentication = AuthenticationConfig(enabled = false)), configured)
            error("database down")
        }
        assertFalse(maintenance.blocked)
        assertEquals(DeploymentMode.MAINTENANCE, maintenance.mode(false, emptyList()))
    }
}
