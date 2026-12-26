// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.testkit

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.api.channel.ChannelContext
import dev.roxandi.sentinel.api.channel.ChannelStorage
import dev.roxandi.sentinel.api.channel.InGameSetupScope
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.channel.LinkedRoleSnapshot
import dev.roxandi.sentinel.api.channel.LoginHistoryEntry
import dev.roxandi.sentinel.api.channel.PlayerSession
import dev.roxandi.sentinel.api.channel.SecretBox
import java.net.http.HttpClient
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope

class InMemoryChannelStorage : ChannelStorage {
    val entries = ConcurrentHashMap<Pair<ChannelAccount, String>, String>()

    override suspend fun get(account: ChannelAccount, key: String): String? = entries[account to key]

    override suspend fun put(account: ChannelAccount, key: String, value: String) {
        entries[account to key] = value
    }

    override suspend fun remove(account: ChannelAccount, key: String) {
        entries.remove(account to key)
    }

    override suspend fun markUsedOnce(account: ChannelAccount, key: String, value: String): Boolean =
        entries.put(account to key, value) != value
}

/** Not encryption: marks the value so a test can assert a secret was never stored plain. */
object FakeSecretBox : SecretBox {
    override fun encrypt(plain: String): String = "sealed:" + plain.reversed()

    override fun decrypt(cipher: String): String {
        require(cipher.startsWith("sealed:")) { "not a sealed value" }
        return cipher.removePrefix("sealed:").reversed()
    }
}

/**
 * A [ChannelContext] without a server. Decisions are recorded; [players] backs the account
 * lookups and every other call answers as if nothing were there. Delegate with `by` to
 * override one of them.
 */
open class FakeChannelContext(
    override val scope: CoroutineScope,
    override val dataDirectory: Path = Path.of("."),
) : ChannelContext {
    override val storage: ChannelStorage = InMemoryChannelStorage()
    override val secrets: SecretBox = FakeSecretBox
    override val http: HttpClient by lazy { HttpClient.newHttpClient() }

    val players = mutableMapOf<ChannelAccount, List<PlayerRef>>()
    val decisions = mutableListOf<Triple<ChallengeId, ChannelAccount, Decision>>()
    val secondDecisions = mutableListOf<Triple<ChallengeId, ChannelAccount, Decision>>()

    override fun submitDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) {
        decisions += Triple(challengeId, from, decision)
    }

    override fun submitSecondDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision) {
        secondDecisions += Triple(challengeId, from, decision)
    }

    override suspend fun completeLink(code: String, from: ChannelAccount, displayName: String): LinkResult =
        LinkResult.InvalidCode

    override suspend fun createLinkCode(from: ChannelAccount, displayName: String, minecraftName: String): String? = null
    override suspend fun accountsFor(external: ChannelAccount): List<PlayerRef> = players[external].orEmpty()

    override suspend fun findPlayer(name: String): PlayerRef? =
        players.values.flatten().firstOrNull { it.name.equals(name, ignoreCase = true) }

    override suspend fun sessions(player: PlayerRef): List<PlayerSession> = emptyList()
    override suspend fun revokeSessions(player: PlayerRef): Int = 0
    override suspend fun unlink(player: PlayerRef, channel: ChannelId): Boolean = false
    override suspend fun setNotifications(player: PlayerRef, channel: ChannelId, enabled: Boolean): Boolean = false
    override suspend fun issueRecoveryCodes(player: PlayerRef): List<String> = emptyList()

    override suspend fun setFrozen(player: PlayerRef, frozen: Boolean, reason: String?, actor: String?): Boolean = false

    override suspend fun history(player: PlayerRef, limit: Int): List<LoginHistoryEntry> = emptyList()

    override suspend fun linkedRoleSnapshot(player: PlayerRef): LinkedRoleSnapshot =
        LinkedRoleSnapshot(linked = false, linkedSince = null, activeSessions = 0, frozen = false)

    /** "It wasn't me" presses that came from an account linked to the player in [players]. */
    val unrecognizedLogins = mutableListOf<Pair<UUID, ChannelAccount>>()

    override suspend fun reportUnrecognizedLogin(player: UUID, from: ChannelAccount): Boolean {
        if (players[from].orEmpty().none { it.player == player }) return false
        unrecognizedLogins += player to from
        return true
    }
}

/** The player side of an in-game setup: [answer] sees what was shown and types a code. */
class FakeSetupScope(
    override val playerId: UUID = UUID.randomUUID(),
    override val playerName: String = "Steve",
    override val serverName: String = "Minecraft",
    private val answer: (FakeSetupScope) -> String?,
) : InGameSetupScope {
    val texts = mutableListOf<String>()
    val qrs = mutableListOf<String>()

    override fun showText(text: String) {
        texts += text
    }

    override fun showQr(content: String) {
        qrs += content
    }

    override suspend fun askCode(question: String): String? = answer(this)
}
