// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.paper.event

import java.util.UUID
import org.bukkit.event.Event
import org.bukkit.event.HandlerList

/**
 * Fired asynchronously after a login was confirmed in a channel and the session is stored.
 * Logins covered by an existing session do not fire it.
 */
class SentinelLoginApprovedEvent(val player: UUID, val channel: String) : Event(true) {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired asynchronously after a login was denied in a channel; [banned] when the network was banned too. */
class SentinelLoginDeniedEvent(val player: UUID, val channel: String, val banned: Boolean) : Event(true) {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = HANDLERS
    }
}
