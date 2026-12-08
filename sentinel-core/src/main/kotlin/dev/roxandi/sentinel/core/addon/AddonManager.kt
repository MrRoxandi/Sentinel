// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.addon

import dev.roxandi.sentinel.api.addon.API_VERSION
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.api.addon.AddonInfo
import dev.roxandi.sentinel.api.addon.AuthIntegration
import dev.roxandi.sentinel.api.addon.SentinelAddon
import dev.roxandi.sentinel.api.channel.AuthChannel
import dev.roxandi.sentinel.core.SentinelCore
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

data class LoadedAddon(
    val info: AddonInfo,
    val channels: List<AuthChannel>,
    val integrations: List<AuthIntegration>,
    internal val loader: URLClassLoader,
)

data class AddonLoadResult(
    val addons: List<LoadedAddon> = emptyList(),
    val problems: List<String> = emptyList(),
)

/**
 * Loads every jar in `addons/` in isolated class loaders.
 *
 * The parent is Sentinel's loader, so an addon sees the API, Kotlin, coroutines, Adventure
 * and Configurate; anything else it must ship and relocate itself. A version mismatch or a
 * broken service file is reported and skipped, never half-registered.
 */
class AddonManager(
    private val dataDirectory: Path,
    private val core: SentinelCore,
    private val parent: ClassLoader = AddonManager::class.java.classLoader,
) {
    private val loaded = mutableListOf<LoadedAddon>()
    private val loaders = mutableListOf<URLClassLoader>()

    fun loadAll(): AddonLoadResult {
        val directory = dataDirectory.resolve("addons")
        Files.createDirectories(directory)
        val problems = mutableListOf<String>()
        val ids = mutableSetOf<String>()

        Files.list(directory).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".jar") }.toList().forEach { jar ->
                val addonDirectory = directory.resolve(jar.fileName.toString().removeSuffix(".jar"))
                Files.createDirectories(addonDirectory)
                val loader = URLClassLoader(arrayOf(jar.toUri().toURL()), parent)
                try {
                    val discovered = ServiceLoader.load(SentinelAddon::class.java, loader).toList()
                    if (discovered.isEmpty()) {
                        problems += "${jar.fileName}: no META-INF/services entry for SentinelAddon"
                        loader.close()
                        return@forEach
                    }
                    discovered.forEach { addon ->
                        val info = addon.javaClass.getAnnotation(AddonInfo::class.java)
                        when {
                            info == null -> {
                                problems += "${jar.fileName}: missing @AddonInfo"
                                return@forEach
                            }

                            info.apiVersion != API_VERSION -> {
                                problems += "${jar.fileName}: ${info.id} needs API ${info.apiVersion}, this build is $API_VERSION"
                                return@forEach
                            }

                            !ids.add(info.id) -> {
                                problems += "${jar.fileName}: duplicate addon id ${info.id}"
                                return@forEach
                            }
                        }

                        val channels = addon.channels()
                        val integrations = addon.authIntegrations()
                        channels.forEach { channel -> core.registerChannelAsync(channel, addonDirectory) }
                        integrations.forEach { integration -> core.registerIntegration(integration) }
                        val entry = LoadedAddon(info!!, channels, integrations, loader)
                        loaded += entry
                        Log.info("Addon ${info.id} ${info.version} loaded")
                        loaders += loader
                    }
                } catch (e: Exception) {
                    problems += "${jar.fileName}: ${e.message}"
                    runCatching { loader.close() }
                } catch (e: LinkageError) {
                    problems += "${jar.fileName}: ${e.message}"
                    runCatching { loader.close() }
                }
            }
        }
        return AddonLoadResult(loaded.toList(), problems)
    }

    fun loaded(): List<LoadedAddon> = loaded.toList()

    fun close() {
        loaders.forEach { runCatching { it.close() } }
        loaders.clear()
        loaded.clear()
    }
}

