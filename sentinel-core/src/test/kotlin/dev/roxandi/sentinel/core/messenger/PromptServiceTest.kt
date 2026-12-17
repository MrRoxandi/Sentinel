// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.messenger

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.LinkOutcome
import dev.roxandi.sentinel.core.port.LinkRecord
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.PromptRecord
import dev.roxandi.sentinel.core.port.PromptsPort
import java.io.IOException
import java.net.InetAddress
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PromptServiceTest {

    private val player = PlayerId(UUID.randomUUID())
    private val now = Instant.parse("2026-12-07T00:00:00Z")
    private val registry = ChannelRegistry()
    private val links = FakeLinks()
    private val service = PromptService(registry, links, NoJournal, { SentinelConfig() })

    private val challenge = Challenge(
        id = ChallengeId.random(),
        connection = ConnectionInfo(UUID.randomUUID(), player, "Roxandi", InetAddress.getByName("203.0.113.7")),
        accountEpoch = 1,
        createdAt = now,
        expiresAt = now.plusSeconds(90),
    )

    @Test
    fun `delivery timeout is counted separately from a normal failure`() = runTest {
        val metrics = dev.roxandi.sentinel.core.metrics.Metrics()
        val sender = PromptService(registry, links, NoJournal, { SentinelConfig() }, metrics = metrics)
        registry.register(FakeChannel(ChannelId.TELEGRAM, slow = true))
        registry.register(FakeChannel(ChannelId.DISCORD, failures = 5))
        links.add(ChannelId.TELEGRAM)
        links.add(ChannelId.DISCORD)
        assertFalse(sender.send(challenge).reachable)
        assertEquals(1L, metrics.count("sentinel_timeouts_delivery_total"))
    }

    @Test
    fun `a failing call is retried until it goes through`() = runTest {
        val flaky = FakeChannel(ChannelId.TELEGRAM, failures = 2)
        registry.register(flaky)
        links.add(ChannelId.TELEGRAM)

        val report = service.send(challenge)

        assertTrue(report.reachable)
        assertEquals(emptyList<ChannelId>(), report.failed)
        assertEquals(3, flaky.calls)
    }

    @Test
    fun `a dead channel is reported while another one carries the card`() = runTest {
        registry.register(FakeChannel(ChannelId.TELEGRAM, failures = Int.MAX_VALUE))
        registry.register(FakeChannel(ChannelId.DISCORD))
        links.add(ChannelId.TELEGRAM)
        links.add(ChannelId.DISCORD)

        val report = service.send(challenge)

        assertTrue(report.reachable)
        assertEquals(listOf(ChannelId.TELEGRAM), report.failed)
    }

    @Test
    fun `nothing delivered is unreachable`() = runTest {
        registry.register(FakeChannel(ChannelId.TELEGRAM, failures = Int.MAX_VALUE))
        links.add(ChannelId.TELEGRAM)

        val report = service.send(challenge)

        assertFalse(report.reachable)
        assertEquals(listOf(ChannelId.TELEGRAM), report.failed)
    }

    private class FakeChannel(override val id: ChannelId, private val failures: Int = 0, val slow: Boolean = false) : AuthChannel {
        var calls = 0
        override val capabilities = setOf(Capability.PUSH_APPROVAL)
        override val linking = LinkingFlow.CodeFromGame("link")
        override suspend fun start(ctx: ChannelContext) = Unit
        override suspend fun stop() = Unit
        override fun status() = ChannelStatus.READY

        override suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef {
            calls++
            if (slow) kotlinx.coroutines.delay(60_000)
            if (calls <= failures) throw IOException("blocked")
            return DeliveryRef("msg-$calls")
        }
    }

    private inner class FakeLinks : LinksPort {
        private val rows = mutableListOf<LinkRecord>()

        fun add(channel: ChannelId) {
            rows += LinkRecord(UUID.randomUUID(), player, channel, "ext-${channel.value}", "name", true, now)
        }

        override suspend fun forPlayer(player: PlayerId) = rows.filter { it.player == player }
        override suspend fun findByExternal(channel: ChannelId, externalId: String) =
            rows.filter { it.channel == channel && it.externalId == externalId }

        override suspend fun exists(player: PlayerId, channel: ChannelId) = rows.any { it.channel == channel }
        override suspend fun link(
            player: PlayerId,
            channel: ChannelId,
            externalId: String,
            displayName: String,
            maxPlayersPerAccount: Int,
        ): LinkOutcome = LinkOutcome.Busy

        override suspend fun unlink(player: PlayerId, channel: ChannelId) = false
        override suspend fun setNotify(player: PlayerId, channel: ChannelId, notify: Boolean) = false
    }

    private object NoJournal : PromptsPort {
        override suspend fun record(prompt: PromptRecord) = Unit
        override suspend fun pending(now: Instant) = emptyList<PromptRecord>()
        override suspend fun close(challengeId: ChallengeId, closedAt: Instant) = 0
    }
}
