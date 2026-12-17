# Velocity network with PostgreSQL

**Expected:** Sentinel 2.2, JDK 21, Velocity 3.4.0, LimboAPI 1.1.27, PostgreSQL 18.
**Requires:** the [Velocity prerequisites](velocity.md), one proxy, multiple private
backends and local PostgreSQL with DBA access. **Result:** staff-only Telegram approval
and persistent network sessions in PostgreSQL.

1. Existing SQLite data? Follow the [cutover procedure](../administration/maintenance.md#database-cutover)
   instead of pointing the proxy at a new empty database.
2. As the database administrator on the DB host, create a dedicated login and empty
   database. Use the hidden password prompt and store the same value in the proxy
   service's `SENTINEL_DB_PASSWORD` secret environment variable.

   ```sh
   createuser --pwprompt --no-superuser --no-createdb --no-createrole sentinel
   createdb --owner=sentinel sentinel
   psql -h localhost -U sentinel -d sentinel -W -c 'SELECT current_database(), current_user;'
   ```

   Expect `sentinel` for both. Permit only the intended client in `pg_hba.conf`.
   The login needs schema creation and table migration rights in this database.
3. [Prepare the network](velocity.md#prepare-the-network), install LimboAPI and
   use [Telegram and files](../../examples/2.2/README.md#telegram-and-files) with
   `data=plugins/sentinel`, `recipe=postgresql`. Check the [storage block](../../examples/2.2/postgresql/config.yml):
   `localhost:5432` is relative to the Java process. The `network` preset trusts a
   `/24`; override `sessions.ipv4-prefix: 32` for exact IP matching.
4. Start the proxy. Require `OK Database postgresql answers.` and complete
   [both player checks](velocity.md#enrollment-and-verification). Restart and check
   `sentinel info StaffTest` still lists Telegram. Revoke and approve again to verify
   writes. Check the [backup and restore](../administration/maintenance.md) before rollout.

If doctor reports `invalid byte sequence for encoding "UTF8": 0x00` while the
SQL check succeeds, inspect the candidate's database probe: a lookup containing
a NUL character is invalid PostgreSQL text. Keep rollout blocked until the probe
passes; changing credentials or reinitializing the database will not fix that query.

Multiple backends do not require multiple Sentinel instances. For multiple proxies,
review [cluster limitations](../features/cluster.md#limitations) separately; sharing
the database alone does not coordinate Telegram polling or pending challenges.
