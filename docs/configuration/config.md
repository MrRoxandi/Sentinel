# config.yml

Sentinel 2.2, Paper and Velocity. Use the data directory and trusted console to
change the running policy. Join the section name and key with a dot for the YAML
path (`storage` + `pool.max-size` = `storage.pool.max-size`). General keys are
top-level. Defaults apply to every preset except the differences listed below.
Boolean values are `true` or `false`. Use nested YAML maps, not literal dotted keys.
Check paths carefully: unknown fields may be ignored. A failed validation prevents
startup or leaves the previous configuration active on reload.

Durations are written as `500ms`, `90s`, `5m`, `12h`, `7d`, `2w` or ISO-8601; a bare number
means seconds.

## Short file, reference and presets

Only **`config.yml` is live**. `config.reference.yml` is an expanded example,
rewritten at startup and never loaded. It includes a password placeholder and
`waiting-server: limbo`; neither is an implicit loader default. Copy individual
keys, not the whole reference, or explicit values will override the preset.

`preset` picks the defaults for every key that `config.yml` does not set; a key written in
`config.yml` always wins. A file without `preset` (any config from 2.1 or older) keeps the
plain defaults below.

| Preset | Changes |
| --- | --- |
| `small-server` | `authentication.staff-only: true`: only players in `required-for` are ever asked. Shipped in the new `config.yml`. |
| `network` | `sessions.ipv4-prefix: 24`: a session survives a changing home address within a /24. |
| `strict` | `challenge-timeout: 60s`, `challenge-when.new-client-brand` and `new-country: true`, `failure-policy.messengers: deny`, `sessions.duration: 1d`, `trusted-duration: 7d`, `sliding: false`. |

## What a reload applies

