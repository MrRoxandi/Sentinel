<p align="center">
  <img src="assets/logo.jpg" width="150" alt="Sentinel logo">
</p>

<h1 align="center">Sentinel</h1>

<p align="center">
  Two-factor authentication for Minecraft, confirmed in the messenger you already use.
</p>

<p align="center">
  <a href="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml"><img alt="Build" src="https://github.com/MrRoxandi/Sentinel/actions/workflows/build.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF">
  <img alt="Java" src="https://img.shields.io/badge/Java-21-orange">
</p>

![Sentinel banner](assets/banner.jpg)

## What it does

Sentinel is a second factor on top of the usual Minecraft authentication. When a player
connects, the server asks them to confirm the login from Discord, Telegram or VK instead
of retyping a code. An approved network gets a session, so the same device is not asked
again until that session expires.

The plugin comes in two flavours: a Velocity gate for networks, and a standalone Paper
plugin for a single server.

## Features

- Login cards with **allow / allow and trust / deny / ban network** in any linked messenger.
- Several channels per game account; the first valid decision closes the other cards.
- Sessions bound to a subnet (`/32` for IPv4, `/64` for IPv6 by default), with a longer
  duration for trusted devices.
- Self-service from the messenger: session list, "log out everywhere", unlinking, recovery
  codes.
- Discord as a full client: slash commands, context menus, buttons, modals, role and
  nickname synchronization, audit channel.
- Fail-closed by default, with explicit policies for an unreachable database or messenger.
- Everything that must survive a restart lives in the database: SQLite, H2, MariaDB/MySQL
  or PostgreSQL, and several proxies can share one database.
- Messages in MiniMessage, shipped in English and Russian, with partial translations
  allowed.

## Status

Early development. The repository currently contains the module skeleton, the public API
types, configuration and message files, and CI. The target architecture, state machine and
data model are described in [docs/design.md](docs/design.md).

## Building

Requires JDK 21. The Gradle wrapper is included.

```bash
./gradlew build
```

The platform jars are written to `sentinel-velocity/build/libs/` and
`sentinel-paper/build/libs/`.

## Configuration

On first start the plugin writes four files to its data directory (`plugins/sentinel/` on
Velocity, `plugins/Sentinel/` on Paper):

| File | Contents |
| --- | --- |
| `config.yml` | Storage, authentication policies, sessions, rates, bans, localization |
| `messengers.yml` | Tokens and settings for Discord, Telegram and VK |
| `roles.yml` | Discord role and nickname rules |
| `lang/en.yml`, `lang/ru.yml` | Messages |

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

- [Design](docs/design.md) — architecture, login flow, state machine, storage, channels.
- [Changelog](CHANGELOG.md) — notable changes per release.

## License

Sentinel is licensed under the GNU General Public License v3.0 or later. See
[LICENSE](LICENSE). Copyright (C) 2026 Roxandi.
