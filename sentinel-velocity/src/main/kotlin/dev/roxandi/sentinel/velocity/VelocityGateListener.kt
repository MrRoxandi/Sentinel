// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.event.PostOrder
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.player.ServerPreConnectEvent
import com.velocitypowered.api.event.EventTask
import dev.roxandi.sentinel.core.SentinelCore
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.model.ConnectionInfo
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.platform.GateResult
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.future.future

class VelocityGateListener(
    private val core: SentinelCore,
    private val scope: CoroutineScope,
    private val config: () -> SentinelConfig,
    private val virtualLimbo: Boolean,
) {
    @Subscribe(order = PostOrder.LAST)
    fun onPreConnect(event: ServerPreConnectEvent): EventTask? {
        if (!event.result.isAllowed) return null
        val target = event.originalServer.serverInfo.name
        val player = event.player
        val conn = synchronized(core.connections) {
            if (!player.isActive) return null
            core.connections.get(player.uniqueId, player)?.copy(targetServer = target) ?: ConnectionInfo(
                connectionId = UUID.randomUUID(),
                playerId = PlayerId(player.uniqueId),
                username = player.username,
                address = player.remoteAddress.address,
                targetServer = target,
                clientBrand = player.clientBrand,
                clientLocale = player.effectiveLocale?.language,
            ).also { core.track(player, it) }
        }
        val cfg = config()
        if (!cfg.authentication.enabled || (!virtualLimbo && target == cfg.authentication.waitingServer)) return null
        if (!core.connections.active(conn)) {
            event.result = ServerPreConnectEvent.ServerResult.denied()
            return null
        }
        if (core.isVerified(conn)) return null

        return EventTask.resumeWhenComplete(
            scope.future {
                if (!core.isPrimaryAuthenticated(PlayerId(player.uniqueId))) return@future
                when (core.gate(conn, cfg)) {
                    GateResult.ALLOW -> Unit
                    GateResult.HELD, GateResult.DENY ->
                        event.result = ServerPreConnectEvent.ServerResult.denied()
                }
            },
        )
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        core.connections.get(event.player.uniqueId, event.player)?.let(core::onDisconnect)
    }
}



