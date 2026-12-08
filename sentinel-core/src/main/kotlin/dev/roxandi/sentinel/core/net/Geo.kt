// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.net

import com.maxmind.geoip2.DatabaseReader
import dev.roxandi.sentinel.core.log.Log
import dev.roxandi.sentinel.core.log.warnOnFailure
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path

/** Country lookup used by risk rules; null means "unknown", never a guessed country. */
fun interface GeoProvider {
    fun country(address: InetAddress): String?
}

/**
 * Local GeoLite2-Country lookup. The database file is optional: a missing or unreadable
 * file disables country checks instead of failing the proxy.
 */
class MaxMindGeoProvider private constructor(private val reader: DatabaseReader?) : GeoProvider, AutoCloseable {

    val available: Boolean get() = reader != null

    override fun country(address: InetAddress): String? {
        val database = reader ?: return null
        return runCatching {
            database.tryCountry(address).orElse(null)?.country?.isoCode
        }.getOrNull()?.takeUnless { it.isBlank() }
    }

    override fun close() {
        runCatching { reader?.close() }
    }

    companion object {
        fun open(database: Path): MaxMindGeoProvider? {
            if (!Files.isRegularFile(database)) {
                Log.info("No GeoIP database at $database; country checks are off")
                return null
            }
            return runCatching {
                MaxMindGeoProvider(DatabaseReader.Builder(database.toFile()).build())
            }.warnOnFailure { "GeoIP database $database could not be opened" }.getOrNull()
        }
    }
}
