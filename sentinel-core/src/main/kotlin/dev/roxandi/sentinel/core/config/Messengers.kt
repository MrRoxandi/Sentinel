// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.nio.file.Path
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

data class LinkedRolesSettings(
    val enabled: Boolean = false,
    val clientSecret: String = "",
    /** Must match the redirect URI registered in the Discord application exactly. */
    val redirectUri: String = "",
    val callbackEnabled: Boolean = false,
    val bind: String = "127.0.0.1",
    val port: Int = 9200,
)

data class DiscordSettings(
    val enabled: Boolean = false,
    val token: String = "",
    val commandScope: String = "guilds",
    val guilds: List<String> = emptyList(),
    /** Guilds from which linking and account changes are accepted; empty means any. */
    val allowedGuilds: Set<String> = emptySet(),
    val activityEnabled: Boolean = true,
    val activityType: String = "watching",
    val activityText: String = "logins",
    val auditChannel: String? = null,
    /** Text channel where second-admin approvals are posted. */
    val serviceChannel: String? = null,
    val adminRoles: Set<String> = emptySet(),
    val linkedRoles: LinkedRolesSettings = LinkedRolesSettings(),
)

data class TelegramSettings(
    val enabled: Boolean = false,
    val token: String = "",
    val botUsername: String = "",
    val auditChat: Long? = null,
    val apiUrl: String = "https://api.telegram.org",
)

data class VkSettings(
    val enabled: Boolean = false,
    val groupId: Long = 0,
    val token: String = "",
    val apiVersion: String = "5.199",
    val auditPeer: Long? = null,
)

data class MessengersConfig(
    val discord: DiscordSettings = DiscordSettings(),
    val telegram: TelegramSettings = TelegramSettings(),
    val vk: VkSettings = VkSettings(),
)

/** Reads `messengers.yml`; secrets support `${ENV}`. */
class MessengersConfigLoader(
    private val dataDir: Path,
    private val env: (String) -> String? = System::getenv,
) {
    fun load(): MessengersConfig {
        val file = dataDir.resolve("messengers.yml")
        if (!Files.exists(file)) return MessengersConfig()
        val root = YamlConfigurationLoader.builder().path(file).build().load()
        fun secret(path: String): String {
            val raw = root.node(*path.split('.').toTypedArray()).getString("") ?: ""
            val match = ENV.matchEntire(raw)
            return if (match == null) raw else env(match.groupValues[1]) ?: ""
        }

        val discord = root.node("discord")
        val telegram = root.node("telegram")
        val vk = root.node("vk")
        return MessengersConfig(
            discord = DiscordSettings(
                enabled = discord.node("enabled").getBoolean(false),
                token = secret("discord.token"),
                commandScope = discord.node("command-scope").getString("guilds") ?: "guilds",
                guilds = discord.node("guilds").childrenList().mapNotNull { it.getString() },
                allowedGuilds = discord.node("allowed-guilds").childrenList().mapNotNull { it.getString() }.toSet(),
                activityEnabled = discord.node("activity", "enabled").getBoolean(true),
                activityType = discord.node("activity", "type").getString("watching") ?: "watching",
                activityText = discord.node("activity", "text").getString("logins") ?: "logins",
                auditChannel = discord.node("audit-channel").getString()?.takeUnless { it.isBlank() },
                serviceChannel = discord.node("service-channel").getString()?.takeUnless { it.isBlank() },
                adminRoles = discord.node("admin-roles").childrenList().mapNotNull { it.getString() }.toSet(),
                linkedRoles = LinkedRolesSettings(
                    enabled = discord.node("linked-roles", "enabled").getBoolean(false),
                    clientSecret = secret("discord.linked-roles.client-secret"),
                    redirectUri = discord.node("linked-roles", "redirect-uri").getString("") ?: "",
                    callbackEnabled = discord.node("linked-roles", "callback", "enabled").getBoolean(false),
                    bind = discord.node("linked-roles", "callback", "bind").getString("127.0.0.1")
                        ?: "127.0.0.1",
                    port = discord.node("linked-roles", "callback", "port").getInt(9200),
                ),
            ),
            telegram = TelegramSettings(
                enabled = telegram.node("enabled").getBoolean(false),
                token = secret("telegram.token"),
                botUsername = telegram.node("bot-username").getString("") ?: "",
                auditChat = telegram.node("audit-chat").getString()?.toLongOrNull(),
                apiUrl = telegram.node("api-url").getString("https://api.telegram.org")
                    ?: "https://api.telegram.org",
            ),
            vk = VkSettings(
                enabled = vk.node("enabled").getBoolean(false),
                groupId = vk.node("group-id").getString("0")?.toLongOrNull() ?: 0,
                token = secret("vk.token"),
                apiVersion = vk.node("api-version").getString("5.199") ?: "5.199",
                auditPeer = vk.node("audit-peer").getString()?.toLongOrNull(),
            ),
        )
    }

    private companion object {
        val ENV = Regex("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}")
    }
}



