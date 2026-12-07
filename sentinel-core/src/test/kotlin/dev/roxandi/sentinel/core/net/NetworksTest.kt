// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.net

import java.net.InetAddress
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NetworksTest {

    private fun address(text: String) = InetAddress.getByName(text)

    @Test
    fun `ipv4 prefix clears host bits`() {
        assertEquals("203.0.113.0/24", Networks.prefix(address("203.0.113.7"), 24))
        assertEquals("203.0.113.7/32", Networks.of(address("203.0.113.7"), 32, 64))
    }

    @Test
    fun `ipv6 prefix is canonical`() {
        assertEquals("2001:db8:abcd::/48", Networks.of(address("2001:db8:abcd:12::5"), 32, 48))
    }

    @Test
    fun `ipv4 mapped addresses are treated as ipv4`() {
        assertEquals("203.0.113.7/32", Networks.of(address("::ffff:203.0.113.7"), 32, 64))
        assertTrue(Networks.contains("203.0.113.0/24", address("::ffff:203.0.113.7")))
    }

    @Test
    fun `contains matches only the same network`() {
        assertTrue(Networks.contains("2001:db8::/64", address("2001:db8::1")))
        assertFalse(Networks.contains("2001:db8::/64", address("2001:db9::1")))
        assertFalse(Networks.contains("203.0.113.0/24", address("2001:db8::1")))
        assertTrue(Networks.contains("*", address("203.0.113.7")))
    }

    @Test
    fun `masked forms hide the host part`() {
        assertEquals("203.0.113.x", Networks.masked(address("203.0.113.7")))
        assertEquals("2001:db8:abcd::/48", Networks.masked(address("2001:db8:abcd:1::9")))
    }

    @Test
    fun `canonical rejects names and junk`() {
        assertNull(Networks.canonical("example.com"))
        assertNull(Networks.canonical("203.0.113.7/33"))
        assertNull(Networks.canonical("not an address"))
        assertEquals("203.0.113.0/24", Networks.canonical("203.0.113.9/24"))
        assertEquals("*", Networks.canonical("*"))
    }

    @Test
    fun `scope ids are stripped`() {
        val (parsed, width) = Networks.parse("fe80::1%eth0/64")!!
        assertEquals(64, width)
        assertEquals("fe80::/64", Networks.prefix(parsed, width))
    }
}
