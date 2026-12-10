// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * Copies every Sentinel table from one database into another, for `sentinel migrate`.
 *
 * The target is migrated first and must hold no accounts, so a copy never mixes two
 * installations. Times are plain BIGINT columns and ids are UUIDs, so rows move unchanged
 * between SQLite, H2, MariaDB and PostgreSQL.
 */
object DatabaseCopy {

    /** Parents first; cluster leases are runtime state and the schema table belongs to the target. */
    private val TABLES: List<Table> = SCHEMA_TABLES.filter { it != Leases } + PendingApprovals

    /** Returns the number of rows copied per table name. */
    suspend fun copy(source: SentinelDatabase, target: SentinelDatabase): Map<String, Int> {
        Migrator(target).migrateSuspend()
        val occupied = target.tx { Accounts.selectAll().limit(1).any() }
        require(!occupied) { "the target database already has Sentinel accounts" }
        return TABLES.associate { table ->
            // ponytail: one table is held in memory at a time; page by key if audit logs reach millions of rows.
            val rows = source.tx { table.selectAll().toList() }
            rows.chunked(BATCH).forEach { chunk ->
                target.tx {
                    table.batchInsert(chunk, shouldReturnGeneratedValues = false) { row ->
                        table.columns.forEach { column ->
                            @Suppress("UNCHECKED_CAST")
                            this[column as Column<Any?>] = row[column]
                        }
                    }
                }
            }
            table.tableName to rows.size
        }
    }

    private const val BATCH = 500
}
