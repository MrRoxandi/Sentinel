// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.metrics

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** Optional Prometheus scrape endpoint; bound to loopback by default in `config.yml`. */
class MetricsServer(
    private val metrics: Metrics,
    bind: String,
    port: Int,
    path: String,
) : AutoCloseable {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sentinel-metrics").apply { isDaemon = true }
    }
    private val server = HttpServer.create(InetSocketAddress(bind, port), 0).apply {
        createContext(path) { exchange ->
            val body = metrics.scrape().toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        executor = this@MetricsServer.executor
        start()
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }
}
