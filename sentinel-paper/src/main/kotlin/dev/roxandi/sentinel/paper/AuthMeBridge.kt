// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper

import dev.roxandi.sentinel.api.addon.AuthIntegration
import dev.roxandi.sentinel.core.auth.ReflectionAuthIntegration
import org.bukkit.plugin.java.JavaPlugin

/**
 * AuthMe bridge for a standalone server. AuthMe's API lives in its own class loader, so
 * the optional API is loaded by reflection; a missing plugin or API means no integration.
 */
object AuthMeBridge {

    fun detect(plugin: JavaPlugin): AuthIntegration? {
        val loader = plugin.server.pluginManager.getPlugin("AuthMe")?.javaClass?.classLoader
            ?: plugin.javaClass.classLoader
        val apiClass = runCatching {
            Class.forName("fr.xephi.authme.api.v3.AuthMeApi", true, loader)
        }.getOrNull() ?: return null
        val instance = runCatching { apiClass.getMethod("getInstance").invoke(null) }.getOrNull()
            ?: return null
        return ReflectionAuthIntegration("authme", instance) { uuid -> plugin.server.getPlayer(uuid) }
    }
}

