// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.config

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class ReloadReport(
    val problems: List<ConfigProblem> = emptyList(),
    val applied: List<String> = emptyList(),
    val pending: List<String> = emptyList(),
) {
    fun report(send: (String, Map<String, String>) -> Unit) {
        if (problems.isNotEmpty()) {
            send("command.reload.failed", emptyMap())
            problems.forEach { send("command.reload.problem", mapOf("path" to it.path, "problem" to it.message)) }
            return
        }
        send("command.reload.done", mapOf("applied" to applied.joinToString().ifEmpty { "—" }))
        if (pending.isNotEmpty()) send("command.reload.restart-required", mapOf("pending" to pending.joinToString()))
    }
}

/** Compare startup files without parsing them again or retaining a second copy of credentials. */
internal fun startupFiles(dir: Path): Map<String, String?> {
    fun digest(file: Path) = runCatching {
        val hash = MessageDigest.getInstance("SHA-256")
        java.security.DigestInputStream(Files.newInputStream(file), hash).use { it.transferTo(java.io.OutputStream.nullOutputStream()) }
        hash.digest().toHexString()
    }.getOrNull()
    return buildMap {
        put("messengers.yml", digest(dir.resolve("messengers.yml")))
        val lang = dir.resolve("lang")
        if (Files.isDirectory(lang)) Files.newDirectoryStream(lang, "*.yml").use { files ->
            files.forEach { put("lang/${it.fileName}", digest(it)) }
        }
    }
}

internal fun SentinelConfig.changedSections(live: SentinelConfig) = buildList {
    if (configVersion != live.configVersion) add("config-version")
    if (preset != live.preset) add("preset")
    if (debug != live.debug) add("debug")
    if (localization != live.localization) add("localization.use-client-locale")
    if (authentication != live.authentication) add("authentication")
    if (sessions != live.sessions) add("sessions")
    if (linking != live.linking) add("linking")
    if (security != live.security) add("security")
    if (audit != live.audit) add("audit")
    if (channels != live.channels) add("channels")
    if (access != live.access) add("access")
}

internal fun SentinelConfig.liveChanges(next: SentinelConfig, pending: MutableList<String>): SentinelConfig {
    fun <T> retain(path: String, current: T, requested: T): T {
        if (current != requested) pending.add(path)
        return current
    }
    val rates = security.rateLimits
    val requested = next.security.rateLimits
    val disabled = retain("channels.disabled", channels.disabled, next.channels.disabled)
    // Applying a new order alone must not drop a channel still disabled at runtime.
    val order = if (next.channels.order.containsAll(disabled)) next.channels.order
        else retain("channels.order", channels.order, next.channels.order)
    return next.copy(
        storage = retain("storage", storage, next.storage),
        localization = next.localization.copy(
            defaultLocale = retain("localization.default-locale", localization.defaultLocale, next.localization.defaultLocale),
        ),
        authentication = next.authentication.copy(
            waitingServer = retain("authentication.waiting-server", authentication.waitingServer, next.authentication.waitingServer),
            requiredFor = retain("authentication.required-for", authentication.requiredFor, next.authentication.requiredFor),
        ),
        security = next.security.copy(
            geoIp = retain("security.geoip", security.geoIp, next.security.geoIp),
            rateLimits = requested.copy(
                perPlayer = retain("security.rate-limits.per-player", rates.perPlayer, requested.perPlayer),
                perNetwork = retain("security.rate-limits.per-network", rates.perNetwork, requested.perNetwork),
                perChannelAccount = retain("security.rate-limits.per-channel-account", rates.perChannelAccount, requested.perChannelAccount),
            ),
        ),
        metrics = retain("metrics", metrics, next.metrics),
        channels = next.channels.copy(order = order, disabled = disabled),
        cluster = retain("cluster", cluster, next.cluster),
    )
}
