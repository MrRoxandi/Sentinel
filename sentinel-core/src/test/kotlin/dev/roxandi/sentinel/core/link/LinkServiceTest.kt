// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.link

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.core.auth.MutableClock
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AccountRecord
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.LinkCodeRecord
import dev.roxandi.sentinel.core.port.LinkCodesPort
import dev.roxandi.sentinel.core.port.LinkOutcome
import dev.roxandi.sentinel.core.port.LinkRecord
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.RecoveryCodesPort
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinkServiceTest {

    private val clock = MutableClock(Instant.parse("2026-12-07T00:00:00Z"))
    private val player = PlayerId(UUID.randomUUID())
    private val accounts = FakeAccounts(player, "Roxandi")
    private val links = FakeLinks()
    private val codes = FakeCodes()
    private val recovery = FakeRecovery()
    private val service = LinkService(accounts, links, codes, recovery, { SentinelConfig() }, clock)

    @Test
    fun `a code from the game links the channel account`() = runBlockingTest {
        val code = service.createFromGame(player, ChannelId.DISCORD)
        val result = service.completeFromChannel(code, ChannelAccount(ChannelId.DISCORD, "42"), "Roxandi")
        assertTrue(result is LinkResult.Linked)
        assertEquals(ChannelId.DISCORD, (result as LinkResult.Linked).account.channel)
        assertEquals(6, result.recoveryCodes.size)
        assertEquals(1, links.forPlayer(player).size)
    }

    @Test
    fun `a code used in the wrong channel is rejected`() = runBlockingTest {
        val code = service.createFromGame(player, ChannelId.DISCORD)
        val result = service.completeFromChannel(code, ChannelAccount(ChannelId.TELEGRAM, "42"), "Roxandi")
        assertEquals(LinkResult.InvalidCode, result)
        assertTrue(links.forPlayer(player).isEmpty())
    }

    @Test
    fun `an expired code is rejected`() = runBlockingTest {
        val code = service.createFromGame(player, ChannelId.DISCORD)
        clock.advance(Duration.ofMinutes(6))
        assertEquals(
            LinkResult.InvalidCode,
            service.completeFromChannel(code, ChannelAccount(ChannelId.DISCORD, "42"), "Roxandi"),
        )
    }

    @Test
    fun `a channel can create a code for the game`() = runBlockingTest {
        val code = service.createFromChannel(ChannelId.VK, ChannelAccount(ChannelId.VK, "7"), "Roxandi", "Roxandi")
        assertNotNull(code)
        val result = service.completeFromGame(code!!, player, "Roxandi")
        assertTrue(result is LinkResult.Linked)
        assertEquals(ChannelId.VK, (result as LinkResult.Linked).account.channel)
    }

    @Test
    fun `a channel code for an unknown player is not created`() = runBlockingTest {
        assertNull(service.createFromChannel(ChannelId.VK, ChannelAccount(ChannelId.VK, "7"), "Roxandi", "Nobody"))
    }

    @Test
    fun `the same external account cannot link two players`() = runBlockingTest {
        val other = PlayerId(UUID.randomUUID())
        accounts.add(other, "Other")
        val first = service.createFromGame(player, ChannelId.DISCORD)
        service.completeFromChannel(first, ChannelAccount(ChannelId.DISCORD, "42"), "Roxandi")
        val second = service.createFromGame(other, ChannelId.DISCORD)
        assertEquals(
            LinkResult.LimitReached,
            service.completeFromChannel(second, ChannelAccount(ChannelId.DISCORD, "42"), "Other"),
        )
    }

    @Test
    fun `recovery codes are one-time`() = runBlockingTest {
        val issued = service.issueRecoveryCodes(player)
        assertEquals(6, issued.size)
        assertTrue(service.useRecoveryCode(player, issued.first()))
        assertFalse(service.useRecoveryCode(player, issued.first()))
        assertEquals(5, service.remainingRecoveryCodes(player))
    }

    private fun runBlockingTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }

    private class FakeAccounts(private val player: PlayerId, private var name: String) : AccountsPort {
        private val names = mutableMapOf<String, PlayerId>()

        init {
            names[name.lowercase(Locale.ROOT)] = player
        }

        fun add(other: PlayerId, otherName: String) {
            names[otherName.lowercase(Locale.ROOT)] = other
        }

        override suspend fun ensure(player: PlayerId, name: String, locale: String?): AccountRecord =
            AccountRecord(player, name, 0, locale, Instant.EPOCH, Instant.EPOCH)

        override suspend fun get(player: PlayerId): AccountRecord? =
            if (player.value == this.player.value) {
                AccountRecord(player, name, 0, null, Instant.EPOCH, Instant.EPOCH)
            } else {
                names.entries.firstOrNull { it.value == player }?.let {
                    AccountRecord(player, it.key, 0, null, Instant.EPOCH, Instant.EPOCH)
                }
            }

        override suspend fun findByName(name: String): AccountRecord? =
            names[name.lowercase(Locale.ROOT)]?.let { get(it) }

        override suspend fun setLocale(player: PlayerId, locale: String?) = Unit
        override suspend fun bumpEpoch(player: PlayerId): Long = 1
    }

    private class FakeLinks : LinksPort {
        private val rows = mutableListOf<LinkRecord>()

        override suspend fun forPlayer(player: PlayerId): List<LinkRecord> = rows.filter { it.player == player }
        override suspend fun findByExternal(channel: ChannelId, externalId: String): List<LinkRecord> =
            rows.filter { it.channel == channel && it.externalId == externalId }

        override suspend fun exists(player: PlayerId, channel: ChannelId): Boolean =
            rows.any { it.player == player && it.channel == channel }

        override suspend fun link(
            player: PlayerId,
            channel: ChannelId,
            externalId: String,
            displayName: String,
            maxPlayersPerAccount: Int,
        ): LinkOutcome {
            if (exists(player, channel)) return LinkOutcome.AlreadyLinked
            if (rows.count { it.channel == channel && it.externalId == externalId } >= maxPlayersPerAccount) {
                return LinkOutcome.ChannelOccupied
            }
            rows += LinkRecord(UUID.randomUUID(), player, channel, externalId, displayName, true, Instant.EPOCH)
            return LinkOutcome.Created(rows.last())
        }

        override suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean {
            val before = rows.size
            rows.removeIf { it.player == player && it.channel == channel }
            return rows.size != before
        }

        override suspend fun setNotify(player: PlayerId, channel: ChannelId, notify: Boolean): Boolean = true
    }

    private class FakeCodes : LinkCodesPort {
        private val rows = mutableMapOf<String, LinkCodeRecord>()

        override suspend fun insert(code: LinkCodeRecord) {
            rows[code.codeHash] = code
        }

        override suspend fun consume(codeHash: String, now: Instant): LinkCodeRecord? {
            val code = rows.remove(codeHash) ?: return null
            return if (code.expiresAt.isAfter(now)) code else null
        }

        override suspend fun purge(now: Instant): Int = 0
    }

    private class FakeRecovery : RecoveryCodesPort {
        private val unused = mutableMapOf<PlayerId, MutableSet<String>>()

        override suspend fun replace(player: PlayerId, codeHashes: List<String>, now: Instant) {
            unused[player] = codeHashes.toMutableSet()
        }

        override suspend fun consume(player: PlayerId, codeHash: String, now: Instant): Boolean =
            unused[player]?.remove(codeHash) == true

        override suspend fun remaining(player: PlayerId): Int = unused[player]?.size ?: 0
    }
}

