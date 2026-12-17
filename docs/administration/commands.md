# Commands and permissions

**Sentinel 2.2 (expected) · Paper or Velocity.** Use a player account for self-service
or the host console for administration. Check the required node and outcome before running a command.

## Permissions

| Node | Default | Allows |
| --- | --- | --- |
| `sentinel.link` | everyone | `/link`. On Velocity set it to `false` to deny. |
| `sentinel.status` | everyone | `/2fa`. On Velocity set it to `false` to deny. |
| `sentinel.admin` | operators (Paper), granted nodes only (Velocity) | `/sentinel`. |
| `sentinel.require` | nobody | Not a command: the player must use 2FA. |

## Players

| Command | Effect |
| --- | --- |
| `/link [channel]` | Get a code to send to the bot, or run the setup of a channel such as `totp`. |
| `/link <code>` | Enter a code received from the bot. |
| `/2fa` | Status: links, sessions, recovery codes. |
| `/2fa code <digits>` | Confirm with an authenticator code. |
| `/2fa resend` | Refresh the current login card in place, or replace it if the channel cannot edit it. |
| `/2fa unlink <channel>` | Remove a link. |
| `/2fa logout-all` | Revoke every session. |
| `/2fa recover <code>` | Use a recovery code: resets all sessions. |
| `/2fa history` | Last 20 logins. |
| `/2fa lang <locale>` | Choose the message language. |

An account with a link can change links only after the current login is confirmed.

## Administrators

| Command | Effect |
| --- | --- |
| `/sentinel reload` | Validate and apply the configuration. |
| `/sentinel debug [on\|off]` | Toggle the [debug log](logging.md) until the next reload. |
| `/sentinel status` | Storage, channel states, tracked players. |
| `/sentinel doctor` | Check the whole setup, see below. |
| `/sentinel info <player>` | Links and sessions of a player. |
| `/sentinel revoke <player>` | Revoke every session. |
| `/sentinel audit <player>` | Recent audit events. |
| `/sentinel freeze <player> [reason]` | Block logins. |
| `/sentinel unfreeze <player>` | Allow logins again. |
| `/sentinel stolen <player>` | Freeze, revoke and ban the current network. |
| `/sentinel ban <ip\|cidr> [reason]` | Ban a network. |
| `/sentinel unban <ip\|cidr>` | Remove a ban. |
| `/sentinel bans` | List active bans. |
| `/sentinel roles sync [player]` | Reconcile Discord roles (Velocity). |
| `/sentinel addons` | List addons (Velocity). |

A player who is still waiting for confirmation cannot run these.

### Doctor

`/sentinel doctor` checks the setup and prints one `OK`, `WARN` or `ERROR` line per item with
a hint how to fix it:

- the database answers a query;
- every enabled messenger has a token, and every loaded channel is connected
  (a channel that failed to start usually has a wrong token, missing bot permissions or,
  on Discord, a missing intent - the log has the exact reason);
- observation mode, `authentication.enabled: false`, `failure-policy` set to `allow`, an
  incomplete [four-eyes](../features/four-eyes.md) setup;
- Velocity: where challenged players wait (LimboAPI or `waiting-server`), the player info
  forwarding mode;
- Paper: whether the login dialog is available (1.21.7+);
- detected LimboAuth or AuthMe, and an offline-mode server that has neither.

Use the [doctor index](troubleshooting.md#doctor-findings) and share only
[redacted findings](troubleshooting.md#report-a-missing-card).

### Moving to another database

Use the shaded Paper or Velocity jar from a shell with Java 21+. There is no live
`sentinel migrate` command. The tool does not stop writers or switch the configuration.

1. **Stop every node and other writer** and keep them stopped until cutover. Back up
   the database, configuration, `secret.key` and addon files. Verify a restore. Use an
   isolated, current-schema restore as the source if possible. For an older schema,
   first start this Sentinel build on the isolated restore to upgrade it, then stop it.
2. Prepare two different directories, here `source` and `target`, each with its own
   `config.yml`. Specify the storage type and location explicitly in both files,
   even when they match the defaults. In the target set a different
   `storage.type` and an unused `file` (SQLite/H2) or a dedicated empty database with
   `host`, `port`, `database`, `username`, `password` (PostgreSQL/MariaDB/MySQL).
   MariaDB/MySQL require InnoDB. File paths are relative to each directory; use an
   absolute path to the intended final file if changing directories at cutover.
   Supply required environment variables and allow space for the whole transaction.
3. Replace `Sentinel.jar` with the plugin jar path. Check the printed direction and
   per-table source counts before running the second command. Opening a local target
   can create an empty file. Both commands refuse occupied Sentinel tables.

   ```sh
   java -cp Sentinel.jar dev.roxandi.sentinel.storage.DatabaseCopy --check source target
   java -cp Sentinel.jar dev.roxandi.sentinel.storage.DatabaseCopy --offline-copy source target
   ```

4. Require exit status zero, `--offline-copy=OK` and matching counts for every table.
   The copy checks target counts before commit. It includes audit history, sessions,
   links, addon data, pending approvals and cluster events/acks. Runtime leases and
   source schema history are excluded. Keep the original secret and addon files.
5. Apply the complete target `storage` settings to every node. Start one node with
   traffic blocked, run `/sentinel doctor` and spot-check links and sessions. Then
   start the other nodes and reopen traffic.

**Retry and rollback:** A failed data write rolls back all pages; the initialized
schema can remain. Fix the cause and repeat preflight and copy on the empty target.
If schema setup failed partway, use a fresh destination. If commit status is unclear,
inspect the target before retrying; never clear a populated database automatically.
Before accepting writes, roll back by stopping all nodes and restoring the original
configuration and source. After accepting writes, reconcile new changes before
switching back or you could lose revocations and other security updates.

### Emergency access

When every bot is down and an administrator cannot confirm their own login, run in the
**server console**:

```
sentinel bypass <player> <minutes>
```

For 1-1440 minutes the player logs in without a second factor. Bans and freezes still apply,
no session is issued, and both the bypass and every login through it are written to the audit
log (`admin.bypass`, `login.bypass`). The bypass lives in memory: a restart clears it, and in
[cluster mode](../features/cluster.md) it applies only to the proxy where it was run. The
command is refused in game.

## In the messengers

| Discord | Telegram | VK | Effect |
| --- | --- | --- | --- |
| `/link` | `/start <code>`, `/link <code>` | send the code, `/start` | Link an account. |
| `/sessions` | `/sessions` | `/sessions`, `сессии` | Active sessions. |
| `/logout-all` | `/logout_all` | `/logout_all`, `выйти везде` | Revoke every session. |
| `/unlink` | `/unlink` | `/unlink`, `отвязать` | Remove this link. |
| `/notifications` | `/notifications on\|off` | `уведомления вкл\|выкл` | Login cards on or off. |
| `/recovery` | `/recovery` | `/recovery`, `коды` | New recovery codes. |
| `/history` | `/history` | `/history`, `история` | Recent logins. |
| `/freeze`, `/unfreeze` | `/freeze`, `/unfreeze` | `заморозить`, `разморозить` | Block or unblock your account. |
| `/linked-roles` | | | Authorize Linked Roles. |
| `/sentinel <player>` | | | Admin lookup. |
| User menu: account status, freeze account | | | Admins, on a server member. |

Next: [verify a login without a trusted session](../getting-started/staff-rollout.md#check-enforcement).
