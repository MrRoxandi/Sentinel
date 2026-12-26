# Login history

**Sentinel 2.2 (expected) · Paper or Velocity.** With `sentinel.status` or a linked
messenger, review recent decisions for your account.

Login history is a read model over `sentinel_audit`. Sentinel writes an audit row for every
session login, approval, denial, timeout, ban, freeze and revocation, with the address
already masked (`203.0.113.x`, `2001:db8:abcd::/48`). The full IP is never stored in the
history entry.

## Where it is shown

- In game: `/2fa history` (Velocity and Paper).
- Discord: `/history` (ephemeral reply).
- Telegram: `/history`.
- VK: `/history` or `история`.

A player sees at most the last 20 rows from the accounts linked to their channel account.
The command requires `sentinel.status` in game; the channel command requires a linked
account.

## Output

```
Recent logins for Roxandi:
2026-12-07T00:00:00Z  Approved       203.0.113.x
2026-12-06T23:58:00Z  Session login  2001:db8:abcd::/48
2026-12-06T23:40:00Z  Denied         198.51.100.x
```

Action labels live under `history.action.*`; an unknown action falls back to its raw name.
The header/entry/empty texts are `history.header`, `history.entry`, `history.empty`.

## Storage

`AuditRepository.recent(player, limit)` orders by `at` descending. `LoginHistory` maps the
row to `LoginHistoryEntry(at, action, actor, address)` and extracts `address` from the audit
details JSON. No new table is required; retention is the normal `audit.retention` prune.

## Limitations

- Actions are limited to the events the reducer and admin commands already audit.
- The history is per game account, not per linked messenger account.
- The audit row stores only the masked display address, so a later full-IP export is not
  possible.

Next: [check unexpected session logins](login-notices.md).
