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
| `/sentinel reload` | Validate and report [live changes and pending restarts](../configuration/config.md#what-a-reload-applies). |
| `/sentinel debug [on\|off]` | Toggle the [debug log](logging.md) until the next reload. |
| `/sentinel status` | Storage, channel states, tracked players. |
| `/sentinel setup [discord\|telegram\|vk] [test]` | Check a messenger and optionally request a private test notification. |
| `/sentinel doctor [export]` | Check active components, or print a compact support report. |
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

### Messenger setup

On Paper and Velocity, **`sentinel.admin`** is required. The guide reads the active
settings and bot status. It never writes configuration. **Never paste a token into
chat or the console.**

1. Run `/sentinel setup` to choose a bot, then `/sentinel setup discord` (or `telegram`
   or `vk`). The console can inspect configuration and readiness.
2. Follow the hint for [messengers.yml](../configuration/messengers.md). For example,
   enable Discord, keep `${SENTINEL_DISCORD_TOKEN}` as the token reference and set
   `SENTINEL_DISCORD_TOKEN` in the service environment. Restart and repeat the check.
   In a cluster, check the node running the bot.
3. In game, finish login and use `/link discord` if needed. Complete the link with
   the bot's `/link` command in an allowed Discord server. For Telegram and VK, use
   a private chat with the bot. Keep notifications enabled.
4. Run `/sentinel setup discord test` in game. Only your own link can receive the
   button-free test. It cannot approve, deny or freeze an account. **Test requested**
   does not confirm delivery: check your messages. If nothing arrives, check bot
   permissions, private message settings and `/sentinel doctor`.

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
Use **`/sentinel doctor export`** for bug reports. Copy the output from chat or console.
It contains stable codes, severity and aggregate counts since startup. It omits free-form
values, including exception messages, addresses, tokens, account identifiers and recovery
data. It uses the same permission as doctor and sends nothing to an external service.

| Codes | What to check |
| --- | --- |
| `SEN_DATABASE_OK`, `SEN_DATABASE_FAILED` | Live account query against the active storage pool. |
| `SEN_AUTH_ENABLED`, `SEN_AUTH_DISABLED`, `SEN_POLICY_ALLOW`, `SEN_FOUR_EYES` | Gate switch, fail-open rules and second-approval prerequisites. Enabled alone does not guarantee delivery. |
| `SEN_TOKEN_MISSING`, `SEN_CHANNEL_MISSING`, `SEN_CHANNEL_STARTING`, `SEN_CHANNEL_DOWN`, `SEN_CHANNEL_OK` | Credentials, registration and channel readiness. Recheck after startup. |
| `SEN_OBSERVATION`, `SEN_MODE_STARTING`, `SEN_MODE_READY`, `SEN_MODE_UNAVAILABLE` | [Deployment mode](../getting-started/installation.md#startup-and-recovery). Only a fresh setup permits observation. |
| `SEN_CLUSTER_LEADER`, `SEN_CLUSTER_FOLLOWER` | Bots are expected on the current leader. |
| `SEN_HOLD_LIMBO`, `SEN_HOLD_BACKEND`, `SEN_HOLD_MISSING` | Velocity holding route. Backend registration does not prove reachability. |
| `SEN_DIALOG_OK`, `SEN_DIALOG_FALLBACK` | Paper dialog eligibility or in-world freeze. |
| `SEN_FORWARDING_OK`, `SEN_FORWARDING_NONE`, `SEN_INTEGRATION_READY`, `SEN_OFFLINE_UNPROTECTED` | Forwarding and primary login integration. |
| `SEN_GEOIP_OK`, `SEN_GEOIP_MISSING` | Country database when country challenges are enabled. |
| `SEN_METRICS_OK`, `SEN_METRICS_DOWN` | Whether the enabled metrics listener started. |
| `SEN_RESTART_REQUIRED` | The last valid reload left startup settings pending. Run regular doctor locally for paths. |
| `SEN_OUTCOMES`, `SEN_TIMEOUTS` | [Challenge outcomes and timeout stages](../features/metrics.md), even with the HTTP endpoint disabled. |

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
