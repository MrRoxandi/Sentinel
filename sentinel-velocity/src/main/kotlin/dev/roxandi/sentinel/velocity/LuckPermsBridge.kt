// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import com.velocitypowered.api.proxy.ProxyServer
import dev.roxandi.sentinel.core.model.PlayerId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.luckperms.api.LuckPerms
import net.luckperms.api.LuckPermsProvider
import net.luckperms.api.model.user.User
import net.luckperms.api.node.types.InheritanceNode
import org.slf4j.Logger

/**
 * Optional LuckPerms hook: groups, inherited permissions and group mutations for
 * `direction: both`.
 *
 * Everything returns a safe default when LuckPerms is absent, so Sentinel works on a proxy
 * without it; role rules that need group facts simply stay false.
 */
class LuckPermsBridge(
    private val proxy: ProxyServer,
    private val logger: Logger,
) {
    val available: Boolean get() = proxy.pluginManager.getPlugin("luckperms").isPresent

    private fun api(): LuckPerms? = if (available) {
        runCatching { LuckPermsProvider.get() }.getOrElse {
            logger.warn("LuckPerms is present but its API is not available", it)
            null
        }
    } else {
        null
    }

    suspend fun groups(player: PlayerId): Set<String> = withContext(Dispatchers.IO) {
        val api = api() ?: return@withContext emptySet()
        runCatching {
            val map = user(api, player.value)?.cachedData?.permissionData?.permissionMap ?: return@runCatching emptySet()
            map.filter { (node, value) -> value && node.startsWith("group.") }
                .keys.map { it.removePrefix("group.") }
                .toSet()
        }.getOrDefault(emptySet())
    }

    suspend fun inGroup(player: PlayerId, group: String): Boolean = withContext(Dispatchers.IO) {
        val api = api() ?: return@withContext false
        runCatching {
            user(api, player.value)?.cachedData?.permissionData?.checkPermission("group.$group")?.asBoolean() == true
        }.getOrDefault(false)
    }

    suspend fun hasPermission(player: PlayerId, node: String): Boolean = withContext(Dispatchers.IO) {
        val api = api() ?: return@withContext false
        runCatching {
            user(api, player.value)?.cachedData?.permissionData?.checkPermission(node)?.asBoolean() == true
        }.getOrDefault(false)
    }

    suspend fun addGroup(player: PlayerId, group: String): Boolean = mutate(player, group, add = true)

    suspend fun removeGroup(player: PlayerId, group: String): Boolean = mutate(player, group, add = false)

    private suspend fun mutate(player: PlayerId, group: String, add: Boolean): Boolean = withContext(Dispatchers.IO) {
        val api = api() ?: return@withContext false
        runCatching {
            api.userManager.modifyUser(player.value) { user ->
                val node = InheritanceNode.builder(group).build()
                if (add) user.data().add(node) else user.data().remove(node)
            }.join()
            true
        }.onFailure { logger.warn("LuckPerms group {} for {} failed", group, player.value, it) }
            .getOrDefault(false)
    }

    private fun user(api: LuckPerms, uuid: UUID): User? =
        api.userManager.getUser(uuid) ?: api.userManager.loadUser(uuid).join()
}
