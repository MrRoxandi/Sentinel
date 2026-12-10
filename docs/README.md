# Sentinel documentation

Sentinel is a second factor for Minecraft logins on Velocity and Paper.

## Getting started

- [Installation](getting-started/installation.md) - requirements, first start, bots, first link.
- [Supported versions](getting-started/compatibility.md) - platforms, Java, plugins and databases, tested or expected.

## Configuration

- [config.yml](configuration/config.md) - storage, policies, sessions, limits, access rules.
- [messengers.yml](configuration/messengers.md) - Discord, Telegram and VK bots.
- [roles.yml](configuration/roles.md) - Discord role and nickname sync (Velocity).
- [Messages](configuration/messages.md) - language files and every message key.

## Administration

- [Commands and permissions](administration/commands.md) - in game and in the messengers.
- [Logging and debug mode](administration/logging.md) - what is logged and how to find a problem.

## Features

- [Online-mode servers without a password plugin](features/online-mode.md)
- [TOTP codes](features/totp.md)
- [Second admin approval](features/four-eyes.md)
- [Primary auth: AuthMe and LimboAuth](features/auth-integrations.md)
- [Login history](features/history.md)
- [Login notices from a new address](features/login-notices.md)
- [GeoIP country risk](features/geoip.md)
- [Discord Linked Roles](features/linked-roles.md)
- [Cluster mode](features/cluster.md)
- [Metrics](features/metrics.md)
- [PlaceholderAPI placeholders](features/placeholders.md)

## Development

- [Design](development/design.md) - architecture, login flow, state machine, storage.
- [Threat model](development/threat-model.md) - what Sentinel protects against, what it stores.
- [Addons](development/addons.md) - writing channels and auth integrations, the test kit.
