// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelMessage
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.api.channel.LinkingFlow
import dev.roxandi.sentinel.core.config.ChannelsConfig
import dev.roxandi.sentinel.core.config.DiscordSettings
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.TelegramSettings
import dev.roxandi.sentinel.core.config.VkSettings
import dev.roxandi.sentinel.core.locale.MessageLoader
import dev.roxandi.sentinel.core.messenger.ChannelRegistry
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.LinkRecord
import java.nio.file.Path
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class SetupTest {
    private val player = PlayerId(UUID.randomUUID())
    private val link = LinkRecord(UUID.randomUUID(), player, ChannelId.DISCORD, "42", "Alice", true, Instant.EPOCH)
    private var links = listOf(link)
    private var locale: suspend (PlayerId) -> String = { "ru" }
    private var lookup: suspend (PlayerId) -> List<LinkRecord> = {
        assertEquals(player, it)
        links
    }
    private var held = false
    private var config = ChannelsConfig()
    private var bots = MessengersConfig(
        DiscordSettings(enabled = true, token = "configured"),
        TelegramSettings(enabled = true, token = "configured"),
        VkSettings(enabled = true, token = "configured"),
    )
    private val registry = ChannelRegistry()
    private val sent = mutableListOf<Pair<ChannelAccount, ChannelMessage>>()
    private var send: suspend () -> Unit = {}

    private fun register(id: ChannelId = ChannelId.DISCORD, notifications: Boolean = true) {
        registry.register(object : AuthChannel {
            override val id = id
            override val capabilities = if (notifications) setOf(Capability.NOTIFICATIONS) else emptySet()
            override val linking = LinkingFlow.CodeFromGame("unused")
            override suspend fun start(ctx: ChannelContext) = Unit
            override suspend fun stop() = Unit
            override fun status() = ChannelStatus.READY
            override suspend fun notify(to: ChannelAccount, message: ChannelMessage) {
                sent += to to message
                send()
            }
        })
    }

    private suspend fun setup(vararg args: String, caller: PlayerId? = player) = Setup.run(
        args.toList(), caller, config, bots, registry, { held }, lookup, locale,
    )

    @Test
    fun `only explicit test after one built-in messenger can request a message`() = runTest {
        register()
        locale = { error("Inspection should not read the account locale") }
        assertEquals("setup.choose", setup().key)
        for (invalid in listOf("test", "totp", "other:bot", "discord 42", "discord test Bob", "discord test test")) {
            assertEquals(ChannelMessage("setup.usage"), setup(*invalid.split(" ").toTypedArray()))
        }
        assertEquals("setup.ready", setup("discord").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `disabled and missing credentials guide configuration without exposing values`() = runTest {
        register()
        config = ChannelsConfig(disabled = setOf(ChannelId.DISCORD))
        assertEquals("setup.disabled", setup("discord", "test").key)
        config = ChannelsConfig(order = listOf(ChannelId.TELEGRAM))
        assertEquals("setup.disabled", setup("discord").key)
        config = ChannelsConfig()
        bots = MessengersConfig(telegram = TelegramSettings(enabled = true, token = " "))
        for (channel in listOf("discord", "telegram", "vk")) {
            val result = setup(channel, "test")
            assertEquals("setup.configure", result.key)
            assertEquals("\${SENTINEL_${channel.uppercase()}_TOKEN}", result.placeholders["env"])
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `both shipped locales show a safe environment reference and plain test text`(@TempDir dir: Path) = runTest {
        val messages = MessageLoader.load(dir)
        bots = MessengersConfig()
        for (locale in listOf("en", "ru")) {
            assertTrue(messages.plain(locale, "command.usage.admin").contains("setup"))
            for ((channel, fields) in mapOf(
                "discord" to listOf("guilds", "allowed-guilds"),
                "telegram" to listOf("bot-username", "@"),
                "vk" to listOf("group-id"),
            )) {
                val step = setup(channel)
                val guidance = messages.render(locale, step.key, step.placeholders).toString()
                assertTrue(guidance.contains("\${SENTINEL_${channel.uppercase()}_TOKEN}"))
                for (field in fields) assertTrue(guidance.contains(field), "$locale: missing $field")
            }
            val text = messages.plain(locale, "setup.message")
            assertTrue(text.contains(if (locale == "en") "test" else "тест", ignoreCase = true))
        }
    }

    @Test
    fun `missing starting failed and notification-incapable channels cannot send`() = runTest {
        assertEquals("setup.unavailable", setup("discord", "test").key)
        register()
        registry.starting(ChannelId.DISCORD)
        assertEquals("setup.unavailable", setup("discord", "test").key)
        registry.started(ChannelId.DISCORD, false)
        assertEquals("setup.unavailable", setup("discord", "test").key)
        register(ChannelId.TELEGRAM, notifications = false)
        assertEquals("setup.unavailable", setup("telegram", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `console can inspect only and held players cannot use setup`() = runTest {
        register()
        assertEquals("setup.console", setup("discord", caller = null).key)
        assertEquals("command.player-only", setup("discord", "test", caller = null).key)
        held = true
        assertEquals("waiting.command-blocked", setup().key)
        assertEquals("waiting.command-blocked", setup("discord", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `slow storage and a new hold during lookup block the request`() = runTest {
        register()
        lookup = { awaitCancellation() }
        assertEquals("setup.failed", setup("discord", "test").key)
        lookup = {
            held = true
            links
        }
        assertEquals("waiting.command-blocked", setup("discord", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `unlink during locale lookup prevents sending to the former recipient`() = runTest {
        register()
        locale = {
            links = emptyList()
            "ru"
        }
        assertEquals("setup.link", setup("discord", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `missing wrong-owner wrong-channel and muted links cannot receive tests`() = runTest {
        register()
        links = emptyList()
        assertEquals("setup.link", setup("discord").key)
        links = listOf(link.copy(player = PlayerId(UUID.randomUUID())), link.copy(channel = ChannelId.VK))
        assertEquals("setup.link", setup("discord", "test").key)
        links = listOf(link.copy(notify = false))
        assertEquals("setup.muted", setup("discord", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `group chats and invalid peers are never used as private recipients`() = runTest {
        register(ChannelId.VK)
        register(ChannelId.TELEGRAM)
        for (peer in listOf("2000000000", "2000000001", "0", "-1", "invalid")) {
            links = listOf(link.copy(channel = ChannelId.VK, externalId = peer))
            assertEquals("setup.private", setup("vk", "test").key)
        }
        links = listOf(link.copy(channel = ChannelId.TELEGRAM, externalId = "-100123"))
        assertEquals("setup.private", setup("telegram", "test").key)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `test requests only a localized plain notification for the callers selected link`() = runTest {
        register(ChannelId.VK)
        links = listOf(link, link.copy(channel = ChannelId.VK, externalId = "123"))
        assertEquals("setup.requested", setup("vk", "test").key)
        assertEquals(
            listOf(ChannelAccount(ChannelId.VK, "123") to ChannelMessage("setup.message", locale = Locale.forLanguageTag("ru"))),
            sent,
        )
    }

    @Test
    fun `failed or timed out delivery is not reported as requested and cancellation propagates`() = runTest {
        register()
        send = { error("provider detail") }
        assertEquals("setup.failed", setup("discord", "test").key)
        send = { awaitCancellation() }
        assertEquals("setup.failed", setup("discord", "test").key)
        send = { throw CancellationException() }
        try {
            setup("discord", "test")
            error("Cancellation swallowed")
        } catch (_: CancellationException) {
            assertEquals(3, sent.size)
        }
    }
}
