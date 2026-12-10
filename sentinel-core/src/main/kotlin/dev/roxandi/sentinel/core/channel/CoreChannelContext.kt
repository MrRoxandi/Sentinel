// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.channel

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.api.channel.PlayerSession
import dev.roxandi.sentinel.api.channel.LoginHistoryEntry
import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStorage
import dev.roxandi.sentinel.api.channel.SecretBox
import java.net.http.HttpClient
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope

/** Storage for channel key-value data; addon channels use it later. */
object EmptyChannelStorage : ChannelStorage {
    override suspend fun get(account: ChannelAccount, key: String): String? = null
    override suspend fun put(account: ChannelAccount, key: String, value: String) = Unit
    override suspend fun remove(account: ChannelAccount, key: String) = Unit
    override suspend fun markUsedOnce(account: ChannelAccount, key: String, value: String): Boolean = true
}

/**
 * AES/GCM with a random key in `secret.key`.
 *
 * Channel secrets (TOTP seeds) must never be stored in plain text; the key file is created
 * once and never leaves the data directory.
 */
class FileSecretBox(private val keyFile: Path) : SecretBox {
    private val key: SecretKeySpec by lazy {
        val bytes = if (java.nio.file.Files.exists(keyFile)) {
            java.nio.file.Files.readAllBytes(keyFile)
        } else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }.also {
                java.nio.file.Files.createDirectories(keyFile.parent)
                java.nio.file.Files.write(keyFile, it)
            }
        }
        SecretKeySpec(bytes, "AES")
    }

    override fun encrypt(plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + encrypted)
    }

    override fun decrypt(cipherText: String): String {
        val bytes = Base64.getDecoder().decode(cipherText)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }
}

/** Everything a channel gets from the core, wired to the running services. */
class CoreChannelContext(
    override val scope: CoroutineScope,
    override val dataDirectory: Path,
    override val storage: ChannelStorage,
    override val secrets: SecretBox,
    override val http: HttpClient,
    private val submit: (ChallengeId, ChannelAccount, Decision) -> Unit,
    private val submitSecond: (ChallengeId, ChannelAccount, Decision) -> Unit,
    private val complete: suspend (String, ChannelAccount, String) -> LinkResult,
    private val createCode: suspend (ChannelAccount, String, String) -> String?,
    private val accounts: suspend (ChannelAccount) -> List<PlayerRef>,
    private val findPlayer: suspend (String) -> PlayerRef?,
    private val sessions: suspend (PlayerRef) -> List<PlayerSession>,
    private val revoke: suspend (PlayerRef) -> Int,
    private val unlink: suspend (PlayerRef, ChannelId) -> Boolean,
    private val notifications: suspend (PlayerRef, ChannelId, Boolean) -> Boolean,
    private val recovery: suspend (PlayerRef) -> List<String>,
    private val history: suspend (PlayerRef, Int) -> List<LoginHistoryEntry>,
    private val freeze: suspend (PlayerRef, Boolean, String?, String?) -> Boolean,
    private val snapshot: suspend (PlayerRef) -> LinkedRoleSnapshot,
    private val reportLogin: suspend (java.util.UUID, ChannelAccount) -> Boolean,
) : ChannelContext {
    override suspend fun reportUnrecognizedLogin(player: java.util.UUID, from: ChannelAccount): Boolean =
        reportLogin(player, from)

    override fun submitDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) =
        submit(challengeId, from, decision)

    override fun submitSecondDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) =
        submitSecond(challengeId, from, decision)

    override suspend fun completeLink(code: String, from: ChannelAccount, displayName: String): LinkResult =
        complete(code, from, displayName)

    override suspend fun createLinkCode(from: ChannelAccount, displayName: String, minecraftName: String): String? =
        createCode(from, displayName, minecraftName)

    override suspend fun accountsFor(external: ChannelAccount): List<PlayerRef> = accounts(external)
    override suspend fun findPlayer(name: String): PlayerRef? = findPlayer(name)
    override suspend fun sessions(player: PlayerRef): List<PlayerSession> = sessions(player)
    override suspend fun revokeSessions(player: PlayerRef): Int = revoke(player)
    override suspend fun unlink(player: PlayerRef, channel: ChannelId): Boolean = unlink(player, channel)

    override suspend fun setNotifications(player: PlayerRef, channel: ChannelId, enabled: Boolean): Boolean =
        notifications(player, channel, enabled)

    override suspend fun issueRecoveryCodes(player: PlayerRef): List<String> = recovery(player)

    override suspend fun setFrozen(player: PlayerRef, frozen: Boolean, reason: String?, actor: String?): Boolean =
        freeze(player, frozen, reason, actor)

    override suspend fun history(player: PlayerRef, limit: Int): List<LoginHistoryEntry> =
        history(player, limit)

    override suspend fun linkedRoleSnapshot(player: PlayerRef): LinkedRoleSnapshot = snapshot(player)
}





