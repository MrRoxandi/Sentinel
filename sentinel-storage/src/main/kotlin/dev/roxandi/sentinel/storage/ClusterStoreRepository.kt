// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Roxandi

package dev.roxandi.sentinel.storage

import dev.roxandi.sentinel.core.cluster.ClusterEvent
import dev.roxandi.sentinel.core.cluster.ClusterStore
import java.time.Duration
import java.time.Instant
import java.util.UUID
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

class ClusterStoreRepository(private val db: SentinelDatabase) : ClusterStore {

    override suspend fun acquire(lease: String, owner: String, ttl: Duration, now: Instant): Boolean = db.tx {
        val type = this@ClusterStoreRepository.db.type
        val expires = now.plus(ttl).toEpochMilli()
        val updated = Leases.update({
            (Leases.name eq lease) and
                ((Leases.owner eq owner) or (Leases.expiresAt lessEq now.toEpochMilli()))
        }) {
            it[Leases.owner] = owner
            it[expiresAt] = expires
            it[updatedAt] = now.toEpochMilli()
        }
        if (updated > 0) return@tx true

        val exists = Leases.selectAll().where { Leases.name eq lease }.any()
        if (exists) return@tx false

        val inserted = runCatching {
            Leases.insert {
                it[name] = lease
                it[Leases.owner] = owner
                it[expiresAt] = expires
                it[updatedAt] = now.toEpochMilli()
            }
        }.isSuccess
        inserted
    }

    override suspend fun renew(lease: String, owner: String, ttl: Duration, now: Instant): Boolean = db.tx {
        Leases.update({
            (Leases.name eq lease) and
                (Leases.owner eq owner) and
                (Leases.expiresAt greater now.toEpochMilli())
        }) {
            it[expiresAt] = now.plus(ttl).toEpochMilli()
            it[updatedAt] = now.toEpochMilli()
        } > 0
    }

    override suspend fun release(lease: String, owner: String) = db.tx {
        Leases.deleteWhere { (Leases.name eq lease) and (Leases.owner eq owner) }
        Unit
    }

    override suspend fun owner(lease: String, now: Instant): String? = db.tx {
        Leases.selectAll()
            .where { (Leases.name eq lease) and (Leases.expiresAt greater now.toEpochMilli()) }
            .firstOrNull()
            ?.get(Leases.owner)
    }

    override suspend fun enqueue(kind: String, payload: String, nodeId: String, at: Instant): UUID = db.tx {
        val id = UUID.randomUUID()
        ClusterEvents.insert {
            it[ClusterEvents.id] = id
            it[ClusterEvents.kind] = kind
            it[ClusterEvents.payload] = payload.take(4096)
            it[ClusterEvents.nodeId] = nodeId
            it[createdAt] = at.toEpochMilli()
        }
        id
    }

    override suspend fun poll(nodeId: String, limit: Int, now: Instant): List<ClusterEvent> = db.tx {
        val acked = ClusterEventAcks.selectAll()
            .where { ClusterEventAcks.nodeId eq nodeId }
            .map { it[ClusterEventAcks.eventId] }
            .toSet()
        val candidates = ClusterEvents.selectAll()
            .orderBy(ClusterEvents.createdAt to SortOrder.ASC)
            .limit(500)
            .map {
                ClusterEvent(
                    id = it[ClusterEvents.id],
                    kind = it[ClusterEvents.kind],
                    payload = it[ClusterEvents.payload],
                    nodeId = it[ClusterEvents.nodeId],
                    createdAt = Instant.ofEpochMilli(it[ClusterEvents.createdAt]),
                )
            }
            .filter { it.id !in acked }
            .take(limit)
        candidates.forEach { event ->
            runCatching {
                ClusterEventAcks.insert {
                    it[eventId] = event.id
                    it[ClusterEventAcks.nodeId] = nodeId
                    it[at] = now.toEpochMilli()
                }
            }
        }
        candidates
    }

    override suspend fun purge(before: Instant): Int = db.tx {
        val ids = ClusterEvents.selectAll()
            .where { ClusterEvents.createdAt less before.toEpochMilli() }
            .map { it[ClusterEvents.id] }
        ids.forEach { eventId ->
            ClusterEventAcks.deleteWhere { ClusterEventAcks.eventId eq eventId }
            ClusterEvents.deleteWhere { ClusterEvents.id eq eventId }
        }
        ids.size
    }
}

