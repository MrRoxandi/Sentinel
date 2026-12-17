// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.doctor

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.DeploymentMode
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.policy.FailurePolicy

enum class Severity { OK, WARN, ERROR }

/** One line of `/sentinel doctor`: a message key under `doctor.` and its placeholders. */
data class Finding(val severity: Severity, val key: String, val placeholders: Map<String, String> = emptyMap())

/**
 * The checks every platform shares. Platforms append their own (where players wait,
 * forwarding, primary auth) and render the list through the message files.
 */
object Doctor {

    fun common(
        config: SentinelConfig,
        messengers: MessengersConfig,
        channels: Map<String, ChannelStatus>,
        databaseError: String?,
        mode: DeploymentMode,
    ): List<Finding> = buildList {
        val storage = config.storage.type.name.lowercase()
        add(
            if (databaseError == null) {
                Finding(Severity.OK, "database-ok", mapOf("type" to storage))
            } else {
                Finding(Severity.ERROR, "database-failed", mapOf("type" to storage, "reason" to databaseError))
            },
        )

        listOf(
            "discord" to (messengers.discord.enabled to messengers.discord.token),
            "telegram" to (messengers.telegram.enabled to messengers.telegram.token),
            "vk" to (messengers.vk.enabled to messengers.vk.token),
        ).forEach { (name, setting) ->
            val (enabled, token) = setting
            if (enabled && token.isBlank() && mode != DeploymentMode.OBSERVATION) {
                add(Finding(Severity.ERROR, "token-missing", mapOf("channel" to name)))
            }
        }

        when (mode) {
            DeploymentMode.OBSERVATION -> add(Finding(Severity.WARN, "observation"))
            DeploymentMode.READY -> add(Finding(Severity.OK, "mode-ready"))
            DeploymentMode.CONFIGURED, DeploymentMode.STARTING ->
                add(Finding(Severity.WARN, "mode-starting", mapOf("mode" to mode.name)))
            DeploymentMode.MAINTENANCE -> add(Finding(Severity.WARN, "auth-disabled"))
            else -> add(Finding(Severity.ERROR, "mode-unavailable", mapOf("mode" to mode.name)))
        }
        channels.forEach { (name, status) ->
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
        if (auth.failurePolicy.storage == FailurePolicy.ALLOW) {
            add(Finding(Severity.WARN, "policy-allow", mapOf("path" to "authentication.failure-policy.storage")))
        }
        if (auth.failurePolicy.messengers == FailurePolicy.ALLOW) {
            add(Finding(Severity.WARN, "policy-allow", mapOf("path" to "authentication.failure-policy.messengers")))
        }
        if (auth.fourEyes.enabled && (messengers.discord.serviceChannel == null || messengers.discord.adminRoles.isEmpty())) {
            add(Finding(Severity.ERROR, "four-eyes"))
        }
    }
}
