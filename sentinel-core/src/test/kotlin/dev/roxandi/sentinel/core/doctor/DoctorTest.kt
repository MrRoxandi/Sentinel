// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DoctorTest {

    @Test
    fun `a healthy setup has no warnings`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), mapOf("telegram" to ChannelStatus.READY), null)
        assertEquals(listOf("database-ok", "channel-ok"), findings.map { it.key })
    }

    @Test
    fun `missing token, dead channel and database are errors`() {
        val messengers = MessengersConfig(discord = DiscordSettings(enabled = true, token = ""))
        val findings = Doctor.common(SentinelConfig(), messengers, mapOf("vk" to ChannelStatus.DOWN), "timeout")
        assertEquals(
            listOf("database-failed", "token-missing", "channel-down"),
            findings.filter { it.severity == Severity.ERROR }.map { it.key },
        )
    }

    @Test
    fun `no channel is observation mode`() {
        val findings = Doctor.common(SentinelConfig(), MessengersConfig(), emptyMap(), null)
        assertEquals(Severity.WARN, findings.single { it.key == "observation" }.severity)
    }
}
