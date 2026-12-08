// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api.addon

import dev.roxandi.sentinel.api.channel.AuthChannel

/** Declares the addon identity; checked against [API_VERSION] before the addon is loaded. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class AddonInfo(
    val id: String,
    val version: String,
    val apiVersion: Int,
    val authors: Array<String> = [],
)

/** Entry point discovered through `META-INF/services`. */
interface SentinelAddon {
    fun channels(): List<AuthChannel> = emptyList()

    /** Optional integration with a login plugin such as LimboAuth or AuthMe. */
    fun authIntegrations(): List<AuthIntegration> = emptyList()
}

/**
 * A primary-auth integration supplied by an addon.
 *
 * Sentinel is a second factor: an integration answers whether the player has finished the
 * primary login and can change a password through the plugin API, never through a command
 * string.
 */
interface AuthIntegration {
    val id: String

    suspend fun isAuthenticated(player: java.util.UUID): Boolean

    suspend fun changePassword(player: java.util.UUID, current: String, new: String): Boolean
}

const val API_VERSION: Int = 1
