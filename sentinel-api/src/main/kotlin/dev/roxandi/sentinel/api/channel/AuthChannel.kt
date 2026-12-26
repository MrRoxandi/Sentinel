// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api.channel

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginNotice
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.api.PromptOutcome
import java.net.http.HttpClient
import java.nio.file.Path
import java.util.Locale
import kotlinx.coroutines.CoroutineScope

/** What a channel can do; the core only asks for declared capabilities. */
enum class Capability {
    /** Delivers a login card and reports the decision through [ChannelContext.submitDecision]. */
    PUSH_APPROVAL,

    /** The player types a code instead of pressing a button: TOTP, e-mail OTP. */
    CODE_VERIFICATION,

    /** Can receive login notices and recovery codes. */
    NOTIFICATIONS,

    /** Lists and revokes sessions from inside the channel. */
    SELF_SERVICE,

    /** Accepts audit events. */
    AUDIT_SINK,
}

enum class ChannelStatus {
    CONNECTING,
    READY,
    DEGRADED,
    DOWN,
}

/** How an account of this channel is linked to a game account. */
sealed interface LinkingFlow {

    /** The player gets a code in game and sends it to the channel. */
    data class CodeFromGame(
        val instructionKey: String,
        val deepLink: ((String) -> String)? = null,
    ) : LinkingFlow

    /** The channel sets itself up in game: a TOTP secret shown as a QR and the first code. */
    data class InGameSetup(val setup: suspend (InGameSetupScope) -> ChannelAccount?) : LinkingFlow
}

/** In-game side of [LinkingFlow.InGameSetup]. */
interface InGameSetupScope {
    val playerId: java.util.UUID
    val playerName: String
    val serverName: String

    fun showText(text: String)

    fun showQr(content: String)

    /** Returns null when the player cancels or the dialog times out. */
    suspend fun askCode(question: String): String?
}

/** A message a channel renders in its own style. */
data class LoginHistoryEntry(
    val at: java.time.Instant,
    val action: String,
    val actor: String,
    val address: String?,
)

data class SecondApprovalPrompt(
    val challengeId: ChallengeId,
    val player: String,
    val maskedAddress: String,
    val server: String?,
    val client: String?,
    val expiresAt: java.time.Instant,
    val requestedBy: ChannelAccount,
    val locale: Locale,
)

data class ChannelMessage(
    val key: String,
    val placeholders: Map<String, String> = emptyMap(),
    val locale: Locale? = null,
)

sealed interface LinkResult {
    data class Linked(
        val account: ChannelAccount,
        val recoveryCodes: List<String> = emptyList(),
    ) : LinkResult

    data object InvalidCode : LinkResult
    data object Busy : LinkResult
    data object LimitReached : LinkResult
    data class AlreadyLinked(val player: java.util.UUID) : LinkResult
}

/** One active session as shown in a channel's self-service menu. */
data class PlayerSession(
    val id: String,
    val network: String,
    val trusted: Boolean,
    val lastSeenAt: java.time.Instant,
)

/** Values Sentinel publishes to a Discord role connection. */
data class LinkedRoleSnapshot(
    val linked: Boolean,
    val linkedSince: java.time.Instant?,
    val activeSessions: Int,
    val frozen: Boolean,
)

/** Per-account key-value storage for addon channels. */
interface ChannelStorage {
    suspend fun get(account: ChannelAccount, key: String): String?
    suspend fun put(account: ChannelAccount, key: String, value: String)
    suspend fun remove(account: ChannelAccount, key: String)

    /** Stores [value] unless it is already stored; returns false when it was a replay. */
    suspend fun markUsedOnce(account: ChannelAccount, key: String, value: String): Boolean
}

/** Encrypts channel secrets (TOTP seeds) with the instance key. */
interface SecretBox {
    fun encrypt(plain: String): String
    fun decrypt(cipher: String): String
}

/** Everything the core gives a channel. */
interface ChannelContext {
    /** Cancelled when the channel is unloaded. */
    val scope: CoroutineScope
    val dataDirectory: Path
    val storage: ChannelStorage
    val secrets: SecretBox

