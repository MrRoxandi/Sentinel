// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.api.ChallengeId
import dev.roxandi.sentinel.core.model.PlayerId
import dev.roxandi.sentinel.core.port.ApprovalsPort
import dev.roxandi.sentinel.core.port.PendingApproval
import java.time.Instant
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

class ApprovalRepository(private val db: SentinelDatabase) : ApprovalsPort {

    override suspend fun create(approval: PendingApproval) = db.tx {
        PendingApprovals.insert {
            it[challengeId] = approval.challengeId.value
            it[player] = approval.player.value
            it[requestedBy] = approval.requestedBy.take(128)
            it[status] = approval.status
            it[createdAt] = approval.createdAt.toEpochMilli()
            it[expiresAt] = approval.expiresAt.toEpochMilli()
        }
        Unit
    }

    override suspend fun resolve(challengeId: ChallengeId, status: String, by: String?, at: Instant) = db.tx {
        PendingApprovals.update({ PendingApprovals.challengeId eq challengeId.value }) {
            it[PendingApprovals.status] = status
            it[resolvedBy] = by?.take(128)
            it[resolvedAt] = at.toEpochMilli()
        }
        Unit
    }

    override suspend fun pending(now: Instant): List<PendingApproval> = db.tx {
        PendingApprovals.selectAll()
            .where { (PendingApprovals.status eq "PENDING") and (PendingApprovals.expiresAt greater now.toEpochMilli()) }
            .map {
                PendingApproval(
                    challengeId = ChallengeId(it[PendingApprovals.challengeId]),
                    player = PlayerId(it[PendingApprovals.player]),
                    requestedBy = it[PendingApprovals.requestedBy],
                    status = it[PendingApprovals.status],
                    createdAt = Instant.ofEpochMilli(it[PendingApprovals.createdAt]),
                    expiresAt = Instant.ofEpochMilli(it[PendingApprovals.expiresAt]),
                )
            }
    }

    override suspend fun expire(now: Instant): Int = db.tx {
        PendingApprovals.update({
            (PendingApprovals.status eq "PENDING") and (PendingApprovals.expiresAt lessEq now.toEpochMilli())
        }) {
            it[status] = "EXPIRED"
            it[resolvedAt] = now.toEpochMilli()
        }
    }
}
