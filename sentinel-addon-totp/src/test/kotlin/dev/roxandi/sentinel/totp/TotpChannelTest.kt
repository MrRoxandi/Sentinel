// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.totp

import dev.roxandi.sentinel.testkit.FakeChannelContext
import dev.roxandi.sentinel.testkit.FakeSetupScope
import dev.roxandi.sentinel.testkit.InMemoryChannelStorage
import dev.roxandi.sentinel.api.channel.LinkingFlow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TotpChannelTest {

    private class MovableClock(var seconds: Long) : Clock() {
        override fun instant(): Instant = Instant.ofEpochSecond(seconds)
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val rfcSecret = "12345678901234567890".toByteArray()

    @Test
    fun `codes match the RFC 6238 vectors`() {
        assertEquals("287082", codeAt(rfcSecret, 59L / 30))
        assertEquals("081804", codeAt(rfcSecret, 1111111109L / 30))
        assertEquals("353130", codeAt(rfcSecret, 20000000000L / 30))
        assertTrue(unbase32(base32(rfcSecret)).contentEquals(rfcSecret))
    }

    @Test
    fun `setup stores a sealed secret and every code works once`() = runBlocking {
        val clock = MovableClock(1_000_000)
        val channel = TotpChannel(clock)
        val ctx = FakeChannelContext(this)
        channel.start(ctx)
        fun codeNow(secret: String) = codeAt(unbase32(secret), clock.seconds / 30)

        val setup = (channel.linking as LinkingFlow.InGameSetup).setup
        val scope = FakeSetupScope { codeNow(it.texts.single()) }
        val account = setup(scope)!!
        val secret = scope.texts.single()
        assertTrue(scope.qrs.last().startsWith("otpauth://totp/Minecraft:Steve?secret=$secret"))
        assertFalse((ctx.storage as InMemoryChannelStorage).entries.values.any { secret in it })

        assertFalse(channel.verifyCode(account, codeNow(secret)), "the setup code is already spent")
        clock.seconds += 30
        val code = codeNow(secret)
        assertTrue(channel.verifyCode(account, code))
        assertFalse(channel.verifyCode(account, code))
        clock.seconds += 120
        assertFalse(channel.verifyCode(account, code), "expired")
    }

    @Test
    fun `a wrong setup code links nothing`() = runBlocking {
        val channel = TotpChannel(MovableClock(1_000_000))
        val ctx = FakeChannelContext(this)
        channel.start(ctx)

        assertNull((channel.linking as LinkingFlow.InGameSetup).setup(FakeSetupScope { "000000x" }))
        assertTrue((ctx.storage as InMemoryChannelStorage).entries.isEmpty())
    }
}
