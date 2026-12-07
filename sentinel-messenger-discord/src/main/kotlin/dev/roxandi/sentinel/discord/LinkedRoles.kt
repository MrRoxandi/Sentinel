// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.discord

import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import net.dv8tion.jda.api.entities.RoleConnectionMetadata
import net.dv8tion.jda.api.entities.RoleConnectionMetadata.MetadataType
import net.dv8tion.jda.api.utils.data.DataObject

/**
 * Payloads for Discord Linked Roles. Pure functions: no JDA connection, no player data beyond
 * the snapshot, so the shapes are unit tested without a Discord app.
 */
object LinkedRoles {

    const val KEY_LINKED = "sentinel_linked"
    const val KEY_LINKED_SINCE = "sentinel_linked_since"
    const val KEY_SESSIONS = "sentinel_sessions"
    const val KEY_FROZEN = "sentinel_frozen"

    const val SCOPE = "role_connections.write identify"

    fun metadata(): List<RoleConnectionMetadata> = listOf(
        RoleConnectionMetadata(MetadataType.BOOLEAN_EQUAL, "2FA linked", KEY_LINKED, "A channel is linked to this account"),
        RoleConnectionMetadata(
            MetadataType.DATETIME_GREATER_THAN_OR_EQUAL,
            "Linked since",
            KEY_LINKED_SINCE,
            "When the first channel was linked",
        ),
        RoleConnectionMetadata(
            MetadataType.INTEGER_GREATER_THAN_OR_EQUAL,
            "Active sessions",
            KEY_SESSIONS,
            "Trusted and untrusted sessions that are currently valid",
        ),
        RoleConnectionMetadata(MetadataType.BOOLEAN_EQUAL, "Account frozen", KEY_FROZEN, "Logins are blocked"),
    )

    /** Combines every game account behind one Discord user into a single role connection. */
    fun merge(snapshots: List<LinkedRoleSnapshot>): LinkedRoleSnapshot = LinkedRoleSnapshot(
        linked = snapshots.isNotEmpty(),
        linkedSince = snapshots.mapNotNull { it.linkedSince }.minOrNull(),
        activeSessions = snapshots.sumOf { it.activeSessions },
        frozen = snapshots.any { it.frozen },
    )

    /** Discord stores every connection value as a string. */
    fun values(snapshot: LinkedRoleSnapshot): Map<String, String> = buildMap {
        put(KEY_LINKED, if (snapshot.linked) "1" else "0")
        put(KEY_SESSIONS, snapshot.activeSessions.toString())
        put(KEY_FROZEN, if (snapshot.frozen) "1" else "0")
        snapshot.linkedSince?.let { put(KEY_LINKED_SINCE, it.epochSecond.toString()) }
    }

    fun payload(snapshot: LinkedRoleSnapshot, platformName: String = "Sentinel"): DataObject =
        DataObject.empty()
            .put("platform_name", platformName)
            .put("metadata", DataObject.fromJson(toJson(values(snapshot))))

    fun authorizeUrl(applicationId: String, redirectUri: String, state: String): String =
        "https://discord.com/oauth2/authorize" +
            "?client_id=${encode(applicationId)}" +
            "&response_type=code" +
            "&redirect_uri=${encode(redirectUri)}" +
            "&scope=${encode(SCOPE)}" +
            "&state=${encode(state)}"

    private fun toJson(values: Map<String, String>): String =
        values.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (key, value) ->
            "\"${escape(key)}\":\"${escape(value)}\""
        }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
}
