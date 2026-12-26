// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.metrics.Metrics
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DoctorTest {

    @Test
    fun `a healthy setup has no warnings`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), mapOf("telegram" to ChannelStatus.READY), true, DeploymentMode.READY)
        assertEquals(listOf("database-ok", "mode-ready", "channel-ok", "auth-enabled"), findings.map { it.key })
    }

    @Test
    fun `missing token, dead channel and database are errors`() {
        val messengers = MessengersConfig(discord = DiscordSettings(enabled = true, token = ""))
        val findings = Doctor.common(SentinelConfig(), messengers, mapOf("vk" to ChannelStatus.DOWN), false, DeploymentMode.LOST)
        assertEquals(
            listOf("database-failed", "token-missing", "mode-unavailable", "channel-down"),
            findings.filter { it.severity == Severity.ERROR }.map { it.key },
        )
    }

    @Test
    fun `a slow channel is starting rather than failed`() {
        val findings = Doctor.common(
            SentinelConfig(), MessengersConfig(), mapOf("discord" to ChannelStatus.CONNECTING), true, DeploymentMode.STARTING,
        )
        assertEquals(listOf("database-ok", "mode-starting", "channel-starting", "auth-enabled"), findings.map { it.key })
        assertEquals(emptyList<Finding>(), findings.filter { it.severity == Severity.ERROR })
    }

    @Test
    fun `an empty registry is observation only on a fresh setup`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), emptyMap(), true, DeploymentMode.OBSERVATION)
        assertEquals(Severity.WARN, findings.single { it.key == "observation" }.severity)
        val outage = Doctor.common(SentinelConfig(), MessengersConfig(), emptyMap(), true, DeploymentMode.UNAVAILABLE)
        assertEquals(listOf("database-ok", "mode-unavailable", "auth-enabled"), outage.map { it.key })
    }

    @Test
    fun `doctor does not echo secrets and support output contains only codes and counts`() {
        val messengers = MessengersConfig(discord = DiscordSettings(enabled = true, token = "secret-token"))
        val metrics = Metrics()
        metrics.inc("sentinel_timeouts_approval_total")
        metrics.inc("sentinel_decisions_expired_total")
        val findings = Doctor.common(SentinelConfig(), messengers, mapOf("203.0.113.42" to ChannelStatus.DOWN), false, DeploymentMode.LOST) +
            Doctor.runtime(metrics, listOf("storage"), metricsEnabled = true, listening = false)
        val lines = mutableListOf<String>()
        Doctor.report(findings, false) { _, fields -> lines.add(fields.toString()) }
        assertTrue(lines.none { "secret-token" in it || "203.0.113" in it })
        lines.clear()
        Doctor.report(findings + Finding(Severity.ERROR, "extra", mapOf("recovery" to "123456")), true) { _, fields ->
            lines.add(fields.getValue("line"))
        }
        assertTrue("SEN_DATABASE_FAILED ERROR" in lines)
        assertTrue("SEN_CHANNEL_MISSING ERROR" in lines)
        assertTrue("SEN_METRICS_DOWN ERROR" in lines)
        assertTrue("SEN_RESTART_REQUIRED WARN" in lines)
        assertTrue("SEN_EXTRA ERROR" in lines)
        assertTrue(lines.any { "approval=1" in it })
        assertTrue(lines.any { "expired=1" in it })
    }
}
