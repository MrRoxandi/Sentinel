// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChannelAccount
import dev.roxandi.sentinel.api.channel.ChannelStorage
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll

class ChannelDataRepository(private val db: SentinelDatabase) : ChannelStorage {

    override suspend fun get(account: ChannelAccount, key: String): String? = db.tx {
        ChannelData.selectAll()
            .where {
                (ChannelData.channel eq account.channel.value) and
                    (ChannelData.externalId eq account.id) and
                    (ChannelData.key eq key)
            }
            .firstOrNull()
            ?.get(ChannelData.value)
    }

    override suspend fun put(account: ChannelAccount, key: String, value: String) = db.tx {
        ChannelData.deleteWhere {
            (ChannelData.channel eq account.channel.value) and
                (ChannelData.externalId eq account.id) and
                (ChannelData.key eq key)
        }
        ChannelData.insert {
            it[channel] = account.channel.value
            it[externalId] = account.id
            it[ChannelData.key] = key
            it[ChannelData.value] = value.take(4096)
            it[updatedAt] = System.currentTimeMillis()
        }
        Unit
    }

    override suspend fun remove(account: ChannelAccount, key: String) = db.tx {
        ChannelData.deleteWhere {
            (ChannelData.channel eq account.channel.value) and
                (ChannelData.externalId eq account.id) and
                (ChannelData.key eq key)
        }
        Unit
    }

    override suspend fun markUsedOnce(account: ChannelAccount, key: String, value: String): Boolean {
        val current = get(account, key)
        if (current == value) return false
        put(account, key, value)
        return true
    }
}
