// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.core.config.ConfigLoader
import dev.roxandi.sentinel.core.config.StorageConfig
import dev.roxandi.sentinel.core.config.StorageType
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.exists
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/** Offline only: all nodes must stay stopped through verification and cutover. */
object DatabaseCopy {

    /** Parents first; cluster leases are runtime state and the schema table belongs to the target. */
    private val TABLES: List<Table> = SCHEMA_TABLES.filter { it != Leases } + PendingApprovals

    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 3 && args[0] in listOf("--check", "--offline-copy"))
        val sourceDir = Path.of(args[1]).toRealPath()
        val targetDir = Path.of(args[2]).toRealPath()
        require(!Files.isSameFile(sourceDir, targetDir))
        fun storage(dir: Path): StorageConfig {
            val result = ConfigLoader(dir).load(requireExplicitStorage = true)
            require(result.ok) { result.problems.map { it.path }.joinToString() }
            return result.config!!.storage
        }
        val from = storage(sourceDir)
        val to = storage(targetDir)
        require(from.type != to.type && setOf(from.type, to.type) != setOf(StorageType.MYSQL, StorageType.MARIADB))
        when (from.type) {
            StorageType.SQLITE -> require(Files.isRegularFile(sourceDir.resolve(from.file)))
            StorageType.H2 -> require(Files.isRegularFile(sourceDir.resolve("${from.file}.mv.db")))
            else -> Unit
        }
        println("${from.type} -> ${to.type}")
        runBlocking {
            SentinelDatabase.open(from, sourceDir).use { source ->
                SentinelDatabase.open(to, targetDir).use { target ->
                    val counts = if (args[0] == "--check") preflight(source, target) else copy(source, target)
                    counts.forEach { (table, count) -> println("$table=$count") }
                    println("${args[0]}=OK")
                }
            }
        }
    }

    private suspend fun preflight(source: SentinelDatabase, target: SentinelDatabase): Map<String, Long> {
        Migrator(source).requireCurrent()
        // Check before DDL: even an old or partially initialized occupied target must stay untouched.
        target.tx {
            (TABLES + Leases).filter { it.exists() }.forEach { table ->
                require(!table.selectAll().limit(1).any()) { table.tableName }
            }
        }
        if (target.tx { SchemaVersion.exists() }) Migrator(target).requireCurrent()
        return source.tx { TABLES.associate { it.tableName to it.selectAll().count() } }
    }

    internal suspend fun copy(source: SentinelDatabase, target: SentinelDatabase): Map<String, Long> {
        val expected = preflight(source, target)
        Migrator(target).migrateSuspend()
        return target.tx {
            maxAttempts = 1
            val writer = this
            if (target.type == StorageType.MARIADB || target.type == StorageType.MYSQL) {
                val transactional = exec(
                    "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND engine = 'InnoDB'",
                ) { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }.orEmpty()
                require(TABLES.all { it.tableName in transactional })
            }
            (TABLES + Leases).forEach { require(!it.selectAll().limit(1).any()) { it.tableName } }
            transaction(source.database, Connection.TRANSACTION_SERIALIZABLE) {
                maxAttempts = 1
                for (table in TABLES) {
                    var offset = 0L
                    var lastId: UUID? = null
                    while (true) {
                        val query = table.selectAll().limit(BATCH)
                        if (table == Audit) {
                            lastId?.let { id -> query.where { Audit.id greater id } }
                            query.orderBy(Audit.id)
                        } else {
                            table.primaryKey!!.columns.forEach { query.orderBy(it) }
                            query.offset(offset)
                        }
                        val rows = query.toList()
                        if (rows.isEmpty()) break
                        if (table == Audit) lastId = rows.last()[Audit.id]
                        transaction(target.database) {
                            check(this === writer)
                            table.batchInsert(rows, shouldReturnGeneratedValues = false) { row ->
                                table.columns.forEach { column ->
                                    @Suppress("UNCHECKED_CAST")
                                    this[column as Column<Any?>] = row[column]
                                }
                            }
                        }
                        if (rows.size < BATCH) break
                        offset += rows.size
                    }
                }
            }
            TABLES.forEach { check(it.selectAll().count() == expected[it.tableName]) { it.tableName } }
            expected
        }
    }

    private const val BATCH = 500
}
