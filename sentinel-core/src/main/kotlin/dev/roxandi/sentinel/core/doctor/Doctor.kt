// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.api.PromptOutcome
import dev.roxandi.sentinel.core.metrics.Metrics
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.policy.FailurePolicy

enum class Severity { OK, WARN, ERROR }

/** One line of `/sentinel doctor`: a message key under `doctor.` and its placeholders. */
data class Finding(val severity: Severity, val key: String, val placeholders: Map<String, String> = emptyMap()) {
    val code: String get() = "SEN_" + key.uppercase().replace('-', '_')
}

/**
 * The checks every platform shares. Platforms append their own (where players wait,
 * forwarding, primary auth) and render the list through the message files.
 */
object Doctor {
    private val outcomes = PromptOutcome.entries.map { it.name.lowercase() }
    private val timeouts = listOf("gate", "challenge", "approval", "grant", "setup", "dialog", "channel", "delivery")

    fun report(findings: List<Finding>, export: Boolean, send: (String, Map<String, String>) -> Unit) {
        if (export) {
            findings.forEach { finding ->
                val fields = when (finding.key) {
                    "outcomes" -> outcomes
                    "timeouts" -> timeouts
                    else -> emptyList()
                }
                val line = listOf(finding.code, finding.severity.name) + fields.mapNotNull { name ->
                    finding.placeholders[name]?.toLongOrNull()?.let { "$name=$it" }
                }
                send("doctor.export", mapOf("line" to line.joinToString(" ")))
            }
            return
        }
        send("doctor.header", emptyMap())
        findings.forEach { send("doctor.${it.key}", it.placeholders + ("finding_code" to it.code)) }
        send("doctor.summary", mapOf(
            "errors" to findings.count { it.severity == Severity.ERROR }.toString(),
            "warnings" to findings.count { it.severity == Severity.WARN }.toString(),
        ))
    }

    fun runtime(metrics: Metrics, pending: List<String>, metricsEnabled: Boolean, listening: Boolean): List<Finding> = buildList {
        if (pending.isNotEmpty()) add(Finding(Severity.WARN, "restart-required", mapOf("pending" to pending.joinToString())))
        if (metricsEnabled) add(if (listening) Finding(Severity.OK, "metrics-ok") else Finding(Severity.ERROR, "metrics-down"))
        add(Finding(Severity.OK, "outcomes", outcomes.associateWith {
            metrics.count("sentinel_decisions_${it}_total").toString()
        }))
        add(Finding(Severity.OK, "timeouts", timeouts.associateWith {
            metrics.count("sentinel_timeouts_${it}_total").toString()
        }))
    }

    fun common(
        config: SentinelConfig,
        messengers: MessengersConfig,
        channels: Map<String, ChannelStatus>,
        databaseReady: Boolean,
        mode: DeploymentMode,
        leader: Boolean? = null,
        geoReady: Boolean = false,
    ): List<Finding> = buildList {
        val storage = config.storage.type.name.lowercase()
        if (leader != null) add(Finding(Severity.OK, if (leader) "cluster-leader" else "cluster-follower"))
        if (config.authentication.challengeWhen.newCountry) {
            add(if (geoReady) Finding(Severity.OK, "geoip-ok") else Finding(Severity.WARN, "geoip-missing"))
        }
        add(
            if (databaseReady) {
                Finding(Severity.OK, "database-ok", mapOf("type" to storage))
            } else {
                Finding(Severity.ERROR, "database-failed", mapOf("type" to storage))
            },
        )

        listOf(
            "discord" to (messengers.discord.enabled to messengers.discord.token),
            "telegram" to (messengers.telegram.enabled to messengers.telegram.token),
            "vk" to (messengers.vk.enabled to messengers.vk.token),
        ).forEach { (name, setting) ->
            val (enabled, token) = setting
            if (config.channels.disabled.any { it.value == name }) return@forEach
            if (enabled && token.isBlank() && mode != DeploymentMode.OBSERVATION) add(Finding(Severity.ERROR, "token-missing", mapOf("channel" to name)))
            if (leader != false && enabled && token.isNotBlank() && name !in channels) {
                add(Finding(Severity.ERROR, "channel-missing", mapOf("channel" to name)))
            }
        }

        when (mode) {
            DeploymentMode.OBSERVATION -> add(Finding(Severity.WARN, "observation"))
            DeploymentMode.READY -> add(Finding(Severity.OK, "mode-ready"))
            DeploymentMode.CONFIGURED, DeploymentMode.STARTING ->
                add(Finding(Severity.WARN, "mode-starting", mapOf("mode" to mode.name)))
            DeploymentMode.MAINTENANCE -> Unit
            else -> add(Finding(Severity.ERROR, "mode-unavailable", mapOf("mode" to mode.name)))
        }
        channels.forEach { (id, status) ->
            if (leader == false && id in setOf("discord", "telegram", "vk")) return@forEach
            val name = id.takeIf { it in setOf("discord", "telegram", "vk", "totp") } ?: "addon"
            add(
                if (status == ChannelStatus.READY) {
                    Finding(Severity.OK, "channel-ok", mapOf("channel" to name))
                } else if (status == ChannelStatus.CONNECTING) {
                    Finding(Severity.WARN, "channel-starting", mapOf("channel" to name))
                } else {
                    Finding(Severity.ERROR, "channel-down", mapOf("channel" to name, "status" to status.name.lowercase()))
                },
            )
        }

        val auth = config.authentication
        if (auth.enabled) add(Finding(Severity.OK, "auth-enabled"))
        if (!auth.enabled) add(Finding(Severity.WARN, "auth-disabled"))
        if (auth.failurePolicy.storage == FailurePolicy.ALLOW) {
            add(Finding(Severity.WARN, "policy-allow", mapOf("path" to "authentication.failure-policy.storage")))
        }
        if (auth.failurePolicy.messengers == FailurePolicy.ALLOW) {
            add(Finding(Severity.WARN, "policy-allow", mapOf("path" to "authentication.failure-policy.messengers")))
        }
        if (auth.fourEyes.enabled && (channels["discord"] != ChannelStatus.READY ||
                messengers.discord.serviceChannel == null || messengers.discord.adminRoles.isEmpty())) {
            add(Finding(Severity.ERROR, "four-eyes"))
        }
    }
}
