// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.core.config.StorageType
import java.time.Clock
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * Ordered schema migrations. Each version runs in its own transaction and records itself in
 * `sentinel_schema`; a database newer than this build refuses to start.
 */
class Migrator(
    private val store: SentinelDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun migrate() = runBlocking { migrateSuspend() }

    internal suspend fun requireCurrent() = store.tx {
        require(SchemaVersion.selectAll().maxOfOrNull { it[SchemaVersion.version] } == LATEST) {
            "Expected schema version $LATEST"
        }
    }

    suspend fun migrateSuspend() {
        store.tx {
            advisoryLock()
            try {
                SchemaUtils.create(SchemaVersion)
                val current = SchemaVersion.selectAll().map { it[SchemaVersion.version] }.maxOrNull() ?: 0
                if (current > LATEST) {
                    error(
                        "Sentinel database schema is version $current, this build knows $LATEST. " +
                            "Start the newer Sentinel version or restore a backup.",
                    )
                }
                MIGRATIONS.filter { it.version > current }.forEach { migration ->
                    migration.apply(this)
                    SchemaVersion.insert {
                        it[version] = migration.version
                        it[description] = migration.description
                        it[appliedAt] = clock.millis()
                    }
                }
                // Commit while still holding the lock, or the next node reads the old version.
                commit()
            } finally {
                advisoryUnlock()
            }
        }
    }

    private fun JdbcTransaction.advisoryLock() {
        when (store.type) {
            StorageType.POSTGRESQL -> exec("SELECT pg_advisory_lock($LOCK_ID)")
            StorageType.MARIADB, StorageType.MYSQL -> {
                // 0 on timeout, NULL on error: migrating without the lock could apply twice.
                val acquired = exec("SELECT GET_LOCK('sentinel_schema', $LOCK_TIMEOUT_SECONDS)") { rs ->
                    if (rs.next()) rs.getInt(1) else 0
                }
                check(acquired == 1) {
                    "Another Sentinel node held the schema lock for $LOCK_TIMEOUT_SECONDS s; restart to retry the migration."
                }
            }
            StorageType.SQLITE, StorageType.H2 -> Unit
        }
    }

    private fun JdbcTransaction.advisoryUnlock() {
        when (store.type) {
            StorageType.POSTGRESQL -> exec("SELECT pg_advisory_unlock($LOCK_ID)")
            StorageType.MARIADB, StorageType.MYSQL -> exec("SELECT RELEASE_LOCK('sentinel_schema')")
            StorageType.SQLITE, StorageType.H2 -> Unit
        }
    }

    private data class Migration(
        val version: Int,
        val description: String,
        val apply: JdbcTransaction.() -> Unit,
    )

    private companion object {
        const val LATEST = 8
        const val LOCK_ID = 7331L
        const val LOCK_TIMEOUT_SECONDS = 30

        val MIGRATIONS = listOf(
            Migration(1, "initial schema") {
                SchemaUtils.create(*SCHEMA_TABLES)
            },
            Migration(2, "addon channel data") {
                SchemaUtils.create(ChannelData)
            },
            Migration(3, "cluster leases and events") {
                SchemaUtils.create(Leases, ClusterEvents, ClusterEventAcks)
            },
            Migration(4, "account flags") {
                SchemaUtils.create(AccountFlags)
            },
            Migration(5, "pending second approvals") {
                SchemaUtils.create(PendingApprovals)
            },
            Migration(6, "session country") {
                SchemaUtils.createMissingTablesAndColumns(Sessions)
            },
            Migration(7, "session last address") {
                SchemaUtils.createMissingTablesAndColumns(Sessions)
            },
            Migration(8, "one pending row per messenger delivery") {
                SchemaUtils.create(PromptDeliveries)
                Prompts.selectAll().where { Prompts.closed eq false }.toList().forEach { row ->
                    val ref = row[Prompts.messageRef] ?: return@forEach
                    PromptDeliveries.insert {
                        it[id] = java.util.UUID.randomUUID()
                        it[challengeId] = row[Prompts.challengeId]
                        it[channel] = row[Prompts.channel]
                        it[externalId] = row[Prompts.externalId]
                        it[messageRef] = ref
                        it[expiresAt] = row[Prompts.expiresAt]
                        it[owner] = ""
                    }
                }
            },
        )
    }
}





