# Sentinel 2FA for Paper and Velocity

English · [Русский](README.ru.md) · [Releases](https://github.com/MrRoxandi/Sentinel/releases)

Protect staff logins with a confirmation in Discord, Telegram or VK. Keep Minecraft
online-mode authentication or your offline-mode password plugin. Sentinel adds a second factor.

## Start here

| Where players connect | Install |
| --- | --- |
| One standalone server | [Paper: put Sentinel-Paper on the server](docs/getting-started/installation.md#paper) |
| A network behind a proxy | [Velocity: put Sentinel-Velocity on the proxy](docs/getting-started/installation.md#velocity) |

**2.2 quick start — expected behavior, pending release.** Check [platform and Java versions](docs/getting-started/compatibility.md)
and use the docs at your [release tag](https://github.com/MrRoxandi/Sentinel/releases).
Have a bot, a test admin and independent console access ready.

1. Follow the platform steps above. In [messengers.yml](docs/configuration/messengers.md),
   replace the example Discord server IDs (`guilds`, `allowed-guilds`) or VK community ID
   (`group-id`) with your own. For Telegram deep links, set `bot-username` to your bot's
   username without `@`. After restart, check your bot (for example,
   [`/sentinel setup telegram`](docs/administration/commands.md#messenger-setup)) and run `sentinel doctor` in the console.
2. Link the test admin with the same messenger (for example, `/link telegram`) and save
   recovery codes offline **before** requiring 2FA.
3. [Enable staff-only protection](docs/getting-started/staff-rollout.md), clear the test
   sessions and reconnect. The admin should need approval; an ordinary player should not.
4. [Rehearse console recovery](docs/administration/commands.md#emergency-access) before adding more staff.

## Administrator links

- [Configure](docs/README.md#configure) · [Commands and permissions](docs/administration/commands.md)
- [Missing card or doctor warning](docs/administration/troubleshooting.md) · [Upgrade and rollback](docs/administration/upgrade.md)
- [All documentation](docs/README.md) · [Build add-ons](docs/development/addons.md)
- [Changelog](CHANGELOG.md) · [Security](SECURITY.md) · [GPL-3.0-or-later](LICENSE)

## Comparing login plugins

Sentinel adds 2FA **after** primary login. If you also need password registration,
Login+ documents both in one plugin. Sentinel 2.2 is pending release.

| Plugin | Login and second factors | Proxy installation | Bot outage | Discord roles | License |
| --- | --- | --- | --- | --- | --- |
| [Sentinel 2.2](docs/getting-started/comparison.md#sentinel) | 2FA: Discord, Telegram, VK, TOTP add-on | Velocity proxy only; optional multi-proxy cluster | `session-only` by default; also `deny` or `allow` | Rule-based sync on Velocity; Linked Roles | GPL-3.0-or-later |
| [Login+ 1.0.2](docs/getting-started/comparison.md#login) | Password + optional Discord, Telegram or TOTP | Velocity and every backend | Not documented | Not documented | All Rights Reserved |
| [SyncShield 1.4.1](docs/getting-started/comparison.md#syncshield) | 2FA: Telegram, Discord | Not documented | Not documented | Admin permissions | GPL-3.0-or-later |
| [Discord2FA 2.2.0](docs/getting-started/comparison.md#discord2fa) | 2FA: Discord | Velocity or BungeeCord | Fails closed for required checks if the configured bot cannot connect | Optional verified role on link/unlink | MIT |
| [Core2FA 1.0.0](docs/getting-started/comparison.md#core2fa) | 2FA: Telegram | Not documented (BungeeCord tag only) | Not documented | Not documented | MIT |

Coordinated multi-proxy operation is not documented for the other four plugins.
“Not documented” means the [sources checked](docs/getting-started/comparison.md) do not
establish support. This is a documentation comparison, not a runtime test.

Copyright (C) 2026 Roxandi.
