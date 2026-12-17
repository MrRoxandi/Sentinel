// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.messenger

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import dev.roxandi.sentinel.api.ChannelId
import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.api.Decision
import dev.roxandi.sentinel.api.DeliveryRef
import dev.roxandi.sentinel.api.LoginPrompt
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.api.channel.Capability
import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.PromptRecord
import dev.roxandi.sentinel.core.port.PromptsPort
import java.time.Clock
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** The channels that are currently loaded, by id. */
class ChannelRegistry {
    private val channels = ConcurrentHashMap<ChannelId, AuthChannel>()
    private val startup = ConcurrentHashMap<ChannelId, ChannelStatus>()

    @Synchronized
    fun register(channel: AuthChannel, starting: Boolean = false): Boolean {
        if (channel.id in channels.keys) return false
        if (starting) startup[channel.id] = ChannelStatus.CONNECTING
        channels[channel.id] = channel
        return true
    }

    fun starting(id: ChannelId) {
        startup[id] = ChannelStatus.CONNECTING
    }

    fun started(id: ChannelId, success: Boolean) {
        if (success) startup.remove(id) else startup[id] = ChannelStatus.DOWN
    }

    fun status(channel: AuthChannel): ChannelStatus = startup[channel.id]
        ?: runCatching { channel.status() }.getOrDefault(ChannelStatus.DOWN)

    fun ready(id: ChannelId): AuthChannel? = get(id)?.takeIf { status(it) == ChannelStatus.READY }

    fun get(id: ChannelId): AuthChannel? = channels[id]

    fun all(): List<AuthChannel> = channels.values.toList()

    fun remove(id: ChannelId) {
        channels.remove(id)
        startup.remove(id)
    }
}

/** One delivered card, kept so a later decision can close it. */
data class Delivery(
    val channel: ChannelId,
    val account: ChannelAccount,
    val ref: DeliveryRef,
    val prompt: LoginPrompt,
)

/** What [PromptService.send] achieved: [failed] lists linked channels that got no card. */
data class DeliveryReport(val reachable: Boolean, val failed: List<ChannelId> = emptyList())

/**
 * Sends a login card to every linked channel and closes it once the decision is known.
 *
 * Delivery to one channel is best effort: a broken channel is skipped, and the reducer
 * applies `failure-policy.messengers` only when nothing at all was delivered.
 */