    /** Shared client with timeouts; channels must not create their own pools. */
    val http: HttpClient

    /** The only path to a decision: the core checks that [from] is linked to the player. */
    fun submitDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision)

    /** A second admin answers an approval request in a service channel. */
    fun submitSecondDecision(challengeId: ChallengeId, from: ChannelAccount, decision: Decision)

    suspend fun completeLink(code: String, from: ChannelAccount, displayName: String): LinkResult

    /** Creates a code to type in game; null when the Minecraft name is unknown. */
    suspend fun createLinkCode(from: ChannelAccount, displayName: String, minecraftName: String): String?

    suspend fun accountsFor(external: ChannelAccount): List<PlayerRef>

    suspend fun findPlayer(name: String): PlayerRef?

    suspend fun sessions(player: PlayerRef): List<PlayerSession>

    suspend fun revokeSessions(player: PlayerRef): Int

    suspend fun unlink(player: PlayerRef, channel: ChannelId): Boolean

    suspend fun setNotifications(player: PlayerRef, channel: ChannelId, enabled: Boolean): Boolean

    suspend fun issueRecoveryCodes(player: PlayerRef): List<String>

    /** Self-service freeze; a frozen account cannot log in. */
    suspend fun setFrozen(player: PlayerRef, frozen: Boolean, reason: String? = null, actor: String? = null): Boolean

    suspend fun history(player: PlayerRef, limit: Int = 20): List<LoginHistoryEntry>

    suspend fun linkedRoleSnapshot(player: PlayerRef): LinkedRoleSnapshot

    /**
     * "It wasn't me" on a [LoginNotice]: freezes [player] when [from] is linked to it.
     * False when it is not; then nothing changes.
     */
    suspend fun reportUnrecognizedLogin(player: java.util.UUID, from: ChannelAccount): Boolean = false
}

/** Only Temporary guarantees the provider did not accept the request and a retry is safe. */
sealed interface DeliveryResult {
    data class Accepted(val ref: DeliveryRef) : DeliveryResult
    data class Temporary(val retryAfterMillis: Long = 0) : DeliveryResult
    data object Permanent : DeliveryResult
    data object Unknown : DeliveryResult
}

/**
 * Any way to confirm a login. Built-in messengers implement the same contract as addons
 * and have no extra privileges.
 */
interface AuthChannel {
    val id: ChannelId
    val capabilities: Set<Capability>
    val linking: LinkingFlow

    suspend fun start(ctx: ChannelContext)
    suspend fun stop()
    fun status(): ChannelStatus

    suspend fun deliver(to: ChannelAccount, prompt: LoginPrompt): DeliveryRef? = null
    suspend fun deliverCard(to: ChannelAccount, prompt: LoginPrompt): DeliveryResult = try {
        deliver(to, prompt)?.let { DeliveryResult.Accepted(it) } ?: DeliveryResult.Permanent
    } catch (e: java.net.ConnectException) {
        DeliveryResult.Temporary()
    } catch (e: java.io.IOException) {
        DeliveryResult.Unknown
    }

    /** Return false when the card needs replacing. Throw if the edit was ambiguous. */
    suspend fun refresh(ref: DeliveryRef, prompt: LoginPrompt): Boolean = false

    /** Return only once the card is no longer actionable; throw to request later cleanup. */
    suspend fun conclude(ref: DeliveryRef, prompt: LoginPrompt, outcome: PromptOutcome) {}
    suspend fun verifyCode(account: ChannelAccount, code: String): Boolean = false
    suspend fun notify(to: ChannelAccount, message: ChannelMessage) {}

    /** A session let a login in from a new address; only asked of [Capability.NOTIFICATIONS]. */
    suspend fun deliverNotice(to: ChannelAccount, notice: LoginNotice) {}

    /** Sends an event to the channel's audit destination, when one is configured. */
    suspend fun audit(message: ChannelMessage) {}

    suspend fun sendSecondApproval(prompt: SecondApprovalPrompt): DeliveryRef? = null
    suspend fun closeSecondApproval(ref: DeliveryRef, outcome: PromptOutcome) {}
}



