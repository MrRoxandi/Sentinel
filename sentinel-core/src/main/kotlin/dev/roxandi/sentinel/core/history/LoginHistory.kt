// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.history

import dev.roxandi.sentinel.api.channel.LoginHistoryEntry
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AuditPort

/**
 * Read model over `sentinel_audit`. Only the last [limit] rows are returned; the address is
 * already masked when it was written, so history never exposes a full IP.
 */
class LoginHistory(private val audit: AuditPort) {

    suspend fun recent(player: PlayerId, limit: Int = 20): List<LoginHistoryEntry> =
        audit.recent(player, limit).map { record ->
            LoginHistoryEntry(
                at = record.at,
                action = record.action,
                actor = record.actor,
                address = ADDRESS.find(record.details)?.groupValues?.get(1)?.takeUnless { it.isBlank() },
            )
        }

    private companion object {
        val ADDRESS = Regex("\"address\"\\s*:\\s*\"([^\"]*)\"")
    }
}
