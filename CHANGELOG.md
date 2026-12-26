# Changelog

All notable changes to Sentinel are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[semantic versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [2.2.0] - 2026-12-26

Before upgrading from 2.1, stop all writers and back up the database, plugin data
(including `secret.key`) and jars together. The database schema upgrades automatically.
See [upgrade and rollback](https://github.com/MrRoxandi/Sentinel/blob/v2.2.0/docs/administration/upgrade.md).

Automated builds and database tests passed. Real player logins and live messenger
flows have not been verified for this release. Check the
[compatibility matrix](https://github.com/MrRoxandi/Sentinel/blob/v2.2.0/docs/getting-started/compatibility.md)
and test staff and regular accounts before enabling enforcement.

### Added

- Observation is limited to fresh setup. Configured deployments keep enforcing through
  channel outages and block logins on startup failure unless maintenance is enabled.
- `sentinel bypass <player> <minutes>`, a console-only emergency login, audited.
- `/sentinel doctor` checks the database, tokens, channels, policies, where players wait,
  forwarding, the login dialog and primary auth.
- `/sentinel setup` guides Paper and Velocity administrators through messenger setup
  and can request a private test notification on their own linked account.
- English and Russian quick starts now link to the setup guide and include a
  [sourced comparison of login plugins](docs/getting-started/comparison.md).
- `preset: small-server | network | strict`; the generated `config.yml` is about 30 lines
  and `config.reference.yml` lists every key.
- `authentication.staff-only`: only players in `required-for` are ever challenged.
- Card delivery is retried, and the player is told which messenger could not be reached.
- `SentinelLoginApprovedEvent` and `SentinelLoginDeniedEvent` on Velocity and Paper.
- PlaceholderAPI placeholders on Paper: `%sentinel_linked%`, `%sentinel_channels%`,
  `%sentinel_session_expires%`, `%sentinel_verified%`.
- The offline `DatabaseCopy` tool checks the target, copies data atomically and verifies row counts.
- Reproducible jars and SHA-256 sums in releases.
- Region-aware scheduling in the Paper jar for Folia; player verification is pending.
- Security policy, threat model, supported versions, Russian README, issue templates.
- Storage tests on real PostgreSQL and MariaDB servers (Testcontainers); CI builds on JDK 21
  and 25.
- Login notices: a login through a session from an address it was not last used from
  sends a silent notice to the linked messengers, with an "It wasn't me" button that
  freezes the account (`sessions.notify-new-address`, schema v7).

### Removed

- Paper and Velocity no longer report server counts to bStats. Existing `metrics.bstats`
  settings are ignored. The optional Prometheus endpoint is unchanged.

### Fixed

- Telegram linking codes could be sent to an example bot. Deep links now require
  `telegram.bot-username` to match the connected bot. Set your bot's username
  without `@` and restart, or keep using manual codes.
- A config.yml without `authentication.failure-policy.messengers` failed to load.
- A role condition comparing a placeholder with a non-numeric value aborted the role sync.
- Migrations on PostgreSQL and MariaDB released the schema lock before committing, so a
  second node starting at the same time could apply them again.
- On MariaDB and MySQL a node that waited 30 s for the schema lock migrated without it; it
  now stops with an error instead.

## [2.1.0] - 2026-12-08

### Added

- Velocity: with [LimboAPI](https://github.com/Elytrium/LimboAPI) installed, challenged
  players wait in a virtual world inside the proxy; no waiting backend is needed.
- A startup warning when `authentication.waiting-server` names an unknown server.

### Fixed

- The Velocity plugin did not load on Velocity 4.
- Login cards were not sent when the client had not reported its language yet.
- Velocity players who needed no confirmation could see "You are already connecting to a
  server" on join.

## [2.0.0] - 2026-12-07

First release of the Kotlin rewrite.

### Added

- Account inspector: links, sessions, bans and the challenge policy.
- Canonical IPv4/IPv6 prefixes with IPv4-mapped handling and masked addresses.
- Token-bucket rate limiter that checks every limit before spending a token.
- Validated configuration with `${ENV}` substitution in secrets.
- MiniMessage messages in English and Russian with per-locale fallback.
- SQLite, H2, MariaDB/MySQL and PostgreSQL storage with automatic migrations.
- Velocity gate: one check per connection, redirect to the configured waiting backend,
  release to the original target after approval.
- Discord channel: DM login cards with buttons, `/link` in both directions, `/sessions`,
  `/logout-all`, `/unlink`, `/notifications`, `/recovery` and an admin `/sentinel` lookup.
- Telegram channel: long polling, inline login cards, `/start <code>`, `/link`,
  `/sessions`, `/logout_all`, `/unlink`, `/notifications`, `/recovery`.
- VK channel: Bots Long Poll, callback keyboards, text commands and linking by message.
- `HTTP_PROXY`/`HTTPS_PROXY` support in the channel HTTP clients and the Discord gateway.
- Linking codes in both directions stored as hashes with a TTL, and one-time recovery codes.
- `/link`, `/2fa` and `/sentinel reload|status|revoke|info|ban|unban|bans` proxy commands.
- Per-server access rules by linked channel and Discord role, checked before the challenge.
- Discord role and nickname sync with reusable `groups`, inheritance,
  `any`/`all`/`not` conditions and two-way `direction: both` (role -> LuckPerms group).
- LuckPerms and MiniPlaceholders bridges on Velocity; `/sentinel roles sync`.
- Discord linking and account changes restricted by `messengers.yml` `allowed-guilds`.
- Rate limits at the gate, per-channel decisions and `/2fa resend` cooldown.
- Sliding sessions, audit retention and audit sinks for Discord, Telegram and VK.
- `channels.disabled`, `required-capability`, account locale via `/2fa lang`.
- Paper standalone: in-world frozen hold, same config/storage/channels as Velocity.
- Addon loader (`addons/*.jar`), `sentinel_channel_data`, `AuthIntegration` API.
- Paper command set and self-contained jar for Paper 1.21 through 26.3.
- Cluster mode: messenger leader election and remote session revocation.
- AuthMe (Paper) and LimboAuth (Velocity) primary-auth bridges, consulted before 2FA;
  password change through the plugin API.
- Login history: `/2fa history` and channel `/history`, masked addresses from `sentinel_audit`.
- GeoIP risk: optional local GeoLite2 country lookup, `challenge-when.new-country`, session country (schema v6).
- Metrics: in-process counters/summaries and an optional loopback Prometheus endpoint (`metrics.*`).
- Discord Linked Roles: metadata registration, `/linked-roles` OAuth2 flow, encrypted tokens and
  refresh on link, approval, freeze, revoke and unlink (`discord.linked-roles.*`).
- Second-admin approval (`authentication.four-eyes.groups`, `sentinel_pending_approvals`,
  Discord service-channel buttons and audit).
- Account freeze (`sentinel_account_flags`), frozen login verdict, `/sentinel freeze|unfreeze`,
  self-service `/freeze` in Discord/Telegram/VK and `/sentinel stolen` with revoke+ban.
- Discord user context menus (account status, freeze with a reason) and a code modal for `/link`.
- TOTP addon, `/2fa code`, `/2fa unlink` and in-game channel setup.
- `sentinel-api-testkit` for addon unit tests.
- Paper configuration-phase login dialog (Minecraft 1.21.7+).
- Console logging of events and failures, a debug mode (`debug`, `/sentinel debug`), a startup
  banner with warnings about risky settings.

### Security

- Accounts with a linked channel cannot change links before the login passed 2FA, and a held
  player cannot run `/sentinel` commands.

[Unreleased]: https://github.com/MrRoxandi/Sentinel/compare/v2.2.0...HEAD
[2.2.0]: https://github.com/MrRoxandi/Sentinel/releases/tag/v2.2.0
[2.1.0]: https://github.com/MrRoxandi/Sentinel/releases/tag/v2.1.0
[2.0.0]: https://github.com/MrRoxandi/Sentinel/releases/tag/v2.0.0
