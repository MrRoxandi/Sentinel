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
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.future.future
import kotlinx.coroutines.launch

class VelocityGateListener(
    private val core: SentinelCore,
    private val scope: CoroutineScope,
    private val config: () -> SentinelConfig,
    private val virtualLimbo: Boolean,
) {
    private val connections = ConcurrentHashMap<UUID, ConnectionInfo>()

    @Subscribe(order = PostOrder.LAST)
    fun onPreConnect(event: ServerPreConnectEvent): EventTask? {
        val cfg = config()
        if (!event.result.isAllowed || !cfg.authentication.enabled) return null
        val target = event.originalServer.serverInfo.name
        // The waiting room must never be gated, or a challenged player could not enter it.
        if (!virtualLimbo && target == cfg.authentication.waitingServer) return null
        val player = event.player
        if (connections[player.uniqueId]?.let { core.isVerified(it) } == true) return null

        val conn = connections.computeIfAbsent(player.uniqueId) {
            ConnectionInfo(
                connectionId = UUID.randomUUID(),
                playerId = PlayerId(player.uniqueId),
                username = player.username,
                address = player.remoteAddress.address,
                targetServer = target,
                clientBrand = player.clientBrand,
                clientLocale = player.effectiveLocale?.language,
            )
        }
        if (conn.targetServer != target) {
            connections[player.uniqueId] = conn.copy(targetServer = target)
        }

        return EventTask.resumeWhenComplete(
            scope.future {
                if (!core.isPrimaryAuthenticated(PlayerId(player.uniqueId))) return@future
                when (core.gate(connections.getValue(player.uniqueId), cfg)) {
                    GateResult.ALLOW -> Unit
                    GateResult.HELD, GateResult.DENY ->
                        event.result = ServerPreConnectEvent.ServerResult.denied()
                }
            },
        )
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        val conn = connections.remove(event.player.uniqueId) ?: return
        scope.launch { core.onDisconnect(conn) }
    }
}



