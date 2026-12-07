// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.telegram

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.future.await
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
data class TgParameters(@SerialName("retry_after") val retryAfter: Int? = null)

@Serializable
data class TgResponse<T>(
    val ok: Boolean,
    val result: T? = null,
    val description: String? = null,
    @SerialName("error_code") val errorCode: Int? = null,
    val parameters: TgParameters? = null,
)

@Serializable
data class TgUser(
    val id: Long,
    val username: String? = null,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("language_code") val languageCode: String? = null,
)

@Serializable
data class TgChat(val id: Long)

@Serializable
data class TgMessage(
    @SerialName("message_id") val messageId: Long,
    val chat: TgChat,
    val from: TgUser? = null,
    val text: String? = null,
)

@Serializable
data class TgCallbackQuery(
    val id: String,
    val from: TgUser,
    val data: String? = null,
    val message: TgMessage? = null,
)

@Serializable
data class TgUpdate(
    @SerialName("update_id") val updateId: Long,
    val message: TgMessage? = null,
    @SerialName("callback_query") val callbackQuery: TgCallbackQuery? = null,
)

class TelegramRateLimited(val retryAfterSeconds: Int) : RuntimeException("Telegram rate limit")

class TelegramException(message: String) : RuntimeException(message)

/** Thin Bot API client; only the methods Sentinel needs. */
class TelegramApi(
    private val baseUrl: String,
    private val token: String,
    http: HttpClient? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private val http: HttpClient = http ?: HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .apply { dev.roxandi.sentinel.core.net.Proxies.fromEnvironment()?.let { proxy(it.selector()) } }
        .build()

    suspend fun getMe(): TgUser = call("getMe", buildJsonObject { }, TgUser.serializer())

    suspend fun getUpdates(offset: Long, timeoutSeconds: Int): List<TgUpdate> = call(
        "getUpdates",
        buildJsonObject {
            put("offset", offset)
            put("timeout", timeoutSeconds)
            putJsonArray("allowed_updates") {
                add(kotlinx.serialization.json.JsonPrimitive("message"))
                add(kotlinx.serialization.json.JsonPrimitive("callback_query"))
            }
        },
        ListSerializer(TgUpdate.serializer()),
    )

    suspend fun sendMessage(
        chatId: String,
        text: String,
        keyboard: List<List<Pair<String, String>>>? = null,
    ): TgMessage = call(
        "sendMessage",
        buildJsonObject {
            put("chat_id", chatId)
            put("text", text)
            put("disable_web_page_preview", true)
            keyboard?.let { put("reply_markup", inlineKeyboard(it)) }
        },
        TgMessage.serializer(),
    )

    suspend fun editMessageText(
        chatId: String,
        messageId: Long,
        text: String,
        keyboard: List<List<Pair<String, String>>>? = null,
    ) = call(
        "editMessageText",
        buildJsonObject {
            put("chat_id", chatId)
            put("message_id", messageId)
            put("text", text)
            put("disable_web_page_preview", true)
            put("reply_markup", inlineKeyboard(keyboard.orEmpty()))
        },
        JsonElement.serializer(),
    )

    suspend fun answerCallbackQuery(callbackId: String, text: String? = null) = call(
        "answerCallbackQuery",
        buildJsonObject {
            put("callback_query_id", callbackId)
            text?.let { put("text", it) }
        },
        JsonElement.serializer(),
    )

    suspend fun deleteWebhook() = call(
        "deleteWebhook",
        buildJsonObject { put("drop_pending_updates", false) },
        JsonElement.serializer(),
    )

    suspend fun setMyCommands(commands: List<Pair<String, String>>) = call(
        "setMyCommands",
        buildJsonObject {
            putJsonArray("commands") {
                commands.forEach { (name, description) ->
                    addJsonObject {
                        put("command", name)
                        put("description", description)
                    }
                }
            }
        },
        JsonElement.serializer(),
    )

    private suspend fun <T> call(
        method: String,
        body: JsonObject,
        resultSerializer: KSerializer<T>,
    ): T {
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/bot$token/$method"))
            .timeout(Duration.ofSeconds(65))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        val response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        val root = json.parseToJsonElement(response.body())
        val envelope = json.decodeFromJsonElement(TgResponse.serializer(resultSerializer), root)
        if (!envelope.ok) {
            if (envelope.errorCode == 429) {
                throw TelegramRateLimited(envelope.parameters?.retryAfter ?: 3)
            }
            throw TelegramException(envelope.description ?: "Telegram error ${envelope.errorCode}")
        }
        return envelope.result ?: throw TelegramException("Empty result for $method")
    }

    private fun inlineKeyboard(rows: List<List<Pair<String, String>>>): JsonObject = buildJsonObject {
        putJsonArray("inline_keyboard") {
            rows.forEach { row ->
                addJsonArray {
                    row.forEach { (label, data) ->
                        addJsonObject {
                            put("text", label)
                            put("callback_data", data)
                        }
                    }
                }
            }
        }
    }
}


