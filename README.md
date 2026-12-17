<p align="center">
  <img src="https://raw.githubusercontent.com/MrRoxandi/Sentinel/main/assets/sentinel-logo.png" width="150" alt="Sentinel logo">
</p>

<h1 align="center">Sentinel</h1>

<p align="center">
  Two-factor authentication for Minecraft, confirmed in the messenger you already use.
</p>

<p align="center">
  English | <a href="https://github.com/MrRoxandi/Sentinel/blob/main/README.ru.md">Русский</a>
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

Sentinel is a **second** factor: it does not replace a password plugin on an offline-mode
server, it works next to LimboAuth or AuthMe.

## Who it is for

| You run | Sentinel does | Start with |
| --- | --- | --- |
| A small server and want to protect the staff | Only admins and moderators confirm their logins; players notice nothing. Works on online-mode servers without any password plugin. | `preset: small-server` ([guide](https://github.com/MrRoxandi/Sentinel/blob/main/docs/features/online-mode.md)) |
| An offline-mode server with LimboAuth or AuthMe | Every player may link a messenger; a stolen password alone no longer gets in. | `preset: network` |
| A network of several proxies | One database for all proxies, one leader node runs the bots, revokes reach every proxy. | `preset: network` + [cluster mode](https://github.com/MrRoxandi/Sentinel/blob/main/docs/features/cluster.md) |

Short sessions, re-checks on a new client or country, and no login without a card are
`preset: strict`. Presets are described in
[config.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/config.md).

## What happens if...

| ...this happens | Sentinel does |
| --- | --- |
| The database is down | Nobody new gets in (`failure-policy.storage: deny`); players already online stay. Set `allow` to prefer availability. |
| Telegram or Discord is blocked or down | The card goes to every other linked channel, failed calls are retried, and the player is told which messenger is unreachable. With no channel reachable, only players with a valid session get in (`failure-policy.messengers: session-only`). |
| A player lost their phone | They log in with a one-time recovery code (`/2fa recover`), which also revokes every session; an admin can `/sentinel revoke` or `/sentinel freeze` the account. |
| An admin cannot log in because every bot is down | `sentinel bypass <name> <minutes>` in the server console, recorded in the audit log. |
| Sentinel is installed but no bot is configured yet | Observation mode: nobody is held, the log and `/sentinel doctor` say what is missing. |
| Someone else gets the password | They are stopped at the card; "Ban network" blocks their address range. |

What Sentinel does not protect against is listed in the
[threat model](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/threat-model.md).

## Compared with other 2FA plugins

As listed on the projects' Modrinth pages in December 2026; corrections are welcome.

| | Sentinel | Login+ | SyncShield | Discord2FA | Core2FA |
| --- | --- | --- | --- | --- | --- |
| Messengers | Discord, Telegram, VK | Discord, Telegram | Telegram, Discord | Discord | Telegram |
| Authenticator app (TOTP) | addon | yes | no | no | no |
| Runs on a Velocity proxy | yes | no, on the backends | no | yes | no |
| Paper without a proxy | yes | yes | yes | yes | yes |
| Password login built in | no, works with LimboAuth/AuthMe | yes | no | no | no |
| License | GPL-3.0-or-later | see page | GPL-3.0 | MIT | MIT |

Sentinel-specific: several channels per account with one decision closing the other cards,
fail-closed policies, Discord role sync and Linked Roles, second-admin approval, a shared
database for several proxies, an addon API.

## Features

- Login cards with **allow / allow and trust / deny / ban network** in any linked messenger.
- Several channels per game account (Discord, Telegram, VK); the first valid decision closes
  the other cards.
- Authenticator codes through the optional TOTP addon.
- Sessions bound to a subnet (`/32` for IPv4, `/64` for IPv6 by default), with a longer
  duration for trusted devices.
- Self-service from the messenger: session list, "log out everywhere", unlinking, recovery
  codes.
- Per-server access rules: require a linked channel or a Discord role before a backend.
- Discord account changes are limited to the guilds listed in `allowed-guilds`.
- Discord role and nickname sync with reusable `groups`, inheritance, `any`/`all`/`not`
  rules, and a two-way mode where a Discord role grants a LuckPerms group.
- LuckPerms and MiniPlaceholders bridges on Velocity.
- Paper standalone: a login dialog before the player enters the world (1.21.7+), with an
  in-world hold on older servers.
- Discord context menus and modals for admins.
- Addon loader with a test kit ([addons](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/addons.md)).
- Fail-closed by default, with explicit policies for an unreachable database or messenger.
- Rate limits, sliding sessions, audit retention and audit channels.
- Account freeze and "stolen account" response (revoke, freeze, ban current network).
- Everything that must survive a restart lives in the database: SQLite, H2, MariaDB/MySQL
  or PostgreSQL, and several proxies can share one database.
- Messages in MiniMessage, shipped in English and Russian, with partial translations
  allowed.
- `/sentinel doctor` checks the whole setup; presets keep `config.yml` at about 30 lines.
- PlaceholderAPI placeholders on Paper, login events for other plugins on both platforms.
- [Offline migration](docs/administration/commands.md#moving-to-another-database) copies and verifies the database before cutover.
- Reproducible jars with SHA-256 sums in every release.

## Installation

Requires Java 21 and either Velocity 3.4+ or Paper 1.21.x / 26.x (26.x servers need Java 25).

1. Download the jar for your platform from the
   [releases page](https://github.com/MrRoxandi/Sentinel/releases):
   `Sentinel-Velocity` for a proxy network, `Sentinel-Paper` for a single server.
2. Put it into `plugins/` and start the server once to generate the configuration.
   For TOTP, also put `Sentinel-TOTP` into the `addons/` folder of the plugin directory.
3. Add the bot tokens to `messengers.yml`. On Velocity, either install
   [LimboAPI](https://github.com/Elytrium/LimboAPI) or set `authentication.waiting-server`
   in `config.yml` to the backend where players wait for approval.
4. Restart, run `/sentinel doctor`, then link your account with `/link`.

Until a bot is configured Sentinel runs in observation mode and lets everyone in, so
installing it never locks the server. Tested versions are listed in
[supported versions](https://github.com/MrRoxandi/Sentinel/blob/main/docs/getting-started/compatibility.md).

## Configuration

On first start the plugin writes four files to its data directory (`plugins/sentinel/` on
Velocity, `plugins/Sentinel/` on Paper):

| File                         | Contents                                                              |
| ---------------------------- | --------------------------------------------------------------------- |
| `config.yml`                 | The essentials and a `preset`; every other key is in `config.reference.yml` |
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
`lang/en.yml`. Players can override the language for themselves with `/2fa lang`.

## Documentation

Start at the [documentation index](https://github.com/MrRoxandi/Sentinel/blob/main/docs/README.md):

- [Installation](https://github.com/MrRoxandi/Sentinel/blob/main/docs/getting-started/installation.md)
- Configuration: [config.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/config.md), [messengers.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/messengers.md), [roles.yml](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/roles.md), [messages](https://github.com/MrRoxandi/Sentinel/blob/main/docs/configuration/messages.md)
- [Commands and permissions](https://github.com/MrRoxandi/Sentinel/blob/main/docs/administration/commands.md)
- [Logging and debug mode](https://github.com/MrRoxandi/Sentinel/blob/main/docs/administration/logging.md)
- [Design](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/design.md) and [addons](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/addons.md)
- [Threat model](https://github.com/MrRoxandi/Sentinel/blob/main/docs/development/threat-model.md) and [security policy](https://github.com/MrRoxandi/Sentinel/blob/main/SECURITY.md)
- [Changelog](https://github.com/MrRoxandi/Sentinel/blob/main/CHANGELOG.md)

## License

Sentinel is licensed under the GNU General Public License v3.0 or later. See
[LICENSE](https://github.com/MrRoxandi/Sentinel/blob/main/LICENSE). Copyright (C) 2026 Roxandi.
