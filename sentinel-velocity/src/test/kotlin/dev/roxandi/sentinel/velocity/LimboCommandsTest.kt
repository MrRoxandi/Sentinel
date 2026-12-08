// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LimboCommandsTest {

    @Test
    fun `only the second-factor commands leave the virtual limbo`() {
        assertEquals("2fa code 123456", limboCommand("/2FA  code 123456"))
        assertEquals("link", limboCommand("/link"))
        listOf("/server lobby", "/sentinel revoke x", "/velocity:server lobby", "/linkx", "/", "link", "hello")
            .forEach { assertNull(limboCommand(it), it) }
    }
}
