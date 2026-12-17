// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper.event

import java.util.UUID
import org.bukkit.event.Event
import org.bukkit.event.HandlerList

/**
 * Async notification of a stored session and committed verification, not completed admission.
 * [channel] is the player's factor; [secondChannel] is the optional second approver's channel.
 */
class SentinelLoginApprovedEvent @JvmOverloads constructor(
    val player: UUID,
    val channel: String,
    val secondChannel: String? = null,
) : Event(true) {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Async denial by [secondChannel] if present, otherwise [channel]. [banned] means a ban was requested. */
class SentinelLoginDeniedEvent @JvmOverloads constructor(
    val player: UUID,
    val channel: String,
    val banned: Boolean,
    val secondChannel: String? = null,
) : Event(true) {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}
