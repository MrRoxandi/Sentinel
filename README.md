<p align="center">
  <img src="https://raw.githubusercontent.com/MrRoxandi/Sentinel/main/assets/sentinel-logo.png" width="150" alt="Sentinel logo">
</p>

<h1 align="center">Sentinel</h1>

<p align="center">
  Two-factor authentication for Minecraft, confirmed in the messenger you already use.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml/badge.svg"></a>
  <a href="https://github.com/MrRoxandi/Sentinel/blob/main/LICENSE"><img alt="License" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange">
</p>

![Sentinel banner](https://raw.githubusercontent.com/MrRoxandi/Sentinel/main/assets/sentinel-banner.png)

## What it does

Sentinel is a second factor on top of the usual Minecraft authentication. When a player
connects, the server asks them to confirm the login from Discord, Telegram or VK instead
of retyping a code. An approved network gets a session, so the same device is not asked
again until that session expires.

The plugin comes in two flavours: a Velocity gate for networks, and a standalone Paper
plugin for a single server.

## Features

- Login cards with **allow / allow and trust / deny / ban network** in any linked messenger.
- Several channels per game account (Discord, Telegram, VK); the first valid decision closes
  the other cards.
- Sessions bound to a subnet (`/32` for IPv4, `/64` for IPv6 by default), with a longer
  duration for trusted devices.
- Self-service from the messenger: session list, "log out everywhere", unlinking, recovery
  codes.
- Per-server access rules: require a linked channel or a Discord role before a backend.
- Discord account changes are limited to the guilds listed in `allowed-guilds`.
- Discord role and nickname sync with reusable `groups`, inheritance, `any`/`all`/`not`
  rules, and a two-way mode where a Discord role grants a LuckPerms group.
- LuckPerms and MiniPlaceholders bridges on Velocity.
- Paper standalone in-world gate and the addon loader ([addons](https://github.com/MrRoxandi/Sentinel/blob/main/docs/addons.md)).
- Fail-closed by default, with explicit policies for an unreachable database or messenger.
- Rate limits, sliding sessions, audit retention and audit channels.
- Account freeze and "stolen account" response (revoke, freeze, ban current network).
- Everything that must survive a restart lives in the database: SQLite, H2, MariaDB/MySQL
  or PostgreSQL, and several proxies can share one database.
- Messages in MiniMessage, shipped in English and Russian, with partial translations
  allowed.

## Installation

Requires Java 21 and either Velocity 3.4+ or Paper 1.21.x / 26.x (26.x servers need Java 25).

1. Download the jar for your platform from the
   [releases page](https://github.com/MrRoxandi/Sentinel/releases):
   `Sentinel-Velocity` for a proxy network, `Sentinel-Paper` for a single server.
2. Put it into `plugins/` and start the server once to generate the configuration.
3. Add the bot tokens to `messengers.yml`. On Velocity, set `authentication.waiting-server`
   in `config.yml` to the backend where players wait for approval.
4. Restart, then link your account with `/link`.

## Configuration

On first start the plugin writes four files to its data directory (`plugins/sentinel/` on
Velocity, `plugins/Sentinel/` on Paper):

| File                         | Contents                                                              |
| ---------------------------- | --------------------------------------------------------------------- |
| `config.yml`                 | Storage, authentication policies, sessions, rates, bans, localization |
| `messengers.yml`             | Tokens, Discord command scope and `allowed-guilds`, Telegram and VK   |
| `roles.yml`                  | Discord role and nickname rules                                       |
| `lang/en.yml`, `lang/ru.yml` | Messages                                                              |

`/sentinel reload` validates the files first and applies nothing when they are invalid.

### Language

The server language is set in `config.yml`:

```yaml
localization:
    default-locale: en
    use-client-locale: true
```

`lang/ru.yml` is a complete Russian translation and can be used as a template for another
language: copy it, translate the values, and set `default-locale` to the file name. A
translation may contain only the keys you changed; anything missing falls back to
`lang/en.yml`. Players can override the language for themselves with `/sentinel lang`.

## Documentation

- [Design](https://github.com/MrRoxandi/Sentinel/blob/main/docs/design.md) - architecture, login flow, state machine, storage, channels.
- [Messages](https://github.com/MrRoxandi/Sentinel/blob/main/docs/messages.md) - every language key, placeholders, fallback and translations.
- [Roles and groups](https://github.com/MrRoxandi/Sentinel/blob/main/docs/roles-syntax.md) - `roles.yml` syntax and semantics.
- [Addons](https://github.com/MrRoxandi/Sentinel/blob/main/docs/addons.md) - channel and auth-integration jars, ServiceLoader contract.
- [Cluster](https://github.com/MrRoxandi/Sentinel/blob/main/docs/cluster.md) - leader lease, event queue and fan-out.
- [Primary auth](https://github.com/MrRoxandi/Sentinel/blob/main/docs/auth-integrations.md) - AuthMe, LimboAuth and addon integrations.
- [Second admin](https://github.com/MrRoxandi/Sentinel/blob/main/docs/four-eyes.md) - four-eyes groups, service channel and approval store.
- [Login history](https://github.com/MrRoxandi/Sentinel/blob/main/docs/history.md) - `/history`, masking and the audit read model.
- [GeoIP risk](https://github.com/MrRoxandi/Sentinel/blob/main/docs/geoip.md) - optional country lookup and `new-country` challenges.
- [Metrics](https://github.com/MrRoxandi/Sentinel/blob/main/docs/metrics.md) - optional Prometheus endpoint and exported names.
- [Discord Linked Roles](https://github.com/MrRoxandi/Sentinel/blob/main/docs/linked-roles.md) - published fields, OAuth2 callback and token storage.
- [Changelog](https://github.com/MrRoxandi/Sentinel/blob/main/CHANGELOG.md) - notable changes per release.

## License

Sentinel is licensed under the GNU General Public License v3.0 or later. See
[LICENSE](https://github.com/MrRoxandi/Sentinel/blob/main/LICENSE). Copyright (C) 2026 Roxandi.
