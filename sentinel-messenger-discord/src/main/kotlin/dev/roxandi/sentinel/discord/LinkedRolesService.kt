// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.discord

import com.sun.net.httpserver.HttpServer
import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import dev.roxandi.sentinel.core.config.LinkedRolesSettings
import dev.roxandi.sentinel.core.locale.Messages
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.runBlocking
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.utils.data.DataObject
import org.slf4j.LoggerFactory

/**
 * Discord Linked Roles. Metadata is registered with the bot token; per-user values can only be
 * written with that user's OAuth2 token, obtained through [callback] and kept encrypted in the
 * channel storage. Every refresh is best-effort: a missing token or a failed push never blocks
 * a login.
 */
class LinkedRolesService(
    private val settings: LinkedRolesSettings,
    private val messages: Messages,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(LinkedRolesService::class.java)
    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val states = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var applicationId: String? = null

    @Volatile
    private var context: ChannelContext? = null

    private var server: HttpServer? = null

    fun register(jda: JDA) {
        if (!settings.enabled) return
        applicationId = jda.selfUser.applicationId
        jda.updateRoleConnectionMetadata(LinkedRoles.metadata())
            .queue({ logger.info("Linked Roles metadata registered") }, { logger.warn("Linked Roles metadata rejected", it) })
    }

    fun start(ctx: ChannelContext) {
        context = ctx
        if (!settings.enabled || !settings.callbackEnabled || settings.redirectUri.isBlank()) return
        val path = runCatching { URI(settings.redirectUri).path.ifBlank { "/linked-roles" } }.getOrDefault("/linked-roles")
        server = runCatching {
            HttpServer.create(InetSocketAddress(settings.bind, settings.port), 0).apply {
                createContext(path) { exchange ->
                    val query = exchange.requestURI.rawQuery.orEmpty()
                    val params = query.split('&').mapNotNull {
                        val parts = it.split('=', limit = 2)
                        if (parts.size == 2) parts[0] to decode(parts[1]) else null
                    }.toMap()
                    val code = params["code"]
                    val state = params["state"]
                    val body = runCatching {
                        if (code == null || state == null || !states.remove(state)) error("state")
                        kotlinx.coroutines.runBlocking { completeAuthorization(ctx, code) }
                        messages.plain(null, "linked-roles.done")
                    }.getOrElse {
                        logger.warn("Linked Roles callback failed: ${it.message}")
                        messages.plain(null, "linked-roles.failed")
                    }
                    val bytes = body.toByteArray()
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                start()
            }
        }.onFailure { logger.warn("Linked Roles callback failed to start", it) }.getOrNull()
    }

    fun authorizeUrl(): String? {
        val id = applicationId ?: return null
        if (!settings.enabled || settings.redirectUri.isBlank()) return null
        val state = ByteArray(16).also { SecureRandom().nextBytes(it) }
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        states += state
        return LinkedRoles.authorizeUrl(id, settings.redirectUri, state)
    }

    /** Pushes the current Sentinel state for one Discord account; no-op without a token. */
    suspend fun refresh(ctx: ChannelContext, discordId: String) {
        if (!settings.enabled) return
        val account = ChannelAccount(ChannelId.DISCORD, discordId)
        val token = runCatching { loadToken(ctx, account) }.getOrNull() ?: return
        val players = runCatching { ctx.accountsFor(account) }.getOrDefault(emptyList())
        val snapshot = LinkedRoles.merge(players.map { ctx.linkedRoleSnapshot(it) })
        val current = runCatching { validToken(ctx, account, token) }.getOrNull() ?: return
        push(current, snapshot)
    }

    private suspend fun completeAuthorization(ctx: ChannelContext, code: String) {
        val id = applicationId ?: error("application id is unknown")
        val token = exchange(
            mapOf(
                "client_id" to id,
                "client_secret" to settings.clientSecret,
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to settings.redirectUri,
            ),
        )
        val user = get("https://discord.com/api/v10/users/@me", token.access)
            .getString("id")
        saveToken(ctx, ChannelAccount(ChannelId.DISCORD, user), token)
        refresh(ctx, user)
    }

    private data class Token(val access: String, val refresh: String?, val expiresAt: Instant)

    private suspend fun loadToken(ctx: ChannelContext, account: ChannelAccount): Token? {
        val raw = ctx.storage.get(account, TOKEN_KEY) ?: return null
        val json = DataObject.fromJson(ctx.secrets.decrypt(raw))
        return Token(
            access = json.getString("access"),
            refresh = json.getString("refresh", null),
            expiresAt = Instant.ofEpochSecond(json.getLong("expires")),
        )
    }

    private suspend fun saveToken(ctx: ChannelContext, account: ChannelAccount, token: Token) {
        val json = DataObject.empty()
            .put("access", token.access)
            .put("refresh", token.refresh ?: "")
            .put("expires", token.expiresAt.epochSecond)
            .toString()
        ctx.storage.put(account, TOKEN_KEY, ctx.secrets.encrypt(json))
    }

    private suspend fun validToken(ctx: ChannelContext, account: ChannelAccount, token: Token): Token {
        if (token.expiresAt.isAfter(Instant.now().plusSeconds(60)) || token.refresh == null) return token
        val id = applicationId ?: return token
        val refreshed = exchange(
            mapOf(
                "client_id" to id,
                "client_secret" to settings.clientSecret,
                "grant_type" to "refresh_token",
                "refresh_token" to token.refresh,
            ),
        )
        saveToken(ctx, account, refreshed)
        return refreshed
    }

    private fun exchange(form: Map<String, String>): Token {
        val body = form.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        val request = HttpRequest.newBuilder(URI("https://discord.com/api/v10/oauth2/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) error("token exchange returned ${response.statusCode()}")
        val json = DataObject.fromJson(response.body())
        return Token(
            access = json.getString("access_token"),
            refresh = json.getString("refresh_token", null),
            expiresAt = Instant.now().plusSeconds(json.getLong("expires_in", 604_800L)),
        )
    }

    private fun get(url: String, access: String): DataObject {
        val request = HttpRequest.newBuilder(URI(url)).header("Authorization", "Bearer $access").GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) error("user lookup returned ${response.statusCode()}")
        return DataObject.fromJson(response.body())
    }

    private fun push(token: Token, snapshot: LinkedRoleSnapshot) {
        val id = applicationId ?: return
        val request = HttpRequest.newBuilder(
            URI("https://discord.com/api/v10/users/@me/applications/$id/role-connection"),
        )
            .header("Authorization", "Bearer ${token.access}")
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(LinkedRoles.payload(snapshot).toString()))
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.discarding())
        if (response.statusCode() !in 200..299) {
            logger.warn("Linked Roles update returned {}", response.statusCode())
        }
    }

    override fun close() {
        server?.stop(0)
        server = null
        states.clear()
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun decode(value: String): String =
        java.net.URLDecoder.decode(value, StandardCharsets.UTF_8)

    private companion object {
        const val TOKEN_KEY = "linked_roles_token"
    }
}


