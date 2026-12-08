// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.core.config.RoleTarget
import dev.roxandi.sentinel.core.port.RoleGrantsPort
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll

class RoleGrantRepository(private val db: SentinelDatabase) : RoleGrantsPort {

    override suspend fun grantedTo(userId: String): Set<RoleTarget> = db.tx {
        RoleGrants.selectAll()
            .where { RoleGrants.userId eq userId }
            .map { RoleTarget(it[RoleGrants.guildId], it[RoleGrants.roleId]) }
            .toSet()
    }

    override suspend fun record(userId: String, target: RoleTarget) = db.tx {
        val type = this@RoleGrantRepository.db.type
        val now = System.currentTimeMillis()
        if (type == dev.roxandi.sentinel.core.config.StorageType.H2) {
            RoleGrants.insert {
                it[guildId] = target.guildId
                it[RoleGrants.userId] = userId
                it[roleId] = target.roleId
                it[grantedAt] = now
            }
        } else {
            RoleGrants.insertIgnore {
                it[guildId] = target.guildId
                it[RoleGrants.userId] = userId
                it[roleId] = target.roleId
                it[grantedAt] = now
            }
        }
        Unit
    }

    override suspend fun forget(userId: String, target: RoleTarget) = db.tx {
        RoleGrants.deleteWhere {
            (RoleGrants.guildId eq target.guildId) and
                (RoleGrants.userId eq userId) and
                (RoleGrants.roleId eq target.roleId)
        }
        Unit
    }
}

