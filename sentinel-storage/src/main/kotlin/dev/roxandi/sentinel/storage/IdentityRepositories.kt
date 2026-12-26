// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.core.config.StorageType
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AccountRecord
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.LinkOutcome
import dev.roxandi.sentinel.core.port.LinkRecord
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.SessionRecord
import dev.roxandi.sentinel.core.port.SessionsPort
import java.time.Clock
import java.time.Instant
import java.util.Locale
import java.util.UUID
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

class AccountRepository(
    private val db: SentinelDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : AccountsPort {

    override suspend fun ensure(player: PlayerId, name: String, locale: String?): AccountRecord = db.tx {
        val type = this@AccountRepository.db.type
        val now = clock.millis()
        val trimmed = name.take(MAX_NAME).ifBlank { "unknown" }
        val lower = trimmed.lowercase(Locale.ROOT)

        // INSERT IGNORE is not available on every dialect; SQLite and H2 insert only when absent.
        val exists = Accounts.selectAll().where { Accounts.player eq player.value }.any()
        if (!exists) {
            if (type == StorageType.SQLITE || type == StorageType.H2) {
                Accounts.insert {
                    it[Accounts.player] = player.value
                    it[lastName] = trimmed
                    it[nameLower] = lower
                    it[epoch] = 0
                    it[Accounts.locale] = locale
                    it[createdAt] = now
                    it[updatedAt] = now
                }
            } else {
                Accounts.insertIgnore {
                    it[Accounts.player] = player.value
                    it[lastName] = trimmed
                    it[nameLower] = lower
                    it[epoch] = 0
                    it[Accounts.locale] = locale
                    it[createdAt] = now
                    it[updatedAt] = now
                }
            }
        }
        // The last name follows every login so admin lookups by name keep working.
        Accounts.update({ Accounts.player eq player.value }) { row ->
            row[lastName] = trimmed
            row[nameLower] = lower
            if (locale != null) row[Accounts.locale] = locale
            row[updatedAt] = now
        }
        Accounts.selectAll().where { Accounts.player eq player.value }.single().toAccount()
    }

    override suspend fun get(player: PlayerId): AccountRecord? = db.tx {
        Accounts.selectAll().where { Accounts.player eq player.value }.firstOrNull()?.toAccount()
    }

    override suspend fun findByName(name: String): AccountRecord? = db.tx {
        Accounts.selectAll()
            .where { Accounts.nameLower eq name.lowercase(Locale.ROOT).take(MAX_NAME) }
            .firstOrNull()
            ?.toAccount()
    }

    override suspend fun all(): List<AccountRecord> = db.tx {
        Accounts.selectAll().map { it.toAccount() }
    }

    override suspend fun isFrozen(player: PlayerId): Boolean = db.tx {
        AccountFlags.selectAll()
            .where { AccountFlags.player eq player.value }
            .firstOrNull()
            ?.get(AccountFlags.frozen) == true
    }

    override suspend fun frozenReason(player: PlayerId): String? = db.tx {
        AccountFlags.selectAll()
            .where { (AccountFlags.player eq player.value) and (AccountFlags.frozen eq true) }
            .firstOrNull()
            ?.get(AccountFlags.reason)
    }

    override suspend fun setFrozen(player: PlayerId, frozen: Boolean, reason: String?, actor: String?) = db.tx {
        val now = clock.millis()
        val updated = AccountFlags.update({ AccountFlags.player eq player.value }) {
            it[AccountFlags.frozen] = frozen
            it[AccountFlags.reason] = reason?.take(256)
            it[AccountFlags.actor] = actor?.take(128)
            it[updatedAt] = now
        }
        if (updated == 0) {
            AccountFlags.insert {
                it[AccountFlags.player] = player.value
                it[AccountFlags.frozen] = frozen
                it[AccountFlags.reason] = reason?.take(256)
                it[AccountFlags.actor] = actor?.take(128)
                it[updatedAt] = now
            }
        }
        Unit
    }

    override suspend fun setLocale(player: PlayerId, locale: String?) = db.tx {
        val now = clock.millis()
        Accounts.update({ Accounts.player eq player.value }) {
            it[Accounts.locale] = locale
            it[updatedAt] = now
        }
        Unit
    }

    override suspend fun bumpEpoch(player: PlayerId): Long? = db.tx {
        val now = clock.millis()
        val current = Accounts.selectAll()
            .where { Accounts.player eq player.value }
            .firstOrNull()
            ?.get(Accounts.epoch)
            ?: return@tx null
        Accounts.update({ Accounts.player eq player.value }) { row ->
            row[epoch] = current + 1
            row[updatedAt] = now
        }
        current + 1
    }

    private fun ResultRow.toAccount() = AccountRecord(
        player = PlayerId(this[Accounts.player]),
        name = this[Accounts.lastName],
        epoch = this[Accounts.epoch],
        locale = this[Accounts.locale],
        createdAt = Instant.ofEpochMilli(this[Accounts.createdAt]),
        updatedAt = Instant.ofEpochMilli(this[Accounts.updatedAt]),
    )

    private companion object {
        const val MAX_NAME = 16
    }
}

class LinkRepository(
    private val db: SentinelDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : LinksPort {

    override suspend fun forPlayer(player: PlayerId): List<LinkRecord> = db.tx {
        Links.selectAll().where { Links.player eq player.value }.map { it.toLink() }
    }

    override suspend fun findByExternal(channel: ChannelId, externalId: String): List<LinkRecord> = db.tx {
        Links.selectAll()
            .where { (Links.channel eq channel.value) and (Links.externalId eq externalId) }
            .map { it.toLink() }
    }

    override suspend fun exists(player: PlayerId, channel: ChannelId): Boolean = db.tx {
        Links.selectAll()
            .where { (Links.player eq player.value) and (Links.channel eq channel.value) }
            .any()
    }

    override suspend fun link(
        player: PlayerId,
        channel: ChannelId,
        externalId: String,
        displayName: String,
        maxPlayersPerAccount: Int,
    ): LinkOutcome = db.tx {
        val type = this@LinkRepository.db.type
        val existing = Links.selectAll()
            .where { (Links.player eq player.value) and (Links.channel eq channel.value) }
            .firstOrNull()
        if (existing != null) return@tx LinkOutcome.AlreadyLinked

        val sameAccount = Links.selectAll()
            .where { (Links.channel eq channel.value) and (Links.externalId eq externalId) }
            .map { it[Links.player] }
        when {
            sameAccount.size >= maxPlayersPerAccount -> LinkOutcome.ChannelOccupied
            else -> {
                val id = UUID.randomUUID()
                val insert: org.jetbrains.exposed.v1.core.statements.InsertStatement<*> = if (
                    type == StorageType.SQLITE || type == StorageType.H2
                ) {
                    Links.insert {
                        it[Links.id] = id
                        it[Links.player] = player.value
                        it[Links.channel] = channel.value
                        it[Links.externalId] = externalId
                        it[Links.displayName] = displayName.take(128)
                        it[notify] = true
                        it[createdAt] = clock.millis()
                    }
                } else {
                    Links.insertIgnore {
                        it[Links.id] = id
                        it[Links.player] = player.value
                        it[Links.channel] = channel.value
                        it[Links.externalId] = externalId
                        it[Links.displayName] = displayName.take(128)
                        it[notify] = true
                        it[createdAt] = clock.millis()
                    }
                }
                if (insert.insertedCount == 0) LinkOutcome.Busy else LinkOutcome.Created(
                    LinkRecord(
                        id = id,
                        player = player,
                        channel = channel,
                        externalId = externalId,
                        displayName = displayName.take(128),
                        notify = true,
                        createdAt = clock.instant(),
                    ),
                )
            }
        }
    }

    override suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean = db.tx {
        Links.deleteWhere { (Links.player eq player.value) and (Links.channel eq channel.value) } > 0
    }

    override suspend fun setNotify(player: PlayerId, channel: ChannelId, notify: Boolean): Boolean = db.tx {
        Links.update({ (Links.player eq player.value) and (Links.channel eq channel.value) }) {
            it[Links.notify] = notify
        } > 0
    }

    private fun ResultRow.toLink() = LinkRecord(
        id = this[Links.id],
        player = PlayerId(this[Links.player]),
        channel = ChannelId(this[Links.channel]),
        externalId = this[Links.externalId],
        displayName = this[Links.displayName],
        notify = this[Links.notify],
        createdAt = Instant.ofEpochMilli(this[Links.createdAt]),
    )
}

class SessionRepository(
    private val db: SentinelDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : SessionsPort {

    override suspend fun grant(
        player: PlayerId,
        accountEpoch: Long,
        network: String,
        brand: String?,
        trusted: Boolean,
        ttlMillis: Long,
        maxPerAccount: Int,
        geoCountry: String?,
        address: String?,
    ): SessionRecord? = db.tx {
        val now = clock.millis()
        // Conditional update: locks the account row and validates the epoch on every database.
        val locked = Accounts.update({
            (Accounts.player eq player.value) and (Accounts.epoch eq accountEpoch)
        }) {
            it[updatedAt] = now
        }
        if (locked == 0) return@tx null

        val id = UUID.randomUUID()
        Sessions.insert {
            it[Sessions.id] = id
            it[Sessions.player] = player.value
            it[Sessions.network] = network
            it[epoch] = accountEpoch
            it[Sessions.trusted] = trusted
            it[clientBrand] = brand?.take(64)
            it[Sessions.country] = geoCountry?.take(16)
            it[createdAt] = now
            it[lastSeenAt] = now
            it[expiresAt] = now + ttlMillis
            it[lastAddress] = address?.take(64)
        }

        val ids = Sessions.selectAll()
            .where {
                (Sessions.player eq player.value) and
                    (Sessions.epoch eq accountEpoch) and
                    (Sessions.expiresAt greater now)
            }
            .orderBy(Sessions.createdAt to SortOrder.DESC)
            .map { it[Sessions.id] }
        // Keep the session just granted; drop everything older beyond the limit.
        ids.filter { it != id }.drop(maxPerAccount - 1).forEach { expired ->
            Sessions.deleteWhere { Sessions.id eq expired }
        }

        SessionRecord(
            id = id,
            player = player,
            network = network,
            epoch = accountEpoch,
            trusted = trusted,
            clientBrand = brand?.take(64),
            country = geoCountry?.take(16),
            createdAt = Instant.ofEpochMilli(now),
            lastSeenAt = Instant.ofEpochMilli(now),
            expiresAt = Instant.ofEpochMilli(now + ttlMillis),
            lastAddress = address?.take(64),
        )
    }

    override suspend fun findValid(player: PlayerId, network: String, now: Instant): SessionRecord? = db.tx {
        (Sessions innerJoin Accounts)
            .selectAll()
            .where {
                (Sessions.player eq player.value) and
                    (Sessions.expiresAt greater now.toEpochMilli()) and
                    (Sessions.epoch eq Accounts.epoch) and
                    ((Sessions.network eq network) or (Sessions.network eq "*"))
            }
            .firstOrNull()
            ?.toSession()
    }

    override suspend fun findLatestValid(player: PlayerId, now: Instant): SessionRecord? = db.tx {
        (Sessions innerJoin Accounts)
            .selectAll()
            .where {
                (Sessions.player eq player.value) and
                    (Sessions.expiresAt greater now.toEpochMilli()) and
                    (Sessions.epoch eq Accounts.epoch)
            }
            .orderBy(Sessions.createdAt to SortOrder.DESC)
            .firstOrNull()
            ?.toSession()
    }

    override suspend fun touch(sessionId: UUID, now: Instant, address: String?) = db.tx {
        Sessions.update({ Sessions.id eq sessionId }) {
            it[lastSeenAt] = now.toEpochMilli()
            if (address != null) it[lastAddress] = address.take(64)
        }
        Unit
    }

    override suspend fun extend(sessionId: UUID, expiresAt: Instant) = db.tx {
        Sessions.update({ Sessions.id eq sessionId }) {
            it[Sessions.expiresAt] = expiresAt.toEpochMilli()
        }
        Unit
    }

    override suspend fun listActive(player: PlayerId, now: Instant): List<SessionRecord> = db.tx {
        (Sessions innerJoin Accounts)
            .selectAll()
            .where {
                (Sessions.player eq player.value) and
                    (Sessions.expiresAt greater now.toEpochMilli()) and
                    (Sessions.epoch eq Accounts.epoch)
            }
            .orderBy(Sessions.createdAt to SortOrder.DESC)
            .map { it.toSession() }
    }

    override suspend fun revokeAll(player: PlayerId) = db.tx {
        val now = clock.millis()
        val current = Accounts.selectAll()
            .where { Accounts.player eq player.value }
            .firstOrNull()
            ?.get(Accounts.epoch)
        if (current != null) {
            Accounts.update({ Accounts.player eq player.value }) { row ->
                row[epoch] = current + 1
                row[updatedAt] = now
            }
        }
        Sessions.deleteWhere { Sessions.player eq player.value }
        Unit
    }

    override suspend fun delete(sessionId: UUID): Boolean = db.tx {
        Sessions.deleteWhere { Sessions.id eq sessionId } > 0
    }

    override suspend fun deleteExpired(now: Instant): Int = db.tx {
        Sessions.deleteWhere { Sessions.expiresAt lessEq now.toEpochMilli() }
    }

    private fun ResultRow.toSession() = SessionRecord(
        id = this[Sessions.id],
        player = PlayerId(this[Sessions.player]),
        network = this[Sessions.network],
        epoch = this[Sessions.epoch],
        trusted = this[Sessions.trusted],
        clientBrand = this[Sessions.clientBrand],
        country = this[Sessions.country],
        createdAt = Instant.ofEpochMilli(this[Sessions.createdAt]),
        lastSeenAt = Instant.ofEpochMilli(this[Sessions.lastSeenAt]),
        expiresAt = Instant.ofEpochMilli(this[Sessions.expiresAt]),
        lastAddress = this[Sessions.lastAddress],
    )
}








