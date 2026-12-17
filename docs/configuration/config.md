# config.yml

A missing key takes the default shown here. A value that cannot be parsed is reported with
its path: at startup the plugin stays disabled, and on `/sentinel reload` nothing is applied.

Durations are written as `500ms`, `90s`, `5m`, `12h`, `7d`, `2w` or ISO-8601; a bare number
means seconds.

## Short file, reference and presets

The generated `config.yml` holds only the essentials. Every key with its built-in default is in
`config.reference.yml` next to it; that file is rewritten on each start and never read, so copy
a key into `config.yml` to change it.

`preset` picks the defaults for every key that `config.yml` does not set; a key written in
`config.yml` always wins. A file without `preset` (any config from 2.1 or older) keeps the
plain defaults below.

| Preset | Changes |
| --- | --- |
| `small-server` | `authentication.staff-only: true`: only players in `required-for` are ever asked. Shipped in the new `config.yml`. |
| `network` | `sessions.ipv4-prefix: 24`: a session survives a changing home address within a /24. |
| `strict` | `challenge-timeout: 60s`, `challenge-when.new-client-brand` and `new-country: true`, `failure-policy.messengers: deny`, `sessions.duration: 1d`, `trusted-duration: 7d`, `sliding: false`. |

## What a reload applies

`/sentinel reload` re-reads `config.yml` (and `roles.yml` on Velocity). These are read only at
startup and need a **restart**: `storage`, `authentication.waiting-server`,
`authentication.required-for`, `security.rate-limits.per-*`, `security.geoip`, `metrics`,
`channels.disabled`, `cluster`, `localization.default-locale` for message files, and the
whole of `messengers.yml` and `lang/`.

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
| `config-version` | `1` | Format version. |
| `preset` | empty | `small-server`, `network` or `strict`, see above. |
| `debug` | `false` | Verbose log, see [logging](../administration/logging.md). |

## localization

| Key | Default | Meaning |
| --- | --- | --- |
| `default-locale` | `en` | Server language. Shipped: `en`, `ru`. |
| `use-client-locale` | `true` | Use the Minecraft client language for players who did not choose one with `/2fa lang`. |

## storage

| Key | Default | Meaning |
| --- | --- | --- |
| `type` | `sqlite` | `sqlite`, `h2`, `mariadb`, `mysql` or `postgresql`. |
| `file` | `sentinel.db` | SQLite and H2 file, relative to the data directory. |
| `host`, `port`, `database`, `username` | `localhost`, `5432`, `sentinel`, `sentinel` | Server databases. MariaDB and MySQL usually use port 3306. |
| `password` | `${SENTINEL_DB_PASSWORD}` | Plain text or an environment variable. A missing variable fails the load for server databases. |
| `pool.max-size` | `6` | Connection pool size. |
| `pool.min-idle` | `1` | Idle connections kept open. |
| `pool.connection-timeout` | `5s` | How long to wait for a connection. |

