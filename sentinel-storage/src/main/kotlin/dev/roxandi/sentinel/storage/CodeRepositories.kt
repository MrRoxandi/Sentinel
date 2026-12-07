// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.LinkCodeRecord
import dev.roxandi.sentinel.core.port.LinkCodesPort
import dev.roxandi.sentinel.core.port.LinkDirection
import dev.roxandi.sentinel.core.port.RecoveryCodesPort
import java.time.Instant
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

class LinkCodeRepository(private val db: SentinelDatabase) : LinkCodesPort {

    override suspend fun insert(code: LinkCodeRecord) = db.tx {
        LinkCodes.insert {
            it[codeHash] = code.codeHash
            it[direction] = code.direction.name
            it[player] = code.player?.value
            it[channel] = code.channel.value
            it[externalId] = code.externalId
            it[expectedName] = code.expectedName
            it[createdAt] = code.createdAt.toEpochMilli()
            it[expiresAt] = code.expiresAt.toEpochMilli()
        }
        Unit
    }

    override suspend fun consume(codeHash: String, now: Instant): LinkCodeRecord? = db.tx {
        val row = LinkCodes.selectAll().where { LinkCodes.codeHash eq codeHash }.firstOrNull()
            ?: return@tx null
        LinkCodes.deleteWhere { LinkCodes.codeHash eq codeHash }
        val record = row.toRecord()
        if (!record.expiresAt.isAfter(now)) null else record
    }

    override suspend fun purge(now: Instant): Int = db.tx {
        LinkCodes.deleteWhere { LinkCodes.expiresAt lessEq now.toEpochMilli() }
    }

    private fun ResultRow.toRecord() = LinkCodeRecord(
        codeHash = this[LinkCodes.codeHash],
        direction = LinkDirection.valueOf(this[LinkCodes.direction]),
        player = this[LinkCodes.player]?.let(::PlayerId),
        channel = ChannelId(this[LinkCodes.channel]),
        externalId = this[LinkCodes.externalId],
        expectedName = this[LinkCodes.expectedName],
        createdAt = Instant.ofEpochMilli(this[LinkCodes.createdAt]),
        expiresAt = Instant.ofEpochMilli(this[LinkCodes.expiresAt]),
    )
}

class RecoveryCodeRepository(private val db: SentinelDatabase) : RecoveryCodesPort {

    override suspend fun replace(player: PlayerId, codeHashes: List<String>, now: Instant) = db.tx {
        RecoveryCodes.deleteWhere { RecoveryCodes.player eq player.value }
        val createdAt = now.toEpochMilli()
        codeHashes.forEach { hash ->
            RecoveryCodes.insert {
                it[RecoveryCodes.player] = player.value
                it[codeHash] = hash
                it[usedAt] = null
                it[RecoveryCodes.createdAt] = createdAt
            }
        }
        Unit
    }

    override suspend fun consume(player: PlayerId, codeHash: String, now: Instant): Boolean = db.tx {
        RecoveryCodes.update({
            (RecoveryCodes.player eq player.value) and
                (RecoveryCodes.codeHash eq codeHash) and
                RecoveryCodes.usedAt.isNull()
        }) {
            it[usedAt] = now.toEpochMilli()
        } > 0
    }

    override suspend fun remaining(player: PlayerId): Int = db.tx {
        RecoveryCodes.selectAll()
            .where { (RecoveryCodes.player eq player.value) and RecoveryCodes.usedAt.isNull() }
            .count()
            .toInt()
    }
}


