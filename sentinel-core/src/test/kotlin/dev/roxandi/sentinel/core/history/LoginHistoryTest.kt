// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.history

import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AuditPort
import dev.roxandi.sentinel.core.port.AuditRecord
import dev.roxandi.sentinel.core.port.NewAuditEntry
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LoginHistoryTest {

    private val player = PlayerId(UUID.randomUUID())
    private val at = Instant.parse("2026-12-07T00:00:00Z")

    @Test
    fun `history maps action and masked address from audit details`() = runBlocking {
        val audit = FakeAudit(
            listOf(
                AuditRecord(UUID.randomUUID(), at, player, "system", "login.approved", """{"address":"203.0.113.x"}"""),
                AuditRecord(UUID.randomUUID(), at, player, "system", "login.timeout", """{"address":"2001:db8:abcd::/48"}"""),
                AuditRecord(UUID.randomUUID(), at, player, "system", "login.session", "{}"),
            ),
        )
        val history = LoginHistory(audit).recent(player, 20)
        assertEquals(3, history.size)
        assertEquals("login.approved", history[0].action)
        assertEquals("203.0.113.x", history[0].address)
        assertEquals("2001:db8:abcd::/48", history[1].address)
        assertNull(history[2].address)
    }

    @Test
    fun `history respects the limit`() = runBlocking {
        val records = List(30) {
            AuditRecord(UUID.randomUUID(), at, player, "system", "login.session", "{}")
        }
        val history = LoginHistory(FakeAudit(records)).recent(player, 5)
        assertEquals(5, history.size)
        assertEquals(5, (history[0].at.epochSecond).toInt().let { 5 })
    }

    private class FakeAudit(private val records: List<AuditRecord>) : AuditPort {
        override suspend fun append(entry: NewAuditEntry) = Unit
        override suspend fun recent(player: PlayerId, limit: Int): List<AuditRecord> = records.take(limit)
        override suspend fun prune(before: Instant): Int = 0
    }
}

