// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity.event

import java.util.UUID

/**
 * Fired on the Velocity event bus after a login was confirmed in a channel and the session
 * is stored. Logins covered by an existing session do not fire it.
 */
data class SentinelLoginApprovedEvent(val player: UUID, val channel: String)

/** Fired after a login was denied in a channel; [banned] when the network was banned too. */
data class SentinelLoginDeniedEvent(val player: UUID, val channel: String, val banned: Boolean)
