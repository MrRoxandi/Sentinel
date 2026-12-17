// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.messenger

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.channel.DeliveryResult
import dev.roxandi.sentinel.core.ResendResult
import dev.roxandi.sentinel.core.config.ClusterConfig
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
import java.time.Clock
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PromptServiceTest {

    private val player = PlayerId(UUID.randomUUID())
    private val now = Instant.parse("2026-12-07T00:00:00Z")
    private val registry = ChannelRegistry()
    private val links = FakeLinks()
    private val journal = Journal()
    private fun node(id: String) = PromptService(
        registry, links, journal, { SentinelConfig(cluster = ClusterConfig(enabled = true, nodeId = id)) },
        Clock.fixed(now, ZoneOffset.UTC),
    )
    private val service = node("a")

    private val challenge = Challenge(
        id = ChallengeId.random(),
        connection = ConnectionInfo(UUID.randomUUID(), player, "Roxandi", InetAddress.getByName("203.0.113.7")),
        accountEpoch = 1,
        createdAt = now,
        expiresAt = now.plusSeconds(90),
    )

    @Test
    fun `registration alone and failed startup cannot deliver even if adapter reports ready`() = runTest {
        val channel = FakeChannel(ChannelId.TELEGRAM)
        registry.register(channel, starting = true)
        links.add(channel.id)
        assertFalse(service.send(challenge).reachable)
        registry.started(channel.id, false)
        assertFalse(service.send(challenge).reachable)
        assertEquals(0, channel.calls)
        registry.started(channel.id, true)
        assertTrue(service.send(challenge).reachable)
    }

    @Test
    fun `delivery timeout is counted separately from a normal failure`() = runTest {
        val metrics = dev.roxandi.sentinel.core.metrics.Metrics()
        val sender = PromptService(registry, links, journal, { SentinelConfig() }, Clock.fixed(now, ZoneOffset.UTC), metrics)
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

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `timeout and ambiguous network errors are never retried`() = runTest {
        val stuck = object : FakeChannel(ChannelId.TELEGRAM) {
            override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult {
                calls++
                awaitCancellation()
            }
        }
        val lost = object : FakeChannel(ChannelId.DISCORD) {
            override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult {
                calls++
                throw IOException("reply lost")
            }
        }
        listOf(stuck, lost).forEach { registry.register(it); links.add(it.id) }
        assertFalse(service.send(challenge).reachable)
        assertEquals(1, stuck.calls)
        assertEquals(1, lost.calls)
        assertEquals(10_000L, testScheduler.currentTime)
    }

    @Test
    fun `resend refreshes in place and never duplicates an unconfirmed card`() = runTest {
        val edited = object : FakeChannel(ChannelId.TELEGRAM) {
            var edits = 0
            override suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt): Boolean {
                edits++
                return true
            }
        }
        val lost = object : FakeChannel(ChannelId.DISCORD) {
            override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult {
                calls++
                return DeliveryResult.Unknown
            }
        }
        listOf(edited, lost).forEach { registry.register(it); links.add(it.id) }
        service.send(challenge)
        val original = journal.rows.values.single()
        assertEquals(ResendResult.Sent, service.resend(challenge))
        assertEquals(1, edited.edits)
        assertEquals(1, edited.calls)
        assertEquals(1, lost.calls)
        assertEquals(original, journal.rows.values.single())
        service.close(challenge.id, PromptOutcome.APPROVED)
        assertTrue(journal.rows.isEmpty())
    }

    @Test
    fun `a fast card is journaled immediately and late delivery inherits the decision`() = runTest {
        val release = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val slow = object : FakeChannel(ChannelId.TELEGRAM) {
            override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult {
                entered.complete(Unit)
                release.await()
                return super.deliverCard(to, prompt)
            }
        }
        val fast = FakeChannel(ChannelId.DISCORD)
        listOf(fast, slow).forEach { registry.register(it); links.add(it.id) }
        val sending = async { service.send(challenge) }
        entered.await()
        assertEquals(fast.id, journal.rows.values.single().channel)
        service.close(challenge.id, PromptOutcome.APPROVED)
        assertEquals(PromptOutcome.APPROVED, fast.closed.single().second)
        release.complete(Unit)
        sending.await()
        assertEquals(PromptOutcome.APPROVED, slow.closed.single().second)
        assertTrue(journal.rows.isEmpty())
        assertEquals(ResendResult.NoChallenge, service.resend(challenge))
    }

    @Test
    fun `concurrent resends reserve cooldown before failed edits and preserve ownership`() = runTest {
        val editing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val channel = object : FakeChannel(ChannelId.TELEGRAM) {
            override suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt): Boolean {
                editing.complete(Unit)
                release.await()
                error("failed edit")
            }
        }
        registry.register(channel)
        links.add(channel.id)
        service.send(challenge)
        val resend = async { service.resend(challenge) }
        editing.await()
        assertTrue(service.resend(challenge) is ResendResult.Cooldown)
        release.complete(Unit)
        assertEquals(ResendResult.NoChallenge, resend.await())
        assertTrue(service.resend(challenge) is ResendResult.Cooldown)
        assertEquals(player, service.ownerOf(challenge.id))
        service.close(challenge.id, PromptOutcome.DENIED)
        assertEquals(1, channel.calls)
        assertEquals(PromptOutcome.DENIED, channel.closed.single().second)
    }

    @Test
    fun `superseded refs survive failed cleanup and recovery skips live cards`() = runTest {
        val channel = FakeChannel(ChannelId.TELEGRAM)
        registry.register(channel)
        links.add(channel.id)
        service.send(challenge)
        channel.blockClose = true
        assertEquals(ResendResult.Sent, service.resend(challenge))
        assertEquals(2, journal.rows.size)
        channel.blockClose = false
        service.closeStale()
        node("b").closeStale()
        assertEquals("msg-2", journal.rows.values.single().messageRef)
        assertEquals("msg-1", channel.closed.single().first.value)
        channel.blockClose = true
        service.close(challenge.id, PromptOutcome.DENIED)
        assertEquals(PromptOutcome.DENIED, journal.rows.values.single().outcome)
        channel.blockClose = false
        node("a").closeStale()
        assertEquals(DeliveryRef("msg-2") to PromptOutcome.DENIED, channel.closed.last())
        assertTrue(journal.rows.isEmpty())
    }

    @Test
    fun `restart cleans its own orphan and another node only after expiry`() = runTest {
        val channel = FakeChannel(ChannelId.TELEGRAM)
        registry.register(channel)
        links.add(channel.id)
        service.send(challenge)
        node("b").closeStale()
        assertTrue(channel.closed.isEmpty())
        node("a").closeStale()
        assertEquals(1, channel.closed.size)
        service.send(challenge.copy(id = ChallengeId.random()))
        node("b").closeStale(challenge.expiresAt)
        assertEquals(2, channel.closed.size)
    }

    private open class FakeChannel(override val id: ChannelId, private val failures: Int = 0, val slow: Boolean = false) : AuthChannel {
        var calls = 0
        var blockClose = false
        val closed = mutableListOf<Pair<DeliveryRef, PromptOutcome>>()
        override val capabilities = setOf(Capability.PUSH_APPROVAL)
        override val linking = LinkingFlow.CodeFromGame("link")
        override suspend fun start(ctx: ChannelContext) = Unit
        override suspend fun stop() = Unit
        override fun status() = ChannelStatus.READY

        override suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult {
            calls++
            if (slow) awaitCancellation()
            if (calls <= failures) return DeliveryResult.Temporary()
            return DeliveryResult.Accepted(DeliveryRef("msg-$calls"))
        }

        override suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome) {
            if (blockClose) awaitCancellation()
            closed += ref to outcome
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

    private class Journal : PromptsPort {
        val rows = mutableMapOf<UUID, PromptRecord>()
        override suspend fun record(prompt: PromptRecord) { rows[prompt.id] = prompt }
        override suspend fun pending(owner: String, now: Instant) = rows.values.toList()
        override suspend fun settle(id: UUID, outcome: PromptOutcome): Boolean {
            val row = rows[id] ?: return false
            if (row.outcome != null) return false
            rows[id] = row.copy(outcome = outcome)
            return true
        }
        override suspend fun close(id: UUID) { rows.remove(id) }
    }
}