class PromptService(
    private val channels: ChannelRegistry,
    private val links: LinksPort,
    private val journal: PromptsPort,
    private val config: () -> SentinelConfig,
    private val clock: Clock = Clock.systemUTC(),
    private val localeOf: suspend (dev.roxandi.sentinel.core.model.PlayerId) -> String? = { null },
) {
    private val delivered = ConcurrentHashMap<ChallengeId, List<Delivery>>()
    private val owners = ConcurrentHashMap<ChallengeId, dev.roxandi.sentinel.core.model.PlayerId>()

    fun ownerOf(challengeId: ChallengeId): dev.roxandi.sentinel.core.model.PlayerId? = owners[challengeId]

    suspend fun send(challenge: Challenge): DeliveryReport = coroutineScope {
        owners[challenge.id] = challenge.connection.playerId
        val cfg = config()
        val linked = links.forPlayer(challenge.connection.playerId).filter { it.notify }
        val accountLocale = localeOf(challenge.connection.playerId)
        val locale = accountLocale
            ?: challenge.connection.clientLocale.takeIf { cfg.localization.useClientLocale }
            ?: cfg.localization.defaultLocale

        val prompt = LoginPrompt(
            challengeId = challenge.id,
            player = challenge.connection.username,
            maskedAddress = if (cfg.security.maskAddressInPrompts) {
                Networks.masked(challenge.connection.address)
            } else {
                Networks.display(challenge.connection.address)
            },
            server = challenge.connection.targetServer,
            geo = challenge.country,
            client = challenge.connection.clientBrand,
            expiresAt = challenge.expiresAt,
            actions = buildList {
                add(Decision.APPROVE)
                add(Decision.APPROVE_AND_TRUST)
                add(Decision.DENY)
                if (cfg.security.ipBan.enabled) add(Decision.BAN)
            },
            locale = Locale.forLanguageTag(locale),
        )

        val results = linked.map { link ->
            val channel = channels.ready(link.channel)
            if (channel == null) {
                null
            } else {
                async {
                    val account = ChannelAccount(link.channel, link.externalId)
                    withTimeoutOrNull(DELIVERY_TIMEOUT_MS) { deliverWithRetry(channel, account, prompt) }
                        ?.let { Delivery(link.channel, account, it, prompt) }
                        .also { Log.debug("prompt") { "${prompt.player} ${link.channel} delivered=${it != null}" } }
                }
            }
        }.mapNotNull { it }.awaitAll().filterNotNull()
        val failed = linked.map { it.channel }.distinct() - results.map { it.channel }.toSet()

        results.forEach { delivery ->
            journal.record(
                PromptRecord(
                    challengeId = challenge.id,
                    channel = delivery.channel,
                    externalId = delivery.account.id,
                    messageRef = delivery.ref.value,
                    expiresAt = challenge.expiresAt,
                    closed = false,
                ),
            )
        }
        // A code channel has no card to deliver: the player already holds what they need.
        val reachable = results.isNotEmpty() || acceptsCode(challenge.connection.playerId)
        if (results.isNotEmpty()) delivered[challenge.id] = results
        if (!reachable) {
            owners.remove(challenge.id)
            Log.warn("No channel could reach ${prompt.player}; failure-policy.messengers applies")
        }
        DeliveryReport(reachable, failed)
    }

    /**
     * A thrown error is usually a network problem or a blocked API, so it is retried with a
     * growing pause; a null answer is the channel's own "cannot deliver" and is final.
     */
    private suspend fun deliverWithRetry(channel: AuthChannel, account: ChannelAccount, prompt: LoginPrompt): DeliveryRef? {
        RETRY_PAUSES_MS.forEachIndexed { attempt, pause ->
            delay(pause)
            try {
                return channel.deliver(account, prompt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val last = attempt == RETRY_PAUSES_MS.lastIndex
                if (last) {
                    Log.warn("Card for ${prompt.player} could not be sent through ${channel.id}: $e")
                } else {
                    Log.debug("prompt") { "${channel.id} attempt ${attempt + 1} failed: $e" }
                }
            }
        }
        return null
    }

    suspend fun acceptsCode(player: dev.roxandi.sentinel.core.model.PlayerId): Boolean =
        links.forPlayer(player).any {
            channels.ready(it.channel)?.capabilities?.contains(Capability.CODE_VERIFICATION) == true
        }

    suspend fun close(challengeId: ChallengeId, outcome: PromptOutcome) {
        owners.remove(challengeId)
        val cards = delivered.remove(challengeId).orEmpty()
        cards.forEach { card ->
            val channel = channels.get(card.channel)
            if (channel != null) {
                runCatching { withTimeoutOrNull(CONCLUDE_TIMEOUT_MS) { channel.conclude(card.ref, card.prompt, outcome) } }
                    .warnOnFailure { "Card in ${card.channel} could not be closed" }
            }
        }
        journal.close(challengeId, clock.instant())
    }

    /** After a restart the in-memory refs are gone; close every card the database still lists. */
    suspend fun closeStale(now: Instant = clock.instant()) {
        journal.pending(now).groupBy { it.challengeId }.forEach { (challengeId, rows) ->
            val outcome = PromptOutcome.CANCELLED
            rows.forEach { row ->
                channels.get(row.channel)?.let { channel ->
                    val ref = row.messageRef?.let { DeliveryRef(it) } ?: DeliveryRef("")
                    val prompt = LoginPrompt(
                        challengeId = challengeId,
                        player = "",
                        maskedAddress = "",
                        expiresAt = row.expiresAt,
                        actions = emptyList(),
                        locale = Locale.forLanguageTag(config().localization.defaultLocale),
                    )
                    runCatching {
                        withTimeoutOrNull(CONCLUDE_TIMEOUT_MS) { channel.conclude(ref, prompt, outcome) }
                    }
                }
            }
            journal.close(challengeId, now)
        }
    }



    private companion object {
        const val DELIVERY_TIMEOUT_MS = 10_000L
        val RETRY_PAUSES_MS = listOf(0L, 1_000L, 3_000L)
        const val CONCLUDE_TIMEOUT_MS = 5_000L
    }
}



