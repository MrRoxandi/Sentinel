// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AuditPort
import dev.roxandi.sentinel.core.port.AuditRecord
import dev.roxandi.sentinel.core.port.BanRecord
import dev.roxandi.sentinel.core.port.BansPort
import dev.roxandi.sentinel.core.port.NewAuditEntry
import dev.roxandi.sentinel.core.port.PromptRecord
import dev.roxandi.sentinel.core.port.PromptsPort
import java.time.Instant
import java.util.UUID
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

class BanRepository(private val db: SentinelDatabase) : BansPort {

    override suspend fun active(now: Instant): List<BanRecord> = db.tx {
        Bans.selectAll()
            .map { it.toBan() }
            .filter { ban ->
                val expires = ban.expiresAt
                expires == null || expires.isAfter(now)
            }
    }

    override suspend fun add(ban: BanRecord): BanRecord = db.tx {
        val expires = ban.expiresAt
        Bans.insert {
            it[id] = ban.id
            it[network] = ban.network
            it[reason] = ban.reason.take(256)
            it[createdBy] = ban.createdBy.take(128)
            it[createdAt] = ban.createdAt.toEpochMilli()
            it[expiresAt] = expires?.toEpochMilli()
        }
        ban
    }

    override suspend fun remove(network: String): Boolean = db.tx {
        Bans.deleteWhere { Bans.network eq network } > 0
    }

    override suspend fun removeExpired(now: Instant): Int = db.tx {
        val expired = Bans.selectAll()
            .map { it[Bans.id] to it[Bans.expiresAt] }
            .filter { (_, expiresAt) -> expiresAt != null && expiresAt <= now.toEpochMilli() }
            .map { (id, _) -> id }
        expired.forEach { id -> Bans.deleteWhere { Bans.id eq id } }
        expired.size
    }

    private fun ResultRow.toBan() = BanRecord(
        id = this[Bans.id],
        network = this[Bans.network],
        reason = this[Bans.reason],
        createdBy = this[Bans.createdBy],
        createdAt = Instant.ofEpochMilli(this[Bans.createdAt]),
        expiresAt = this[Bans.expiresAt]?.let(Instant::ofEpochMilli),
    )
}

class PromptRepository(private val db: SentinelDatabase) : PromptsPort {

    override suspend fun record(prompt: PromptRecord) = db.tx {
        Prompts.deleteWhere {
            (Prompts.challengeId eq prompt.challengeId.value) and (Prompts.channel eq prompt.channel.value)
        }
        Prompts.insert {
            it[challengeId] = prompt.challengeId.value
            it[channel] = prompt.channel.value
            it[externalId] = prompt.externalId
            it[messageRef] = prompt.messageRef
            it[expiresAt] = prompt.expiresAt.toEpochMilli()
            it[closed] = prompt.closed
        }
        Unit
    }

    override suspend fun pending(now: Instant): List<PromptRecord> = db.tx {
        // Expired cards must be closed too: after a restart they still show buttons.
        Prompts.selectAll()
            .where { Prompts.closed eq false }
            .map { it.toPrompt() }
    }

    override suspend fun close(challengeId: ChallengeId, closedAt: Instant): Int = db.tx {
        Prompts.update({ Prompts.challengeId eq challengeId.value }) {
            it[closed] = true
        }
    }

    private fun ResultRow.toPrompt() = PromptRecord(
        challengeId = ChallengeId(this[Prompts.challengeId]),
        channel = dev.roxandi.sentinel.api.ChannelId(this[Prompts.channel]),
        externalId = this[Prompts.externalId],
        messageRef = this[Prompts.messageRef],
        expiresAt = Instant.ofEpochMilli(this[Prompts.expiresAt]),
        closed = this[Prompts.closed],
    )
}

class AuditRepository(private val db: SentinelDatabase) : AuditPort {

    override suspend fun append(entry: NewAuditEntry) = db.tx {
        Audit.insert {
            it[id] = UUID.randomUUID()
            it[at] = entry.at.toEpochMilli()
            it[player] = entry.player?.value
            it[actor] = entry.actor.take(128)
            it[action] = entry.action.take(64)
            it[details] = entry.details.take(2048)
        }
        Unit
    }

    override suspend fun recent(player: PlayerId, limit: Int): List<AuditRecord> = db.tx {
        Audit.selectAll()
            .where { Audit.player eq player.value }
            .orderBy(Audit.at to SortOrder.DESC)
            .limit(limit)
            .map { it.toAudit() }
    }

    override suspend fun prune(before: Instant): Int = db.tx {
        Audit.deleteWhere { Audit.at lessEq before.toEpochMilli() }
    }

    private fun ResultRow.toAudit() = AuditRecord(
        id = this[Audit.id],
        at = Instant.ofEpochMilli(this[Audit.at]),
        player = this[Audit.player]?.let(::PlayerId),
        actor = this[Audit.actor],
        action = this[Audit.action],
        details = this[Audit.details],
    )
}


