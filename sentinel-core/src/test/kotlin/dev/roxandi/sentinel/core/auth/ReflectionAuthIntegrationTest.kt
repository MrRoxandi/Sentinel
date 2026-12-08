// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.auth

import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReflectionAuthIntegrationTest {

    private val player = UUID.randomUUID()

    @Test
    fun `isAuthenticated and changePassword use the reflected API`() = runBlocking {
        val api = FakeAuthApi()
        val bridge = ReflectionAuthIntegration("fake", api) { "player-object" }

        assertFalse(bridge.isAuthenticated(player))
        assertFalse(bridge.changePassword(player, "old", "new"))

        api.authenticated = true
        assertTrue(bridge.isAuthenticated(player))
        assertTrue(bridge.changePassword(player, "old", "new"))
        assertEquals("player-object:old:new", api.changed)
    }

    @Test
    fun `a missing player is not authenticated`() = runBlocking {
        val bridge = ReflectionAuthIntegration("fake", FakeAuthApi()) { null }
        assertFalse(bridge.isAuthenticated(player))
        assertFalse(bridge.changePassword(player, "old", "new"))
    }

    class FakeAuthApi {
        var authenticated = false
        var changed: String? = null

        fun isAuthenticated(player: Any): Boolean = authenticated

        fun changePassword(player: Any, current: String, new: String): Boolean {
            changed = "$player:$current:$new"
            return true
        }
    }
}
