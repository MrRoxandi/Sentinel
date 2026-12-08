// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.log

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

/**
 * The console log of the core and the platforms.
 *
 * Debug lines are written at INFO level: neither Velocity nor Paper lets a plugin raise the
 * level of its own logger. Nothing logged here may contain a token, a password, a code, a
 * recovery code or a TOTP secret.
 */
object Log {
    @PublishedApi
    internal val logger = LoggerFactory.getLogger("Sentinel")

    /** `debug` in config.yml; `/sentinel debug` flips it until the next reload. */
    @Volatile
    var debugEnabled: Boolean = false

    fun info(message: String) = logger.info(message)

    fun warn(message: String, error: Throwable? = null) =
        if (error == null) logger.warn(message) else logger.warn(message, error)

    fun error(message: String, error: Throwable? = null) =
        if (error == null) logger.error(message) else logger.error(message, error)

    /** [message] is only built when debug is on. */
    inline fun debug(area: String, message: () -> String) {
        if (debugEnabled) logger.info("[debug/$area] ${message()}")
    }
}

/** Reports a swallowed failure; cancellation is a normal shutdown, not a failure. */
fun <T> Result<T>.warnOnFailure(what: () -> String): Result<T> = onFailure {
    if (it !is CancellationException) Log.warn(what(), it)
}
