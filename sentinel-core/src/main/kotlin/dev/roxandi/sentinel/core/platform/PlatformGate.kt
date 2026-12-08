// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.platform

import dev.roxandi.sentinel.core.model.Challenge
import dev.roxandi.sentinel.core.model.ConnectionInfo
import net.kyori.adventure.text.Component

/** What the platform has to do for the state machine. */
interface PlatformGate {
    /** Moves the player to the waiting screen; called after the state is Challenged. */
    suspend fun hold(challenge: Challenge)

    /** Lets the player continue to the target server. */
    suspend fun release(conn: ConnectionInfo)

    suspend fun kick(conn: ConnectionInfo, message: Component)

    /** An extra line for a held player, such as how to type a code. */
    suspend fun tell(conn: ConnectionInfo, message: Component) {}
}

enum class GateResult {
    /** The connection may continue to the backend. */
    ALLOW,

    /** The player was sent to the waiting screen; the pre-connect must be denied. */
    HELD,

    /** The player was refused; a kick or a redirect is already done. */
    DENY,
}
