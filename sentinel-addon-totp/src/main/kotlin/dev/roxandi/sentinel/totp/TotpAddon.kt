// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.totp

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.addon.API_VERSION
import dev.roxandi.sentinel.api.addon.AddonInfo
import dev.roxandi.sentinel.api.addon.SentinelAddon
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.api.channel.InGameSetupScope
import dev.roxandi.sentinel.api.channel.LinkingFlow
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@AddonInfo(id = "totp", version = dev.roxandi.sentinel.SENTINEL_VERSION, apiVersion = API_VERSION, authors = ["Roxandi"])
class TotpAddon : SentinelAddon {
    override fun channels(): List<AuthChannel> = listOf(TotpChannel())
}

/** RFC 6238 with the defaults every authenticator app supports: SHA-1, 6 digits, 30 seconds. */
class TotpChannel(private val clock: Clock = Clock.systemUTC()) : AuthChannel {
    override val id: ChannelId = ChannelId.TOTP
    override val capabilities: Set<Capability> = setOf(Capability.CODE_VERIFICATION)
    override val linking: LinkingFlow = LinkingFlow.InGameSetup(::setup)

    @Volatile
    private var context: ChannelContext? = null
    private val verifying = Mutex()

    override suspend fun start(ctx: ChannelContext) {
        context = ctx
    }

    override suspend fun stop() {
        context = null
    }

    override fun status(): ChannelStatus = if (context == null) ChannelStatus.DOWN else ChannelStatus.READY

    private suspend fun setup(scope: InGameSetupScope): ChannelAccount? {
        val ctx = context ?: return null
        val secret = ByteArray(SECRET_BYTES).also { SecureRandom().nextBytes(it) }
        val encoded = base32(secret)
        scope.showQr(
            "otpauth://totp/${encode(scope.serverName)}:${encode(scope.playerName)}" +
                "?secret=$encoded&issuer=${encode(scope.serverName)}",
        )
        scope.showText(encoded)
        val code = scope.askCode("") ?: return null
        val step = matchingStep(secret, code) ?: return null

        val account = ChannelAccount(id, scope.playerId.toString())
        ctx.storage.put(account, SECRET_KEY, ctx.secrets.encrypt(encoded))
        ctx.storage.put(account, STEP_KEY, step.toString())
        return account
    }

    override suspend fun verifyCode(account: ChannelAccount, code: String): Boolean {
        val ctx = context ?: return false
        // ponytail: one lock for all accounts and per node; an atomic compare-and-set in
        // ChannelStorage if two proxies must reject the same code in the same instant.
        return verifying.withLock {
            val sealed = ctx.storage.get(account, SECRET_KEY) ?: return@withLock false
            val step = matchingStep(unbase32(ctx.secrets.decrypt(sealed)), code) ?: return@withLock false
            // A code is spent together with every older one, so a shoulder-surfed code is useless.
            val last = ctx.storage.get(account, STEP_KEY)?.toLongOrNull() ?: 0
            if (step <= last) return@withLock false
            ctx.storage.put(account, STEP_KEY, step.toString())
            true
        }
    }

    /** The time step [code] belongs to, allowing one step of clock drift either way. */
    private fun matchingStep(secret: ByteArray, code: String): Long? {
        val typed = code.filterNot { it.isWhitespace() }.toByteArray()
        val now = clock.instant().epochSecond / STEP_SECONDS
        return (now - 1..now + 1).firstOrNull { MessageDigest.isEqual(codeAt(secret, it).toByteArray(), typed) }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    private companion object {
        const val SECRET_BYTES = 20
        const val STEP_SECONDS = 30L
        const val SECRET_KEY = "secret"
        const val STEP_KEY = "step"
    }
}

private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

internal fun codeAt(secret: ByteArray, step: Long): String {
    val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
    val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array())
    val offset = hash.last().toInt() and 0x0f
    val binary = ByteBuffer.wrap(hash, offset, 4).int and 0x7fffffff
    return (binary % 1_000_000).toString().padStart(6, '0')
}

internal fun base32(bytes: ByteArray): String = buildString {
    var buffer = 0
    var bits = 0
    for (byte in bytes) {
        buffer = (buffer shl 8) or (byte.toInt() and 0xff)
        bits += 8
        while (bits >= 5) {
            bits -= 5
            append(BASE32[(buffer shr bits) and 31])
        }
    }
    if (bits > 0) append(BASE32[(buffer shl (5 - bits)) and 31])
}

internal fun unbase32(text: String): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    var buffer = 0
    var bits = 0
    for (char in text) {
        buffer = (buffer shl 5) or BASE32.indexOf(char)
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out.write(buffer shr bits)
        }
    }
    return out.toByteArray()
}
