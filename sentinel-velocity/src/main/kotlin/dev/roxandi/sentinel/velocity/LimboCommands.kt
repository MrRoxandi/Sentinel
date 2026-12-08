// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.velocity

private val ALLOWED = setOf("link", "2fa")

/** The proxy command to run for a line typed in the virtual limbo, or null to refuse it. */
internal fun limboCommand(chat: String): String? {
    if (!chat.startsWith("/")) return null
    val words = chat.substring(1).trim().split(Regex("\\s+"))
    val name = words.first().lowercase()
    if (name !in ALLOWED) return null
    return (listOf(name) + words.drop(1)).joinToString(" ")
}
