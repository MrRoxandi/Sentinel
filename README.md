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

1. Follow the platform steps above. Run `sentinel doctor` in the console.
2. Link the test admin with `/link` and save recovery codes offline **before** requiring 2FA.
3. [Enable staff-only protection](docs/getting-started/staff-rollout.md), clear the test
   sessions and reconnect. The admin should need approval; an ordinary player should not.
4. [Rehearse console recovery](docs/administration/commands.md#emergency-access) before adding more staff.

## Administrator links

- [Configure](docs/README.md#configure) · [Commands and permissions](docs/administration/commands.md)
- [Missing card or doctor warning](docs/administration/troubleshooting.md) · [Upgrade and rollback](docs/administration/upgrade.md)
- [All documentation](docs/README.md) · [Build add-ons](docs/development/addons.md)
- [Changelog](CHANGELOG.md) · [Security](SECURITY.md) · [GPL-3.0-or-later](LICENSE)

Copyright (C) 2026 Roxandi.
