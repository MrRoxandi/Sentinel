# Commands and permissions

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
| `/2fa resend` | Send the card again. |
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

Use **`/sentinel doctor export`** for bug reports. Copy the output from chat or console.
It contains stable codes, severity and aggregate counts since startup. It omits free-form
values, including exception messages, addresses, tokens, account identifiers and recovery
data. It uses the same permission as doctor and sends nothing to an external service.

| Codes | What to check |
| --- | --- |
| `SEN_DATABASE_OK`, `SEN_DATABASE_FAILED` | Live account query against the active storage pool. |
| `SEN_AUTH_ENABLED`, `SEN_AUTH_DISABLED`, `SEN_POLICY_ALLOW`, `SEN_FOUR_EYES` | Gate switch, fail-open rules and second-approval prerequisites. Enabled alone does not guarantee delivery. |
| `SEN_TOKEN_MISSING`, `SEN_CHANNEL_MISSING`, `SEN_CHANNEL_DOWN`, `SEN_CHANNEL_OK`, `SEN_OBSERVATION` | Credentials, registration, channel readiness and an empty registry. Recheck after startup. |
| `SEN_CLUSTER_LEADER`, `SEN_CLUSTER_FOLLOWER` | Bots are expected on the current leader. |
| `SEN_HOLD_LIMBO`, `SEN_HOLD_BACKEND`, `SEN_HOLD_MISSING` | Velocity holding route. Backend registration does not prove reachability. |
| `SEN_DIALOG_OK`, `SEN_DIALOG_FALLBACK` | Paper dialog eligibility or in-world freeze. |
| `SEN_FORWARDING_OK`, `SEN_FORWARDING_NONE`, `SEN_INTEGRATION_READY`, `SEN_OFFLINE_UNPROTECTED` | Forwarding and primary login integration. |
| `SEN_GEOIP_OK`, `SEN_GEOIP_MISSING` | Country database when country challenges are enabled. |
| `SEN_METRICS_OK`, `SEN_METRICS_DOWN` | Whether the enabled metrics listener started. |
| `SEN_RESTART_REQUIRED` | The last valid reload left startup settings pending. Run regular doctor locally for paths. |
| `SEN_OUTCOMES`, `SEN_TIMEOUTS` | [Challenge outcomes and timeout stages](../features/metrics.md), even with the HTTP endpoint disabled. |

### Moving to another database

To move from SQLite to MariaDB or PostgreSQL when a server grows into a network (or back):

1. In `config.yml` keep `storage.type` as it is and fill in the target's `host`, `port`,
   `database`, `username` and `password` (or `file` for SQLite and H2).
2. Run in the **server console**: `sentinel migrate <sqlite|h2|mariadb|mysql|postgresql>`.
   Sentinel creates the schema in the target and copies every account, link, session, ban,
   audit entry and addon record. A target that already has Sentinel accounts is refused.
3. Set `storage.type` to the new type and restart.

The current database is only read, so a failed copy changes nothing. Run it while few players
join: logins during the copy are not carried over.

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