## authentication

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `true` | `false` lets everyone in without a second factor. |
| `waiting-server` | `limbo` | Velocity: backend where a challenged player waits. Empty disconnects instead. Not used with [LimboAPI](https://github.com/Elytrium/LimboAPI). |
| `challenge-timeout` | `90s` | Time to confirm a login. |
| `required-for.permissions` | `[sentinel.require]` | Players with any of these must have a link. |
| `required-for.groups` | `[admin, moderator]` | LuckPerms groups that must have a link (Velocity only). |
| `staff-only` | `false` | `true` protects only the players above: nobody else is ever asked, even with a link. |
| `challenge-when.no-session` | `true` | Ask when there is no valid session. |
| `challenge-when.new-network` | `true` | Ask when the network differs from the session. |
| `challenge-when.new-client-brand` | `false` | Ask when the client brand changed. |
| `challenge-when.new-country` | `false` | Ask when the [country](../features/geoip.md) changed. |
| `failure-policy.storage` | `deny` | Database unreachable: `deny` or `allow`. |
| `failure-policy.messengers` | `session-only` | No card could be delivered: `deny`, `session-only` or `allow`. A valid session never needs a card. A card goes to every linked channel at once; a channel that throws is retried twice (after 1 s and 3 s), and the player is told which channel could not be reached. |
| `four-eyes.groups` | `[]` | Groups whose logins also need a [second admin](../features/four-eyes.md). |

## sessions

An approval issues a session so the same network is not asked again.

| Key | Default | Meaning |
| --- | --- | --- |
| `duration` | `7d` | Lifetime of an ordinary session. |
| `trusted-duration` | `30d` | Lifetime after "Allow and trust". Not shorter than `duration`. |
| `sliding` | `true` | Every login extends the session. |
| `bind-to-network` | `true` | Bind the session to the address prefix. |
| `ipv4-prefix` | `32` | 8-32. `32` is one address, `24` suits changing home addresses. |
| `ipv6-prefix` | `64` | 16-128. |
| `max-per-account` | `10` | Oldest sessions are dropped beyond this. |
| `notify-new-address` | `true` | A login through a session from an address other than its last one sends a [login notice](../features/login-notices.md) with an "It wasn't me" button. The login is not delayed. |

## linking

| Key | Default | Meaning |
| --- | --- | --- |
| `code-length` | `8` | 4-64 characters. |
| `code-ttl` | `5m` | How long a linking code works. |
| `max-players-per-channel-account` | `1` | Game accounts one messenger account may protect. |
| `recovery-codes` | `6` | One-time codes issued with the first link, 0-20. |

## security

| Key | Default | Meaning |
| --- | --- | --- |
| `ip-ban.enabled` | `true` | Offer "Ban network" on cards and enforce bans. |
| `ip-ban.default-duration` | `30d` | Length of a ban made from a card. |
| `ip-ban.ipv6-prefix` | `64` | Size of a banned IPv6 network. |
| `mask-address-in-prompts` | `true` | Show `203.0.113.x` instead of the full address on cards. |
| `geoip.database` | `GeoLite2-Country.mmdb` | Optional MaxMind file in the data directory; empty disables. |
| `rate-limits.per-player` | `{ requests: 3, period: 60s }` | Login attempts per player. |
| `rate-limits.per-network` | `{ requests: 5, period: 60s }` | Login attempts per network. |
| `rate-limits.per-channel-account` | `{ requests: 10, period: 60s }` | Code attempts and second-admin decisions per messenger account. |
| `rate-limits.prompt-cooldown` | `15s` | Pause between `/2fa resend`. |

## audit

| Key | Default | Meaning |
| --- | --- | --- |
| `retention` | `90d` | Older audit rows are deleted every six hours. |

## metrics

See [metrics](../features/metrics.md).

| Key | Default |
| --- | --- |
| `enabled` | `false` |
| `bind` | `127.0.0.1` |
| `port` | `9100` |
| `path` | `/metrics` |
| `bstats` | `true` |

## channels

| Key | Default | Meaning |
| --- | --- | --- |
| `order` | `[discord, telegram, vk, totp]` | Order offered by `/link`; the first enabled one is the default. |
| `disabled` | `[]` | Built-in messengers to skip. Remove an addon jar to disable its channel. |
| `required-capability` | `push-or-code` | What counts as 2FA: `push-or-code`, `push` (buttons only) or `code` (codes only). |

## access

Rules per backend, checked before 2FA. Velocity matches the target server name and falls back
to `default`; Paper uses `default`.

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

| Key | Meaning |
| --- | --- |
| `require-link` | Channel that must be linked, or `none`. |
| `require-discord-role` | Linked Discord account must have this role. |
| `deny-message-key` | Message from `lang/` shown when refused. |

## cluster

Velocity only, see [cluster mode](../features/cluster.md).

| Key | Default | Meaning |
| --- | --- | --- |
| `enabled` | `false` | Several proxies share one database. |
| `node-id` | `proxy-1` | Unique per proxy. |
