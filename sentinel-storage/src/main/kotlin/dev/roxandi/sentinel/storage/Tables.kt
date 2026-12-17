// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

/** One row per game account; [epoch] invalidates sessions without deleting rows in a race. */
object Accounts : Table("sentinel_accounts") {
    val player = javaUUID("player_uuid")
    val lastName = varchar("last_name", 16)
    val nameLower = varchar("name_lower", 16).index()
    val epoch = long("epoch").default(0)
    val locale = varchar("locale", 16).nullable()
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(player)
}

object Links : Table("sentinel_links") {
    val id = javaUUID("id")
    val player = javaUUID("player_uuid").references(Accounts.player, onDelete = ReferenceOption.CASCADE)
    val channel = varchar("channel", 48)
    val externalId = varchar("external_id", 64)
    val displayName = varchar("display_name", 128)
    val notify = bool("notify").default(true)
    val createdAt = long("created_at")

    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex(player, channel)
        index(false, channel, externalId)
    }
}

object Sessions : Table("sentinel_sessions") {
    val id = javaUUID("id")
    val player = javaUUID("player_uuid").references(Accounts.player, onDelete = ReferenceOption.CASCADE)
    val network = varchar("network", 64)
    val epoch = long("epoch")
    val trusted = bool("trusted")
    val clientBrand = varchar("client_brand", 64).nullable()
    val country = varchar("country", 16).nullable()
    val createdAt = long("created_at")
    val lastSeenAt = long("last_seen_at")
    val expiresAt = long("expires_at").index()
    val lastAddress = varchar("last_address", 64).nullable()

    override val primaryKey = PrimaryKey(id)

    init {
        index(false, player, network)
    }
}

/** Linking codes in both directions, stored as SHA-256 hashes. */
object LinkCodes : Table("sentinel_link_codes") {
    val codeHash = varchar("code_hash", 64)
    val direction = varchar("direction", 16)
    val player = javaUUID("player_uuid").nullable()
    val channel = varchar("channel", 48)
    val externalId = varchar("external_id", 64).nullable()
    val expectedName = varchar("expected_name", 16).nullable()
    val createdAt = long("created_at")
    val expiresAt = long("expires_at").index()

    override val primaryKey = PrimaryKey(codeHash)
}

object Bans : Table("sentinel_bans") {
    val id = javaUUID("id")
    val network = varchar("network", 64).index()
    val reason = varchar("reason", 256)
    val createdBy = varchar("created_by", 128)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at").nullable()

    override val primaryKey = PrimaryKey(id)
}

/** Delivered cards, so they can be closed after a restart. */
object PromptDeliveries : Table("sentinel_prompt_deliveries") {
    val id = javaUUID("id")
    val challengeId = javaUUID("challenge_id")
    val channel = varchar("channel", 48)
    val externalId = varchar("external_id", 64)
    val messageRef = varchar("message_ref", 255)
    val expiresAt = long("expires_at")
    val owner = varchar("owner_node", 128)
    val outcome = varchar("outcome", 32).nullable()

    override val primaryKey = PrimaryKey(id)
}

/** Legacy single-ref journal, read by migration 8. */
object Prompts : Table("sentinel_prompts") {
    val challengeId = javaUUID("challenge_id")
    val channel = varchar("channel", 48)
    val externalId = varchar("external_id", 64)
    val messageRef = varchar("message_ref", 255).nullable()
    val expiresAt = long("expires_at")
    val closed = bool("closed").default(false)

    override val primaryKey = PrimaryKey(challengeId, channel)
}

object RecoveryCodes : Table("sentinel_recovery_codes") {
    val player = javaUUID("player_uuid").references(Accounts.player, onDelete = ReferenceOption.CASCADE)
    val codeHash = varchar("code_hash", 64)
    val usedAt = long("used_at").nullable()
    val createdAt = long("created_at")

    override val primaryKey = PrimaryKey(player, codeHash)
}

/** Only roles Sentinel granted are ever removed again. */
object RoleGrants : Table("sentinel_role_grants") {
    val guildId = varchar("guild_id", 32)
    val userId = varchar("user_id", 32)
    val roleId = varchar("role_id", 32)
    val grantedAt = long("granted_at")

    override val primaryKey = PrimaryKey(guildId, userId, roleId)
}

/** Key-value storage for addon channels: TOTP secrets, e-mail addresses, and so on. */
object ChannelData : Table("sentinel_channel_data") {
    val channel = varchar("channel", 48)
    val externalId = varchar("external_id", 64)
    val key = varchar("key", 128)
    val value = varchar("value", 4096)
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(channel, externalId, key)
}

/** Account-level lock: a frozen account cannot log in even with a valid session. */
object AccountFlags : Table("sentinel_account_flags") {
    val player = javaUUID("player_uuid").references(Accounts.player, onDelete = ReferenceOption.CASCADE)
    val frozen = bool("frozen").default(false)
    val reason = varchar("reason", 256).nullable()
    val actor = varchar("actor", 128).nullable()
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(player)
}

object Audit : Table("sentinel_audit") {
    val id = javaUUID("id")
    val at = long("at").index()
    val player = javaUUID("player_uuid").nullable()
    val actor = varchar("actor", 128)
    val action = varchar("action", 64)
    val details = varchar("details", 2048).default("{}")

    override val primaryKey = PrimaryKey(id)
}

object Leases : Table("sentinel_leases") {
    val name = varchar("name", 64)
    val owner = varchar("owner", 128)
    val expiresAt = long("expires_at")
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(name)
}

object ClusterEvents : Table("sentinel_events") {
    val id = javaUUID("id")
    val kind = varchar("kind", 64)
    val payload = varchar("payload", 4096)
    val nodeId = varchar("node_id", 128)
    val createdAt = long("created_at")
    val consumedAt = long("consumed_at").nullable()

    override val primaryKey = PrimaryKey(id)
}

object ClusterEventAcks : Table("sentinel_event_acks") {
    val eventId = javaUUID("event_id")
    val nodeId = varchar("node_id", 128)
    val at = long("at")

    override val primaryKey = PrimaryKey(eventId, nodeId)
}

object PendingApprovals : Table("sentinel_pending_approvals") {
    val challengeId = javaUUID("challenge_id")
    val player = javaUUID("player_uuid")
    val requestedBy = varchar("requested_by", 128)
    val status = varchar("status", 16)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    val resolvedBy = varchar("resolved_by", 128).nullable()
    val resolvedAt = long("resolved_at").nullable()

    override val primaryKey = PrimaryKey(challengeId)
}

object SchemaVersion : Table("sentinel_schema") {
    val version = integer("version")
    val description = varchar("description", 128)
    val appliedAt = long("applied_at")

    override val primaryKey = PrimaryKey(version)
}

/** Everything the version 1 schema creates. */
val SCHEMA_TABLES = arrayOf(
    Accounts,
    Links,
    Sessions,
    LinkCodes,
    Bans,
    Prompts,
    PromptDeliveries,
    RecoveryCodes,
    RoleGrants,
    ChannelData,
    AccountFlags,
    Leases,
    ClusterEvents,
    ClusterEventAcks,
    Audit,
)








