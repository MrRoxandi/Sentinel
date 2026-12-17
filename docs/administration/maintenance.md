# Backups, cutover and rollback

**Sentinel 2.2, standalone Paper or Velocity.** Requires console, private maintenance
access, service and database control, protected backup storage and a restore host.
Result: one authoritative database, with links, bans and encrypted data intact.

## Before upgrading

1. Close ingress, drain players and pending cards, stop **all** writers including
   other proxies. Record versions, JAR hashes, storage endpoint, forwarding mode,
   UUIDs and the secret-manager versions needed for rollback.
2. Save the old plugin and addon JARs, complete data directory (including `secret.key`,
   languages and configuration), and a matching database snapshot. Keep backups
   encrypted and restrict access. Never regenerate the encryption key during restore.
3. SQLite uses WAL. After clean shutdown copy the whole directory including any
   `-wal` and `-shm` files; include an externally configured DB separately.
   Example from the server root with a new protected destination:

   ```sh
   umask 077
   data=plugins/Sentinel  # Velocity: plugins/sentinel
   backup=$(mktemp -d /secure/backups/sentinel.XXXXXXXX)
   cp -a "$data" "$backup/data"
   sqlite3 -readonly "$backup/data/sentinel.db" 'PRAGMA integrity_check;'
   ```

   Expect `ok`. For PostgreSQL use a consistent dump and restore into a **new**
   database as its owner (example with local PostgreSQL client tools):

   ```sh
   pg_dump -h localhost -U sentinel -W -Fc -f "$backup/sentinel.dump" sentinel
   pg_restore -h localhost -U sentinel -W --exit-on-error -d sentinel_restore "$backup/sentinel.dump"
   ```

4. Rehearse on an isolated copy with bot traffic blocked, matching key and **no**
   production endpoints. Compare counts below and verify a known account. Then test
   the candidate on that copy before upgrading the closed production service.
   Keep the prior snapshot until acceptance.

## Database cutover

1. Follow the backup steps. For SQLite to PostgreSQL, [provision an empty target](../getting-started/postgresql.md).
   In the existing `storage` section add its `host`, `port`, `database`, `username`
   and `password: ${SENTINEL_DB_PASSWORD}`. Keep **`type: sqlite` and the original
   `file`**. For a server database to SQLite, retain the source settings and set
   `file` to a new unused path. Same-engine moves need native backup/restore.
2. Start only one maintenance instance on the **source** with the new environment
   and settings. Block bot updates and joins; do not make account changes.
   Confirm the source with `sentinel doctor`. In the console run
   `sentinel migrate postgresql` (or `sqlite`, `h2`, `mariadb`, `mysql` as appropriate).
   Wait for `Copied … rows to postgresql.` before stopping the instance.
3. Compare source and target using read-only SQL before opening either to players:

   ```sql
   SELECT 'accounts', count(*) FROM sentinel_accounts
   UNION ALL SELECT 'links', count(*) FROM sentinel_links
   UNION ALL SELECT 'sessions', count(*) FROM sentinel_sessions
   UNION ALL SELECT 'bans', count(*) FROM sentinel_bans
   UNION ALL SELECT 'recovery', count(*) FROM sentinel_recovery_codes
   UNION ALL SELECT 'channel data', count(*) FROM sentinel_channel_data
   UNION ALL SELECT 'audit', count(*) FROM sentinel_audit;
   ```

   Investigate mismatches before switching. Leases are runtime state; schema
   metadata belongs to the target. [Failed copy](runbooks.md#failed-migration)?
   Do not reuse a partially populated target.
4. Only now change `storage.type` on every node. Preserve the same `secret.key`.
   Restore bot access, restart one node, verify doctor and `sentinel info StaffTest`,
   challenge a test account and verify RegularTest. Bring remaining nodes up on
   the same database, then reopen ingress. Retain the source offline.

## Credential rotation

1. Close ingress and drain connections. For database rotation, prepare a replacement
   login with equivalent schema rights or change the password during downtime;
   test the connection using a hidden prompt. For Telegram use BotFather's `/revoke`
   and obtain the replacement token for the same bot. Revoke exposed secrets immediately.
2. Update the service manager's secret environment on every affected instance,
   including standby nodes. Change `storage.username` if needed. Leave secret
   references in YAML. Restart processes; a plugin reload cannot refresh their environment.
3. Require a working database query, bot `/help`, fresh card and approval. Retire
   any still-valid old credentials. If verification fails keep traffic closed and
   correct the environment or issue another credential. `secret.key` encrypts
   stored data; replacing it is not credential rotation.

## Rollback

1. Close ingress and stop every candidate instance. Preserve the failed state and
   sanitized first error. If new writes occurred, reconcile revocations, freezes,
   bans, consumed codes and changed links before reopening; blindly restoring an
   older snapshot can restore access. Keep affected accounts blocked until verified.
2. Restore the old JARs, configuration, key and matching pre-upgrade database into
   a clean location. For a failed copy before cutover, select the intact source.
   Never start an older binary against an upgraded schema. Check current credentials.
3. Start one isolated instance. Verify doctor, account counts, a refused login,
   fresh staff challenge and ordinary-player access. Restore other nodes and
   traffic only after [verification](runbooks.md#restore-service).
