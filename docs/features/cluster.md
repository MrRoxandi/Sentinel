# Cluster mode

**Sentinel 2.2 (expected) · Velocity.** With multiple proxies and a shared database,
configure distinct nodes and verify a single messenger leader.

Two or more proxies can share one database. Only one node runs the messenger bots, and
state changes such as a session revocation are delivered to every node exactly once.

```yaml
cluster:
  enabled: true
  node-id: proxy-1
```

`node-id` must be unique per proxy.

## Lease

`sentinel_leases` holds one row per named lease. The messenger lease is
`sentinel-messenger`; a node acquires it for 30 seconds and renews every 10 seconds. A
crashed node stops renewing, the lease expires and the next node takes over. Channels start
only while the node is the leader and stop when the lease is lost.

The lease update is conditional (`owner = me OR expires_at <= now`), so the database picks a
single winner. SQLite/H2 use a plain insert, PostgreSQL/MariaDB use `INSERT IGNORE`.
`/sentinel status` and the startup log show the current leader state; the `sentinel_leases`
row is the source of truth. `release` is used on a clean shutdown.

## Events

`sentinel_events` is an append-only queue:
`id`, `kind`, `payload`, `node_id`, `created_at`, `consumed_at`.
`sentinel_event_acks` records `(event_id, node_id)` so each node applies an event once;
`poll` returns only unacknowledged events, 50 at a time, every second.

Current event: `sessions.revoked` with the player UUID. A node that revokes locally (admin
command, recovery code, unlink) publishes it; other nodes kick the player with the revoked
message and close their cards. The origin node ignores its own event.

Events older than the purge window are deleted together with their acknowledgements. The
background loop calls `purge` on a retention schedule.

## Limitations

- The queue is polling based, not PostgreSQL `LISTEN/NOTIFY`; one second latency.
- Messenger channels are leader-only, addon channels currently start on every node.
- The only replicated action is session revocation; challenge decisions are still handled
  by the node that owns the player actor.
- The lease and queue are covered by SQLite/H2 tests; MariaDB/PostgreSQL use the same
  conditional SQL but are not in Testcontainers yet.

Next: [check status](../administration/commands.md#administrators) on each proxy and compare the leader state.
