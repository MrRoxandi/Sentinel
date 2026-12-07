// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.core.policy

import java.time.Duration

/** What to do when a dependency required for a decision is unreachable. */
enum class FailurePolicy {
    ALLOW,
    DENY,

    /** Only a player with a valid session may pass; everyone else is refused. */
    SESSION_ONLY,
}

/** When a linked player is asked to confirm. */
data class ChallengeWhen(
    val noSession: Boolean = true,
    val newNetwork: Boolean = true,
    val newClientBrand: Boolean = false,
    val newCountry: Boolean = false,
)

/** Values the reducer reads on every transition. */
data class Policies(
    val challengeTimeout: Duration = Duration.ofSeconds(90),
    val storageFailure: FailurePolicy = FailurePolicy.DENY,
    val messengerFailure: FailurePolicy = FailurePolicy.SESSION_ONLY,
    val challengeWhen: ChallengeWhen = ChallengeWhen(),
) {
    init {
        require(!challengeTimeout.isNegative && !challengeTimeout.isZero) {
            "challenge timeout must be positive"
        }
        require(storageFailure != FailurePolicy.SESSION_ONLY) {
            "storage failure policy is ALLOW or DENY"
        }
    }

    companion object {
        fun defaults(): Policies = Policies()
    }
}

