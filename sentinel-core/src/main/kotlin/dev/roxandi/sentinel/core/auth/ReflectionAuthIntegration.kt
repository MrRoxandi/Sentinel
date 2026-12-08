// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import dev.roxandi.sentinel.api.addon.AuthIntegration
import java.util.UUID

/**
 * Reflection bridge for a primary-auth plugin whose API is optional at runtime.
 *
 * The plugin API may live in another class loader and change between minor versions, so
 * methods are matched by name and arity instead of a hard compile dependency. A missing
 * method means "not supported", which is safer than a guessed command string.
 */
class ReflectionAuthIntegration(
    override val id: String,
    private val target: Any,
    private val playerProvider: (UUID) -> Any?,
) : AuthIntegration {

    override suspend fun isAuthenticated(player: UUID): Boolean {
        val handle = playerProvider(player) ?: return false
        return invoke("isAuthenticated", handle) as? Boolean ?: false
    }

    override suspend fun changePassword(player: UUID, current: String, new: String): Boolean {
        val handle = playerProvider(player) ?: return false
        if (isAuthenticated(player).not()) return false
        val candidates = listOf(
            listOf(handle, current, new),
            listOf(handle, new),
            listOf(player.toString(), new),
        )
        candidates.forEach { args ->
            val method = target.javaClass.methods.firstOrNull {
                it.name == "changePassword" && it.parameterCount == args.size
            } ?: return@forEach
            runCatching { method.invoke(target, *args.toTypedArray()) }
                .onSuccess { if (it != false) return true }
        }
        return false
    }

    private fun invoke(name: String, handle: Any): Any? {
        val method = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterCount == 1
        } ?: return null
        return runCatching { method.invoke(target, handle) }.getOrNull()
    }
}
