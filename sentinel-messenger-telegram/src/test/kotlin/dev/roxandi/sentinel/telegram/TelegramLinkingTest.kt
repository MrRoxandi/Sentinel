// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.telegram

import dev.roxandi.sentinel.api.channel.LinkingFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TelegramLinkingTest {
    @Test
    fun `matching names use the bot returned by getMe regardless of case`() {
        for (configured in listOf("ServerBot", "serverbot")) {
            val flow = telegramLinking(configured, "ServerBot")
            assertEquals("https://t.me/ServerBot?start=ABC123", flow.deepLink?.invoke("ABC123"))
        }
    }

    @Test
    fun `unverified names only offer manual linking`() {
        val manual = LinkingFlow.CodeFromGame("link.code")
        assertEquals(manual, telegramLinking("AnotherBot", "ServerBot"))
        assertEquals(manual, telegramLinking("MyServerGuardBot", "ServerBot"))
        assertEquals(manual, telegramLinking("ReplaceWithYourBot", "ServerBot"))
        assertEquals(manual, telegramLinking("ServerBot", null))
        assertEquals(manual, telegramLinking("", "ServerBot"))
        assertEquals(manual, telegramLinking(" ", " "))
    }
}
