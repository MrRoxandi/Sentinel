// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity.event

import java.util.UUID

/**
 * Stored session and committed verification, not completed admission.
 * [channel] is the player's factor; [secondChannel] is the optional second approver's channel.
 */
data class SentinelLoginApprovedEvent @JvmOverloads constructor(
    val player: UUID,
    val channel: String,
    val secondChannel: String? = null,
)

/** Accepted denial by [secondChannel] if present, otherwise [channel]. [banned] means a ban was requested. */
data class SentinelLoginDeniedEvent @JvmOverloads constructor(
    val player: UUID,
    val channel: String,
    val banned: Boolean,
    val secondChannel: String? = null,
)
