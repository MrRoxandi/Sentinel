// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.api

import java.util.UUID

/** Identifies one login request; decisions and timeouts carry it so stale input is ignored. */
@JvmInline
value class ChallengeId(val value: UUID) {

    override fun toString(): String = value.toString()

    companion object {
        fun random(): ChallengeId = ChallengeId(UUID.randomUUID())
    }
}

/** What the player chose on the login card. */
enum class Decision {
    APPROVE,
    APPROVE_AND_TRUST,
    DENY,
    BAN,
}

/** How a login card was closed after the fact; used to edit the message in place. */
enum class PromptOutcome {
    APPROVED,
    DENIED,
    BANNED,
    EXPIRED,
    CANCELLED,
    DISCONNECTED,
}
