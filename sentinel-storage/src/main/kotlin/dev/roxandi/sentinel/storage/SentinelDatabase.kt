// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import dev.roxandi.sentinel.core.config.StorageConfig
import dev.roxandi.sentinel.core.config.StorageType
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/**
 * The connection pool and the only place that touches JDBC.
 *
 * Transactions run on an IO dispatcher limited to the pool size, so the database can never
 * be flooded with more concurrent transactions than it has connections.
 */
class SentinelDatabase private constructor(
    val database: Database,
    val type: StorageType,
    private val dataSource: HikariDataSource,
    poolSize: Int,
) : AutoCloseable {

    private val dispatcher = Dispatchers.IO.limitedParallelism(poolSize.coerceAtLeast(1), "sentinel-db")

    suspend fun <T> tx(block: JdbcTransaction.() -> T): T = withContext(dispatcher) {
        transaction(database) { block() }
    }

    override fun close() {
        dataSource.close()
    }

    companion object {
        fun open(config: StorageConfig, dataDir: Path): SentinelDatabase {
            val hikari = HikariConfig().apply {
                jdbcUrl = url(config, dataDir)
                // DriverManager does not see drivers from a plugin class loader; load it by name.
                driverClassName = driver(config.type)
                username = config.username
                password = config.password
                poolName = "sentinel"
                connectionTimeout = config.pool.connectionTimeout.toMillis()
                // SQLite has a single writer; a bigger pool only produces busy timeouts.
                maximumPoolSize = if (config.type == StorageType.SQLITE) 1 else config.pool.maxSize
                minimumIdle = if (config.type == StorageType.SQLITE) 1 else config.pool.minIdle
                isAutoCommit = true
                transactionIsolation = "TRANSACTION_READ_COMMITTED"
            }
            val source = HikariDataSource(hikari)
            val database = Database.connect(source)
            return SentinelDatabase(database, config.type, source, hikari.maximumPoolSize)
        }

        private fun driver(type: StorageType): String = when (type) {
            StorageType.SQLITE -> "org.sqlite.JDBC"
            StorageType.H2 -> "org.h2.Driver"
            StorageType.MARIADB, StorageType.MYSQL -> "org.mariadb.jdbc.Driver"
            StorageType.POSTGRESQL -> "org.postgresql.Driver"
        }

        private fun url(config: StorageConfig, dataDir: Path): String {
            val file = dataDir.resolve(config.file).toAbsolutePath()
            return when (config.type) {
                StorageType.SQLITE ->
                    "jdbc:sqlite:$file?journal_mode=WAL&busy_timeout=5000&foreign_keys=on"

                StorageType.H2 -> "jdbc:h2:file:$file;DB_CLOSE_ON_EXIT=FALSE"
                StorageType.MARIADB, StorageType.MYSQL ->
                    "jdbc:mariadb://${config.host}:${config.port}/${config.database}"

                StorageType.POSTGRESQL ->
                    "jdbc:postgresql://${config.host}:${config.port}/${config.database}"
            }
        }
    }
}
