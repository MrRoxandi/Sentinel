// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DoctorTest {

    @Test
    fun `a healthy setup has no warnings`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), mapOf("telegram" to ChannelStatus.READY), null, DeploymentMode.READY)
        assertEquals(listOf("database-ok", "mode-ready", "channel-ok"), findings.map { it.key })
    }

    @Test
    fun `missing token, dead channel and database are errors`() {
        val messengers = MessengersConfig(discord = DiscordSettings(enabled = true, token = ""))
        val findings = Doctor.common(SentinelConfig(), messengers, mapOf("vk" to ChannelStatus.DOWN), "timeout", DeploymentMode.LOST)
        assertEquals(
            listOf("database-failed", "token-missing", "mode-unavailable", "channel-down"),
            findings.filter { it.severity == Severity.ERROR }.map { it.key },
        )
    }

    @Test
    fun `a slow channel is starting rather than failed`() {
        val findings = Doctor.common(
            SentinelConfig(), MessengersConfig(), mapOf("discord" to ChannelStatus.CONNECTING), null, DeploymentMode.STARTING,
        )
        assertEquals(listOf("database-ok", "mode-starting", "channel-starting"), findings.map { it.key })
        assertEquals(emptyList<Finding>(), findings.filter { it.severity == Severity.ERROR })
    }

    @Test
    fun `an empty registry is observation only on a fresh setup`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), emptyMap(), null, DeploymentMode.OBSERVATION)
        assertEquals(Severity.WARN, findings.single { it.key == "observation" }.severity)
        val outage = Doctor.common(SentinelConfig(), MessengersConfig(), emptyMap(), null, DeploymentMode.UNAVAILABLE)
        assertEquals(listOf("database-ok", "mode-unavailable"), outage.map { it.key })
    }
}
