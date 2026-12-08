// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.net

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.Locale

/**
 * Canonical network prefixes.
 *
 * A session and a ban both store a prefix such as `203.0.113.0/32` or `2001:db8::/64`,
 * never a bare address with an implicit width. IPv4-mapped IPv6 addresses are treated as
 * IPv4 so the same client does not get two different keys.
 */
object Networks {

    fun normalize(address: InetAddress): InetAddress = when {
        address is Inet6Address && isV4Mapped(address) ->
            InetAddress.getByAddress(address.address.copyOfRange(12, 16))

        else -> address
    }

    /** The network a connection belongs to, with the configured prefix width. */
    fun of(address: InetAddress, ipv4Prefix: Int = 32, ipv6Prefix: Int = 64): String {
        val normalized = normalize(address)
        val width = if (normalized is Inet4Address) ipv4Prefix else ipv6Prefix
        return prefix(normalized, width)
    }

    /** Canonical `address/width` string. Host bits are cleared. */
    fun prefix(address: InetAddress, width: Int): String {
        val normalized = normalize(address)
        val bytes = normalized.address
        val bits = bytes.size * 8
        require(width in 0..bits) { "prefix width $width does not fit a ${bits}-bit address" }
        val masked = bytes.copyOf()
        for (bit in width until bits) {
            val index = bit / 8
            masked[index] = (masked[index].toInt() and (0xFF xor (0x80 shr (bit % 8)))).toByte()
        }
        return "${format(InetAddress.getByAddress(masked))}/$width"
    }

    /** True when [address] falls inside [network] (an address or a CIDR string). */
    fun contains(network: String, address: InetAddress): Boolean {
        val (base, width) = parse(network) ?: return network == "*"
        val candidate = normalize(address)
        if (base.address.size != candidate.address.size) return false
        return prefix(candidate, width) == prefix(base, width)
    }

    /** Parses `ip` or `ip/width`; returns null for junk. */
    fun parse(text: String): Pair<InetAddress, Int>? {
        val trimmed = text.trim()
        if (trimmed == "*") return null
        val slash = trimmed.indexOf('/')
        val host = if (slash >= 0) trimmed.substring(0, slash) else trimmed
        // Literal addresses only: getByName would otherwise resolve DNS names.
        val literal = host.substringBefore('%')
        if (!LITERAL.matches(literal)) return null
        val address = try {
            InetAddress.getByName(literal)
        } catch (_: Exception) {
            return null
        }
        val width = if (slash >= 0) {
            trimmed.substring(slash + 1).toIntOrNull() ?: return null
        } else {
            address.address.size * 8
        }
        if (width !in 0..address.address.size * 8) return null
        return normalize(address) to width
    }

    /** Address shown on a login card: `203.0.113.x` for IPv4, `2001:db8:abcd::/48` for IPv6. */
    fun masked(address: InetAddress): String {
        val normalized = normalize(address)
        return if (normalized is Inet4Address) {
            val octets = normalized.address.map { it.toInt() and 0xFF }
            "${octets[0]}.${octets[1]}.${octets[2]}.x"
        } else {
            prefix(normalized, 48)
        }
    }

    /** Lower-case, canonical form of a user-supplied network; null when it is not one. */
    fun canonical(text: String): String? {
        val trimmed = text.trim()
        if (trimmed == "*") return "*"
        val (address, width) = parse(trimmed) ?: return null
        return prefix(address, width)
    }

    private fun isV4Mapped(address: Inet6Address): Boolean {
        val bytes = address.address
        if (bytes.size != 16) return false
        for (i in 0 until 10) if (bytes[i] != 0.toByte()) return false
        return bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
    }

    /** For logs and audit rows. */
    fun display(address: InetAddress): String =
        format(normalize(address)).lowercase(Locale.ROOT)

    /** RFC 5952 form: Java's hostAddress expands IPv6, which makes audit rows noisy. */
    private fun format(address: InetAddress): String {
        val bytes = address.address
        if (bytes.size == 4) return bytes.joinToString(".") { (it.toInt() and 0xFF).toString() }

        val groups = IntArray(8) { i ->
            ((bytes[i * 2].toInt() and 0xFF) shl 8) or (bytes[i * 2 + 1].toInt() and 0xFF)
        }
        var bestStart = -1
        var bestLength = 0
        var index = 0
        while (index < groups.size) {
            if (groups[index] != 0) {
                index++
                continue
            }
            val start = index
            while (index < groups.size && groups[index] == 0) index++
            val length = index - start
            if (length >= 2 && length > bestLength) {
                bestStart = start
                bestLength = length
            }
        }
        if (bestStart < 0) return groups.joinToString(":") { it.toString(16) }

        val text = StringBuilder()
        for (i in 0 until bestStart) {
            if (i > 0) text.append(':')
            text.append(groups[i].toString(16))
        }
        text.append("::")
        for (i in bestStart + bestLength until groups.size) {
            if (i > bestStart + bestLength) text.append(':')
            text.append(groups[i].toString(16))
        }
        return text.toString()
    }

    private val LITERAL = Regex("[0-9A-Fa-f:.]+")
}
