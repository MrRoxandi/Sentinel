// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.link

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.channel.LinkResult
import dev.roxandi.sentinel.api.PlayerRef
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.AccountsPort
import dev.roxandi.sentinel.core.port.LinkCodesPort
import dev.roxandi.sentinel.core.port.LinkDirection
import dev.roxandi.sentinel.core.port.LinkCodeRecord
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.RecoveryCodesPort
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Linking in both directions and one-time recovery codes.
 *
 * Codes are stored as SHA-256 hashes with an expiry, so a restart or a second proxy keeps
 * them and a database dump does not leak usable codes.
 */
class LinkService(
    private val accounts: AccountsPort,
    private val links: LinksPort,
    private val codes: LinkCodesPort,
    private val recovery: RecoveryCodesPort,
    private val config: () -> SentinelConfig,
    private val clock: Clock = Clock.systemUTC(),
    private val random: SecureRandom = SecureRandom(),
) {

    /** Creates a code for the player to send to [channel]. */
    suspend fun createFromGame(player: PlayerId, channel: ChannelId): String = create(
        LinkDirection.GAME_TO_CHANNEL,
        player,
        channel,
        externalId = null,
        expectedName = null,
    )

    /** Creates a code for a channel account to type in game; null when the name is unknown. */
    suspend fun createFromChannel(
        channel: ChannelId,
        account: ChannelAccount,
        displayName: String,
        minecraftName: String,
    ): String? {
        val target = accounts.findByName(minecraftName) ?: return null
        return create(
            LinkDirection.CHANNEL_TO_GAME,
            target.player,
            channel,
            externalId = account.id,
            expectedName = displayName.take(16),
        )
    }

    /** A channel sends a code that came from the game. */
    suspend fun completeFromChannel(code: String, account: ChannelAccount, displayName: String): LinkResult {
        val record = codes.consume(hash(code), clock.instant()) ?: return LinkResult.InvalidCode
        if (record.direction != LinkDirection.GAME_TO_CHANNEL || record.channel != account.channel) {
            return LinkResult.InvalidCode
        }
        val player = record.player ?: return LinkResult.InvalidCode
        return linkPlayer(player, account, displayName)
    }

    /** The player types a code that was created inside a channel. */
    suspend fun completeFromGame(code: String, player: PlayerId, name: String): LinkResult {
        val record = codes.consume(hash(code), clock.instant()) ?: return LinkResult.InvalidCode
        if (record.direction != LinkDirection.CHANNEL_TO_GAME || record.player != player) {
            return LinkResult.InvalidCode
        }
        val externalId = record.externalId ?: return LinkResult.InvalidCode
        return linkPlayer(player, ChannelAccount(record.channel, externalId), name)
    }

    suspend fun accountsFor(account: ChannelAccount): List<PlayerRef> =
        links.findByExternal(account.channel, account.id).mapNotNull { link ->
            accounts.get(link.player)?.let { PlayerRef(it.player.value, it.name) }
        }

    suspend fun linkPlayer(player: PlayerId, account: ChannelAccount, displayName: String): LinkResult {
        val cfg = config()
        val outcome = links.link(
            player = player,
            channel = account.channel,
            externalId = account.id,
            displayName = displayName,
            maxPlayersPerAccount = cfg.linking.maxPlayersPerChannelAccount,
        )
        return when (outcome) {
            is dev.roxandi.sentinel.core.port.LinkOutcome.Created -> {
                val isFirst = links.forPlayer(player).size == 1
                val recoveryCodes = if (isFirst) issueRecoveryCodes(player) else emptyList()
                LinkResult.Linked(account, recoveryCodes)
            }

            dev.roxandi.sentinel.core.port.LinkOutcome.AlreadyLinked -> LinkResult.AlreadyLinked(player.value)
            dev.roxandi.sentinel.core.port.LinkOutcome.Busy -> LinkResult.Busy
            dev.roxandi.sentinel.core.port.LinkOutcome.LimitReached,
            dev.roxandi.sentinel.core.port.LinkOutcome.ChannelOccupied,
            -> LinkResult.LimitReached
        }
    }

    suspend fun unlink(player: PlayerId, channel: ChannelId): Boolean = links.unlink(player, channel)

    suspend fun setNotifications(player: PlayerId, channel: ChannelId, enabled: Boolean): Boolean =
        links.setNotify(player, channel, enabled)

    suspend fun issueRecoveryCodes(player: PlayerId): List<String> {
        val count = config().linking.recoveryCodes
        if (count <= 0) return emptyList()
        val plain = List(count) { randomCode(10) }
        recovery.replace(player, plain.map(::hash), clock.instant())
        return plain
    }

    suspend fun useRecoveryCode(player: PlayerId, code: String): Boolean =
        recovery.consume(player, hash(code), clock.instant())

    suspend fun remainingRecoveryCodes(player: PlayerId): Int = recovery.remaining(player)

    private suspend fun create(
        direction: LinkDirection,
        player: PlayerId,
        channel: ChannelId,
        externalId: String?,
        expectedName: String?,
    ): String {
        val cfg = config()
        val code = randomCode(cfg.linking.codeLength)
        val now = clock.instant()
        codes.purge(now)
        codes.insert(
            LinkCodeRecord(
                codeHash = hash(code),
                direction = direction,
                player = player,
                channel = channel,
                externalId = externalId,
                expectedName = expectedName,
                createdAt = now,
                expiresAt = now.plus(cfg.linking.codeTtl),
            ),
        )
        return code
    }

    private fun randomCode(length: Int): String = buildString(length) {
        repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }

    companion object {
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun hash(code: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(code.trim().uppercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun newCodeHash(code: String): String = hash(code)
    }
}


