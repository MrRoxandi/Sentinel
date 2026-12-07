// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.net

import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.URI

/**
 * Proxy from `HTTP_PROXY` / `HTTPS_PROXY`.
 *
 * The JVM does not read these variables itself, so channels that create their own HTTP
 * clients must pass the result explicitly; a server behind a local proxy then works the
 * same way as the shell it was started from.
 */
object Proxies {

    data class Endpoint(val host: String, val port: Int) {
        fun address(): InetSocketAddress = InetSocketAddress(host, port)
        fun selector(): ProxySelector = ProxySelector.of(address())
    }

    fun fromEnvironment(env: (String) -> String? = System::getenv): Endpoint? {
        val raw = listOf("HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy")
            .firstNotNullOfOrNull { env(it)?.takeIf(String::isNotBlank) }
            ?: return null
        val uri = runCatching { URI.create(raw) }.getOrNull() ?: return null
        val host = uri.host?.takeIf(String::isNotBlank) ?: return null
        val port = if (uri.port > 0) uri.port else 8080
        return Endpoint(host, port)
    }
}