`/sentinel reload` re-reads `config.yml` (and `roles.yml` on Velocity). All keys
below apply on reload to subsequent operations except these **restart** paths
and their descendants: `storage`, `authentication.waiting-server`,
`authentication.required-for`, `security.rate-limits.per-*`, `security.geoip`, `metrics`,
`channels.disabled`, `cluster`, `localization.default-locale` for message files, and the
whole of `messengers.yml` and `lang/`. Restart directly for these changes:
reloading can show new values while startup services still use old settings.
Changing a preset follows the same rule for each affected field. Verify with
[doctor and a fresh login](../administration/runbooks.md#doctor-baseline).

The command reports changed live sections and pending restart paths separately. `—` means
no live section changed. A mixed edit can list `authentication` as applied and
`authentication.waiting-server` as pending: for example, the new challenge timeout applies
to future challenges while the old waiting backend stays active. The same split applies to
`security.rate-limits.prompt-cooldown` (live) and the three token buckets (restart).
`channels.order` also waits if it would omit a channel still disabled at runtime.

Debug, client locale selection, other authentication and security policies, sessions,
linking, audit retention, channel order and capability, and access rules are read live.
Preset defaults are classified after expansion. Velocity validates both files before applying
either; an existing role-sync sleep finishes before the next interval takes effect.
Paper ignores `roles.yml`. Invalid input leaves the last successful configuration and restart
list intact. Changes to messenger and language files are detected by content, including
comments. Restart to pick up environment or external database file changes. Run
`/sentinel doctor` to see the last successful reload's pending paths.

## General

| Key | Default | Meaning |
| --- | --- | --- |
| `config-version` | `1` | Integer ≥1; format marker, not a migration command. |
| `preset` | empty | `small-server`, `network` or `strict`, see above. |
| `debug` | `false` | Verbose log, see [logging](../administration/logging.md). |

## localization

| Key | Default | Meaning |
| --- | --- | --- |
| `default-locale` | `en` | Language tag (2–3 letters, optional `-` or `_` subtags of 2–8 alphanumeric characters). Prefer a base language matching a file. Shipped: `en`, `ru`. |
| `use-client-locale` | `true` | Use the Minecraft client language for players who did not choose one with `/2fa lang`. |

## storage

| Key | Default | Meaning |
| --- | --- | --- |
| `type` | `sqlite` | `sqlite`, `h2`, `mariadb`, `mysql` or `postgresql`. |
| `file` | `sentinel.db` | Nonblank SQLite file or H2 base path relative to the data directory; a new path starts empty. |
| `host` | `localhost` | Nonblank DB hostname or IP for remote engines. |
| `port` | `5432` | TCP 1–65535; MariaDB/MySQL usually 3306. |
| `database` | `sentinel` | Nonblank target database name. Changing it does not copy data. |
| `username` | `sentinel` | DB login string with schema migration rights. |
| `password` | empty | Use `${SENTINEL_DB_PASSWORD}`; an explicitly referenced missing variable fails the load for server databases. |
| `pool.max-size` | `6` | Integer ≥1 connections; SQLite forces one. |
| `pool.min-idle` | `1` | Integer ≥0 idle connections, keep ≤ max-size; SQLite forces one. |
| `pool.connection-timeout` | `5s` | Positive duration to acquire a connection; use ≥250ms for Hikari. |

See [backup, credential rotation and cutover](../administration/maintenance.md).

## authentication

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `true` | `false` lets everyone in without a second factor. |
| `waiting-server` | unset (generated file: `limbo`) | Velocity only: exact registered backend name. Empty disconnects challenged players without LimboAPI. The waiting backend is exempt from the gate. |
| `challenge-timeout` | `90s` | Duration ≥1s to confirm a login. |
| `required-for.permissions` | `[sentinel.require]` | List of permission nodes; any match requires enrollment. Paper checks online players, not dialog-phase permissions. |
| `required-for.groups` | `[admin, moderator]` | Any effective `group.<name>` permission requires enrollment on either platform. |
| `staff-only` | `false` | `true` protects only the players above: nobody else is ever asked, even with a link. |
| `challenge-when.no-session` | `true` | Ask when there is no valid session. |
| `challenge-when.new-network` | `true` | Ask when the network differs from the session. |
| `challenge-when.new-client-brand` | `false` | Ask when the client brand changed. |
| `challenge-when.new-country` | `false` | Ask when the [country](../features/geoip.md) changed. |
| `failure-policy.storage` | `deny` | Runtime database failure: `deny` or `allow`. Startup failures [block logins](../getting-started/installation.md#startup-and-recovery). |
| `failure-policy.messengers` | `session-only` | No card could be delivered: `deny`, `session-only` or `allow`. Only confirmed temporary failures are retried. |
| `four-eyes.groups` | `[]` | Effective `group.<name>` permissions requiring a [second admin](../features/four-eyes.md) during a challenge. |

Paper checks the joined player; Velocity checks proxy permissions. Both group lists
include wildcard grants. Check these before upgrading Paper. If your provider does
not expose group nodes, grant `sentinel.require` directly and set `required-for.groups: []`.
Reload applies staff rules together to new checks. A check in progress keeps its rules.

`failure-policy.messengers: session-only` requires `authentication.enabled: true`.
`allow` can admit players during an outage. `challenge-when.no-session: false`
permits entry without any active session. A brand or country check needs a
previously recorded value; country also needs a current GeoIP result.

## sessions

An approval issues a session so the same network is not asked again.

| Key | Default | Meaning |
| --- | --- | --- |
| `duration` | `7d` | Positive lifetime of an ordinary session. |
| `trusted-duration` | `30d` | Lifetime after "Allow and trust". Not shorter than `duration`. |
| `sliding` | `true` | Every login extends the session. |
| `bind-to-network` | `true` | Bind the session to the address prefix. |
| `ipv4-prefix` | `32` | 8-32. `32` is one address, `24` suits changing home addresses. |
| `ipv6-prefix` | `64` | 16-128. |
| `max-per-account` | `10` | Integer ≥1; oldest sessions are dropped beyond this. |
| `notify-new-address` | `true` | A login through a session from an address other than its last one sends a [login notice](../features/login-notices.md) with an "It wasn't me" button. The login is not delayed. |

## linking

| Key | Default | Meaning |
| --- | --- | --- |
| `code-length` | `8` | 4-64 characters. |
| `code-ttl` | `5m` | Positive lifetime of a linking code. |
| `max-players-per-channel-account` | `1` | Integer ≥1 game accounts one messenger account may protect. |
| `recovery-codes` | `6` | One-time codes issued with the first link, 0-20. |

## security

| Key | Default | Meaning |
| --- | --- | --- |
| `ip-ban.enabled` | `true` | Offer "Ban network" on cards and enforce bans. |
| `ip-ban.default-duration` | `30d` | Positive length of a ban made from a card. |
| `ip-ban.ipv6-prefix` | `64` | Integer 16–128 bits; shorter prefixes ban more addresses. |
| `mask-address-in-prompts` | `true` | Show `203.0.113.x` instead of the full address on cards. |
| `geoip.database` | `GeoLite2-Country.mmdb` | Optional MaxMind file in the data directory; empty disables. |
| `rate-limits.per-player.requests`, `.period` | `3`, `60s` | Login attempts per player. |
| `rate-limits.per-network.requests`, `.period` | `5`, `60s` | Login attempts per network; shared addresses can hit this together. |
| `rate-limits.per-channel-account.requests`, `.period` | `10`, `60s` | Code attempts and second-admin decisions per messenger account. |
| `rate-limits.prompt-cooldown` | `15s` | Nonnegative per-player pause starting when `/2fa resend` is accepted, even if delivery fails. |

Each `security.rate-limits.per-*.requests` is an integer ≥1 per positive
`security.rate-limits.per-*.period` duration.

## audit

| Key | Default | Meaning |
| --- | --- | --- |
| `retention` | `90d` | Positive duration. Older audit rows are deleted every six hours. |

## metrics

See [metrics](../features/metrics.md).

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Start the Prometheus HTTP listener. |
| `bind` | `127.0.0.1` | Local address; non-loopback can expose counters externally. |
| `port` | `9100` | Available TCP port 1–65535. |
| `path` | `/metrics` | HTTP scrape path beginning with `/`. |
| `bstats` | `true` | Submit anonymous server statistics independently of the listener. |

## channels

| Key | Default | Meaning |
| --- | --- | --- |
| `order` | `[discord, telegram, vk, totp]` | Nonempty list of distinct IDs; `/link` defaults to the first not disabled here. Listing a bot does not start it. |
| `disabled` | `[]` | Subset of `order`; skip listed built-ins. Remove an addon jar to disable its channel. |
| `required-capability` | `push-or-code` | What counts as 2FA: `push-or-code`, `push` (buttons only) or `code` (codes only). |

## access

`access.servers` is a map of nonblank names to rules, initially just `default`.
Paper uses `default`; explicitly name each Velocity target. Do not rely on a
fallback for unmatched targets or use login checks as a backend firewall.
Channel IDs are 1–48 lowercase ASCII letters/digits with optional `.`, `_` or `-`
between runs and one optional namespace, e.g. `acme:matrix`.

```yaml
access:
  servers:
    default:
      require-link: none
    rp-main:
      require-link: discord
      require-discord-role: { guild: "123456789012345678", role: "555555555555555555" }
      deny-message-key: access.interview-required
```

| Key under `access.servers.<name>` | Default | Meaning |
| --- | --- | --- |
| `require-link` | `none` | Required channel ID or `none`. |
| `require-discord-role.guild`, `require-discord-role.role` | unset | Quoted Discord guild and role IDs. Supply both; an incomplete pair can leave the rule inactive. |
| `deny-message-key` | `access.interview-required` | Nonblank key in `lang/` shown on refusal. |

## cluster

Velocity only, see [cluster mode](../features/cluster.md).

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Several proxies share one database. |
| `node-id` | `proxy-1` | Nonblank unique string per enabled proxy; identifies lease owner and event consumer. |
