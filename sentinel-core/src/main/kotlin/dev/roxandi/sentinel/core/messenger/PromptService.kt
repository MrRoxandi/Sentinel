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
import dev.roxandi.sentinel.api.channel.DeliveryResult
import dev.roxandi.sentinel.core.ResendResult
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.metrics.Metrics
import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.net.Networks
import dev.roxandi.sentinel.core.port.LinksPort
import dev.roxandi.sentinel.core.port.PromptRecord
import dev.roxandi.sentinel.core.port.PromptsPort
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

private data class Delivery(val row: PromptRecord, val prompt: LoginPrompt, val recorded: Boolean = true)

private class Attempt(val player: PlayerId, val expiresAt: Instant) {
    val sending = Mutex()
    val cards = mutableMapOf<ChannelAccount, Delivery>()
    val unconfirmed = ConcurrentHashMap.newKeySet<ChannelAccount>()
    @Volatile var outcome: PromptOutcome? = null
}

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
    private val metrics: Metrics = Metrics(),
    private val localeOf: suspend (PlayerId) -> String? = { null },
) {
    private val owner = config().cluster.let { if (it.enabled) it.nodeId else UUID.randomUUID().toString() }
    private val attempts = ConcurrentHashMap<ChallengeId, Attempt>()
    private val lastResend = ConcurrentHashMap<PlayerId, Instant>()
    private val busy = ConcurrentHashMap.newKeySet<UUID>()

    fun ownerOf(challengeId: ChallengeId): PlayerId? = attempts[challengeId]?.player

    suspend fun send(challenge: Challenge, stillActive: () -> Boolean = { true }): DeliveryReport {
        val attempt = attempts.computeIfAbsent(challenge.id) { Attempt(challenge.connection.playerId, challenge.expiresAt) }
        // The actor can already have run ClosePrompts before this effect starts.
        if (!stillActive()) {
            close(challenge.id, PromptOutcome.CANCELLED)
            return DeliveryReport(false)
        }
        val report = send(challenge, attempt)
        if (!report.reachable) close(challenge.id, PromptOutcome.CANCELLED)
        return report
    }

    suspend fun resend(challenge: Challenge): ResendResult {
        val attempt = attempts[challenge.id] ?: return ResendResult.NoChallenge
        val cooldown = config().security.rateLimits.promptCooldown
        val now = clock.instant()
        var remaining: Duration? = null
        lastResend.compute(attempt.player) { _, prior ->
            if (prior != null && now < prior.plus(cooldown)) {
                remaining = Duration.between(now, prior.plus(cooldown))
                prior
            } else now
        }
        remaining?.let { return ResendResult.Cooldown(it.seconds.coerceAtLeast(1)) }
        return if (send(challenge, attempt).reachable) ResendResult.Sent else ResendResult.NoChallenge
    }

    private suspend fun send(challenge: Challenge, attempt: Attempt): DeliveryReport = attempt.sending.withLock {
        if (attempt.outcome != null || clock.instant() >= challenge.expiresAt) return DeliveryReport(false)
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

        val targets = linked.map { ChannelAccount(it.channel, it.externalId) }.distinct()
        val results = coroutineScope {
            val previous = synchronized(attempt) { attempt.cards.keys.toList() }
            (targets + previous).distinct().map { account ->
                async {
                    if (updateCard(attempt, account, prompt, account in targets)) account.channel else null
                }
            }.awaitAll().filterNotNull()
        }
        val failed = linked.map { it.channel }.distinct() - results.toSet()
        // A code channel has no card to deliver: the player already holds what they need.
        val reachable = results.isNotEmpty() || acceptsCode(challenge.connection.playerId)
        DeliveryReport(reachable && attempt.outcome == null, failed)
    }

    // Take exclusive ownership during an edit; a concurrent close must not be undone by the edit.
    private suspend fun updateCard(attempt: Attempt, account: ChannelAccount, prompt: LoginPrompt, linked: Boolean): Boolean {
        var card = synchronized(attempt) { attempt.cards.remove(account) }
        try {
            if (attempt.outcome != null) return false
            val channel = channels.ready(account.channel)
            val previous = card
            if (previous != null) {
                if (linked && channel != null) {
                    val edited = withTimeoutOrNull(DELIVERY_TIMEOUT_MS) {
                        channel.refresh(DeliveryRef(previous.row.messageRef), prompt)
                    } ?: run { metrics.inc("sentinel_timeouts_delivery_total"); return false }
                    if (edited) {
                        card = previous.copy(prompt = prompt)
                        return true
                    }
                }
                card = null
                withContext(NonCancellable) { conclude(previous, PromptOutcome.CANCELLED) }
            }
            if (!linked || channel == null || account in attempt.unconfirmed) return false
            withTimeoutOrNull(DELIVERY_TIMEOUT_MS) {
                val ref = deliverWithRetry(channel, account, prompt, attempt) ?: return@withTimeoutOrNull
                val row = PromptRecord(prompt.challengeId, account.channel, account.id, ref.value, prompt.expiresAt, owner)
                withContext(NonCancellable) {
                    busy.add(row.id)
                    val recorded = runCatching { journal.record(row) }
                        .warnOnFailure { "Could not journal card in ${account.channel}" }.isSuccess
                    card = Delivery(row, prompt, recorded)
                }
            } ?: metrics.inc("sentinel_timeouts_delivery_total")
            return card != null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.warn("Unconfirmed delivery through ${account.channel}: ${e.javaClass.simpleName}")
            return false
        } finally {
            card?.let { delivery ->
                val settled = synchronized(attempt) {
                    if (attempt.outcome == null) attempt.cards[account] = delivery
                    attempt.outcome
                }
                if (settled != null) withContext(NonCancellable) { conclude(delivery, settled) }
            }
        }
    }

    private suspend fun deliverWithRetry(
        channel: AuthChannel, account: ChannelAccount, prompt: LoginPrompt, attempt: Attempt,
    ): DeliveryRef? {
        var retryAfter = 0L
        for (pause in RETRY_PAUSES_MS) {
            delay(maxOf(pause, retryAfter))
            if (attempt.outcome != null || clock.instant() >= prompt.expiresAt) return null
            // A timeout or lost response may still have created a card, even on a manual resend.
            attempt.unconfirmed.add(account)
            val result = channel.deliverCard(account, prompt)
            if (result == DeliveryResult.Unknown) return null
            attempt.unconfirmed.remove(account)
            when (result) {
                is DeliveryResult.Accepted -> return result.ref
                is DeliveryResult.Temporary -> retryAfter = result.retryAfterMillis
                else -> return null
            }
        }
        return null
    }

    suspend fun acceptsCode(player: PlayerId): Boolean =
        links.forPlayer(player).any {
            channels.ready(it.channel)?.capabilities?.contains(Capability.CODE_VERIFICATION) == true
        }

    suspend fun close(challengeId: ChallengeId, outcome: PromptOutcome) {
        val attempt = attempts.remove(challengeId) ?: return
        val cards = synchronized(attempt) {
            attempt.outcome = outcome
            attempt.cards.values.toList().also { attempt.cards.clear() }
        }
        withContext(NonCancellable) { cards.map { async { conclude(it, outcome) } }.awaitAll() }
    }

    private suspend fun conclude(card: Delivery, outcome: PromptOutcome) {
        val row = card.row
        try {
            if (row.outcome == null && card.recorded) {
                val claimed = runCatching { journal.settle(row.id, outcome) }
                    .warnOnFailure { "Could not persist card outcome in ${row.channel}" }.getOrNull()
                if (claimed == false) return // A different node already settled or removed it.
            }
            val channel = channels.get(row.channel) ?: return
            withTimeoutOrNull(CONCLUDE_TIMEOUT_MS) {
                channel.conclude(DeliveryRef(row.messageRef), card.prompt, outcome)
            } ?: return
            journal.close(row.id)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.warn("Could not close card in ${row.channel}: ${e.javaClass.simpleName}")
        } finally {
            busy.remove(row.id)
        }
    }

    suspend fun shutdown() {
        attempts.keys.toList().forEach { close(it, PromptOutcome.CANCELLED) }
    }

    suspend fun closeStale(now: Instant = clock.instant()) {
        val cooldown = config().security.rateLimits.promptCooldown
        lastResend.entries.removeIf { it.value.plus(cooldown) <= now }
        attempts.forEach { (id, attempt) ->
            if (attempt.expiresAt <= now) close(id, PromptOutcome.EXPIRED)
        }
        journal.pending(owner, now).forEach { row ->
            if (row.outcome == null && row.expiresAt > now && row.owner != owner) return@forEach
            if (channels.get(row.channel) == null || !busy.add(row.id)) return@forEach
            val prompt = LoginPrompt(
                challengeId = row.challengeId,
                player = "—",
                maskedAddress = "—",
                expiresAt = row.expiresAt,
                actions = emptyList(),
                locale = Locale.forLanguageTag(config().localization.defaultLocale),
            )
            conclude(Delivery(row, prompt), row.outcome ?: PromptOutcome.CANCELLED)
        }
    }

    private companion object {
        const val DELIVERY_TIMEOUT_MS = 10_000L
        val RETRY_PAUSES_MS = listOf(0L, 1_000L, 3_000L)
        const val CONCLUDE_TIMEOUT_MS = 5_000L
    }
}



