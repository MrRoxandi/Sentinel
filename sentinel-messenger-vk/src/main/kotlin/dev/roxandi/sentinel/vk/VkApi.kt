// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.vk

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.future.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class VkException(message: String) : RuntimeException(message)
class VkRateLimited(val retryAfterSeconds: Int) : RuntimeException("VK rate limit")

data class VkLongPollServer(val server: String, val key: String, val ts: String)
data class VkLongPollResponse(val ts: String, val updates: List<JsonObject>, val failed: Int? = null)

/** Minimal VK community API client: long polling, messages and keyboards. */
class VkApi(
    private val groupId: Long,
    private val token: String,
    private val version: String,
    private val baseUrl: String = "https://api.vk.com",
    http: HttpClient? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val http: HttpClient = http ?: HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .apply { dev.roxandi.sentinel.core.net.Proxies.fromEnvironment()?.let { proxy(it.selector()) } }
        .build()

    suspend fun getLongPollServer(): VkLongPollServer {
        val response = call("groups.getLongPollServer", mapOf("group_id" to groupId.toString())).jsonObject
        fun field(name: String) = response[name]?.jsonPrimitive?.content
            ?: throw VkException("groups.getLongPollServer returned no $name")
        return VkLongPollServer(server = field("server"), key = field("key"), ts = field("ts"))
    }

    suspend fun poll(server: VkLongPollServer, waitSeconds: Int = 25): VkLongPollResponse {
        val url = "${server.server}?act=a_check&key=${enc(server.key)}&ts=${enc(server.ts)}" +
            "&wait=$waitSeconds&mode=2&version=3"
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(waitSeconds + 15L))
            .GET()
            .build()
        val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        val root = json.parseToJsonElement(response.body()).jsonObject
        val failed = root["failed"]?.jsonPrimitive?.intOrNull
        val ts = root["ts"]?.jsonPrimitive?.content ?: server.ts
        val updates = (root["updates"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return VkLongPollResponse(ts, updates, failed)
    }

    suspend fun sendMessage(peerId: Long, text: String, keyboard: JsonObject? = null): Long {
        val params = mutableMapOf(
            "peer_id" to peerId.toString(),
            "random_id" to (System.nanoTime() and 0x7FFFFFFF).toString(),
            "message" to text,
        )
        keyboard?.let { params["keyboard"] = it.toString() }
        val response = call("messages.send", params)
        return response.jsonPrimitive.content.toLong()
    }

    suspend fun editMessage(peerId: Long, messageId: Long, text: String, keyboard: JsonObject? = null) {
        val params = mutableMapOf(
            "peer_id" to peerId.toString(),
            "message_id" to messageId.toString(),
            "message" to text,
        )
        keyboard?.let { params["keyboard"] = it.toString() }
        call("messages.edit", params)
    }

    /** Callback events only carry the per-conversation id of the message they came from. */
    suspend fun editConversationMessage(peerId: Long, conversationMessageId: Long, text: String, keyboard: JsonObject) {
        call(
            "messages.edit",
            mapOf(
                "peer_id" to peerId.toString(),
                "conversation_message_id" to conversationMessageId.toString(),
                "message" to text,
                "keyboard" to keyboard.toString(),
            ),
        )
    }

    suspend fun answerEvent(eventId: String, userId: Long, peerId: Long) {
        call(
            "messages.sendMessageEventAnswer",
            mapOf(
                "event_id" to eventId,
                "user_id" to userId.toString(),
                "peer_id" to peerId.toString(),
            ),
        )
    }

    suspend fun messagesAllowed(userId: Long): Boolean {
        val result = call(
            "messages.isMessagesFromGroupAllowed",
            mapOf("group_id" to groupId.toString(), "user_id" to userId.toString()),
        )
        return runCatching { result.jsonObject["is_allowed"]?.jsonPrimitive?.intOrNull == 1 }
            .getOrElse { result.jsonPrimitive.intOrNull == 1 }
    }

    private suspend fun call(method: String, params: Map<String, String>): JsonElement {
        val body = (params + ("access_token" to token) + ("v" to version))
            .entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/method/$method"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        val root = json.parseToJsonElement(response.body()).jsonObject
        val error = root["error"] as? JsonObject
        if (error != null) {
            val code = error["error_code"]?.jsonPrimitive?.intOrNull ?: 0
            if (code == 6 || code == 9) throw VkRateLimited(3)
            throw VkException(error["error_msg"]?.jsonPrimitive?.content ?: "VK error $code")
        }
        return root["response"] ?: throw VkException("Empty VK response for $method")
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)

    companion object {
        fun keyboard(rows: List<List<Pair<String, JsonObject>>>): JsonObject = buildJsonObject {
            put("one_time", false)
            put("inline", true)
            put("buttons", buildJsonArray {
                rows.forEach { row ->
                    add(buildJsonArray {
                        row.forEach { (label, payload) ->
                            add(buildJsonObject {
                                put("action", buildJsonObject {
                                    put("type", "callback")
                                    put("label", label)
                                    put("payload", payload)
                                })
                            })
                        }
                    })
                }
            })
        }

        fun payload(action: String, challengeId: String): JsonObject = buildJsonObject {
            put("a", action)
            put("c", challengeId)
        }

        fun emptyKeyboard(): JsonObject = buildJsonObject { put("buttons", buildJsonArray { }) }
    }
}

