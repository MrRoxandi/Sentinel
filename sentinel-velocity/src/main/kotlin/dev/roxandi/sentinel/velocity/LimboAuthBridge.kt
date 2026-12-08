// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.proxy.ProxyServer
import dev.roxandi.sentinel.api.addon.AuthIntegration
import dev.roxandi.sentinel.core.auth.ReflectionAuthIntegration
import org.slf4j.Logger

/**
 * LimboAuth bridge for a Velocity network. The public API class name has changed between
 * LimboAuth releases, so known candidates are tried and the first working one is used.
 */
object LimboAuthBridge {

    private val CANDIDATES = listOf(
        "com.elytrium.limboauth.api.LimboAuthAPI",
        "com.elytrium.limboauth.api.LimboAuthApi",
        "com.elytrium.limboauth.api.LimboAuth",
        "com.elytrium.limboauth.LimboAuth",
    )

    fun detect(proxy: ProxyServer, logger: Logger): AuthIntegration? {
        val plugin = proxy.pluginManager.getPlugin("limboauth").orElse(null) ?: return null
        val loader = plugin.javaClass.classLoader
        for (name in CANDIDATES) {
            val type = runCatching { Class.forName(name, true, loader) }.getOrNull() ?: continue
            val instance = runCatching { type.getMethod("getInstance").invoke(null) }.getOrNull()
                ?: runCatching { type.getField("INSTANCE").get(null) }.getOrNull()
                ?: continue
            if (instance.javaClass.methods.none { it.name == "isAuthenticated" && it.parameterCount == 1 }) continue
            val integration = ReflectionAuthIntegration("limboa", instance) { uuid ->
                proxy.getPlayer(uuid).orElse(null)
            }
            logger.info("Using LimboAuth API {}", name)
            return integration
        }
        logger.warn("LimboAuth is installed but no known API class was found")
        return null
    }
}
