// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core

import dev.roxandi.sentinel.api.channel.ChannelStatus
import dev.roxandi.sentinel.core.config.MessengersConfig
import dev.roxandi.sentinel.core.config.SentinelConfig
import dev.roxandi.sentinel.core.config.StorageConfig
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.Startup
import java.nio.file.Files
import java.nio.file.Path

enum class DeploymentMode {
    CONFIGURATION_FAILED, STORAGE_FAILED, STARTUP_FAILED, MAINTENANCE,
    OBSERVATION, CONFIGURED, STARTING, READY, UNAVAILABLE, LOST,
}

/** The pre-login listener stays closed until the platform has installed its normal gate. */
class Deployment(private val directory: Path) {
    private val setup = directory.resolve("fresh-setup")
    private var fresh = false
    private var wasReady = false
    private var pending = false
    private var last: DeploymentMode? = null
    private var failure = DeploymentMode.CONFIGURATION_FAILED
    private var maintenance = false

    @Volatile
    private var startupFailure: DeploymentMode? = null

    @Volatile
    var blocked = true
        private set

    fun boot(start: () -> Unit) {
        try {
            Files.createDirectories(directory)
            if (Files.list(directory).use { it.findAny().isEmpty }) Files.createFile(setup)
            fresh = Files.isRegularFile(setup)
            start()
            blocked = false
        } catch (e: Throwable) {
            startupFailure = failure
            blocked = !maintenance
            val disposition = if (blocked) "logins blocked" else "MAINTENANCE: authentication disabled"
            Log.error("Sentinel $failure: $disposition. Repair the installation and restart.", e)
        }
    }

    fun configured(config: SentinelConfig, messengers: MessengersConfig) {
        val addons = directory.resolve("addons")
        if (config.storage != StorageConfig() || config.cluster.enabled ||
            messengers.discord.token.isNotBlank() || messengers.telegram.token.isNotBlank() ||
            messengers.vk.token.isNotBlank() ||
            (Files.isDirectory(addons) && Files.list(addons).use { files -> files.anyMatch { it.toString().endsWith(".jar") } })
        ) enforce()
        maintenance = !config.authentication.enabled
        pending = Startup.enabled(config, messengers).isNotEmpty()
        failure = DeploymentMode.STORAGE_FAILED
    }

    fun storageReady() {
        failure = DeploymentMode.STARTUP_FAILED
    }

    @Synchronized
    fun channelsRegistered() {
        pending = false
    }

    /** Absence is fail-closed, including upgrades that predate the marker. */
    @Synchronized
    fun enforce() {
        if (fresh) {
            Files.delete(setup)
            fresh = false
        }
    }

    @Synchronized
    fun mode(enabled: Boolean, statuses: Collection<ChannelStatus>): DeploymentMode {
        startupFailure?.let { return if (maintenance) DeploymentMode.MAINTENANCE else it }
        val mode = when {
            !enabled -> DeploymentMode.MAINTENANCE
            fresh && statuses.isEmpty() -> DeploymentMode.OBSERVATION
            ChannelStatus.READY in statuses -> DeploymentMode.READY
            wasReady -> DeploymentMode.LOST
            ChannelStatus.CONNECTING in statuses -> DeploymentMode.STARTING
            pending -> DeploymentMode.CONFIGURED
            else -> DeploymentMode.UNAVAILABLE
        }
        if (mode == DeploymentMode.READY) wasReady = true
        if (mode != last) {
            last = mode
            when (mode) {
                DeploymentMode.OBSERVATION -> Log.warn("OBSERVATION: fresh setup; required unlinked players may enter")
                DeploymentMode.UNAVAILABLE, DeploymentMode.LOST ->
                    Log.warn("$mode: no ready authentication channel; enforcement remains active")
                else -> Log.info("Sentinel mode: $mode")
            }
        }
        return mode
    }
}
