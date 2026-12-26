// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.port

import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.core.model.PlayerId
import java.time.Instant
import java.util.UUID

data class AccountRecord(
    val player: PlayerId,
    val name: String,
    val epoch: Long,
    val locale: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class LinkRecord(
    val id: UUID,
    val player: PlayerId,
    val channel: ChannelId,
    val externalId: String,
    val displayName: String,
    val notify: Boolean,
    val createdAt: Instant,
)

data class SessionRecord(
    val id: UUID,
    val player: PlayerId,
    val network: String,
    val epoch: Long,
    val trusted: Boolean,
    val clientBrand: String?,
    val country: String? = null,
    val createdAt: Instant,
    val lastSeenAt: Instant,
    val expiresAt: Instant,
    /** Exact address of the last use; null for sessions granted before it was recorded. */
    val lastAddress: String? = null,
)

data class BanRecord(
    val id: UUID,
    val network: String,
    val reason: String,
    val createdBy: String,
    val createdAt: Instant,
    val expiresAt: Instant?,
)

data class PromptRecord(
    val challengeId: ChallengeId,
    val channel: ChannelId,
    val externalId: String,
    val messageRef: String,
    val expiresAt: Instant,
    val owner: String,
    val id: UUID = UUID.randomUUID(),
    val outcome: PromptOutcome? = null,
)

data class AuditRecord(
    val id: UUID,
    val at: Instant,
    val player: PlayerId?,
    val actor: String,
    val action: String,
    val details: String,
)

data class NewAuditEntry(
    val at: Instant,
    val player: PlayerId?,
    val actor: String,
    val action: String,
    val details: String,
)

/** Reads and writes the account row; the account name follows the last login. */
interface AccountsPort {
    suspend fun ensure(player: PlayerId, name: String, locale: String? = null): AccountRecord
    suspend fun get(player: PlayerId): AccountRecord?
    suspend fun findByName(name: String): AccountRecord?
    suspend fun all(): List<AccountRecord> = emptyList()
    suspend fun isFrozen(player: PlayerId): Boolean = false
    suspend fun frozenReason(player: PlayerId): String? = null
    suspend fun setFrozen(player: PlayerId, frozen: Boolean, reason: String?, actor: String?) = Unit
    suspend fun setLocale(player: PlayerId, locale: String?)
    suspend fun bumpEpoch(player: PlayerId): Long?
}

interface LinksPort {
    suspend fun forPlayer(player: PlayerId): List<LinkRecord>
    suspend fun findByExternal(channel: ChannelId, externalId: String): List<LinkRecord>
    suspend fun exists(player: PlayerId, channel: ChannelId): Boolean

    /** Inserts a link when the channel account still respects the per-account limit. */
    suspend fun link(
        player: PlayerId,
        channel: ChannelId,
        externalId: String,
        displayName: String,
        maxPlayersPerAccount: Int,
    ): LinkOutcome

    suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean
    suspend fun setNotify(player: PlayerId, channel: ChannelId, notify: Boolean): Boolean
}

sealed interface LinkOutcome {
    data class Created(val link: LinkRecord) : LinkOutcome
    data object AlreadyLinked : LinkOutcome
    data object Busy : LinkOutcome
    data object LimitReached : LinkOutcome
    data object ChannelOccupied : LinkOutcome
}

interface SessionsPort {
    /** Grants a session only while the account epoch is unchanged. */
    suspend fun grant(
        player: PlayerId,
        accountEpoch: Long,
        network: String,
        brand: String?,
        trusted: Boolean,
        ttlMillis: Long,
        maxPerAccount: Int,
        country: String? = null,
        address: String? = null,
    ): SessionRecord?

    suspend fun findValid(player: PlayerId, network: String, now: Instant): SessionRecord?
    suspend fun findLatestValid(player: PlayerId, now: Instant): SessionRecord?

    /** Records a use; a null [address] keeps the stored one. */
    suspend fun touch(sessionId: UUID, now: Instant, address: String? = null)

    /** Extends an existing session; no-op when sliding is disabled or the row is gone. */
    suspend fun extend(sessionId: UUID, expiresAt: Instant) = Unit
    suspend fun listActive(player: PlayerId, now: Instant): List<SessionRecord>
    suspend fun revokeAll(player: PlayerId): Unit
    suspend fun delete(sessionId: UUID): Boolean
    suspend fun deleteExpired(now: Instant): Int
}

interface BansPort {
    suspend fun active(now: Instant): List<BanRecord>
    suspend fun add(ban: BanRecord): BanRecord
    suspend fun remove(network: String): Boolean
    suspend fun removeExpired(now: Instant): Int
}

interface PromptsPort {
    suspend fun record(prompt: PromptRecord)
    suspend fun pending(owner: String, now: Instant): List<PromptRecord>
    suspend fun settle(id: UUID, outcome: PromptOutcome): Boolean
    suspend fun close(id: UUID)
}

interface AuditPort {
    suspend fun append(entry: NewAuditEntry)
    suspend fun recent(player: PlayerId, limit: Int): List<AuditRecord>
    suspend fun prune(before: Instant): Int
}

/** Where a linking code was created: in game or inside a channel. */
enum class LinkDirection {
    GAME_TO_CHANNEL,
    CHANNEL_TO_GAME,
}

data class LinkCodeRecord(
    val codeHash: String,
    val direction: LinkDirection,
    val player: PlayerId?,
    val channel: ChannelId,
    val externalId: String?,
    val expectedName: String?,
    val createdAt: Instant,
    val expiresAt: Instant,
)

interface LinkCodesPort {
    suspend fun insert(code: LinkCodeRecord)

    /** Removes the code and returns it, or null when it is unknown or expired. */
    suspend fun consume(codeHash: String, now: Instant): LinkCodeRecord?

    suspend fun purge(now: Instant): Int
}

interface RecoveryCodesPort {
    suspend fun replace(player: PlayerId, codeHashes: List<String>, now: Instant)
    suspend fun consume(player: PlayerId, codeHash: String, now: Instant): Boolean
    suspend fun remaining(player: PlayerId): Int
}

/** Roles Sentinel granted, so it never removes a role it did not add. */
data class PendingApproval(
    val challengeId: ChallengeId,
    val player: PlayerId,
    val requestedBy: String,
    val status: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)

interface ApprovalsPort {
    suspend fun create(approval: PendingApproval)
    suspend fun resolve(challengeId: ChallengeId, status: String, by: String?, at: Instant)
    suspend fun pending(now: Instant): List<PendingApproval>
    suspend fun expire(now: Instant): Int
}

interface RoleGrantsPort {
    suspend fun grantedTo(userId: String): Set<dev.roxandi.sentinel.core.config.RoleTarget>
    suspend fun record(userId: String, target: dev.roxandi.sentinel.core.config.RoleTarget)
    suspend fun forget(userId: String, target: dev.roxandi.sentinel.core.config.RoleTarget)
}






